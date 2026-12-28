package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import java.util.Collections
import org.lsposed.lsprivilege.plugin.host.distribution.sha256

data class RuntimeModuleId(
    val plugin: PluginPackageIdentity,
    val moduleId: String,
) {
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate get() = plugin.coordinate
    val versionCode: Long get() = plugin.versionCode
}

data class ModuleCodeSource(
    val id: RuntimeModuleId,
    val codeRoots: List<Path>,
    val nativeLibrarySearchPath: List<Path> = emptyList(),
)

interface ModuleRuntimeClassLoader : AutoCloseable {
    val classLoader: ClassLoader
    val ownedClassNames: Set<String>
    val visibleClassNames: Set<String>
    /** Fixed origin, without loading or initializing the requested class. */
    fun classSource(name: String): ClassLoader? = classLoader.takeIf { name in ownedClassNames }
}

internal interface CapturedRuntimeClassLoader {
    var containerOrigin: PluginRuntimeSet?
}

interface ModuleClassLoaderFactory {
    fun open(
        source: ModuleCodeSource,
        dependencies: List<ModuleRuntimeClassLoader>,
        platformLoader: ClassLoader,
    ): ModuleRuntimeClassLoader
}

class PluginModuleRuntime private constructor(
    private val runtimeLoaders: Map<String, ModuleRuntimeClassLoader>,
) : AutoCloseable {
    private var closed = false

    internal fun retainContainerOrigin(origin: PluginRuntimeSet) {
        runtimeLoaders.values.forEach { loader ->
            (loader as? CapturedRuntimeClassLoader)?.let {
                check(it.containerOrigin == null || it.containerOrigin === origin)
                it.containerOrigin = origin
            }
        }
    }

    internal fun hasLoader(location: String): Boolean = location in runtimeLoaders

    internal fun loader(location: String): ClassLoader = runtimeLoaders.getValue(location).classLoader

    internal fun requireOwnedClass(location: String, name: String): Class<*> {
        val runtime = runtimeLoaders.getValue(location)
        require(name in runtime.ownedClassNames) { "Publication class $name is not owned by $location" }
        return runtime.classLoader.loadClass(name).also {
            require(it.classLoader === runtime.classLoader) { "Publication class $name escaped $location" }
        }
    }

    internal fun sourceOf(type: Class<*>): String? = runtimeLoaders.entries.singleOrNull {
        it.value.classLoader === type.classLoader
    }?.key

    internal fun resolveType(source: String, name: String): Class<*> {
        val loader = runtimeLoaders.getValue(source).classLoader
        return Class.forName(name, false, loader).also {
            require(it.classLoader === loader) { "Container type escaped its exact code source: $source/$name" }
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val failures = ArrayList<Throwable>()
        runtimeLoaders.values.toList().asReversed().forEach { loader ->
            try {
                loader.close()
            } catch (error: Throwable) {
                failures += error
            }
        }
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more module class loaders failed to close", failures)
        }
    }

    companion object {
        internal fun openCaptured(
            copies: List<StandardBundleCopy>,
            create: (StandardBundleCopy, List<ModuleRuntimeClassLoader>) -> ModuleRuntimeClassLoader,
        ): PluginModuleRuntime {
            val json = kotlinx.serialization.json.Json
            data class Api(val digest: String, val classes: Set<String>, val bytes: ByteArray)
            data class Projection(val copy: StandardBundleCopy, val source: String, val classes: Set<String>, val dependencies: List<String>, val api: Api?)
            fun kotlinx.serialization.json.JsonElement.text(): String =
                (this as kotlinx.serialization.json.JsonPrimitive).also { require(it.isString) }.content
            fun kotlinx.serialization.json.JsonElement.strings(): List<String> =
                (this as kotlinx.serialization.json.JsonArray).map { it.text() }
            val projections = copies.map { copy ->
                verifyPreparationFile(copy.source, copy.size, copy.sha256)
                java.util.jar.JarFile(copy.source.toFile()).use { archive ->
                    val headers = archive.manifest?.mainAttributes
                    require(listOf("Service-Component", "DynamicImport-Package", "Require-Bundle").none { headers?.getValue(it) != null }) {
                        "UnsupportedRuntimeRequirement: ${copy.location} requires dynamic framework behavior"
                    }
                    val entry = requireNotNull(archive.getJarEntry("META-INF/lsprivilege/code-space.json")) {
                        "Missing code-space projection: ${copy.location}"
                    }
                    val value = archive.getInputStream(entry).bufferedReader().use { json.parseToJsonElement(it.readText()) } as kotlinx.serialization.json.JsonObject
                    require(value.keys == setOf("schemaVersion", "sourceSha256", "classes", "dependencies", "api", "target")) { "Unexpected code-space fields" }
                    require(value.getValue("schemaVersion").toString() == "1") { "Unsupported code-space version" }
                    val source = value.getValue("sourceSha256").text()
                    val classes = value.getValue("classes").strings()
                    val dependencies = value.getValue("dependencies").strings()
                    require((dependencies + source).all { it.matches(Regex("[0-9a-f]{64}")) }) { "Invalid source digest" }
                    require(classes.distinct().size == classes.size && dependencies.distinct().size == dependencies.size) { "Duplicate code-space entry" }
                    val api = (value.getValue("api") as? kotlinx.serialization.json.JsonObject)?.let { item ->
                        require(item.keys == setOf("path", "sha256", "classes")) { "Unexpected API projection fields" }
                        val entryPath = item.getValue("path").text()
                        val bytes = archive.getInputStream(requireNotNull(archive.getJarEntry(entryPath))).use { it.readBytes() }
                        val digest = item.getValue("sha256").text()
                        require(sha256(bytes) == digest) { "API content differs from its projection" }
                        val names = item.getValue("classes").strings()
                        require(names.distinct().size == names.size && names.none(classes::contains)) { "Duplicate API class" }
                        Api(digest, names.toSet(), bytes)
                    }
                    Projection(copy, source, classes.toSet(), dependencies, api)
                }
            }
            require(projections.map { it.copy.location }.distinct().size == projections.size) { "Repeated captured module" }
            val bySource = projections.groupBy { it.source }
            val inputs = projections.associate { it.copy.location to (it.copy to it.classes) }.toMutableMap()
            val sourceEdges = projections.associate { projection ->
                projection.copy.location to projection.dependencies.map { source ->
                    val matches = bySource[source].orEmpty()
                    require(matches.size == 1) { "Fixed dependency $source has ${matches.size} captured sources" }
                    matches.single()
                }
            }
            val edges = projections.associate { projection ->
                projection.copy.location to (sourceEdges.getValue(projection.copy.location).map { it.copy.location } +
                    listOfNotNull(projection.api?.let { "api:${it.digest}" }))
            }.toMutableMap()
            projections.filter { it.api != null }.groupBy { it.api!!.digest }.forEach { (digest, aliases) ->
                val first = aliases.first()
                val api = requireNotNull(first.api)
                require(aliases.all { it.api!!.classes == api.classes }) { "Shared API inventory differs" }
                val parents = aliases.map { alias ->
                    sourceEdges.getValue(alias.copy.location).mapNotNull { it.api?.let { api -> "api:${api.digest}" } }.toSet()
                }.distinct()
                require(parents.size == 1) { "Shared API has conflicting dependency identities" }
                val location = "api:$digest"
                val copy = StandardBundleCopy(first.copy.id, digest, api.bytes.size.toLong(),
                    first.copy.childRoot.resolve("shared-api"), location)
                java.nio.file.Files.createDirectories(copy.source.parent)
                java.nio.file.Files.write(copy.source, api.bytes, java.nio.file.StandardOpenOption.CREATE_NEW)
                verifyPreparationFile(copy.source, copy.size, copy.sha256)
                check(copy.source.toFile().setReadOnly()) { "Cannot make captured API read-only" }
                inputs[location] = copy to api.classes
                edges[location] = parents.single().toList()
            }
            val codeLocations = inputs.filter { (_, input) ->
                val (copy, classes) = input
                if (classes.isNotEmpty()) true else java.util.jar.JarFile(copy.source.toFile()).use { archive ->
                    val native = archive.entries().asSequence().any { !it.isDirectory && it.name.startsWith("jni/") && it.name.endsWith(".so") }
                    if (!native) {
                        // A code-free projection must agree with every declared class-path root.
                        val roots = org.apache.felix.utils.manifest.Parser.parseHeader(
                            archive.manifest?.mainAttributes?.getValue("Bundle-ClassPath") ?: ".")
                        fun bytecode(name: String) = name.endsWith(".class") || name.matches(Regex("(?:.*/)?classes[0-9]*\\.dex"))
                        roots.forEach { clause ->
                            val root = clause.name
                            val entry = archive.getJarEntry(root)
                            val prefix = if (root == ".") "" else root.trimEnd('/') + "/"
                            if (root == "." || entry?.isDirectory == true ||
                                archive.entries().asSequence().any { it.name.startsWith(prefix) }) {
                                require(archive.entries().asSequence().none { !it.isDirectory && it.name.startsWith(prefix) && bytecode(it.name.removePrefix(prefix)) }) {
                                    "Code-free module contains bytecode: ${copy.location}/$root"
                                }
                            } else {
                                requireNotNull(entry) { "Missing module class-path root: ${copy.location}/$root" }
                                java.util.zip.ZipInputStream(archive.getInputStream(entry)).use { nested ->
                                    while (true) {
                                        val item = nested.nextEntry ?: break
                                        require(!bytecode(item.name)) { "Code-free module contains bytecode: ${copy.location}/$root/${item.name}" }
                                    }
                                }
                            }
                        }
                    }
                    native
                }
            }.keys
            return open(edges, codeLocations) { location, parents ->
                val (copy, classes) = inputs.getValue(location)
                val runtime = create(copy, parents)
                try {
                    require(runtime.ownedClassNames == classes) { "DEX inventory differs from code-space projection: $location" }
                    runtime
                } catch (failure: Throwable) {
                    runCatching(runtime::close).onFailure(failure::addSuppressed)
                    throw failure
                }
            }
        }

        /** Executes a complete fixed graph; it does not discover dependencies by trying loaders. */
        internal fun open(
            dependencies: Map<String, List<String>>,
            codeLocations: Set<String> = dependencies.keys,
            create: (String, List<ModuleRuntimeClassLoader>) -> ModuleRuntimeClassLoader,
        ): PluginModuleRuntime {
            val graph = dependencies.mapValues { it.value.toList() }
            val order = arrayListOf<String>()
            val visiting = linkedSetOf<String>()
            val visited = hashSetOf<String>()
            fun visit(id: String) {
                if (id in visited) return
                require(visiting.add(id)) { "Module dependency cycle: ${visiting.joinToString(" -> ")} -> $id" }
                val parents = requireNotNull(graph[id]) { "Missing fixed module: $id" }
                require(parents.distinct().size == parents.size) { "Duplicate dependency edge: $id" }
                parents.forEach(::visit)
                visiting.remove(id)
                visited += id
                order += id
            }
            graph.keys.forEach(::visit)
            val loaders = linkedMapOf<String, ModuleRuntimeClassLoader>()
            val inheritedLoaders = linkedMapOf<String, List<ModuleRuntimeClassLoader>>()
            try {
                order.forEach { location ->
                    val parents = graph.getValue(location).flatMap(inheritedLoaders::getValue).distinct()
                    if (location !in codeLocations) {
                        inheritedLoaders[location] = parents
                        return@forEach
                    }
                    val runtime = create(location, parents)
                    inheritedLoaders[location] = listOf(runtime)
                    loaders[location] = runtime
                    val inherited = parents.flatMapTo(hashSetOf()) { it.visibleClassNames }
                    require(runtime.ownedClassNames.none { it in inherited }) { "Module duplicates a fixed dependency class: $location" }
                    require(runtime.ownedClassNames.none(::isPlatformClass)) { "Module packages platform classes: $location" }
                }
                return PluginModuleRuntime(loaders)
            } catch (failure: Throwable) {
                loaders.values.toList().asReversed().forEach { runtime ->
                    runCatching(runtime::close).onFailure(failure::addSuppressed)
                }
                throw failure
            }
        }

    }
}

