package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class InstalledDirectoryRetention(pluginRoot: Path) {
    private val pluginRoot = pluginRoot.toAbsolutePath().normalize()
    private val markerRoot = this.pluginRoot.parent.resolve("pending-deletions")
    private val state = states.computeIfAbsent(this.pluginRoot) { RetentionState() }
    private val retainCounts get() = state.retainCounts
    private val pendingDeletion get() = state.pendingDeletion

    fun retain(directories: Collection<Path>): RetainedInstalledDirectories =
        PluginStoreTransactionLock.withLock(pluginRoot.parent) {
            synchronized(this) {
                val exact = directories.map { it.toAbsolutePath().normalize() }.distinct()
                exact.forEach { path -> retainCounts[path] = retainCounts.getOrDefault(path, 0) + 1 }
                RetainedInstalledDirectories(this, exact)
            }
        }

    fun requestDeletion(directory: Path, identity: PluginPackageIdentity): Boolean =
        PluginStoreTransactionLock.withLock(pluginRoot.parent) {
            synchronized(this) {
                val exact = directory.toAbsolutePath().normalize()
                require(exact.parent?.parent?.parent == pluginRoot &&
                    exact.parent.fileName.toString() == identity.coordinate.pluginId &&
                    exact.parent.parent.fileName.toString() == identity.coordinate.groupId) {
                    "deletion target does not match plugin identity"
                }
                require(exact.fileName.toString() == identity.directoryName) {
                    "deletion target does not match version-target identity"
                }
                persistMarker(exact, identity)
                if (retainCounts.getOrDefault(exact, 0) > 0) {
                    pendingDeletion.add(exact)
                    false
                } else {
                    cleanupMarker(markerPath(exact))
                    true
                }
            }
        }

    internal fun isRetained(directory: Path): Boolean =
        PluginStoreTransactionLock.withLock(pluginRoot.parent) {
            synchronized(this) {
                retainCounts.getOrDefault(directory.toAbsolutePath().normalize(), 0) > 0
            }
        }

    fun recoverPendingDeletions(): List<String> =
        PluginStoreTransactionLock.withLock(pluginRoot.parent) {
            synchronized(this) {
                if (Files.notExists(markerRoot, LinkOption.NOFOLLOW_LINKS)) return@synchronized emptyList()
                if (!Files.isDirectory(markerRoot, LinkOption.NOFOLLOW_LINKS)) {
                    return@synchronized listOf("pending deletion state is not a directory")
                }
                val failures = ArrayList<String>()
                Files.list(markerRoot).use { markers ->
                    markers.filter { it.fileName.toString().endsWith(".pending") }.sorted().forEach { marker ->
                        try {
                            val target = markerTarget(marker)
                            if (retainCounts.getOrDefault(target, 0) == 0) {
                                cleanupMarker(marker)
                            } else {
                                pendingDeletion.add(target)
                            }
                        } catch (error: Exception) {
                            failures += "${marker.fileName}: ${error.message ?: error::class.java.simpleName}"
                        }
                    }
                }
                failures
            }
        }

    internal fun pendingDeletions(): List<PendingPluginDeletion> =
        PluginStoreTransactionLock.withLock(pluginRoot.parent) {
            synchronized(this) {
                if (Files.notExists(markerRoot, LinkOption.NOFOLLOW_LINKS)) return@synchronized emptyList()
                if (!Files.isDirectory(markerRoot, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(markerRoot)) {
                    return@synchronized listOf(
                        PendingPluginDeletion(null, null, null, "pending deletion state is not a regular directory"),
                    )
                }
                Files.list(markerRoot).use { markers ->
                    markers.filter { it.fileName.toString().endsWith(".pending") }.sorted().map { marker ->
                        try {
                            val target = markerTarget(marker)
                            val identity = if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                                PluginDirectoryReader.readIdentity(target)
                            } else {
                                null
                            }
                            PendingPluginDeletion(
                                relativeDirectory = pluginRoot.relativize(target).joinToString("/"),
                                identity = identity,
                                retained = retainCounts.getOrDefault(target, 0) > 0,
                                diagnostic = if (identity == null) "pending deletion target is already absent" else null,
                            )
                        } catch (error: Exception) {
                            PendingPluginDeletion(
                                relativeDirectory = null,
                                identity = null,
                                retained = null,
                                diagnostic = "${marker.fileName}: ${error.message ?: error::class.java.simpleName}",
                            )
                        }
                    }.toList()
                }
            }
        }

    internal fun release(directories: List<Path>) {
        PluginStoreTransactionLock.withLock(pluginRoot.parent) {
            synchronized(this) {
                directories.forEach { path ->
                    val remaining = requireNotNull(retainCounts[path]) - 1
                    if (remaining == 0) {
                        retainCounts.remove(path)
                        if (path in pendingDeletion) {
                            val marker = markerPath(path)
                            if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) cleanupMarker(marker)
                            pendingDeletion.remove(path)
                        }
                    } else {
                        retainCounts[path] = remaining
                    }
                }
            }
        }
    }

    internal fun <T> withExclusive(block: () -> T): T =
        PluginStoreTransactionLock.withLock(pluginRoot.parent, block)

    companion object {
        private val states = ConcurrentHashMap<Path, RetentionState>()

        internal fun resetForProcessRestartForTest(pluginRoot: Path) {
            states.remove(pluginRoot.toAbsolutePath().normalize())
        }
    }

    private fun persistMarker(directory: Path, identity: PluginPackageIdentity) {
        require(directory.parent?.parent?.parent == pluginRoot) {
            "deferred deletion target is outside plugin root"
        }
        atomicWrite(
            markerPath(directory),
            "${directory.parent.parent.fileName}\n${directory.parent.fileName}\n${directory.fileName}\n".encodeToByteArray(),
        )
    }

    private fun markerPath(directory: Path): Path {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(directory.toString().encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        return markerRoot.resolve("$digest.pending")
    }

    private fun markerTarget(marker: Path): Path {
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            "pending deletion marker is not a regular file"
        }
        val lines = Files.readAllLines(marker)
        require(lines.size == 3) { "invalid pending deletion marker" }
        val target = pluginRoot.resolve(lines[0]).resolve(lines[1]).resolve(lines[2]).normalize()
        require(target.parent?.parent?.parent == pluginRoot) { "pending deletion target escapes plugin root" }
        require(marker == markerPath(target)) { "pending deletion marker identity mismatch" }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            requireMarkerIdentity(target, lines)
        }
        return target
    }

    private fun cleanupMarker(marker: Path) {
        val target = markerTarget(marker)
        val tombstone = marker.resolveSibling(marker.fileName.toString().removeSuffix(".pending") + ".payload")
        require(!(Files.exists(target, LinkOption.NOFOLLOW_LINKS) && Files.exists(tombstone, LinkOption.NOFOLLOW_LINKS))) {
            "pending deletion has both live target and tombstone"
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(target, tombstone, StandardCopyOption.ATOMIC_MOVE)
        }
        if (Files.exists(tombstone, LinkOption.NOFOLLOW_LINKS)) {
            val lines = Files.readAllLines(marker)
            requireMarkerIdentity(tombstone, lines)
            deleteTree(tombstone)
        }
        Files.delete(marker)
    }

    private fun requireMarkerIdentity(directory: Path, markerLines: List<String>) {
        val installedIdentity = PluginDirectoryReader.readIdentity(directory)
        require(installedIdentity.coordinate.groupId == markerLines[0]) { "pending deletion group id mismatch" }
        require(installedIdentity.coordinate.pluginId == markerLines[1]) { "pending deletion plugin id mismatch" }
        require(installedIdentity.directoryName == markerLines[2]) { "pending deletion target mismatch" }
        require(markerLines.size == 3) { "pending deletion marker has an unsupported shape" }
    }
}

private class RetentionState {
    val retainCounts = HashMap<Path, Int>()
    val pendingDeletion = HashSet<Path>()
}

class RetainedInstalledDirectories internal constructor(
    private val owner: InstalledDirectoryRetention,
    directories: List<Path>,
) : AutoCloseable {
    val directories: List<Path> = Collections.unmodifiableList(directories.toList())
    private var closed = false

    @Synchronized
    internal fun retainAgain(directories: Collection<Path> = this.directories): RetainedInstalledDirectories {
        check(!closed) { "installed directory retention is closed" }
        val requested = directories.map { it.toAbsolutePath().normalize() }
        require(requested.all(this.directories::contains)) {
            "cannot retain an installed directory outside the retained set"
        }
        return owner.retain(requested)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        owner.release(directories)
    }
}
