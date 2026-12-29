package org.lsposed.lsprivilege.data.ota

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OtaPayloadExtractorTest {

    private data class ZipSpec(
        val name: String,
        val data: ByteArray,
        val stored: Boolean,
    )

    @Test
    fun `extracts stored direct boot xbl_config and uefi images without payload bin`() = runBlocking {
        val boot = "ANDROID!stored-boot-image".encodeToByteArray() + ByteArray(512) { (it % 251).toByte() }
        val xbl = "xbl-config-fdt".encodeToByteArray()
        val uefi = "uefi-memmap".encodeToByteArray()
        val zipBytes = buildZip(
            listOf(
                ZipSpec("boot.img", boot, stored = true),
                ZipSpec("xbl_config.img", xbl, stored = true),
                ZipSpec("uefi.img", uefi, stored = true),
            ),
        )

        withRangeServer(zipBytes) { url ->
            val workDir = Files.createTempDirectory("lspriv-ota-stored-").toFile()
            try {
                val extracted = OtaPayloadExtractor.extractPartitions(url, workDir) {}
                assertArrayEquals(boot, extracted.bootFile.readBytes())
                assertNotNull(extracted.xblConfigFile)
                assertArrayEquals(xbl, extracted.xblConfigFile!!.readBytes())
                assertNotNull(extracted.uefiFile)
                assertArrayEquals(uefi, extracted.uefiFile!!.readBytes())
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun `extracts deflated boot image across inflate buffer boundary and stored xbl_config`() = runBlocking {
        val boot = ByteArray(160 * 1024) { i -> ((i * 31 + 7) % 199).toByte() }
        val xbl = "stored-xbl-bytes".encodeToByteArray()
        val zipBytes = buildZip(
            listOf(
                ZipSpec("boot.img", boot, stored = false),
                ZipSpec("xbl_config.img", xbl, stored = true),
            ),
        )

        withRangeServer(zipBytes) { url ->
            val workDir = Files.createTempDirectory("lspriv-ota-deflated-").toFile()
            try {
                val extracted = OtaPayloadExtractor.extractPartitions(url, workDir) {}
                assertArrayEquals(boot, extracted.bootFile.readBytes())
                assertNotNull(extracted.xblConfigFile)
                assertArrayEquals(xbl, extracted.xblConfigFile!!.readBytes())
                assertNull(extracted.uefiFile)
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun `prefers payload bin over direct boot img when both exist`() = runBlocking {
        val payloadBoot = ByteArray(4096) { i -> (0xA0 + (i % 13)).toByte() }
        val directBoot = "should-not-be-used".encodeToByteArray()
        val payloadBytes = buildMinimalPayload(payloadBoot)
        val zipBytes = buildZip(
            listOf(
                ZipSpec("boot.img", directBoot, stored = true),
                ZipSpec("payload.bin", payloadBytes, stored = true),
            ),
        )

        withRangeServer(zipBytes) { url ->
            val workDir = Files.createTempDirectory("lspriv-ota-priority-").toFile()
            try {
                val extracted = OtaPayloadExtractor.extractPartitions(url, workDir) {}
                assertArrayEquals(payloadBoot, extracted.bootFile.readBytes())
                assertNull(extracted.xblConfigFile)
                assertNull(extracted.uefiFile)
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun `rejects zip without payload bin or boot img with clear error`() = runBlocking {
        val zipBytes = buildZip(
            listOf(
                ZipSpec("META-INF/com/android/metadata", "ota-type=BLOCK\n".encodeToByteArray(), stored = true),
            ),
        )

        withRangeServer(zipBytes) { url ->
            val workDir = Files.createTempDirectory("lspriv-ota-missing-").toFile()
            try {
                try {
                    OtaPayloadExtractor.extractPartitions(url, workDir) {}
                    fail("Expected IOException for ZIP without payload.bin or boot.img")
                } catch (e: IOException) {
                    val msg = e.message.orEmpty()
                    assertTrue("Unexpected error message: $msg", msg.contains("payload.bin") && msg.contains("boot.img"))
                }
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun `rejects corrupted deflated boot img and cleans up partial files`() = runBlocking {
        val boot = ByteArray(2048) { (it % 251).toByte() }
        val zipBytes = buildZip(
            listOf(
                ZipSpec("boot.img", boot, stored = false),
            ),
        ).copyOf()
        // Corrupt the first bytes of the deflated payload immediately after the local header.
        val nameLen = (zipBytes[26].toInt() and 0xFF) or ((zipBytes[27].toInt() and 0xFF) shl 8)
        val extraLen = (zipBytes[28].toInt() and 0xFF) or ((zipBytes[29].toInt() and 0xFF) shl 8)
        val dataStart = 30 + nameLen + extraLen
        zipBytes[dataStart] = (zipBytes[dataStart].toInt() xor 0xFF).toByte()
        zipBytes[dataStart + 1] = (zipBytes[dataStart + 1].toInt() xor 0xFF).toByte()

        withRangeServer(zipBytes) { url ->
            val workDir = Files.createTempDirectory("lspriv-ota-corrupt-").toFile()
            try {
                try {
                    OtaPayloadExtractor.extractPartitions(url, workDir) {}
                    fail("Expected IOException for corrupted deflate stream")
                } catch (_: IOException) {
                    assertEquals(emptyList<String>(), workDir.list()?.toList().orEmpty())
                }
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    private fun buildZip(specs: List<ZipSpec>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            for (spec in specs) {
                val entry = ZipEntry(spec.name)
                if (spec.stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = spec.data.size.toLong()
                    entry.compressedSize = spec.data.size.toLong()
                    entry.crc = CRC32().apply { update(spec.data) }.value
                } else {
                    entry.method = ZipEntry.DEFLATED
                }
                zos.putNextEntry(entry)
                zos.write(spec.data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun buildMinimalPayload(bootData: ByteArray): ByteArray {
        val extent = protoMessage {
            putVarint(1, 0L) // start_block
            putVarint(2, (bootData.size / 4096).toLong()) // num_blocks
        }
        val op = protoMessage {
            putVarint(1, PayloadBinUtils.OP_REPLACE)
            putVarint(2, 0L) // data_offset
            putVarint(3, bootData.size.toLong()) // data_length
            putBytes(6, extent) // dst_extents
        }
        val partition = protoMessage {
            putBytes(1, "boot".encodeToByteArray())
            putBytes(8, op)
        }
        val manifest = protoMessage {
            putVarint(3, 4096L) // block_size
            putBytes(13, partition) // partitions
        }

        val header = ByteArrayOutputStream()
        header.write(PayloadBinUtils.PAYLOAD_MAGIC)
        header.write(u64be(2L)) // version
        header.write(u64be(manifest.size.toLong()))
        header.write(u32be(0L)) // metadata signature size
        header.write(manifest)
        header.write(bootData)
        return header.toByteArray()
    }

    private class ProtoWriter {
        private val out = ByteArrayOutputStream()

        fun putVarint(field: Int, value: Long) {
            writeVarint((field.toLong() shl 3) or 0L)
            writeVarint(value)
        }

        fun putBytes(field: Int, bytes: ByteArray) {
            writeVarint((field.toLong() shl 3) or 2L)
            writeVarint(bytes.size.toLong())
            out.write(bytes)
        }

        fun toByteArray(): ByteArray = out.toByteArray()

        private fun writeVarint(v: Long) {
            var remaining = v
            while (true) {
                if ((remaining and 0x7FL.inv()) == 0L) {
                    out.write(remaining.toInt())
                    return
                }
                out.write(((remaining and 0x7FL) or 0x80L).toInt())
                remaining = remaining ushr 7
            }
        }
    }

    private fun protoMessage(block: ProtoWriter.() -> Unit): ByteArray = ProtoWriter().apply(block).toByteArray()

    private fun u32be(value: Long): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte(),
    )

    private fun u64be(value: Long): ByteArray = u32be(value ushr 32) + u32be(value and 0xFFFFFFFFL)

    private suspend fun withRangeServer(data: ByteArray, block: suspend (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ota.zip") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val parts = rangeHeader.removePrefix("bytes=").split("-")
                val start = parts[0].toInt()
                val end = parts[1].toInt().coerceAtMost(data.lastIndex)
                val slice = data.copyOfRange(start, end + 1)
                exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${data.size}")
                exchange.sendResponseHeaders(206, slice.size.toLong())
                exchange.responseBody.use { it.write(slice) }
            } else {
                exchange.sendResponseHeaders(200, data.size.toLong())
                exchange.responseBody.use { it.write(data) }
            }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/ota.zip")
        } finally {
            server.stop(0)
        }
    }
}
