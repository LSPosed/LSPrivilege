package org.lsposed.lsprivilege.plugin.host

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID

internal fun atomicWrite(path: Path, content: ByteArray, onReplaced: () -> Unit = {}) {
    Files.createDirectories(path.parent)
    val temporary = path.parent.resolve(".${path.fileName}.${UUID.randomUUID()}.tmp")
    try {
        FileChannel.open(temporary, CREATE_NEW, WRITE).use { channel ->
            val buffer = ByteBuffer.wrap(content)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        try {
            Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (error: AtomicMoveNotSupportedException) {
            throw IllegalStateException("plugin state store does not support atomic replace", error)
        }
        onReplaced()
        FileChannel.open(path.parent, READ).use { it.force(true) }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal fun requireArchivePath(value: String): Path {
    require(value.isNotEmpty() && !value.startsWith('/') && '\u0000' !in value && '\\' !in value) { "invalid ZIP entry path" }
    val segments = value.removeSuffix("/").split('/')
    require(segments.isNotEmpty() && segments.none { it.isEmpty() || it == "." || it == ".." }) { "invalid ZIP entry path" }
    return Paths.get(segments.first(), *segments.drop(1).toTypedArray())
}

internal fun deleteTree(root: Path) {
    if (!Files.exists(root)) return
    Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
}
