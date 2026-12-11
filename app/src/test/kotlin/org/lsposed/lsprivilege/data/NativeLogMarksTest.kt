package org.lsposed.lsprivilege.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLogMarksTest {
    @Test
    fun `every manager's skip line is recognised`() {
        assertTrue(
            NativeLogMarks.exploitSkipped(
                "[*] KernelSU already has root; skipping exploit " +
                    "(cold boot for a clean run, or enable the forced test)",
            ),
        )
        assertTrue(
            NativeLogMarks.exploitSkipped(
                "[*] Magisk already has root; skipping exploit " +
                    "(cold boot for a clean run, or enable the forced test)",
            ),
        )
        assertTrue(
            NativeLogMarks.exploitSkipped(
                "[*] APatch already has root; skipping exploit " +
                    "(cold boot for a clean run, or enable the forced test)",
            ),
        )
    }

    @Test
    fun `unrelated root lines do not count as a skip`() {
        assertFalse(NativeLogMarks.exploitSkipped("[*] child is root with full credentials!"))
        assertFalse(NativeLogMarks.exploitSkipped("[*] exploit complete"))
        assertFalse(NativeLogMarks.exploitSkipped("already has root"))
    }
}