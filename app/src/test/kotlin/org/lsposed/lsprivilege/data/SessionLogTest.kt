package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionLogTest {
    private val pending = "[-] temporary root ready; KernelSU module load pending"

    @Test
    fun `magisk session rewrites the KernelSU pending verdict`() {
        assertEquals(
            "[mag] temporary root ready; Magisk session handed off",
            SessionLog.rewriteNativeLine(pending, magiskSession = true),
        )
        assertEquals(
            "[mag] temporary root ready; Magisk session handed off",
            SessionLog.rewriteNativeLine("$pending\r", magiskSession = true),
        )
        assertEquals(
            "[mag] temporary root ready; Magisk session handed off",
            SessionLog.rewriteNativeLine("\u001B[31m$pending\u001B[0m", magiskSession = true),
        )
    }

    @Test
    fun `kernelsu session keeps the pending verdict`() {
        assertEquals(pending, SessionLog.rewriteNativeLine(pending, magiskSession = false))
    }

    @Test
    fun `other KernelSU lines stay untouched`() {
        val line = "[-] KernelSU module load failed"
        assertEquals(line, SessionLog.rewriteNativeLine(line, magiskSession = true))
    }
}
