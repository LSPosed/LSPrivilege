package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.lsposed.lsprivilege.domain.model.CpuPair

class CpuPairSelectionTest {
    private val pairs = listOf(
        CpuPair(primary = 0, consumer = 1),
        CpuPair(primary = 4, consumer = 5),
    )

    @Test
    fun `recommendation replaces the initial selection`() {
        assertEquals(
            1,
            resolveCpuPairSelection(
                cpuPairs = pairs,
                selectedIndex = 0,
                preferenceSet = false,
                recommendation = CpuPair(primary = 4, consumer = 5),
            ),
        )
    }

    @Test
    fun `explicit preference beats the recommendation`() {
        assertEquals(
            0,
            resolveCpuPairSelection(
                cpuPairs = pairs,
                selectedIndex = 0,
                preferenceSet = true,
                recommendation = CpuPair(primary = 4, consumer = 5),
            ),
        )
    }

    @Test
    fun `unavailable recommendation keeps the current selection`() {
        assertEquals(
            0,
            resolveCpuPairSelection(
                cpuPairs = pairs,
                selectedIndex = 0,
                preferenceSet = false,
                recommendation = CpuPair(primary = 6, consumer = 7),
            ),
        )
    }
}
