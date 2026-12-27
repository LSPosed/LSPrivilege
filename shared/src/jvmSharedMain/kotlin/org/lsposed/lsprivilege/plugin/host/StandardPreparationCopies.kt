package org.lsposed.lsprivilege.plugin.host

import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.lsposed.lsprivilege.plugin.host.distribution.distributionFeatureContent
import org.osgi.service.feature.ID

/** A physical input and its dedicated child scope; the caller owns the enclosing preparation root. */
internal data class StandardBundleCopy(val id: ID, val sha256: String, val size: Long, val childRoot: Path,
    val location: String = "bundle:$id:$sha256") {
    val source: Path get() = childRoot.resolve("source/bundle.jar")
}

internal fun verifyPreparationFile(file: Path, size: Long, sha256: String) {
    require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(file)) { "Preparation input is not a regular file: $file" }
    require(Files.size(file) == size) { "Preparation input length differs: $file" }
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(file).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    require(digest.digest().joinToString("") { "%02x".format(it) } == sha256) { "Preparation input digest differs: $file" }
}

/** Called under the Manager's transaction; no live selections are consulted or cleanup ownership taken. */
internal fun copyStandardPreparationInputs(
    storeRoot: Path, input: StandardPreparationInput, destination: Path, register: (StandardBundleCopy) -> Unit,
) {
    input.features.filter { it.installation in input.eligibleFeatures }.forEach { feature ->
        val expected = storeRoot.resolve("distributions/${feature.installation.archiveSha256}/archive.zip").toAbsolutePath().normalize()
        require(feature.archive.toAbsolutePath().normalize() == expected) { "Captured archive belongs to a different store" }
    }
    copyCapturedPreparationInputs(input, destination, register)
}

