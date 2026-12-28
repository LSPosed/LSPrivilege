package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

class MaterializedRunWorkspace internal constructor(
    val runId: String,
    val locale: String,
    val root: Path,
    internal val descriptor: PhysicalRunDescriptor,
    internal val sources: Map<String, Path>,
) : AutoCloseable {
    private var closed = false

    internal fun preparationInput(): StandardPreparationInput = descriptor.preparationInput(sources)

    internal suspend fun materializePayload(fact: PhysicalPayloadDescriptor,
        read: suspend () -> ByteArray?): ContainerFrozenPayload = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val target = synchronized(this@MaterializedRunWorkspace) {
            check(!closed) { "run workspace is closed" }
            Files.createTempFile(root, "payload-", ".content")
        }
        try {
            var length = 0L
            Files.newOutputStream(target).use { output ->
                while (true) {
                    val chunk = read() ?: break
                    require(chunk.size <= DEFAULT_BUFFER_SIZE && chunk.size <= fact.size - length) { "Invalid frozen content length" }
                    output.write(chunk)
                    length += chunk.size
                }
            }
            require(length == fact.size) { "Incomplete frozen content" }
            verifyPreparationFile(target, fact.size, fact.sha256)
            check(target.toFile().setReadOnly()) { "Cannot seal frozen content" }
            MaterializedContainerPayload(fact.id, target, fact.size, fact.sha256, this@MaterializedRunWorkspace)
        } catch (failure: Throwable) {
            runCatching { Files.deleteIfExists(target) }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        deleteTree(root)
        closed = true
    }
}

class LocalRunMaterializer(private val root: Path) {
    internal fun materialize(preparation: FrozenPhysicalRunPreparation): MaterializedRunWorkspace {
        require(preparation.descriptor.executionDomain == ExecutionDomain.APP_UID.name) {
            "local run materializer requires APP_UID"
        }
        val owners = preparation.transferOwnersToMaterializer()
        val base = root.toAbsolutePath().normalize()
        val stagingRoot = base.resolve("staging")
        val destination = base.resolve("sessions").resolve(preparation.runId)
        var staging: Path? = null
        var moved = false
        try {
            Files.createDirectories(stagingRoot)
            Files.createDirectories(destination.parent)
            val candidate = Files.createDirectory(stagingRoot.resolve("${preparation.runId}-${UUID.randomUUID()}"))
            staging = candidate
            require(Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) { "run workspace already exists" }
            val relative = preparation.descriptor.inputFacts().entries.mapIndexed { index, (id, fact) ->
                val target = candidate.resolve("inputs/$index")
                Files.createDirectories(target.parent)
                val payload = preparation.payloads[id]
                if (payload == null) {
                    val source = preparation.sources.getValue(id)
                    verifyPreparationFile(source, fact.first, fact.second)
                    Files.copy(source, target)
                } else payload.open().use { reader ->
                    Files.newOutputStream(target).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = reader.read(buffer, 0, buffer.size)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                verifyPreparationFile(target, fact.first, fact.second)
                check(target.toFile().setReadOnly()) { "Cannot seal run input" }
                id to candidate.relativize(target)
            }.toMap()
            Files.move(candidate, destination, StandardCopyOption.ATOMIC_MOVE)
            moved = true
            owners.close()
            val sources = relative.mapValues { destination.resolve(it.value) }
            // Reconstruct from this message only; worker management state cannot change the captured graph.
            if (preparation.descriptor.domain != null) preparation.descriptor.preparationInput(sources)
            return MaterializedRunWorkspace(preparation.runId, preparation.locale, destination,
                preparation.descriptor, sources)
        } catch (failure: Throwable) {
            runCatching(owners::close).onFailure(failure::addSuppressed)
            runCatching { if (moved) deleteTree(destination) else staging?.let(::deleteTree) }.onFailure(failure::addSuppressed)
            throw failure
        }
    }
}

internal fun runSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun runSha256(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(path).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
