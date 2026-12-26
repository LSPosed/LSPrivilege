package org.lsposed.lsprivilege.data.plugin

import android.content.ContentResolver
import android.net.Uri
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ArtifactWriter
import org.lsposed.lsprivilege.plugin.host.PluginDataExportRequest
import org.lsposed.lsprivilege.plugin.host.PluginDataExportTarget
import org.lsposed.lsprivilege.plugin.host.PluginDataImportRequest
import org.lsposed.lsprivilege.plugin.host.PluginDataIo

internal enum class AndroidPluginDocumentMode { OPEN, CREATE }

internal data class AndroidPluginDocumentRequest(
    val id: String,
    val mode: AndroidPluginDocumentMode,
    val suggestedName: String?,
    val mediaType: String,
)

/**
 * Non-UI request owner for Android document selection. Presentation may observe [request] and
 * complete it with an ActivityResult URI; ContentResolver streaming remains owned here.
 */
internal class AndroidPluginDocumentRequests {
    private val lock = Any()
    private val mutableRequest = MutableStateFlow<AndroidPluginDocumentRequest?>(null)
    private var pending: Pair<String, CompletableDeferred<Uri?>>? = null

    val request: StateFlow<AndroidPluginDocumentRequest?> = mutableRequest.asStateFlow()

    suspend fun select(
        mode: AndroidPluginDocumentMode,
        suggestedName: String?,
        mediaType: String,
    ): Uri? {
        val id = UUID.randomUUID().toString()
        val result = CompletableDeferred<Uri?>()
        synchronized(lock) {
            check(pending == null) { "another plugin document request is already pending" }
            pending = id to result
            mutableRequest.value = AndroidPluginDocumentRequest(id, mode, suggestedName, mediaType)
        }
        return try {
            result.await()
        } finally {
            synchronized(lock) {
                if (pending?.first == id) pending = null
                if (mutableRequest.value?.id == id) mutableRequest.value = null
            }
        }
    }

    fun complete(id: String, uri: String?): Boolean {
        val deferred = synchronized(lock) {
            val current = pending
            if (current?.first != id) return false
            current.second
        }
        return deferred.complete(uri?.let(Uri::parse))
    }
}

/** Real ContentResolver source/sink adapter; it contains no picker or Compose presentation code. */
internal class AndroidPluginDocumentIo(
    private val resolver: ContentResolver,
    val requests: AndroidPluginDocumentRequests = AndroidPluginDocumentRequests(),
) : PluginDataIo {
    override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? {
        val uri = requests.select(AndroidPluginDocumentMode.OPEN, null, "*/*") ?: return null
        val descriptor = requireNotNull(resolver.openAssetFileDescriptor(uri, "r")) {
            "content provider returned no import descriptor"
        }
        return try {
            AndroidContentArtifactReader(descriptor.createInputStream(), descriptor.length) { descriptor.close() }
        } catch (error: Throwable) {
            descriptor.close()
            throw error
        }
    }

    override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget? {
        val uri = requests.select(
            AndroidPluginDocumentMode.CREATE,
            request.suggestedName,
            request.mediaType,
        ) ?: return null
        val descriptor = requireNotNull(resolver.openAssetFileDescriptor(uri, "w")) {
            "content provider returned no export descriptor"
        }
        return try {
            PluginDataExportTarget(
                destinationFact = "content://${uri.authority ?: "unknown"}/<selected>",
                writer = AndroidContentArtifactWriter(descriptor.createOutputStream()) { descriptor.close() },
            )
        } catch (error: Throwable) {
            descriptor.close()
            throw error
        }
    }
}

private class AndroidContentArtifactReader(
    private val input: InputStream,
    descriptorLength: Long,
    private val closeDescriptor: () -> Unit,
) : ArtifactReader {
    private var closed = false
    override val size: Long = descriptorLength.takeIf { it >= 0 } ?: -1

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(this) {
        check(!closed) { "Android content reader is closed" }
        input.read(buffer, offset, length)
    }

    override fun close() {
        val shouldClose = synchronized(this) {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (shouldClose) try {
            input.close()
        } finally {
            closeDescriptor()
        }
    }
}

private class AndroidContentArtifactWriter(
    private val output: OutputStream,
    private val closeDescriptor: () -> Unit,
) : ArtifactWriter {
    private var closed = false
    private var finished = false
    private var length = 0L

    override fun write(buffer: ByteArray, offset: Int, length: Int) = synchronized(this) {
        check(!closed && !finished) { "Android content writer is closed or finished" }
        output.write(buffer, offset, length)
        this.length += length
    }

    override fun finish(): Long = synchronized(this) {
        check(!closed && !finished) { "Android content writer is closed or already finished" }
        output.flush()
        finished = true
        length
    }

    override fun close() {
        val shouldClose = synchronized(this) {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (shouldClose) try {
            output.close()
        } finally {
            closeDescriptor()
        }
    }
}