internal fun LoadedPluginModule.runtimeId() = RuntimeModuleId(plugin.identity, module.id)

internal fun moduleNativeSearchPath(
    root: RuntimeModuleId,
    dependencies: Map<RuntimeModuleId, List<RuntimeModuleId>>,
    moduleOrder: List<RuntimeModuleId>,
    ownPaths: Map<RuntimeModuleId, List<Path>>,
): List<Path> {
    val included = linkedSetOf<RuntimeModuleId>()
    fun include(id: RuntimeModuleId) {
        if (!included.add(id)) return
        val moduleDependencies = requireNotNull(dependencies[id]) {
            "native search path dependency is not loaded: $id"
        }
        moduleDependencies.forEach(::include)
    }
    include(root)
    val dependencyPaths = moduleOrder.asSequence()
        .filter { it in included && it != root }
        .flatMap { ownPaths[it].orEmpty().asSequence() }
        .toList()
    return (ownPaths[root].orEmpty() + dependencyPaths).distinct()
}

// PluginIdentity and ModuleIdentity expose the Host-owned Feature ID contract.
internal fun isPlatformClass(name: String): Boolean = name == "org.osgi.service.feature.ID" || PLATFORM_PREFIXES.any(name::startsWith)

private val PLATFORM_PREFIXES = listOf(
    "java.",
    "javax.",
    "jdk.",
    "kotlin.",
    "kotlinx.",
    "android.",
    "androidx.",
    "org.apache.logging.log4j.",
    "org.lsposed.lsprivilege.plugin.api.",
    "org.lsposed.lsprivilege.plugin.ui.",
)

class PluginRuntimeCloseException(
    message: String,
    failures: List<Throwable>,
) : IllegalStateException(message) {
    val failures: List<Throwable> = Collections.unmodifiableList(failures.toList())

    init {
        this.failures.forEach(::addSuppressed)
    }
}