/** Copies exact captured bytes for either Host or worker, without querying management state. */
internal fun copyCapturedPreparationInputs(
    input: StandardPreparationInput, destination: Path, register: (StandardBundleCopy) -> Unit,
) {
    require(Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(destination)) { "Preparation root must already be owned by the caller" }
    val features = input.features.filter { it.installation in input.eligibleFeatures }
    require(features.map { it.installation }.toSet() == input.eligibleFeatures) { "Captured eligible Feature facts are incomplete" }
    val archives = destination.resolve("archives")
    Files.createDirectory(archives)
    val copies = features.groupBy { it.installation.archiveSha256 }.mapValues { (sha, group) ->
        require(group.map { it.archiveLength }.distinct().size == 1) { "Conflicting captured archive lengths" }
        val expected = group.first().archive.toAbsolutePath().normalize()
        require(group.all { it.archive.toAbsolutePath().normalize() == expected }) { "Conflicting captured archive sources" }
        require(Files.isRegularFile(expected, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(expected)) { "Captured archive is missing: $expected" }
        val copy = archives.resolve("$sha.zip")
        Files.copy(expected, copy)
        verifyPreparationFile(copy, group.first().archiveLength, sha)
        group.forEach { feature ->
            val original = distributionFeatureContent(copy, feature.installation.featureId)
            require(original.contentEquals(feature.featureJson)) { "Captured Feature bytes changed: ${feature.installation}" }
        }
        check(copy.toFile().setReadOnly()) { "Cannot make preparation archive read-only" }
        copy
    }
    val bundles = features.flatMap { feature -> feature.bundles.map { feature to it } }
        .groupBy { (_, bundle) -> bundle.id.toString() to bundle.sha256 }
    val children = destination.resolve("children")
    Files.createDirectory(children)
    bundles.values.forEachIndexed { index, aliases ->
        val (feature, bundle) = aliases.first()
        require(aliases.all { it.second.size == bundle.size }) { "Conflicting captured bundle lengths" }
        val child = StandardBundleCopy(standardIdCopy(bundle.id), bundle.sha256, bundle.size, children.resolve("bundle-$index"))
        register(child) // Record the whole child before any creation, including materializer partial outputs.
        Files.createDirectory(child.childRoot)
        Files.createDirectory(child.source.parent)
        ZipFile(copies.getValue(feature.installation.archiveSha256).toFile()).use { archive ->
            val entry = requireNotNull(archive.getEntry(bundle.relativePath)) { "Captured bundle entry is missing: ${bundle.relativePath}" }
            require(!entry.isDirectory)
            archive.getInputStream(entry).use { source ->
                Files.newOutputStream(child.source, StandardOpenOption.CREATE_NEW).use(source::copyTo)
            }
        }
        verifyPreparationFile(child.source, child.size, child.sha256)
        check(child.source.toFile().setReadOnly()) { "Cannot make preparation bundle read-only" }
    }
}

/** Content facts and files owned by the same captured bundle, never by a dependency's loader. */
internal data class StandardBundleContent(
    val root: Path,
    val files: List<org.lsposed.lsprivilege.plugin.core.FileModel>,
    val resources: List<org.lsposed.lsprivilege.plugin.core.ResourceModel>,
    val localization: List<org.lsposed.lsprivilege.plugin.core.I18nBundleModel>,
    val retention: Any,
)

internal fun StandardBundleCopy.materializeContent(retention: Any): StandardBundleContent {
    val root = childRoot.resolve("content")
    Files.createDirectory(root)
    return ZipFile(source.toFile()).use { archive ->
        val entries = archive.entries().asSequence().toList()
        require(entries.map { it.name }.distinct().size == entries.size) { "Duplicate captured content entries: $location" }
        val byName = entries.associateBy { it.name }
        val projection = byName["META-INF/lsprivilege/content.json"]
            ?: return@use StandardBundleContent(root, emptyList(), emptyList(), emptyList(), retention)
        val json = archive.getInputStream(projection).bufferedReader().use { kotlinx.serialization.json.Json.parseToJsonElement(it.readText()) }.jsonObject
        require(json.keys == setOf("schemaVersion", "files", "localization") && !json.getValue("schemaVersion").jsonPrimitive.isString && json.getValue("schemaVersion").jsonPrimitive.int == 1) {
            "Unsupported content projection: $location"
        }
        fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.let {
            require(it.isString) { "Content field $key must be a string" }
            it.content
        }
        fun path(value: String): String {
            require(value.isNotBlank() && !value.contains('\\') && !value.startsWith('/') &&
                value.split('/').all { it.isNotEmpty() && it != "." && it != ".." }) { "Invalid content path: $value" }
            return value
        }
        val selected = linkedSetOf<String>()
        val fileFacts = linkedMapOf<String, org.lsposed.lsprivilege.plugin.core.FileModel>()
        fun declare(name: String, directory: Boolean) {
            val kind = if (directory) org.lsposed.lsprivilege.plugin.core.FileKindModel.DIRECTORY else org.lsposed.lsprivilege.plugin.core.FileKindModel.FILE
            require(fileFacts[name]?.kind?.let { it == kind } != false) { "Conflicting content kind: $name" }
            val matches = if (directory) entries.filter { !it.isDirectory && it.name.startsWith("$name/") }
                else listOf(requireNotNull(byName[name]) { "Missing declared content: $name" }.also { require(!it.isDirectory) })
            require(matches.isNotEmpty() || byName["$name/"]?.isDirectory == true) { "Missing declared directory: $name" }
            matches.forEach { selected += path(it.name) }
            fileFacts[name] = org.lsposed.lsprivilege.plugin.core.FileModel(name, "resource", kind, null, null)
            if (directory) Files.createDirectories(root.resolve(name))
        }
        val resources = json.getValue("files").jsonArray.map { element ->
            val item = element.jsonObject
            require(item.keys.containsAll(setOf("id", "kind", "path")) && item.keys.all { it in setOf("id", "kind", "path", "mediaType") })
            val name = path(item.text("path"))
            val kind = item.text("kind")
            require(kind in setOf("file", "directory"))
            declare(name, kind == "directory")
            org.lsposed.lsprivilege.plugin.core.ResourceModel(item.text("id").also { require(it.isNotBlank()) }, name,
                item["mediaType"]?.let { item.text("mediaType") })
        }
        require(resources.map { it.id }.distinct().size == resources.size) { "Duplicate content resource ID" }
        val localization = json.getValue("localization").jsonArray.map { element ->
            val item = element.jsonObject
            require(item.keys == setOf("namespace", "locale", "path", "default"))
            val name = path(item.text("path"))
            declare(name, false)
            org.lsposed.lsprivilege.plugin.core.I18nBundleModel(item.text("namespace").also { require(it.isNotBlank()) },
                canonicalPluginLocale(java.util.Locale.Builder().setLanguageTag(item.text("locale")).build().toLanguageTag()), name, item.getValue("default").jsonPrimitive.let { require(!it.isString); it.boolean })
        }
        require(localization.map { it.namespace to it.locale }.distinct().size == localization.size) { "Duplicate locale declaration" }
        require(localization.filter { it.isDefault }.groupBy { it.namespace }.values.all { it.size == 1 }) { "Multiple default locales" }
        selected.forEach { name ->
            val target = root.resolve(name)
            Files.createDirectories(target.parent)
            archive.getInputStream(byName.getValue(name)).use { input -> Files.newOutputStream(target, StandardOpenOption.CREATE_NEW).use(input::copyTo) }
            check(target.toFile().setReadOnly()) { "Cannot freeze declared content: $name" }
        }
        StandardBundleContent(root, fileFacts.values.toList(), resources, localization, retention)
    }
}
