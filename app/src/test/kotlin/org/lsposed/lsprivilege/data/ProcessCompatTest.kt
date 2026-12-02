package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class ProcessCompatTest {
    @Test
    fun forceDestroyUsesApi24ProcessDestroy() {
        val process = FakeProcess()

        ProcessCompat.destroyForcibly(process)

        assertEquals(1, process.destroyCalls)
        assertEquals(0, process.forceDestroyCalls)
        assertFalse(ProcessCompat.isAlive(process))
    }

    @Test
    @Config(sdk = [26])
    fun forceDestroyUsesApi26ForceDestroy() {
        val process = FakeProcess()

        ProcessCompat.destroyForcibly(process)

        assertEquals(0, process.destroyCalls)
        assertEquals(1, process.forceDestroyCalls)
        assertFalse(ProcessCompat.isAlive(process))
    }

    @Test
    fun waitForDetectsExitUsingExitValue() {
        val process = FakeProcess(exitAfterChecks = 3)

        assertTrue(ProcessCompat.waitFor(process, 1, TimeUnit.SECONDS))
        assertFalse(ProcessCompat.isAlive(process))
    }

    @Test
    fun waitForReturnsFalseWhenTimeoutExpires() {
        val process = FakeProcess()

        assertFalse(ProcessCompat.waitFor(process, 1, TimeUnit.MILLISECONDS))
        assertTrue(ProcessCompat.isAlive(process))
    }
}

private class FakeProcess(
    private val exitAfterChecks: Int? = null,
) : Process() {
    private var alive = true
    private var exitChecks = 0
    var destroyCalls = 0
        private set
    var forceDestroyCalls = 0
        private set

    override fun destroy() {
        destroyCalls++
        alive = false
    }

    override fun destroyForcibly(): Process {
        forceDestroyCalls++
        alive = false
        return this
    }

    override fun exitValue(): Int {
        exitChecks++
        if (exitAfterChecks != null && exitChecks >= exitAfterChecks) alive = false
        if (alive) throw IllegalThreadStateException("process is still running")
        return 0
    }

    override fun waitFor(): Int {
        alive = false
        return 0
    }

    override fun getInputStream(): InputStream = ByteArrayInputStream(byteArrayOf())

    override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
}
