package org.lsposed.lsprivilege.data.profile

import org.lsposed.lsprivilege.data.asValueMap
import org.lsposed.lsprivilege.data.valueMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Legacy419ProfileCoreTest {
    private fun legacyProfile(major: Long = 4L) = valueMapOf(
        "release" to "4.19.157-perf+",
        "kernel_major" to major,
        "route" to valueMapOf("multicast_waiter" to valueMapOf("compact_waiter" to 1L)),
        "execution" to valueMapOf(),
    )

    @Test
    fun `linux 4_19 kernel major is accepted by the merger`() {
        val resolved = ProfileMerger.resolveMerged(
            deviceRelease = "4.19.157-perf+",
            builtin = legacyProfile(),
            imported = null,
            overrides = null,
            tuningExecution = null,
            pair = null,
            routePresets = emptyMap(),
        )
        assertEquals(4L, (resolved["kernel_major"] as Number).toLong())
        val route = resolved["route"].asValueMap()!!
        assertEquals(1L, route["multicast_waiter"].asValueMap()!!["compact_waiter"])
    }

    @Test
    fun `kernel major 3 and 7 stay rejected`() {
        for (major in listOf(3L, 7L)) {
            assertThrows(IllegalArgumentException::class.java) {
                ProfileMerger.resolveMerged(
                    deviceRelease = "4.19.157-perf+",
                    builtin = legacyProfile(major),
                    imported = null,
                    overrides = null,
                    tuningExecution = null,
                    pair = null,
                    routePresets = emptyMap(),
                )
            }
        }
    }
}
