package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.PLUGIN_MANIFEST_PATH
import org.lsposed.lsprivilege.plugin.core.PluginMetadataCodec
import java.io.ByteArrayInputStream
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.LinkOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.Comparator
import java.util.UUID
import java.util.zip.ZipInputStream

class PluginPackageInstaller(
    private val root: Path,
    private val compatibility: HostCompatibility,
    private val retention: InstalledDirectoryRetention = InstalledDirectoryRetention(root.resolve("plugins")),
) {
    private val pluginsRoot = root.resolve("plugins")
    private val stagingRoot = root.resolve("staging")
    internal var beforeReplacementPublishForTest: (() -> Unit)? = null

    fun install(archive: Path): InstalledPluginPackage = PluginStoreTransactionLock.withLock(root) {
        val cleanupFailures = recoverTransactions()
        require(cleanupFailures.isEmpty()) {
            "pending plugin deletions must recover before install: ${cleanupFailures.joinToString("; ")}"
        }
        Files.createDirectories(stagingRoot)
        val staging = Files.createDirectory(stagingRoot.resolve(UUID.randomUUID().toString()))
        try {
            extract(archive, staging)
            var installed = PluginDirectoryReader.read(staging, requireSealedAndroidCodeRoots = false)
            require(compatibility.accepts(installed.admitted)) { "plugin is incompatible with this Host" }
            val destination = pluginsRoot
                .resolve(installed.identity.coordinate.groupId)
                .resolve(installed.identity.coordinate.pluginId)
                .resolve(installed.identity.directoryName)
            require(destination.parent.parent.parent == pluginsRoot) { "invalid plugin install destination" }
            sealAndroidCodeRoots(installed)
            installed = PluginDirectoryReader.read(staging)
            Files.createDirectories(destination.parent)
            if (Files.exists(destination)) {
                val existing = PluginDirectoryReader.read(destination)
                require(existing.identity == installed.identity) {
                    "installed package coordinate differs from $destination"
                }
                if (PluginMetadataCodec.canonicalManifest(existing.admitted.manifest) ==
                    PluginMetadataCodec.canonicalManifest(installed.admitted.manifest)
                ) {
                    deleteTree(staging)
                    return@withLock existing
                }
                require(!retention.isRetained(destination)) {
                    "installed package directory is retained by an active PluginSet"
                }
                val backup = destination.resolveSibling("${destination.fileName}.replace-${UUID.randomUUID()}")
                try {
                    moveDirectory(destination, backup)
                    beforeReplacementPublishForTest?.invoke()
                    moveDirectory(staging, destination)
                    val published = readMatchingDestination(destination)
                    require(
                        PluginMetadataCodec.canonicalManifest(published.admitted.manifest) ==
                            PluginMetadataCodec.canonicalManifest(installed.admitted.manifest),
                    ) { "replacement package changed before publish" }
                    deleteTree(backup)
                    installed = published
                } catch (error: Throwable) {
                    val destinationIsReadable = Files.exists(destination) &&
                        runCatching { readMatchingDestination(destination) }.isSuccess
                    if (!destinationIsReadable && Files.exists(backup)) {
                        if (Files.exists(destination)) deleteTree(destination)
                        runCatching { moveDirectory(backup, destination) }.onFailure(error::addSuppressed)
                    }
                    throw error
                }
            } else {
                moveDirectory(staging, destination)
            }
            installed.copy(directory = destination)
        } catch (error: Throwable) {
            if (Files.exists(staging)) deleteTree(staging)
            throw error
        }
    }

    internal fun recoverTransactions(): List<String> = PluginStoreTransactionLock.withLock(root) {
        recoverReplacementBackups()
        cleanStaging()
        retention.recoverPendingDeletions()
    }

    private fun recoverReplacementBackups() {
        if (!Files.isDirectory(pluginsRoot, LinkOption.NOFOLLOW_LINKS)) return
        val marker = ".replace-"
        Files.list(pluginsRoot).use { groupDirs ->
            groupDirs.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.forEach { groupDir ->
                Files.list(groupDir).use { pluginDirs ->
                    pluginDirs.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.forEach { pluginDir ->
                        Files.list(pluginDir).use { entries ->
                            entries.filter { it.fileName.toString().contains(marker) }.sorted().forEach { backup ->
                        val name = backup.fileName.toString()
                        val boundary = name.lastIndexOf(marker)
                        require(boundary > 0) { "invalid package replacement backup name" }
                        val destination = backup.resolveSibling(name.substring(0, boundary))
                        val backupValid = runCatching { readMatchingDestination(backup, destination.fileName.toString()) }
                            .isSuccess
                        val destinationValid = Files.exists(destination) &&
                            runCatching { readMatchingDestination(destination) }.isSuccess
                        when {
                            destinationValid && backupValid -> deleteTree(backup)
                            !destinationValid && backupValid -> {
                                if (Files.exists(destination)) deleteTree(destination)
                                moveDirectory(backup, destination)
                            }
                            else -> error("replacement backup and destination are both unreadable: ${backup.fileName}")
                        }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun readMatchingDestination(directory: Path, expectedDirectoryName: String? = null): InstalledPluginPackage {
        val installed = PluginDirectoryReader.read(directory)
        val expectedName = expectedDirectoryName ?: directory.fileName.toString()
        require(installed.identity.coordinate.pluginId == directory.parent.fileName.toString() &&
            installed.identity.coordinate.groupId == directory.parent.parent.fileName.toString()) {
            "package directory differs from plugin coordinate"
        }
        require(installed.identity.directoryName == expectedName) {
            "package directory differs from version-target coordinate"
        }
        return installed
    }

    private fun moveDirectory(source: Path, destination: Path) {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE)
        } catch (error: AtomicMoveNotSupportedException) {
            throw IllegalStateException("plugin store does not support atomic directory commit", error)
        }
    }

    private fun cleanStaging() {
        if (!Files.isDirectory(stagingRoot, LinkOption.NOFOLLOW_LINKS)) return
        Files.list(stagingRoot).use { entries -> entries.forEach(::deleteTree) }
    }

    private fun extract(archive: Path, destination: Path) {
        val seen = HashSet<String>()
        Files.newInputStream(archive).use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = requireArchivePath(entry.name)
                    require(seen.add(entry.name)) { "duplicate ZIP entry ${entry.name}" }
                    val output = destination.resolve(path).normalize()
                    require(output.startsWith(destination)) { "ZIP entry escapes staging directory" }
                    if (entry.isDirectory) {
                        Files.createDirectories(output)
                    } else {
                        Files.createDirectories(output.parent)
                        Files.newOutputStream(output, StandardOpenOption.CREATE_NEW).use(zip::copyTo)
                    }
                    zip.closeEntry()
                }
            }
        }
        require(PLUGIN_MANIFEST_PATH in seen) { "ZIP is missing $PLUGIN_MANIFEST_PATH" }
    }

    private fun sealAndroidCodeRoots(plugin: InstalledPluginPackage) {
        if (plugin.admitted.manifest.target.platform != PlatformModel.ANDROID) return
        plugin.admitted.manifest.modules.flatMap { it.codeRoots }.distinct().forEach { relative ->
            val codeRoot = plugin.directory.resolve(relative)
            try {
                Files.setPosixFilePermissions(
                    codeRoot,
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ),
                )
            } catch (_: UnsupportedOperationException) {
                check(codeRoot.toFile().setWritable(false, false)) { "cannot seal code root $relative" }
            }
        }
    }
}

class PluginInventoryScanner(private val root: Path) {
    fun scan(): InstalledInventory = PluginStoreTransactionLock.withLock(root) {
        val pluginsRoot = root.resolve("plugins")
        if (!Files.isDirectory(pluginsRoot)) return@withLock InstalledInventory(emptyList(), emptyList())
        val valid = ArrayList<InstalledPluginPackage>()
        val invalid = ArrayList<InvalidInstalledPackage>()
        Files.list(pluginsRoot).use { groupDirs ->
            groupDirs.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.sorted().forEach { groupDir ->
                Files.list(groupDir).use { pluginDirs ->
                    pluginDirs.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.sorted().forEach { pluginDir ->
                        Files.list(pluginDir).use { versions ->
                            versions.filter {
                        Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) && ".replace-" !in it.fileName.toString()
                            }.sorted().forEach { directory ->
                        try {
                            val installed = PluginDirectoryReader.read(directory)
                            require(installed.identity.coordinate.pluginId == pluginDir.fileName.toString()) {
                                "plugin directory id differs from manifest"
                            }
                            require(installed.identity.coordinate.groupId == groupDir.fileName.toString()) {
                                "plugin directory group differs from manifest"
                            }
                            require(installed.identity.directoryName == directory.fileName.toString()) {
                                "version-target directory differs from manifest"
                            }
                            valid += installed
                        } catch (error: Exception) {
                            invalid += InvalidInstalledPackage(directory, error.message ?: error::class.java.simpleName)
                        }
                            }
                        }
                    }
                }
            }
        }
        InstalledInventory(valid, invalid)
    }
}

