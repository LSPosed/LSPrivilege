package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AndroidPluginHostBootstrapTest {
    @Test
    fun missingBundledArchiveLeavesNoStagedFileOrInstallation() {
        val root = Files.createTempDirectory("plugin-bootstrap-missing-asset").toFile()
        val contextAssets = org.robolectric.RuntimeEnvironment.getApplication().assets
        val assetArchive = File(root, "bootstrap-test-assets.apk")
        ZipOutputStream(assetArchive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("assets/lsprivilege-plugins/index.json"))
            zip.write(
                """{"archives":["lsprivilege-plugins/archives/missing.glplugin.zip"]}"""
                    .encodeToByteArray(),
            )
            zip.closeEntry()
        }
        val addAssetPath = contextAssets.javaClass.getDeclaredMethod("addAssetPath", String::class.java)
            .apply { isAccessible = true }
        assertTrue((addAssetPath.invoke(contextAssets, assetArchive.absolutePath) as Number).toInt() > 0)
        val context = BootstrapContext(
            base = org.robolectric.RuntimeEnvironment.getApplication(),
            root = root,
        )
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("no run should start") })

        try {
            val failure = assertThrows(FileNotFoundException::class.java) { bootstrap.open() }
            assertTrue(failure.message.orEmpty().contains("missing.glplugin.zip"))

            val importDirectory = root.resolve("cache/plugin-bundle-imports")
            assertTrue(importDirectory.isDirectory)
            assertEquals(0, importDirectory.listFiles().orEmpty().size)
            assertFalse(root.resolve("no-backup/plugin-runtime/plugins").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    private class BootstrapContext(
        base: Context,
        private val root: File,
    ) : ContextWrapper(base) {
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        override fun getNoBackupFilesDir(): File = File(root, "no-backup").apply { mkdirs() }
        override fun getExternalFilesDir(type: String?): File = File(root, "external").apply { mkdirs() }
        override fun getCodeCacheDir(): File = File(root, "code-cache").apply { mkdirs() }
    }
}
