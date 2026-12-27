package org.lsposed.lsprivilege.data.plugin

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.host.PluginDataExportRequest
import org.lsposed.lsprivilege.plugin.host.PluginDataImportRequest

@RunWith(AndroidJUnit4::class)
class AndroidPluginDocumentIoDeviceTest {
    @Test
    fun realContentResolverStreamsImportExportCancellationAndOpenFailures() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val uri = Uri.parse("content://${context.packageName}.plugin-archive-test/document")
        val io = AndroidPluginDocumentIo(context.contentResolver)

        val imported = "document-input".repeat(1024).encodeToByteArray()
        AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(imported)
        val import = async { io.openImport(PluginDataImportRequest("document", null)) }
        val importRequest = nextRequest(io)
        assertEquals(AndroidPluginDocumentMode.OPEN, importRequest.mode)
        io.requests.complete(importRequest.id, uri.toString())
        val reader = requireNotNull(import.await())
        val read = reader.use { input ->
            val output = ArrayList<Byte>()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer, 0, buffer.size)
                if (count < 0) break
                repeat(count) { output += buffer[it] }
            }
            output.toByteArray()
        }
        assertArrayEquals(imported, read)

        val cancelled = async { io.openImport(PluginDataImportRequest("document", null)) }
        val cancelRequest = nextRequest(io)
        io.requests.complete(cancelRequest.id, null)
        assertNull(cancelled.await())

        val lifecycleCancelled = async { io.openImport(PluginDataImportRequest("document", null)) }
        val lifecycleCancelledRequest = nextRequest(io)
        lifecycleCancelled.cancelAndJoin()
        assertFalse(io.requests.complete(lifecycleCancelledRequest.id, uri.toString()))
        val requestAfterCancellation = async { io.openImport(PluginDataImportRequest("document", null)) }
        val nextRequest = nextRequest(io)
        io.requests.complete(nextRequest.id, null)
        assertNull(requestAfterCancellation.await())

        val exported = "document-output".repeat(1024).encodeToByteArray()
        AndroidContentUriPluginArchiveSourceDeviceTestProvider.prepareWrite()
        val export = async { io.openExport(PluginDataExportRequest("output.bin", "application/octet-stream", null)) }
        val exportRequest = nextRequest(io)
        assertEquals(AndroidPluginDocumentMode.CREATE, exportRequest.mode)
        assertEquals("output.bin", exportRequest.suggestedName)
        io.requests.complete(exportRequest.id, uri.toString())
        val target = requireNotNull(export.await())
        target.writer.use { writer ->
            writer.write(exported, 0, exported.size)
            assertEquals(exported.size.toLong(), writer.finish())
        }
        assertArrayEquals(exported, AndroidContentUriPluginArchiveSourceDeviceTestProvider.awaitWrite())
        assertTrue(target.destinationFact.startsWith("content://"))

        AndroidContentUriPluginArchiveSourceDeviceTestProvider.failNextOpen()
        val failedImport = async {
            runCatching { io.openImport(PluginDataImportRequest("document", null)) }.exceptionOrNull()
        }
        val failedImportRequest = nextRequest(io)
        io.requests.complete(failedImportRequest.id, uri.toString())
        assertTrue(failedImport.await() is java.io.FileNotFoundException)

        AndroidContentUriPluginArchiveSourceDeviceTestProvider.failNextOpen()
        val failedExport = async {
            runCatching {
                io.openExport(PluginDataExportRequest("failed.bin", "application/octet-stream", null))
            }.exceptionOrNull()
        }
        val failedExportRequest = nextRequest(io)
        io.requests.complete(failedExportRequest.id, uri.toString())
        assertTrue(failedExport.await() is java.io.FileNotFoundException)
    }

    private suspend fun nextRequest(io: AndroidPluginDocumentIo): AndroidPluginDocumentRequest =
        withTimeout(10_000) { io.requests.request.filterNotNull().first() }
}
