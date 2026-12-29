package org.lsposed.lsprivilege.data.ota

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.min

/**
 * High-performance streaming OTA partition extractor in pure Kotlin.
 * Downloads only the payload metadata and the blocks needed for boot and xbl_config,
 * or extracts direct boot.img/xbl_config.img/uefi.img entries from non-payload OTA ZIPs.
 */
object OtaPayloadExtractor {

    data class ExtractedPartitions(
        val bootFile: File,
        val xblConfigFile: File? = null,
        val uefiFile: File? = null,
    )

    private sealed interface OtaSource {
        data class Payload(val offset: Long) : OtaSource
        data class DirectZip(val entries: List<ZipFileUtils.CdEntry>) : OtaSource
    }

    private const val END_BYTES_SIZE = 65536
    private const val LOCAL_HEADER_PROBE_SIZE = 256
    private const val DOWNLOAD_CHUNK_SIZE = 4 * 1024 * 1024
    private const val INFLATE_BUFFER_SIZE = 64 * 1024
    private const val ZIP_METHOD_STORED = 0
    private const val ZIP_METHOD_DEFLATED = 8
    private const val BOOT_IMAGE_ENTRY = "boot.img"
    private const val XBL_CONFIG_IMAGE_ENTRY = "xbl_config.img"
    private const val UEFI_IMAGE_ENTRY = "uefi.img"
    private val LOOKUP_ENTRIES = setOf(
        PayloadBinUtils.PAYLOAD_ENTRY,
        BOOT_IMAGE_ENTRY,
        XBL_CONFIG_IMAGE_ENTRY,
        UEFI_IMAGE_ENTRY,
    )
    private val DIRECT_ZIP_PRIORITY = listOf(
        BOOT_IMAGE_ENTRY,
        XBL_CONFIG_IMAGE_ENTRY,
        UEFI_IMAGE_ENTRY,
    )

