package org.lsposed.lsprivilege.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.domain.model.OffsetCandidate
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class Android7StorageCompatTest {
    private val context: Application = RuntimeEnvironment.getApplication() as Application

    @Test
    fun debugArchiveAndSidecarsUseAppSpecificStorageOnApi24() {
        assertLegacyDebugArchive()
    }

    @Test
    @Config(sdk = [28])
    fun debugArchiveAndSidecarsUseAppSpecificStorageOnApi28() {
        assertLegacyDebugArchive()
    }

    @Test
    fun profileExportUsesTemporaryFileProviderUriOnApi24() {
        assertLegacyProfileExport()
    }

    @Test
    @Config(sdk = [28])
    fun profileExportUsesTemporaryFileProviderUriOnApi28() {
        assertLegacyProfileExport()
    }

    @Test
    @Config(sdk = [29])
    fun debugArchiveAndSidecarsUseNormalizedMediaStorePathsOnApi29() {
        val resolver = shadowOf(context.contentResolver)
        val mediaProvider = Robolectric.buildContentProvider(RecordingMediaProvider::class.java)
            .create("media")
            .get()

        val downloads = Uri.parse("content://media/external/downloads")
        val archiveUri = downloads.buildUpon().appendPath("1").build()
        val sidecarUri = downloads.buildUpon().appendPath("2").build()
        val archiveOutput = ByteArrayOutputStream()
        val sidecarOutput = ByteArrayOutputStream()
        resolver.registerOutputStream(archiveUri, archiveOutput)
        resolver.registerOutputStream(sidecarUri, sidecarOutput)

        val archive = requireNotNull(
            DebugAttackLog.open(context, "direct", "/Download/lsprivilege-debug-log/"),
        )
        try {
            archive.append("test log")
            assertTrue(archive.writeSidecar("profile.bin", byteArrayOf(1, 2, 3)))
        } finally {
            archive.close()
        }

        assertEquals("test log\n", archiveOutput.toString(Charsets.UTF_8.name()))
        assertArrayEquals(byteArrayOf(1, 2, 3), sidecarOutput.toByteArray())

        val inserts = mediaProvider.insertedValues
        assertEquals(2, inserts.size)
        val archivePath = inserts[0].getAsString(MediaStore.MediaColumns.RELATIVE_PATH)
        val sidecarPath = inserts[1].getAsString(MediaStore.MediaColumns.RELATIVE_PATH)
        assertTrue(archivePath.startsWith("Download/lsprivilege-debug-log/"))
        assertTrue(archivePath.endsWith("/"))
        assertEquals(archivePath, sidecarPath)
        assertEquals(
            "application/octet-stream",
            inserts[1].getAsString(MediaStore.MediaColumns.MIME_TYPE),
        )
    }

    @Test
    @Config(sdk = [29])
    fun debugArchiveUsesDefaultFolderWhenConfiguredFolderIsBlank() {
        val resolver = shadowOf(context.contentResolver)
        val mediaProvider = Robolectric.buildContentProvider(RecordingMediaProvider::class.java)
            .create("media")
            .get()
        val archiveUri = Uri.parse("content://media/external/downloads/1")
        resolver.registerOutputStream(archiveUri, ByteArrayOutputStream())

        val archive = requireNotNull(DebugAttackLog.open(context, "direct", ""))
        try {
            assertTrue(archive.folderPath.startsWith("Download/lsprivilege-debug-log/"))
        } finally {
            archive.close()
        }

        val relativePath = mediaProvider.insertedValues.single()
            .getAsString(MediaStore.MediaColumns.RELATIVE_PATH)
        assertTrue(relativePath.startsWith("Download/lsprivilege-debug-log/"))
        assertTrue(relativePath.endsWith("/"))
    }

    @Test
    @Config(sdk = [29])
    fun profileExportUsesMediaStoreDownloadsOnApi29() = runBlocking {
        val resolver = shadowOf(context.contentResolver)
        resolver.setNextDatabaseIdForInserts(0)

        val exportUri = Uri.parse("content://media/external/downloads/1")
        val output = ByteArrayOutputStream()
        resolver.registerOutputStream(exportUri, output)

        val repository = AndroidLSPrivilegeRepository(context)
        val document = "release = \"6.6.1-test\"\nkernel_major = 6\n"
        try {
            assertEquals(
                exportUri.toString(),
                repository.publishOffsets(OffsetCandidate("6.6.1-test", document)),
            )
            assertEquals(document, output.toString(Charsets.UTF_8.name()))
        } finally {
            repository.close()
        }

        val insert = resolver.insertStatements.single()
        assertEquals(
            "text/plain",
            insert.contentValues.getAsString(MediaStore.MediaColumns.MIME_TYPE),
        )
        assertNull(insert.contentValues.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
    }

    private fun assertLegacyDebugArchive() {
        val archive = requireNotNull(
            DebugAttackLog.open(context, "direct", "Download/lsprivilege-debug-log"),
        )
        val folder = archive.folderFile
        try {
            archive.append("test log")
            assertTrue(archive.writeSidecar("profile.bin", byteArrayOf(1, 2, 3)))
            val root = (context.getExternalFilesDir(null) ?: context.filesDir).canonicalFile
            assertTrue(folder.canonicalPath.startsWith(root.path + File.separator))
        } finally {
            archive.close()
        }

        assertEquals("test log", File(folder, archive.displayName).readText().trim())
        assertArrayEquals(byteArrayOf(1, 2, 3), File(folder, "profile.bin").readBytes())
    }

    private fun assertLegacyProfileExport() = runBlocking {
        val repository = AndroidLSPrivilegeRepository(context)
        val document = "release = \"6.6.1-test\"\nkernel_major = 6\n"
        try {
            val uri = Uri.parse(
                repository.publishOffsets(OffsetCandidate("6.6.1-test", document)),
            )
            assertEquals("content", uri.scheme)
            assertEquals(context.packageName + ".files", uri.authority)
            val exported = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
            assertEquals(document, exported)
        } finally {
            repository.close()
        }
    }
}

private class RecordingMediaProvider : ContentProvider() {
    val insertedValues = mutableListOf<ContentValues>()
    private var nextId = 0

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        insertedValues += ContentValues(requireNotNull(values))
        return uri.buildUpon().appendPath((++nextId).toString()).build()
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
