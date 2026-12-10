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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class ProcessCompatTest {
    @Rule @JvmField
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
        val builder = ProcessBuilder("fake-process")
        val redirected = ProcessCompat.start(builder, outputFile) {
            FakeProcess(inputBytes = bytes)
        }

        assertEquals(ProcessBuilder.Redirect.Type.PIPE, builder.redirectOutput().type())
        assertTrue(redirected.awaitOutput())
        assertArrayEquals(bytes, outputFile.readBytes())
    }

    @Test
    fun finishOutputCollectsLateInheritedPipeOutput() {
        val bytes = "late child output".toByteArray()
        val outputFile = temporaryFolder.newFile("native-late-output.log")
        val input = PipedInputStream()
        val pipeOutput = PipedOutputStream(input)
        val redirected = ProcessCompat.start(ProcessBuilder("fake-process"), outputFile) {
            FakeProcess(processInput = input)
        }
        val producer = Thread {
            Thread.sleep(100)
            pipeOutput.use { it.write(bytes) }
        }
        producer.start()

        assertTrue(redirected.finishOutput(20, 1000))
        producer.join(1000)
        assertFalse(producer.isAlive)
        assertArrayEquals(bytes, outputFile.readBytes())
    }

    @Test
    fun finishOutputClosesPipeAfterGracePeriod() {
        val outputFile = temporaryFolder.newFile("native-incomplete-output.log")
        val input = PipedInputStream()
        val pipeOutput = PipedOutputStream(input)
        val redirected = ProcessCompat.start(ProcessBuilder("fake-process"), outputFile) {
            FakeProcess(processInput = input)
        }

        assertFalse(redirected.finishOutput(20, 20))
        assertTrue(redirected.closeOutput())
        runCatching { pipeOutput.close() }
    }

    @Test
    @Config(sdk = [26])
    fun startUsesDirectFileRedirectOnApi26() {
        val outputFile = temporaryFolder.newFile("native-api26.log")
        val builder = ProcessBuilder("fake-process")
        val redirected = ProcessCompat.start(builder, outputFile) { FakeProcess() }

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
    private val processInput: InputStream? = null,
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

    override fun getInputStream(): InputStream = processInput ?: ByteArrayInputStream(inputBytes)

    override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
}