    private class ProgressReporter(
        private val totalBytes: Long,
        private val onLog: (String) -> Unit,
    ) {
        var downloadedBytes: Long = 0L
            private set
        private var lastLogTime: Long = 0L

        fun advance(bytes: Long) {
            downloadedBytes += bytes
            report(force = false)
        }

        fun report(force: Boolean) {
            val now = System.currentTimeMillis()
            if (force || now - lastLogTime >= 2000) {
                lastLogTime = now
                val percent = if (totalBytes > 0) {
                    downloadedBytes.toDouble() / totalBytes * 100.0
                } else 0.0
                onLog(
                    "download: ${formatSize(downloadedBytes)} / ${
                        formatSize(totalBytes)
                    } (" + String.format(Locale.US, "%.1f", percent) + "%)"
                )
            }
        }
    }

    suspend fun extractPartitions(
        url: String, workDir: File, onLog: (String) -> Unit
    ): ExtractedPartitions {
        val reader = HttpRangeReader()
        val fileLength = reader.fileLength(url) ?: throw IOException("Failed to connect or determine file length from URL")
        if (fileLength <= 0L) {
            throw IOException("Remote file length is zero or invalid")
        }

        onLog("locating payload metadata (file size: ${formatSize(fileLength)})...")

        return when (val source = locateOtaSource(reader, url, fileLength, onLog)) {
            is OtaSource.Payload -> extractFromPayload(reader, url, source.offset, workDir, onLog)
            is OtaSource.DirectZip -> extractFromDirectZip(reader, url, fileLength, source.entries, workDir, onLog)
        }
    }

    private suspend fun extractFromPayload(
        reader: HttpRangeReader,
        url: String,
        payloadStart: Long,
        workDir: File,
        onLog: (String) -> Unit,
    ): ExtractedPartitions {
        // 2. Read payload header (24 bytes)
        val headerBytes =
            reader.read(url, payloadStart, PayloadBinUtils.HEADER_SIZE) ?: throw IOException("Failed to read payload.bin header at offset $payloadStart")
        val payloadHeader = PayloadBinUtils.parseHeader(headerBytes) ?: throw IOException("Invalid payload.bin header (missing CrAU magic)")

        // 3. Read manifest bytes
        val manifestStart = payloadStart + PayloadBinUtils.HEADER_SIZE
        if (payloadHeader.manifestSize > Int.MAX_VALUE) {
            throw IOException("Payload manifest size exceeds maximum supported memory (${payloadHeader.manifestSize} bytes)")
        }
        val manifest = reader.read(url, manifestStart, payloadHeader.manifestSize.toInt()) ?: throw IOException(
            "Failed to read payload manifest (${
                formatSize(payloadHeader.manifestSize)
            })"
        )

        // 4. Inspect available partitions
        val partitions = PayloadBinUtils.listPartitions(manifest)
        if ("boot" !in partitions) {
            throw IOException("Payload does not contain 'boot' partition (found: ${partitions.joinToString()})")
        }
        val want = mutableListOf("boot")
        if ("xbl_config" in partitions) {
            want.add("xbl_config")
        }
        onLog("analyzing partitions: ${want.joinToString(", ")}")

        val blockSize = PayloadBinUtils.blockSize(manifest)
        val dataBase = payloadStart + PayloadBinUtils.HEADER_SIZE + payloadHeader.manifestSize + payloadHeader.signatureSize

        // 5. Gather operations for the partitions
        val partitionOps = want.associateWith { name ->
            val ops = PayloadBinUtils.partitionOperations(manifest, name)
            if (ops.isEmpty()) throw IOException("Partition '$name' has no operations in payload")
            ops
        }

        val progress = ProgressReporter(
            totalBytes = partitionOps.values.sumOf { ops -> ops.sumOf { it.dataLength } },
            onLog = onLog,
        )

        // 6. Extract partitions
        val timestamp = System.currentTimeMillis()
        var bootFile: File? = null
        var xblConfigFile: File? = null

        try {
            for ((name, ops) in partitionOps) {
                val outFile = File(workDir, "lsprivilege_ota_${name}_$timestamp.img")
                if (name == "boot") bootFile = outFile else xblConfigFile = outFile

                val totalSize = ops.flatMap { it.destExtents }.maxOfOrNull { (it.startBlock + it.numBlocks) * blockSize }
                    ?: throw IOException("Partition '$name' has zero length")

                withContext(Dispatchers.IO) {
                    RandomAccessFile(outFile, "rw").use { raf ->
                        raf.setLength(totalSize)

                        for (op in ops) {
                            when (op.type) {
                                PayloadBinUtils.OP_ZERO, PayloadBinUtils.OP_DISCARD -> {
                                    // Already zero-filled by setLength
                                }

                                PayloadBinUtils.OP_REPLACE -> {
                                    val data = reader.read(
                                        url, dataBase + op.dataOffset, op.dataLength.toInt()
                                    ) ?: throw IOException("Failed to read REPLACE operation for $name at offset ${dataBase + op.dataOffset}")
                                    writeExtents(raf, data, op.destExtents, blockSize)
                                    progress.advance(op.dataLength)
                                }

                                PayloadBinUtils.OP_REPLACE_XZ -> {
                                    val compressed = reader.read(
                                        url, dataBase + op.dataOffset, op.dataLength.toInt()
                                    ) ?: throw IOException("Failed to read REPLACE_XZ operation for $name at offset ${dataBase + op.dataOffset}")
                                    val uncompressedSize = op.destExtents.sumOf { it.numBlocks } * blockSize
                                    val decompressed = XzDecoder.decode(compressed, uncompressedSize.toInt())
                                    writeExtents(raf, decompressed, op.destExtents, blockSize)
                                    progress.advance(op.dataLength)
                                }

                                PayloadBinUtils.OP_REPLACE_BZ -> {
                                    val compressed = reader.read(
                                        url, dataBase + op.dataOffset, op.dataLength.toInt()
                                    ) ?: throw IOException("Failed to read REPLACE_BZ operation for $name at offset ${dataBase + op.dataOffset}")
                                    val decompressed = BZip2CompressorInputStream(
                                        ByteArrayInputStream(compressed)
                                    ).use { it.readBytes() }
                                    writeExtents(raf, decompressed, op.destExtents, blockSize)
                                    progress.advance(op.dataLength)
                                }

                                else -> {
                                    throw IOException("Unsupported payload operation type: ${op.type} in partition '$name'")
                                }
                            }
                        }
                    }
                }
                onLog("extracted $name=${outFile.name} (${formatSize(outFile.length())}) from payload")
            }
            progress.report(force = true)
            return ExtractedPartitions(bootFile!!, xblConfigFile)
        } catch (e: Exception) {
            bootFile?.delete()
            xblConfigFile?.delete()
            throw e
        }
    }

    private suspend fun extractFromDirectZip(
        reader: HttpRangeReader,
        url: String,
        fileLength: Long,
        entries: List<ZipFileUtils.CdEntry>,
        workDir: File,
        onLog: (String) -> Unit,
    ): ExtractedPartitions {
        for (entry in entries) {
            if (entry.method != ZIP_METHOD_STORED && entry.method != ZIP_METHOD_DEFLATED) {
                throw IOException(
                    "Unsupported compression method ${entry.method} for '${entry.fileName}' in remote OTA ZIP"
                )
            }
            if (entry.compressedSize < 0L || entry.uncompressedSize < 0L) {
                throw IOException("Invalid size metadata for '${entry.fileName}' in remote OTA ZIP")
            }
            if (entry.fileName == BOOT_IMAGE_ENTRY && entry.uncompressedSize == 0L) {
                throw IOException("ZIP entry '$BOOT_IMAGE_ENTRY' is empty")
            }
            if (entry.method == ZIP_METHOD_STORED && entry.compressedSize != entry.uncompressedSize) {
                throw IOException(
                    "Invalid Stored entry sizes for '${entry.fileName}': compressed=${entry.compressedSize}, uncompressed=${entry.uncompressedSize}"
                )
            }
        }

        val progress = ProgressReporter(
            totalBytes = entries.sumOf { it.compressedSize },
            onLog = onLog,
        )
        val timestamp = System.currentTimeMillis()
        var bootFile: File? = null
        var xblConfigFile: File? = null
        var uefiFile: File? = null

        try {
            for (entry in entries) {
                val partitionName = entry.fileName.removeSuffix(".img")
                val outFile = File(workDir, "lsprivilege_ota_${partitionName}_$timestamp.img")
                when (entry.fileName) {
                    BOOT_IMAGE_ENTRY -> bootFile = outFile
                    XBL_CONFIG_IMAGE_ENTRY -> xblConfigFile = outFile
                    UEFI_IMAGE_ENTRY -> uefiFile = outFile
                }

                val dataStart = locateEntryDataOffset(reader, url, fileLength, entry)
                if (dataStart > fileLength - entry.compressedSize) {
                    throw IOException("ZIP entry '${entry.fileName}' extends past end of remote archive")
                }

                withContext(Dispatchers.IO) {
                    FileOutputStream(outFile).use { out ->
                        when (entry.method) {
                            ZIP_METHOD_STORED -> {
                                var offset = 0L
                                while (offset < entry.compressedSize) {
                                    val chunkSize = min(entry.compressedSize - offset, DOWNLOAD_CHUNK_SIZE.toLong()).toInt()
                                    val chunk = reader.read(url, dataStart + offset, chunkSize)
                                        ?: throw IOException("Failed to read '${entry.fileName}' at offset ${dataStart + offset}")
                                    if (chunk.size != chunkSize) {
                                        throw IOException(
                                            "Short read for '${entry.fileName}': got ${chunk.size} of $chunkSize bytes"
                                        )
                                    }
                                    out.write(chunk)
                                    offset += chunk.size
                                    progress.advance(chunk.size.toLong())
                                }
                            }

                            ZIP_METHOD_DEFLATED -> {
                                val inflater = Inflater(true)
                                val outBuf = ByteArray(INFLATE_BUFFER_SIZE)
                                var offset = 0L
                                var written = 0L
                                try {
                                    while (offset < entry.compressedSize) {
                                        val chunkSize = min(entry.compressedSize - offset, DOWNLOAD_CHUNK_SIZE.toLong()).toInt()
                                        val chunk = reader.read(url, dataStart + offset, chunkSize)
                                            ?: throw IOException("Failed to read '${entry.fileName}' at offset ${dataStart + offset}")
                                        if (chunk.size != chunkSize) {
                                            throw IOException(
                                                "Short read for '${entry.fileName}': got ${chunk.size} of $chunkSize bytes"
                                            )
                                        }
                                        inflater.setInput(chunk)
                                        while (!inflater.needsInput()) {
                                            val count = inflater.inflate(outBuf)
                                            if (count > 0) {
                                                if (written + count > entry.uncompressedSize) {
                                                    throw IOException(
                                                        "Inflated data for '${entry.fileName}' exceeds declared size (${entry.uncompressedSize} bytes)"
                                                    )
                                                }
                                                out.write(outBuf, 0, count)
                                                written += count
                                            }
                                            if (inflater.finished()) break
                                            if (inflater.needsDictionary()) {
                                                throw IOException("Deflate stream for '${entry.fileName}' requires a preset dictionary")
                                            }
                                            if (count == 0) break
                                        }
                                        offset += chunk.size
                                        progress.advance(chunk.size.toLong())
                                    }
                                    if (!inflater.finished()) {
                                        throw IOException("Truncated deflate stream for '${entry.fileName}'")
                                    }
                                    if (written != entry.uncompressedSize) {
                                        throw IOException(
                                            "Inflated size mismatch for '${entry.fileName}': got $written bytes, expected ${entry.uncompressedSize}"
                                        )
                                    }
                                } catch (e: DataFormatException) {
                                    throw IOException("Failed to inflate '${entry.fileName}': ${e.message}", e)
                                } finally {
                                    inflater.end()
                                }
                            }
                        }
                    }
                }
                onLog("extracted $partitionName=${outFile.name} (${formatSize(outFile.length())}) from zip")
            }
            progress.report(force = true)
            return ExtractedPartitions(bootFile!!, xblConfigFile, uefiFile)
        } catch (e: Exception) {
            bootFile?.delete()
            xblConfigFile?.delete()
            uefiFile?.delete()
            throw e
        }
    }

    private suspend fun locateOtaSource(
        reader: HttpRangeReader, url: String, fileLength: Long, onLog: (String) -> Unit
    ): OtaSource {
        // Probe head first: is it already a raw payload.bin?
        val headBytes = reader.read(url, 0L, 4)
        if (headBytes != null && headBytes.size >= 4 && headBytes.contentEquals(PayloadBinUtils.PAYLOAD_MAGIC)) {
            onLog("detected direct payload.bin")
            return OtaSource.Payload(0L)
        }

        // Locate via ZIP Central Directory
        val tailSize = min(fileLength, END_BYTES_SIZE.toLong()).toInt()
        val tailBytes = reader.read(url, fileLength - tailSize, tailSize) ?: throw IOException("Failed to read ZIP tail from remote file")

        val cd = ZipFileUtils.locateCentralDirectory(tailBytes, fileLength)
        if (cd.offset < 0 || cd.size <= 0 || cd.offset + cd.size > fileLength) {
            throw IOException("Failed to locate ZIP Central Directory in remote file")
        }

        val cdBytes = reader.read(url, cd.offset, cd.size.toInt()) ?: throw IOException("Failed to read ZIP Central Directory (${cd.size} bytes)")

        val entries = ZipFileUtils.locateEntries(cdBytes, LOOKUP_ENTRIES)
        entries[PayloadBinUtils.PAYLOAD_ENTRY]?.let { payloadEntry ->
            if (payloadEntry.method != ZIP_METHOD_STORED) {
                throw IOException("payload.bin in remote ZIP must be Stored (uncompressed), found compression method ${payloadEntry.method}")
            }
            val payloadStart = locateEntryDataOffset(reader, url, fileLength, payloadEntry)
            onLog("located payload.bin in OTA zip at offset $payloadStart (${formatSize(payloadEntry.uncompressedSize)})")
            return OtaSource.Payload(payloadStart)
        }

        if (BOOT_IMAGE_ENTRY !in entries) {
            throw IOException("Remote OTA ZIP does not contain '${PayloadBinUtils.PAYLOAD_ENTRY}' or '$BOOT_IMAGE_ENTRY'")
        }
        val selected = DIRECT_ZIP_PRIORITY.mapNotNull { entries[it] }
        onLog("no payload.bin found; analyzing direct zip entries: ${selected.joinToString(", ") { it.fileName }}")
        return OtaSource.DirectZip(selected)
    }

    private suspend fun locateEntryDataOffset(
        reader: HttpRangeReader, url: String, fileLength: Long, entry: ZipFileUtils.CdEntry
    ): Long {
        val headerOffset = entry.localHeaderOffset
        if (headerOffset !in 0..<fileLength) {
            throw IOException("Invalid local header offset in ZIP: $headerOffset")
        }

        val probeSize = min(fileLength - headerOffset, LOCAL_HEADER_PROBE_SIZE.toLong()).toInt()
        val localHeaderBytes = reader.read(url, headerOffset, probeSize)
            ?: throw IOException("Failed to read local file header for ${entry.fileName}")

        val internalOffset = ZipFileUtils.locateLocalFileOffset(localHeaderBytes)
        if (internalOffset !in 0..probeSize.toLong()) {
            throw IOException("Failed to parse local file header offset for ${entry.fileName}")
        }

        return headerOffset + internalOffset
    }

    private fun writeExtents(
        raf: RandomAccessFile, data: ByteArray, extents: List<PayloadBinUtils.Extent>, blockSize: Long
    ) {
        var dataOffset = 0
        for (extent in extents) {
            val extentBytes = (extent.numBlocks * blockSize).toInt()
            val end = min(dataOffset + extentBytes, data.size)
            if (dataOffset < end) {
                raf.seek(extent.startBlock * blockSize)
                raf.write(data, dataOffset, end - dataOffset)
                dataOffset = end
            }
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "0 B"
        val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit + 1 < units.size) {
            value /= 1024.0
            unit++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}