internal object PluginDirectoryReader {
    fun readIdentity(directory: Path): PluginPackageIdentity {
        val manifest = readCatalogManifest(directory)
        return PluginPackageIdentity(
            coordinate = manifest.plugin.coordinate,
            versionCode = manifest.plugin.versionCode,
            target = manifest.target,
        )
    }

    fun readCatalogManifestBytes(directory: Path): ByteArray {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            "installed package is not a directory"
        }
        val manifestPath = directory.resolve(PLUGIN_MANIFEST_PATH)
        require(Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)) {
            "manifest is not a regular file"
        }
        return Files.readAllBytes(manifestPath)
    }

    fun decodeCatalogManifest(bytes: ByteArray) =
        PluginMetadataCodec.decodeManifest(String(bytes, StandardCharsets.UTF_8))

    fun readCatalogManifest(directory: Path) =
        decodeCatalogManifest(readCatalogManifestBytes(directory))

    fun read(directory: Path, requireSealedAndroidCodeRoots: Boolean = true): InstalledPluginPackage {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) { "installed package is not a directory" }
        val manifestBytes = readCatalogManifestBytes(directory)
        val manifestSource = String(manifestBytes, StandardCharsets.UTF_8)
        val decoded = PluginMetadataCodec.decodeManifest(manifestSource)
        val declared = decoded.files.associateBy { it.path }
        val runtimeProfileSidecars = if (decoded.target.platform == PlatformModel.ANDROID) {
            decoded.modules.flatMap { it.codeRoots }
                .filter { it in declared && it.endsWith(".jar") }
                .mapTo(hashSetOf()) { codeRoot ->
                    val parent = codeRoot.substringBeforeLast('/', missingDelimiterValue = "")
                    listOf(parent, "oat", "${codeRoot.substringAfterLast('/')}.cur.prof")
                        .filter(String::isNotEmpty)
                        .joinToString("/")
                }
        } else {
            emptySet()
        }
        val actual = Files.walk(directory).use { paths ->
            paths.peek { path -> require(!Files.isSymbolicLink(path)) { "installed package contains a symbolic link" } }
                .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .map { directory.relativize(it).joinToString("/") }
                .filter { it != PLUGIN_MANIFEST_PATH && it !in runtimeProfileSidecars }
                .toList()
                .toSet()
        }
        require(actual == declared.keys) {
            "installed payload files differ from manifest: missing=${declared.keys - actual}, extra=${actual - declared.keys}"
        }
        decoded.files.forEach { file ->
            val actualHash = sha256Hex(Files.readAllBytes(directory.resolve(file.path)))
            require(actualHash == file.sha256) { "content hash mismatch for ${file.path}" }
        }
        val admitted = PluginMetadataCodec.admitManifest(manifestSource) { moduleId, resourcePath ->
            val module = decoded.modules.singleOrNull { it.id == moduleId } ?: return@admitManifest null
            module.codeRoots.firstNotNullOfOrNull { root ->
                zipEntry(Files.readAllBytes(directory.resolve(root)), resourcePath)
            }
        }
        if (requireSealedAndroidCodeRoots && admitted.manifest.target.platform == PlatformModel.ANDROID) {
            admitted.manifest.modules.flatMap { it.codeRoots }.distinct().forEach { relative ->
                val path = directory.resolve(relative)
                val writable = try {
                    Files.getPosixFilePermissions(path).any {
                        it == PosixFilePermission.OWNER_WRITE ||
                            it == PosixFilePermission.GROUP_WRITE ||
                            it == PosixFilePermission.OTHERS_WRITE
                    }
                } catch (_: UnsupportedOperationException) {
                    path.toFile().canWrite()
                }
                require(!writable) { "Android code root is writable: $relative" }
            }
        }
        return InstalledPluginPackage(
            identity = PluginPackageIdentity.from(admitted),
            directory = directory,
            admitted = admitted,
        )
    }
}

