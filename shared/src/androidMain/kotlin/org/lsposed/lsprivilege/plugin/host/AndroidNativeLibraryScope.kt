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
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDescriptionCodec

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
        if (revision.nativePaths.isEmpty()) return@run emptyList()
        val root = requireNotNull(revision.nativeRoot).canonicalFile
        val prefix = "jni/${revision.nativeAbi}/"
        val expected = revision.nativePaths.filter { it.startsWith(prefix) }.associateWith { path ->
            val relative = path.removePrefix(prefix)
            require(relative.isNotEmpty() && !File(relative).isAbsolute && relative.split('/').none { it == ".." || it.isEmpty() }) {
                "Invalid captured native path: $path"
            }
            root.resolve(relative).canonicalFile.also { file ->
                require(file.toPath().startsWith(root.toPath())) { "Native path escapes materialized root" }
            }
        }
        val (declaredPaths, factsByPath) = JarFile(revision.archive).use { archive ->
            val entry = requireNotNull(archive.getJarEntry("META-INF/lsprivilege/plugin.conf")) {
                "Missing plugin.conf for native input: ${revision.location}"
            }
            val description = PluginDescriptionCodec.decode(archive.getInputStream(entry).use { it.readBytes() }, revision.location)
            val facts = description.nativeLibraries.map { it.jsonObject }
                .filter { it.getValue("path").jsonPrimitive.content in revision.nativePaths }
            val byPath = facts.associateBy { it.getValue("path").jsonPrimitive.content }
            require(byPath.size == facts.size && byPath.keys == revision.nativePaths) {
                "Captured native path set differs from plugin.conf: ${revision.location}"
            }
            byPath.forEach { (path, fact) ->
                require(fact.getValue("abi").jsonPrimitive.content == path.removePrefix("jni/").substringBefore('/')) {
                    "Native ABI differs from plugin.conf path: $path"
                }
            }
            revision.nativePaths to byPath
        }
        require(declaredPaths == factsByPath.keys) { "Captured native facts are incomplete" }
        val actualFiles = revision.nativeLibraryDirectories.flatMap { directory ->
            directory.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".so") }
        }.map(File::getCanonicalFile)
        require(actualFiles.toSet() == expected.values.toSet()) { "Materialized native files differ from selected paths: ${revision.location}" }
        expected.entries.map { (path, file) ->
            val fact = requireNotNull(factsByPath[path])
            val soname = fact["soname"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
            val needed = fact.getValue("needed").jsonArray.map { it.jsonPrimitive.content }
            val platform = fact.getValue("platform").jsonArray.map { it.jsonPrimitive.content }.toSet()
            require(file.isFile) { "Missing fixed native file: $file" }
            require(sha256(file.readBytes()) == fact.getValue("sha256").jsonPrimitive.content) {
                "Native content differs from plugin.conf: $file"
            }
            require(platform.all { it in needed }) { "Platform names are not declared dependencies" }
            Library(file, soname, needed, platform, null)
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
