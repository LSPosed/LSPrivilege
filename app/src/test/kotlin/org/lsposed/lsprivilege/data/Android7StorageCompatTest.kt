package org.lsposed.lsprivilege.data

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.domain.model.OffsetCandidate
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class Android7StorageCompatTest {
    private val context: Application = RuntimeEnvironment.getApplication() as Application

    @Test
    fun `debug archive and sidecars use app-specific storage`() {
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

    @Test
    fun `profile export uses a temporary FileProvider URI`() = runBlocking {
        val repository = AndroidLSPrivilegeRepository(context)
        val document = "release = \"6.6.1-test\"\nkernel_major = 6\n"
        try {
            val uri = Uri.parse(
                repository.publishOffsets(OffsetCandidate("6.6.1-test", document)),
            )
            assertEquals("content", uri.scheme)
            assertEquals("${context.packageName}.files", uri.authority)
            val exported = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
            assertEquals(document, exported)
        } finally {
            repository.close()
        }
    }
}
