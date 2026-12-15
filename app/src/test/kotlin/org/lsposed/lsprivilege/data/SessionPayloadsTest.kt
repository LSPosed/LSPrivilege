package org.lsposed.lsprivilege.data

import android.app.Application
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionPayloadsTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    @Test
    fun `bundled session scripts use LF`() {
        val names = context.assets.list("session").orEmpty()
        assertTrue("post-process.sh missing from assets", names.contains("post-process.sh"))
        for (name in names.filter { it.endsWith(".sh") }) {
            val bytes = context.assets.open("session/$name").use { it.readBytes() }
            assertFalse("$name contains CR", bytes.any { it == '\r'.code.toByte() })
        }
    }

    @Test
    fun `normalizeLineEndings rewrites CRLF`() {
        val crlf = "#!/system/bin/sh\r\necho ok\r\n".toByteArray()
        assertArrayEquals(
            "#!/system/bin/sh\necho ok\n".toByteArray(),
            SessionPayloads.normalizeLineEndings(crlf),
        )
        val lf = "#!/system/bin/sh\necho ok\n".toByteArray()
        assertArrayEquals(lf, SessionPayloads.normalizeLineEndings(lf))
    }
}
