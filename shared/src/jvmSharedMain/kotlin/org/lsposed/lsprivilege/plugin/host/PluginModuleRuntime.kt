package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import java.util.Collections
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.sha256
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class RuntimeModuleId(
    val plugin: PluginIdentity,
    val moduleId: String,
) {
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate
        get() = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.release.groupId, plugin.release.artifactId)
    val version: String get() = plugin.release.version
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
            enumerateApiClasses: (ByteArray) -> Set<String>,
            create: (StandardBundleCopy, List<ModuleRuntimeClassLoader>) -> ModuleRuntimeClassLoader,
        ): PluginModuleRuntime {
            data class Api(val digest: String, val classes: Set<String>, val bytes: ByteArray)
            val uniqueCopies = copies.associateBy { it.location }
            require(uniqueCopies.size == copies.size) { "Repeated captured module" }
            copies.forEach { copy ->
                verifyPreparationFile(copy.source, copy.size, copy.sha256)
                requireNotNull(copy.description) { "Captured plugin.conf is absent: ${copy.location}" }
                requireNotNull(copy.module) { "Captured module description is absent: ${copy.location}" }
            }
            val sourceEdges = copies.associate { copy ->
                val module = requireNotNull(copy.module)
                val description = requireNotNull(copy.description)
                val dependencies = module.dependencyIds.map { id ->
                    val dependency = description.dependencies.singleOrNull { it["id"]?.jsonPrimitive?.content == id }
                        ?: error("Missing dependency record $id for ${copy.location}")
                    require(module.id in dependency.getValue("sourceModules").jsonArray.map { it.jsonPrimitive.content }) {
                        "Dependency source module differs for ${copy.location}/$id"
                    }
                    val targetRelease = dependency.getValue("release").jsonObject
                    val targetSha = dependency.getValue("artifactSha256").jsonPrimitive.content
                    val targetIds = dependency.getValue("modules").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
                    require(targetIds.isNotEmpty() && targetIds.distinct().size == targetIds.size) { "Invalid exact dependency module set: $id" }
                    val matches = copies.filter { target ->
                        val targetDescription = requireNotNull(target.description)
                        val release = targetDescription.release
                        target.sha256 == targetSha &&
                            release.group == targetRelease.getValue("group").jsonPrimitive.content &&
                            release.artifact == targetRelease.getValue("artifact").jsonPrimitive.content &&
                            release.version == targetRelease.getValue("version").jsonPrimitive.content &&
                            release.variant == targetRelease.getValue("variant").jsonPrimitive.content &&
                            target.moduleId in targetIds
                    }
                    require(matches.map(StandardBundleCopy::moduleId).toSet() == targetIds.toSet()) {
                        "Exact captured dependency $id is missing or ambiguous for ${copy.location}"
                    }
                    matches
                }.flatten()
                copy.location to dependencies
            }
            val apiByOwner = copies.associateWith { copy ->
                val types = requireNotNull(copy.module).apiTypes
                if (types.isEmpty()) null else {
                    val bytes = java.util.jar.JarFile(copy.source.toFile()).use { archive ->
                        archive.getInputStream(requireNotNull(archive.getJarEntry("META-INF/lsprivilege/runtime-types.jar")) {
                            "Missing shared API bytes for ${copy.location}"
                        }).use { it.readBytes() }
                    }
                    val names = enumerateApiClasses(bytes)
                    val projected = types.map { it.removeSuffix(".class").replace('/', '.') }.toSet()
                    require(projected.all { it in names }) { "Shared API projection differs from API JAR for ${copy.location}" }
                    Api(sha256(bytes), names, bytes)
                }
            }
            val apiNodes = apiByOwner.values.filterNotNull().groupBy(Api::digest)
            val inputs = copies.associate { it.location to it }.toMutableMap()
            val edges = copies.associate { copy ->
                copy.location to (sourceEdges.getValue(copy.location).map(StandardBundleCopy::location) +
                    listOfNotNull(apiByOwner.getValue(copy)?.let { "api:${it.digest}" }))
            }.toMutableMap()
            apiNodes.forEach { (digest, aliases) ->
                val api = aliases.first()
                require(aliases.all { it.bytes.contentEquals(api.bytes) && it.classes == api.classes }) { "Shared API bytes differ for digest $digest" }
                val owners = apiByOwner.filterValues { it?.digest == digest }.keys
                val parentSets = owners.map { owner -> sourceEdges.getValue(owner.location).mapNotNull { parent ->
                    apiByOwner[parent]?.let { "api:${it.digest}" }
                }.toSet() }.distinct()
                require(parentSets.size == 1) { "Shared API has conflicting fixed dependencies" }
                val first = owners.first()
                val location = "api:$digest"
                val apiCopy = StandardBundleCopy(first.id, digest, api.bytes.size.toLong(), first.childRoot.resolve("shared-api"),
                    location, moduleId = location)
                java.nio.file.Files.createDirectories(apiCopy.source.parent)
                java.nio.file.Files.write(apiCopy.source, api.bytes, java.nio.file.StandardOpenOption.CREATE_NEW)
                verifyPreparationFile(apiCopy.source, apiCopy.size, digest)
                check(apiCopy.source.toFile().setReadOnly()) { "Cannot make captured API read-only" }
                inputs[location] = apiCopy
                edges[location] = parentSets.single().toList()
            }
            val codeLocations = copies.filter { copy ->
                val module = requireNotNull(copy.module)
                module.codeRoots.isNotEmpty() || module.nativePaths.isNotEmpty()
            }.mapTo(hashSetOf(), StandardBundleCopy::location) + apiNodes.keys.mapTo(hashSetOf()) { "api:$it" }
            return open(edges, codeLocations) { location, parents -> create(inputs.getValue(location), parents) }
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

internal fun isPlatformClass(name: String): Boolean = PLATFORM_PREFIXES.any(name::startsWith)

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
