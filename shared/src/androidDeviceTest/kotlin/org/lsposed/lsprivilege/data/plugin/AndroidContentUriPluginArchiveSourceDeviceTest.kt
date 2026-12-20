package org.lsposed.lsprivilege.data.plugin

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStagingException
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStagingFailureCode
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceDiagnostic

@RunWith(AndroidJUnit4::class)
class AndroidContentUriPluginArchiveSourceDeviceTest {
    @Test
    fun realContentUriInstallsFixedArchiveAndRejectsTruncation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.context
        val authority = "${context.packageName}.plugin-archive-test"
        val uri = Uri.parse("content://$authority/archive")
        val archive = archiveBytes()

        val successRoot = Files.createTempDirectory(context.cacheDir.toPath(), "plugin-uri-success-")
        try {
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(archive)
            val successManager = PluginManager(successRoot, compatibility())
            val installed = successManager.installSource(
                AndroidContentUriPluginArchiveSource(
                    resolver = context.contentResolver,
                    uri = uri,
                    expectedLength = archive.size.toLong(),
                    expectedSha256 = sha256(archive),
                ),
            )

            assertEquals(installed.identity, successManager.inventory().packages.single().identity)
            assertTrue(successManager.selectionSnapshot().selections.isEmpty())
            val provenance = successManager.refreshManagement().installations.single().provenance
            assertEquals(
                PluginArchiveSourceKind.LOCAL_USER,
                (provenance as PluginProvenanceDiagnostic.Valid).record.source.kind,
            )
        } finally {
            successRoot.toFile().deleteRecursively()
        }

        val truncatedRoot = Files.createTempDirectory(context.cacheDir.toPath(), "plugin-uri-truncated-")
        try {
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(archive.copyOf(archive.size / 2))
            val truncatedManager = PluginManager(truncatedRoot, compatibility())
            val failure = runCatching {
                truncatedManager.installSource(
                    AndroidContentUriPluginArchiveSource(
                        resolver = context.contentResolver,
                        uri = uri,
                        expectedLength = archive.size.toLong(),
                        expectedSha256 = sha256(archive),
                    ),
                )
            }.exceptionOrNull()

            assertTrue(failure is PluginArchiveStagingException)
            assertEquals(
                PluginArchiveStagingFailureCode.LENGTH_MISMATCH,
                (failure as PluginArchiveStagingException).code,
            )
            assertTrue(truncatedManager.inventory().packages.isEmpty())
            assertTrue(truncatedManager.selectionSnapshot().selections.isEmpty())
        } finally {
            truncatedRoot.toFile().deleteRecursively()
        }
    }

    private fun compatibility() = HostCompatibility(
        platform = PlatformModel.ANDROID,
        architecture = ArchitectureModel.ARM64,
        platformVersion = Build.VERSION.SDK_INT,
        hostApiMajor = 2,
        hostApiMinor = 0,
    )

    private fun archiveBytes(): ByteArray {
        val pluginId = "dev.fixture.content.uri.${UUID.randomUUID().toString().replace("-", "")}"
        val manifest = """
            {"format":2,"apiVersion":2,"plugin":{"groupId":"dev.fixture","pluginId":"$pluginId","versionCode":1,"versionName":"1"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("plugin.conf"))
                zip.write(manifest.encodeToByteArray())
                zip.closeEntry()
            }
            output.toByteArray()
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}

class AndroidContentUriPluginArchiveSourceDeviceTestProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r") { "test provider is read-only" }
        val (read, write) = ParcelFileDescriptor.createPipe()
        val snapshot = publishedBytes
        Thread({
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(snapshot) }
        }, "plugin-archive-test-provider").start()
        return read
    }

    override fun getType(uri: Uri): String = "application/zip"
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("test provider is read-only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        error("test provider is read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = error("test provider is read-only")

    companion object {
        @Volatile
        private var publishedBytes = byteArrayOf()

        fun publish(bytes: ByteArray) {
            publishedBytes = bytes.copyOf()
        }
    }
}
