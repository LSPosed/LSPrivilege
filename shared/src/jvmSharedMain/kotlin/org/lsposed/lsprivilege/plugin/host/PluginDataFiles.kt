package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

internal fun dataSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun dataSha256(path: Path): String = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun createNoFollowDirectories(root: Path, relative: Path) {
    require(!relative.isAbsolute && relative.none { it.toString() == ".." }) { "data directory path escapes root" }
    if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
        require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) {
            "data root is not a no-follow directory"
        }
    } else {
        Files.createDirectory(root)
    }
    var current = root
    relative.forEach { segment ->
        current = current.resolve(segment.toString())
        if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(current)) {
                "data path contains a symbolic link or non-directory"
            }
        } else {
            Files.createDirectory(current)
        }
    }
}

internal fun createNoFollowDirectory(path: Path) {
    val requested = path.toAbsolutePath().normalize()
    var existing = requested
    while (Files.notExists(existing, LinkOption.NOFOLLOW_LINKS)) {
        existing = requireNotNull(existing.parent) { "data directory has no existing ancestor" }
    }
    require(Files.isDirectory(existing, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(existing)) {
        "data directory ancestor is not a no-follow directory"
    }
    createNoFollowDirectories(existing, existing.relativize(requested))
}

internal fun requireNoFollowFile(root: Path, path: Path) {
    require(path.normalize().startsWith(root.normalize())) { "path escapes authority root" }
    require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) {
        "authority root is not a no-follow directory"
    }
    var current = root
    root.relativize(path).forEachIndexed { index, segment ->
        current = current.resolve(segment.toString())
        require(!Files.isSymbolicLink(current)) { "path contains a symbolic link" }
        if (index < root.relativize(path).nameCount - 1) {
            require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) { "path parent is not a directory" }
        }
    }
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "path is not a regular file" }
}

/** A non-empty pre-Room store must never be silently treated as a new empty authority. */
internal fun rejectLegacyData(path: Path) {
    if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return
    require(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path) &&
        Files.list(path).use { it.findAny().isEmpty }
    ) { "legacy data is present at $path; original files are preserved and require explicit handling before opening Room storage" }
}
