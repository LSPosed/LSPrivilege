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
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.lsposed.lsprivilege.plugin.host.osgi.AndroidStandardPluginHost
import org.lsposed.lsprivilege.plugin.host.osgi.StandardHostManagement
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic
import org.lsposed.lsprivilege.plugin.host.FeatureManagementState
import org.lsposed.lsprivilege.plugin.host.FeatureUninstallResult
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStagingException
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStagingFailureCode

@RunWith(AndroidJUnit4::class)
class AndroidContentUriPluginArchiveSourceDeviceTest {
    @Test
    fun realContentUriManagesStandardFeatureAndRejectsTruncationWithoutChangingManagement() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.context
        val authority = "${context.packageName}.plugin-archive-test"
        val uri = Uri.parse("content://$authority/archive")
        val resource = "scan-distributions/scan-owner-1.0.0-android.zip"
        val archive = requireNotNull(javaClass.classLoader!!.getResourceAsStream(resource)) {
            "Missing built distribution $resource"
        }.use { it.readBytes() }
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "plugin-uri-distribution-")
        try {
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(archive)
            val manager = PluginManager(root, compatibility())
            val host = AndroidStandardPluginHost(context, manager)
            host.installDistribution(uri, archive.size.toLong(), sha256(archive))
            val installed = (host.management.value as StandardHostManagement.Available).snapshot.standardDistributions.single()
            val selection = manager.selectionSnapshot()
            assertTrue(selection.selections.isEmpty())
            val reopened = PluginManager(root, compatibility())
            val reopenedHost = AndroidStandardPluginHost(context, reopened)
            val before = reopened.refreshManagement()
            val standard = before.standardDistributions.single()
            assertEquals(installed.archiveSha256, standard.archiveSha256)
            assertEquals(sha256(archive), standard.archiveSha256)
            assertEquals(installed.features.single().id, standard.features.single().id)
            assertEquals("scan-owner", standard.features.single().id.artifactId)
            assertEquals(PluginArchiveSourceKind.LOCAL_USER, requireNotNull(standard.source).kind)
            assertEquals(installed.source, standard.source)
            assertTrue(standard.declarationCatalog.single().bundles.single().state is DeclarationCatalogState.Available)
            assertTrue(before.installations.isEmpty())
            assertEquals(selection.selections, before.selections.selections)
            assertTrue(before.standardFeatureManagement is FeatureManagementDiagnostic.Missing)
            val identity = InstalledFeatureIdentity(standard.archiveSha256, standard.features.single().id)
            reopened.setFeatureGloballyEnabled(identity, true)
            assertEquals(setOf(identity), (PluginManager(root, compatibility()).refreshManagement()
                .standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)

            reopenedHost.refreshManagement()
            val hostBeforeFailure = reopenedHost.management.value
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(archive.copyOf(archive.size / 2))
            val failure = runCatching {
                reopenedHost.installDistribution(uri, archive.size.toLong(), sha256(archive))
            }.exceptionOrNull()
            assertSame(hostBeforeFailure, reopenedHost.management.value)
            assertTrue(failure is PluginArchiveStagingException)
            assertEquals(
                PluginArchiveStagingFailureCode.LENGTH_MISMATCH,
                (failure as PluginArchiveStagingException).code,
            )
            val after = PluginManager(root, compatibility()).refreshManagement()
            assertEquals(listOf(standard.archiveSha256), after.standardDistributions.map { it.archiveSha256 })
            assertEquals(standard.features.single().id, after.standardDistributions.single().features.single().id)
            assertEquals(standard.source, after.standardDistributions.single().source)
            assertEquals(standard.installedAtEpochMillis, after.standardDistributions.single().installedAtEpochMillis)
            assertEquals(before.installations, after.installations)
            assertEquals(before.selections, after.selections)
            assertEquals(selection, reopened.selectionSnapshot())
            assertEquals(setOf(identity), (after.standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)
            reopened.setFeatureGloballyEnabled(identity, false)
            assertTrue((PluginManager(root, compatibility()).refreshManagement()
                .standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled.isEmpty())
            reopened.setFeatureGloballyEnabled(identity, true)
            val replacementBytes = updatedArchive(archive)
            val replacementIdentity = InstalledFeatureIdentity(sha256(replacementBytes), identity.featureId)
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(replacementBytes)
            val replacement = reopened.replaceFeatureInstallation(identity, replacementIdentity,
                AndroidContentUriPluginArchiveSource(context.contentResolver, uri,
                    replacementBytes.size.toLong(), replacementIdentity.archiveSha256))
            val updated = PluginManager(root, compatibility()).refreshManagement()
            assertEquals(FeatureManagementState(setOf(replacementIdentity), setOf(identity)),
                (updated.standardFeatureManagement as FeatureManagementDiagnostic.Valid).state)
            assertEquals(FeatureUninstallResult.PendingReclamation(replacementIdentity),
                reopened.requestFeatureUninstall(replacementIdentity))
            val withdrawn = PluginManager(root, compatibility()).refreshManagement()
            assertEquals(FeatureManagementState(emptySet(), setOf(identity, replacementIdentity)),
                (withdrawn.standardFeatureManagement as FeatureManagementDiagnostic.Valid).state)
            assertEquals(2, withdrawn.standardDistributions.size)
            assertTrue(Files.isRegularFile(standard.bundleFile(standard.bundles.single())))
            assertTrue(Files.isRegularFile(replacement.bundleFile(replacement.bundles.single())))
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(archive)
            reopenedHost.installDistribution(uri, archive.size.toLong(), identity.archiveSha256)
            val restored = (reopenedHost.management.value as StandardHostManagement.Available).snapshot.standardDistributions
                .single { it.archiveSha256 == identity.archiveSha256 }
            assertEquals(standard.source, restored.source)
            assertEquals(FeatureManagementState(emptySet(), setOf(replacementIdentity)),
                (PluginManager(root, compatibility()).refreshManagement().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state)
            assertEquals(selection, reopened.selectionSnapshot())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun compatibility() = HostCompatibility(
        platform = PlatformModel.ANDROID,
        architecture = ArchitectureModel.ARM64,
        platformVersion = Build.VERSION.SDK_INT,
        hostApiMajor = 2,
        hostApiMinor = 0,
    )

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun updatedArchive(original: ByteArray): ByteArray = ByteArrayOutputStream().use { bytes ->
        ZipOutputStream(bytes).use { output ->
            ZipInputStream(original.inputStream()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    output.putNextEntry(ZipEntry(entry.name))
                    input.copyTo(output)
                    output.closeEntry()
                }
            }
            output.putNextEntry(ZipEntry("distribution-update-note.txt"))
            output.write("same Feature version, distinct distribution content".toByteArray())
            output.closeEntry()
        }
        bytes.toByteArray()
    }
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
