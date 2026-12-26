package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Legacy419MagiskStagerTest {
    private val scriptBytes = "#!/system/bin/sh\necho staged\n".toByteArray()

    private fun writeApk(file: File, entries: Map<String, ByteArray>) {
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test
    fun `stages script and extracts Magisk APK from Downloads`() {
        val root = Files.createTempDirectory("magisk-stager").toFile()
        try {
            val download = File(root, "Download").apply { mkdirs() }
            val apk = File(download, "Magisk-v31.1.apk")
            writeApk(
                apk,
                mapOf(
                    "lib/arm64-v8a/libmagisk.so" to "magisk-binary".toByteArray(),
                    "lib/arm64-v8a/libmagiskpolicy.so" to "magiskpolicy".toByteArray(),
                    "assets/util_functions.sh" to "util".toByteArray(),
                ),
            )
            val script = File(root, "setup_magisk_devon.sh")
            val work = File(root, ".magisk-w")
            val logs = mutableListOf<String>()
            val stager = Legacy419MagiskStager(
                openAsset = { ByteArrayInputStream(scriptBytes) },
                installedApk = { null },
                searchDirs = listOf(download),
                scriptTarget = script,
                workDir = work,
            )

            stager.stage { logs += it }

            assertEquals(String(scriptBytes), script.readText())
            assertEquals("magisk-binary", File(work, "magisk").readText())
            assertEquals("magiskpolicy", File(work, "magiskpolicy").readText())
            assertEquals("util", File(work, "util_functions.sh").readText())
            assertTrue(logs.any { it.contains("setup script staged") })
            assertTrue(logs.any { it.contains("extracting Magisk-v31.1.apk") })
            assertTrue(logs.any { it.contains("extracted 3 files") })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `stages script and warns when no Magisk APK exists`() {
        val root = Files.createTempDirectory("magisk-stager-missing").toFile()
        try {
            val script = File(root, "setup_magisk_devon.sh")
            val work = File(root, ".magisk-w")
            val logs = mutableListOf<String>()
            val stager = Legacy419MagiskStager(
                openAsset = { ByteArrayInputStream(scriptBytes) },
                installedApk = { null },
                searchDirs = emptyList(),
                scriptTarget = script,
                workDir = work,
            )

            stager.stage { logs += it }

            assertTrue(script.isFile)
            assertFalse(File(work, "magisk").exists())
            assertTrue(logs.any { it.contains("Magisk APK not found") })
        } finally {
            root.deleteRecursively()
        }
    }
}
