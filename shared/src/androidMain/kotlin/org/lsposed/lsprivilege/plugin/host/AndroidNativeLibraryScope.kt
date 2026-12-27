package org.lsposed.lsprivilege.plugin.host

import java.io.File
import java.nio.file.Files
import java.util.jar.JarFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.host.distribution.sha256

/** Native names resolve inside the captured module graph, independently of class names. */
internal class AndroidNativeLibraryScope(
    revision: AndroidBundleRevision,
    private val dependencies: List<AndroidNativeLibraryScope>,
) {
    private data class Library(val file: File, val soname: String?, val needed: List<String>, val platform: Set<String>, val failure: String?) {
        val names: Set<String> get() = setOfNotNull(file.name, soname)
    }

    private data class Source(val scope: AndroidNativeLibraryScope, val library: Library)
    private data class Closure(val files: Map<String, File>, val platform: Set<String>)

    private val libraries: List<Library> = run {
        val root = revision.nativeRoot?.canonicalFile
        val actualFiles = revision.nativeLibraryDirectories.flatMap { directory ->
            directory.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".so") }
        }.map(File::getCanonicalFile)
        val prefix = "jni/${revision.nativeAbi}/"
        val facts = runCatching {
            JarFile(revision.archive).use { archive ->
                val entry = requireNotNull(archive.getJarEntry("META-INF/lsprivilege/native-libraries.json")) {
                    "Missing native projection: ${revision.location}"
                }
                val document = archive.getInputStream(entry).bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
                require(document.getValue("schemaVersion").jsonPrimitive.content == "1") { "Unsupported native projection" }
                val selected = document.getValue("libraries").jsonArray.map { it.jsonObject }
                    .filter { it.getValue("path").jsonPrimitive.content.startsWith(prefix) }
                selected.associateBy { fact ->
                    val relative = fact.getValue("path").jsonPrimitive.content.removePrefix(prefix)
                    require(relative.isNotEmpty() && !File(relative).isAbsolute && relative.split('/').none { it == ".." || it.isEmpty() }) {
                        "Invalid projected native path: $relative"
                    }
                    requireNotNull(root).resolve(relative).canonicalFile.also { file ->
                        require(file.toPath().startsWith(root.toPath())) { "Native projection escapes materialized root" }
                    }
                }.also { require(it.size == selected.size) { "Duplicate projected native path" } }
            }
        }
        (actualFiles + facts.getOrNull().orEmpty().keys).distinct().map { file ->
            val fact = facts.getOrNull()?.get(file)
            val soname = runCatching { fact?.getValue("soname")?.takeUnless { it is JsonNull }?.jsonPrimitive?.content }.getOrNull()
            val needed = runCatching { fact?.getValue("needed")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty() }.getOrDefault(emptyList())
            val platform = runCatching { fact?.getValue("platform")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toSet() }.getOrDefault(emptySet())
            val failure = runCatching {
                facts.getOrThrow()
                requireNotNull(fact) { "No native projection for ${file.name} in ${revision.location}" }
                require(fact.getValue("abi").jsonPrimitive.content == revision.nativeAbi) { "Native ABI differs from captured selection" }
                require(file.isFile) { "Missing fixed native file: $file" }
                require(sha256(file.readBytes()) == fact.getValue("sha256").jsonPrimitive.content) { "Native content differs from projection: $file" }
                fact.getValue("needed").jsonArray.forEach { it.jsonPrimitive.content }
                fact.getValue("platform").jsonArray.forEach { it.jsonPrimitive.content }
                fact.getValue("soname").takeUnless { it is JsonNull }?.jsonPrimitive?.content
                require(platform.all { it in needed }) { "Platform names are not declared dependencies" }
            }.exceptionOrNull()?.let { "NativeProjectionFailure: ${file.name}: ${it.message}" }
            Library(file, soname, needed, platform, failure)
        }
    }

    private val own = libraries.flatMap { library -> library.names.map { it to Source(this, library) } }.groupBy({ it.first }, { it.second })
    private val names: Set<String> = own.keys + dependencies.flatMap { it.names }

    private fun candidates(name: String): List<Source> =
        (own[name].orEmpty() + dependencies.flatMap { it.candidates(name) }).distinctBy { it.library.file }

    private fun closure(name: String): Closure {
        val result = linkedMapOf<String, File>()
        val platform = linkedSetOf<String>()
        val visited = hashSetOf<File>()
        fun visit(source: Source) {
            val library = source.library
            check(library.failure == null) { requireNotNull(library.failure) }
            if (!visited.add(library.file)) return
            library.names.forEach { alias ->
                require(alias.isNotEmpty() && alias != "." && alias != ".." && File(alias).name == alias) {
                    "Native SONAME is not a library name: $alias"
                }
                val previous = result.put(alias, library.file)
                check(previous == null || previous == library.file) { "AmbiguousNativeDependency: $alias" }
            }
            library.needed.forEach { needed ->
                val providers = source.scope.candidates(needed)
                check(providers.isEmpty() || needed !in library.platform) {
                    "AmbiguousNativeDependency: ${library.file.name} needs $needed from both plugin and platform sources"
                }
                if (providers.isEmpty() && needed !in library.platform) {
                    error("MissingNativeDependency: ${library.file.name} needs $needed without a fixed plugin or platform source")
                }
                if (providers.isEmpty()) platform += needed
                if (providers.isNotEmpty()) {
                    check(providers.size == 1) { "AmbiguousNativeDependency: ${library.file.name} needs $needed: ${providers.map { it.library.file }}" }
                    val selected = providers.single()
                    val previous = result.put(needed, selected.library.file)
                    check(previous == null || previous == selected.library.file) { "AmbiguousNativeDependency: $needed" }
                    visit(selected)
                }
            }
        }
        val roots = candidates(name)
        check(roots.size == 1) { "AmbiguousNativeLibrary: $name: ${roots.map { it.library.file }}" }
        visit(roots.single())
        return Closure(result, platform)
    }

    private val closures = names.associateWith { runCatching { closure(it) } }
    private val conflictingNames = run {
        val resolved = closures.values.mapNotNull { it.getOrNull() }
        val files = resolved.flatMap { it.files.entries }.groupBy({ it.key }, { it.value })
        files.filterValues { it.distinct().size > 1 }.keys +
            files.keys.intersect(resolved.flatMap { it.platform }.toSet())
    }
    private val failures = closures.mapNotNull { (name, result) ->
        val conflict = result.getOrNull()?.let { (it.files.keys + it.platform).intersect(conflictingNames) }.orEmpty()
        val message = result.exceptionOrNull()?.message
            ?: conflict.takeIf { it.isNotEmpty() }?.let { "ConflictingNativeNamespace: $name requires $it from different sources" }
        message?.let { name to it }
    }.toMap()
    private val selected = closures.filterKeys { it !in failures }.values.flatMap { it.getOrThrow().files.entries }
        .associate { it.key to it.value }
    private val links = requireNotNull(revision.nativeLinkDirectory)

    init {
        Files.createDirectories(links.toPath())
        selected.forEach { (name, source) ->
            // Links expose only the resolved closure, not unrelated files in a provider directory.
            Files.createSymbolicLink(links.resolve(name).toPath(), source.toPath())
        }
    }

    val searchPath: String get() = links.absolutePath

    fun findLibrary(name: String): String? {
        val mapped = System.mapLibraryName(name)
        failures[mapped]?.let { throw UnsatisfiedLinkError(it) }
        if (mapped !in names) return null
        val closure = closures.getValue(mapped).getOrThrow()
        closure.files.forEach { (alias, source) ->
            if (!source.isFile || !links.resolve(alias).isFile) {
                throw UnsatisfiedLinkError("MissingFixedNativeLibrary: $alias from $source")
            }
        }
        return links.resolve(mapped).absolutePath
    }
}
