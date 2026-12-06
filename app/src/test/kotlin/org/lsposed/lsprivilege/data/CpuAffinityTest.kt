package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuAffinityTest {
    @Test
    fun `parses ranges and gaps from proc status`() {
        val allowed = CpuAffinity.allowed("Name:\tlsprivilege\nCpus_allowed_list:\t0-3,6,8-9\n")
        assertEquals(setOf(0, 1, 2, 3, 6, 8, 9), allowed)
        assertTrue(CpuAffinity.contains(allowed, 3, 6))
        assertFalse(CpuAffinity.contains(allowed, 4, 5))
        assertEquals("0,1,2,3,6,8,9", CpuAffinity.describe(allowed))
    }

    @Test
    fun `missing affinity line is unknown, never a silent pass`() {
        assertEquals(emptySet<Int>(), CpuAffinity.allowed("Name:\tx\n"))
        assertFalse(CpuAffinity.contains(emptySet(), 0, 1))
    }
}