internal fun atomicWrite(path: Path, content: ByteArray) {
    Files.createDirectories(path.parent)
    val temporary = path.parent.resolve(".${path.fileName}.${UUID.randomUUID()}.tmp")
    try {
        FileChannel.open(
            temporary,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = java.nio.ByteBuffer.wrap(content)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: AtomicMoveNotSupportedException) {
            throw IllegalStateException("plugin state store does not support atomic replace", error)
        }
        FileChannel.open(path.parent, StandardOpenOption.READ).use { it.force(true) }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal fun requireArchivePath(value: String): Path {
    require(value.isNotEmpty() && !value.startsWith('/') && '\u0000' !in value && '\\' !in value) {
        "invalid ZIP entry path"
    }
    val segments = value.removeSuffix("/").split('/')
    require(segments.isNotEmpty() && segments.none { it.isEmpty() || it == "." || it == ".." }) {
        "invalid ZIP entry path"
    }
    return Path.of(segments.first(), *segments.drop(1).toTypedArray())
}

private fun zipEntry(bytes: ByteArray, expected: String): ByteArray? {
    var result: ByteArray? = null
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        val seen = HashSet<String>()
        while (true) {
            val entry = zip.nextEntry ?: break
            require(seen.add(entry.name)) { "duplicate code-root ZIP entry ${entry.name}" }
            if (!entry.isDirectory && entry.name == expected) result = zip.readBytes()
        }
    }
    return result
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun deleteTree(root: Path) {
    if (!Files.exists(root)) return
    Files.walk(root).sorted(Comparator.reverseOrder()).forEach(Files::delete)
}
