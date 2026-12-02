package org.lsposed.lsprivilege.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class ProcessCompatTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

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
    fun startUsesPipeReaderOnApi24() {
        val bytes = "native output".toByteArray()
        val outputFile = temporaryFolder.newFile("native-api24.log")
        val builder = FakeProcessBuilder(FakeProcess(inputBytes = bytes))

        val redirected = ProcessCompat.start(builder, outputFile)

        assertEquals(ProcessBuilder.Redirect.Type.PIPE, builder.redirectOutput().type())
        assertTrue(redirected.awaitOutput())
        assertArrayEquals(bytes, outputFile.readBytes())
    }

    @Test
    @Config(sdk = [26])
    fun startUsesDirectFileRedirectOnApi26() {
        val outputFile = temporaryFolder.newFile("native-api26.log")
        val builder = FakeProcessBuilder(FakeProcess())

        val redirected = ProcessCompat.start(builder, outputFile)

        assertEquals(ProcessBuilder.Redirect.Type.WRITE, builder.redirectOutput().type())
        assertEquals(outputFile, builder.redirectOutput().file())
        assertTrue(redirected.awaitOutput())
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
    private val inputBytes: ByteArray = byteArrayOf(),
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

    override fun getInputStream(): InputStream = ByteArrayInputStream(inputBytes)

    override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
}


private class FakeProcessBuilder(
    private val process: Process,
) : ProcessBuilder("fake-process") {
    override fun start(): Process = process
}
