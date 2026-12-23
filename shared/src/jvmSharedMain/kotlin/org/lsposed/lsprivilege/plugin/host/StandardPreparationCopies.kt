package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.lsposed.lsprivilege.plugin.host.distribution.distributionFeatureContent
import org.osgi.service.feature.ID

/** A physical input and its dedicated child scope; the caller owns the enclosing preparation root. */
internal data class StandardBundleCopy(val id: ID, val sha256: String, val size: Long, val childRoot: Path) {
    val source: Path get() = childRoot.resolve("source/bundle.jar")
    val location: String get() = "bundle:$id:$sha256"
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
    require(Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(destination)) { "Preparation root must already be owned by the caller" }
    val features = input.features.filter { it.installation in input.eligibleFeatures }
    require(features.map { it.installation }.toSet() == input.eligibleFeatures) { "Captured eligible Feature facts are incomplete" }
    val archives = destination.resolve("archives")
    Files.createDirectory(archives)
    val copies = features.groupBy { it.installation.archiveSha256 }.mapValues { (sha, group) ->
        require(group.map { it.archiveLength }.distinct().size == 1) { "Conflicting captured archive lengths" }
        val expected = storeRoot.resolve("distributions/$sha/archive.zip").toAbsolutePath().normalize()
        require(group.all { it.archive.toAbsolutePath().normalize() == expected }) { "Captured archive belongs to a different store" }
        if (!Files.isRegularFile(expected, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(expected)) throw StandardPreparationException(
            StandardPreparationFailureCode.INPUT_UNAVAILABLE, "Captured archive is missing or unavailable: $expected")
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
