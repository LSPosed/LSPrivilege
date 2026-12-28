package org.lsposed.lsprivilege.data.runhost.wire

import android.system.Os
import android.system.OsConstants
import android.os.IBinder
import org.lsposed.lsprivilege.core.runhost.RunHostCode
import org.lsposed.lsprivilege.core.runhost.RunHostIdentity
import org.lsposed.lsprivilege.data.runhost.RunHostSession
import org.lsposed.lsprivilege.data.runhost.ExecutionPreparationInput
import org.lsposed.lsprivilege.run.IRunHostKrpcEndpoint
import org.lsposed.lsprivilege.run.RunExecutionPreparation
import android.os.ParcelFileDescriptor
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Shared AIDL/Parcel endpoint that delegates all business state to one controller. */
internal class RunHostBinderEndpoint(
    private val session: RunHostSession,
    private val afterExecutionDuplicate: (OwnedExecutionInputs) -> Unit = {},
    private val beforeExecutionBorrowClose: () -> Unit = {},
) {
    fun openKrpcEndpoint(
        runId: String,
        generation: Long,
        appEndpoint: IRunHostKrpcEndpoint,
    ): IRunHostKrpcEndpoint? {
        val identity = identityOrNull(runId, generation) ?: return null
        val endpoint = RunHostKrpcBinderEndpoint(appEndpoint)
        val code = session.openLogging(identity, endpoint)
        if (code == RunHostCode.OK) return endpoint.binder
        endpoint.close()
        return null
    }

    fun prepareExecution(request: RunExecutionPreparation): Int = try {
        if (runCatching { request.parcelDataSize() }.getOrElse { return RunHostCode.INVALID_REQUEST.wireValue } >
            IBinder.getSuggestedMaxIpcSizeBytes()
        ) return RunHostCode.LIMIT_EXCEEDED.wireValue
        val identity = identityOrNull(request.runId, request.generation)
            ?: return RunHostCode.INVALID_REQUEST.wireValue
        val descriptor = request.descriptor ?: return RunHostCode.INVALID_REQUEST.wireValue
        val decoded = request.inputs ?: return RunHostCode.INVALID_REQUEST.wireValue
        val owned = ArrayList<OwnedExecutionInput>(decoded.size + 1)
        try {
            (listOf(descriptor) + decoded).forEach { input ->
                val fd = requireNotNull(input.fd)
                val flags = Os.fcntlInt(fd.fileDescriptor, OsConstants.F_GETFL, 0)
                val stat = Os.fstat(fd.fileDescriptor)
                requireReadOnlyRegularFileFacts(flags, stat.st_mode)
                owned += OwnedExecutionInput(
                    requireNotNull(input.fileId), input.byteCount, requireNotNull(input.sha256), fd.dup(),
                )
            }
        } catch (_: Throwable) {
            owned.asReversed().forEach { runCatching { it.descriptor.close() } }
            return RunHostCode.INVALID_REQUEST.wireValue
        }
        val inputs = OwnedExecutionInputs(owned)
        var callEntered = false
        try {
            afterExecutionDuplicate(OwnedExecutionInputs(owned.drop(1)))
            val descriptorBytes = runCatching { owned.first().readDescriptor() }
                .getOrElse { return RunHostCode.INVALID_REQUEST.wireValue }
            callEntered = true
            runCatching { session.prepareExecution(identity, descriptorBytes, inputs.borrowed().drop(1)) }
                .getOrElse { RunHostCode.INTERNAL_CONTRACT_FAILURE }
                .wireValue
        } finally {
            try {
                beforeExecutionBorrowClose()
            } finally {
                inputs.close()
                if (callEntered) runCatching { session.executionPreparationCallClosed() }
            }
        }
    } finally {
        request.closeDecodedExecutionInputs()
    }

    fun requestClose(runId: String, generation: Long): Int {
        val identity = identityOrNull(runId, generation) ?: return RunHostCode.INVALID_REQUEST.wireValue
        return session.requestClose(identity).wireValue
    }

    /** Parses a compound identity without throwing through Binder. */
    private fun identityOrNull(runId: String, generation: Long): RunHostIdentity? =
        runCatching { RunHostIdentity(runId, generation) }.getOrNull()

}

internal fun requireReadOnlyRegularFileFacts(flags: Int, mode: Int) {
    require(flags and OsConstants.O_ACCMODE == OsConstants.O_RDONLY) {
        "execution input descriptor is not read only"
    }
    require(mode and OsConstants.S_IFMT == OsConstants.S_IFREG) {
        "execution input descriptor is not a regular file"
    }
}

internal fun RunExecutionPreparation.closeDecodedExecutionInputs() {
    (inputs.orEmpty() + listOfNotNull(descriptor)).asReversed().forEach { input ->
        runCatching {
            val descriptor = input.fd
            input.fd = null
            descriptor?.close()
        }
    }
}

internal data class OwnedExecutionInput(
    val fileId: String,
    val byteCount: Long,
    val sha256: String,
    val descriptor: ParcelFileDescriptor,
)

private fun OwnedExecutionInput.readDescriptor(): ByteArray {
    require(fileId == "descriptor" && byteCount in 0..Int.MAX_VALUE.toLong())
    require(Os.fstat(descriptor.fileDescriptor).st_size == byteCount) { "physical descriptor size differs from capability" }
    val bytes = ByteArray(byteCount.toInt())
    var offset = 0
    while (offset < bytes.size) {
        val count = Os.pread(descriptor.fileDescriptor, bytes, offset, minOf(DEFAULT_BUFFER_SIZE, bytes.size - offset), offset.toLong())
        require(count > 0) { "physical descriptor ended before its declared length" }
        offset += count
    }
    require(Os.pread(descriptor.fileDescriptor, ByteArray(1), 0, 1, byteCount) == 0) { "physical descriptor grew" }
    val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
    require(hash == sha256) { "physical descriptor content differs from its captured identity" }
    return bytes
}

internal class OwnedExecutionInputs(val values: List<OwnedExecutionInput>) : AutoCloseable {
    fun borrowed(): List<ExecutionPreparationInput> = values.map { input ->
        ExecutionPreparationInput(input.fileId, input.byteCount, input.sha256) { target -> input.copyTo(target) }
    }

    override fun close() = values.asReversed().forEach { runCatching { it.descriptor.close() } }

    private fun OwnedExecutionInput.copyTo(target: Path) {
        Files.newOutputStream(target, StandardOpenOption.CREATE_NEW).use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var offset = 0L
            while (true) {
                val read = Os.pread(descriptor.fileDescriptor, buffer, 0, buffer.size, offset)
                if (read <= 0) break
                output.write(buffer, 0, read)
                offset += read
            }
        }
    }
}
