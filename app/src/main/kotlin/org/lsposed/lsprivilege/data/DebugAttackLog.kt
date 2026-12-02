package org.lsposed.lsprivilege.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** Debug-only, immediately visible archive for one attack attempt. */
internal class DebugAttackLog private constructor(
    private val context: Context,
    val displayName: String,
    /** Downloads-relative on API 29+, absolute app-specific path on older systems. */
    val folderPath: String,
    val folderFile: File,
    /** Null when the archive had to fall back to app-private internal storage. */
    val nativeDumpDirectory: String?,
    private val writer: BufferedWriter,
) : Closeable {
    @Synchronized
    fun append(line: String) {
        writer.write(line)
        writer.newLine()
        writer.flush()
    }

    /**
     * Writes an extra file next to the attempt log (e.g. the resolved runtime
     * profile). API 29+ uses MediaStore; older systems write into the archive directory.
     */
    @Synchronized
    fun writeSidecar(name: String, bytes: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = MediaStoreCompat.insertDownload(
                context,
                name,
                "application/octet-stream",
                folderPath,
            ) ?: return false
            return runCatching {
                context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    output.write(bytes)
                    output.flush()
                } ?: error("cannot open sidecar output")
                MediaScannerConnection.scanFile(
                    context, arrayOf(File(folderFile, name).absolutePath), null, null,
                )
            }.isSuccess
        }

        return runCatching {
            val target = File(folderFile, name)
            require(target.canonicalFile.parentFile == folderFile.canonicalFile)
            FileOutputStream(target).use { output ->
                output.write(bytes)
                output.flush()
            }
            true
        }.getOrDefault(false)
    }

    @Synchronized
    override fun close() {
        writer.close()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) publishSidecars()
    }

    /** Ask MediaStore to index root-written dumps on systems using public Downloads. */
    private fun publishSidecars() {
        val paths = buildList {
            for (name in SidecarNames) {
                val file = File(folderFile, name)
                if (file.isFile) add(file.absolutePath)
            }
            val pstore = folderFile.resolve("pstore")
            if (pstore.isDirectory) {
                pstore.listFiles()?.forEach { if (it.isFile) add(it.absolutePath) }
            }
        }
        if (paths.isEmpty()) return
        runCatching {
            MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
        }
    }

    companion object {
        private const val DefaultFolder = "Download/lsprivilege-debug-log"
        private val SidecarNames = listOf(
            "kernel-dmesg.log", "kernel-info.txt", "iomem.txt",
            "ksu.log",
        )
        private val sequence = AtomicLong()

        fun open(context: Context, entry: String, folder: String): DebugAttackLog? {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val suffix = sequence.getAndIncrement()
            val displayName = "lsprivilege-$entry-$suffix.log"
            val appContext = context.applicationContext

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "$folder/$stamp"
                val uri = MediaStoreCompat.insertDownload(
                    appContext,
                    displayName,
                    "text/plain",
                    relativePath,
                ) ?: return null
                val resolver = appContext.contentResolver
                return try {
                    val output = resolver.openOutputStream(uri, "w")
                        ?: error("cannot open debug log output")
                    @Suppress("DEPRECATION")
                    val folderFile = File(Environment.getExternalStorageDirectory(), relativePath)
                    DebugAttackLog(
                        appContext,
                        displayName,
                        relativePath,
                        folderFile,
                        folderFile.absolutePath,
                        BufferedWriter(OutputStreamWriter(output, StandardCharsets.UTF_8)),
                    )
                } catch (_: Exception) {
                    resolver.delete(uri, null, null)
                    null
                }
            }

            return try {
                val externalRoot = appContext.getExternalFilesDir(null)
                val storageRoot = (externalRoot ?: appContext.filesDir).canonicalFile
                val relativeFolder = folder.trim('/').ifEmpty { DefaultFolder }
                val folderFile = File(File(storageRoot, relativeFolder), stamp).canonicalFile
                require(folderFile.path.startsWith(storageRoot.path + File.separator))
                if (!folderFile.isDirectory && !folderFile.mkdirs()) {
                    error("cannot create debug archive directory")
                }
                val output = FileOutputStream(File(folderFile, displayName))
                DebugAttackLog(
                    appContext,
                    displayName,
                    folderFile.absolutePath,
                    folderFile,
                    externalRoot?.let { folderFile.absolutePath },
                    BufferedWriter(OutputStreamWriter(output, StandardCharsets.UTF_8)),
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
