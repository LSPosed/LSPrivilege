package org.lsposed.lsprivilege.plugin.host

import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.lsposed.lsprivilege.plugin.host.distribution.*

/** A physical input and its dedicated child scope; the caller owns the enclosing preparation root. */
internal data class StandardBundleCopy(val id: String, val sha256: String, val size: Long, val childRoot: Path,
    val location: String,
    val moduleId: String = "main",
    val releaseArchiveSha256: String = "",
    val description: PluginDescription? = null,
    val module: PluginModuleDescription? = null,
) {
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
    capturedMaterialFeatures(input).forEach { feature ->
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
    val features = capturedMaterialFeatures(input)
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
            val original = distributionReleaseContent(copy, feature.installation.release)
            require(original.contentEquals(feature.featureJson)) { "Captured plugin.conf bytes changed: ${feature.installation}" }
        }
        check(copy.toFile().setReadOnly()) { "Cannot make preparation archive read-only" }
        copy
    }
    val bundles = features.flatMap { feature -> feature.bundles.map { feature to it } }
        .groupBy { (feature, bundle) -> Triple(feature.installation.release, bundle.id, bundle.sha256) }
    val children = destination.resolve("children")
    Files.createDirectory(children)
    bundles.values.forEachIndexed { index, aliases ->
        val (feature, bundle) = aliases.first()
        require(aliases.all { it.second.size == bundle.size }) { "Conflicting captured bundle lengths" }
        val child = StandardBundleCopy(bundle.id, bundle.sha256, bundle.size, children.resolve("bundle-$index"),
            location = bundle.location,
            moduleId = bundle.module.id, releaseArchiveSha256 = bundle.releaseArchiveSha256,
            description = bundle.description, module = bundle.module)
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

internal fun capturedMaterialFeatures(input: StandardPreparationInput): List<StandardPreparationFeature> =
    capturedMaterialFeatures(input.features, input.eligibleFeatures)

/** Exact code dependencies remain material inputs without becoming business publications. */
internal fun capturedMaterialFeatures(features: List<StandardPreparationFeature>, roots: Set<InstalledFeatureIdentity>): List<StandardPreparationFeature> {
    val byIdentity = features.associateBy { it.installation }
    require(roots.all { it in byIdentity }) { "Captured eligible Feature facts are incomplete" }
    val required = linkedSetOf<InstalledFeatureIdentity>()
    fun visit(identity: InstalledFeatureIdentity) {
        if (!required.add(identity)) return
        val feature = byIdentity.getValue(identity)
        feature.bundles.forEach { bundle ->
            bundle.description.dependencies.filter { dependency ->
                bundle.module.id in dependency.getValue("sourceModules").jsonArray.map { it.jsonPrimitive.content }
            }.forEach { dependency ->
                val release = dependency.getValue("release").jsonObject
                val sha = dependency.getValue("artifactSha256").jsonPrimitive.content
                val modules = dependency.getValue("modules").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()
                val matches = features.filter { target -> target.installation.release.let { value ->
                    value.groupId == release.getValue("group").jsonPrimitive.content &&
                        value.artifactId == release.getValue("artifact").jsonPrimitive.content &&
                        value.version == release.getValue("version").jsonPrimitive.content &&
                        value.variant == release.getValue("variant").jsonPrimitive.content
                } && target.bundles.any { it.sha256 == sha && it.module.id in modules } }
                require(matches.flatMap { it.bundles.filter { it.sha256 == sha }.map { it.module.id } }.toSet().containsAll(modules)) {
                    "Exact captured dependency material is missing: $dependency"
                }
                matches.forEach { visit(it.installation) }
            }
        }
    }
    roots.forEach(::visit)
    return features.filter { it.installation in required }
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
        val description = requireNotNull(description) { "Captured plugin.conf is missing from $location" }
        val module = requireNotNull(module) { "Captured module identity is missing from $location" }
        val json = description.content
        val moduleFiles = json.getValue("files").jsonArray.filter { item ->
            val value = item.jsonObject
            value["moduleId"]?.jsonPrimitive?.content?.let { it == module.id } ?: (module.id == "main")
        }
        val moduleLocalization = json.getValue("localization").jsonArray.filter { item ->
            val value = item.jsonObject
            value["moduleId"]?.jsonPrimitive?.content?.let { it == module.id } ?: (module.id == "main")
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
        val resources = moduleFiles.map { element ->
            val item = element.jsonObject
            require(item.keys.containsAll(setOf("id", "kind", "path", "moduleId")) && item.keys.all { it in setOf("id", "kind", "path", "mediaType", "moduleId") })
            val name = path(item.text("path"))
            val kind = item.text("kind")
            require(kind in setOf("file", "directory"))
            declare(name, kind == "directory")
            org.lsposed.lsprivilege.plugin.core.ResourceModel(item.text("id").also { require(it.isNotBlank()) }, name,
                item["mediaType"]?.let { item.text("mediaType") })
        }
        require(resources.map { it.id }.distinct().size == resources.size) { "Duplicate content resource ID" }
        val localization = moduleLocalization.map { element ->
            val item = element.jsonObject
            require(item.keys == setOf("namespace", "locale", "path", "default", "moduleId"))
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

/** A release's Context sees its declared content across modules while code ownership stays module exact. */
internal fun materializeReleaseContents(
    copies: List<StandardBundleCopy>,
    retention: Any,
): Map<String, StandardBundleContent> {
    val perModule = copies.associate { it.location to it.materializeContent(retention) }
    val result = linkedMapOf<String, StandardBundleContent>()
    val releases = copies.groupBy { copy ->
        val release = requireNotNull(copy.description).release
        listOf(copy.releaseArchiveSha256, release.group, release.artifact, release.version, release.variant)
    }
    releases.values.forEach { releaseCopies ->
        val contents = releaseCopies.map { perModule.getValue(it.location) }
        if (contents.size == 1) {
            result[releaseCopies.single().location] = contents.single()
            return@forEach
        }
        val files = contents.flatMap(StandardBundleContent::files)
        require(files.map { it.path }.distinct().size == files.size) {
            "Release modules expose duplicate content paths: ${releaseCopies.first().description?.release}"
        }
        val resources = contents.flatMap(StandardBundleContent::resources)
        require(resources.map { it.id }.distinct().size == resources.size) {
            "Release modules expose duplicate resource ids: ${releaseCopies.first().description?.release}"
        }
        val localization = contents.flatMap(StandardBundleContent::localization)
        require(localization.map { it.namespace to it.locale }.distinct().size == localization.size) {
            "Release modules expose duplicate localization entries: ${releaseCopies.first().description?.release}"
        }
        val root = releaseCopies.first().childRoot.resolve("release-content")
        Files.createDirectory(root)
        files.filter { it.kind == org.lsposed.lsprivilege.plugin.core.FileKindModel.DIRECTORY }
            .forEach { Files.createDirectories(root.resolve(it.path)) }
        contents.forEach { content ->
            Files.walk(content.root).use { paths ->
                paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.forEach { source ->
                    val relative = content.root.relativize(source)
                    val target = root.resolve(relative).normalize()
                    require(target.startsWith(root) && Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                        "Release modules expose a duplicate or escaping content file: $relative"
                    }
                    Files.createDirectories(target.parent)
                    Files.copy(source, target)
                    check(target.toFile().setReadOnly()) { "Cannot freeze merged release content: $target" }
                }
            }
        }
        val merged = StandardBundleContent(root, files, resources, localization, retention)
        releaseCopies.forEach { result[it.location] = merged }
    }
    return result
}
