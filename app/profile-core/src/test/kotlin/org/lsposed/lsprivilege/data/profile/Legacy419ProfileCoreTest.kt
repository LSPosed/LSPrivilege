package org.lsposed.lsprivilege.data.profile

import org.lsposed.lsprivilege.data.asValueMap
import org.lsposed.lsprivilege.data.valueMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
    fun `kernel major 4 accepts null optional task fields`() {
        fun profile(major: Long) = valueMapOf(
            "release" to "4.19.157-perf+",
            "schema_version" to 1L,
            "kernel_major" to major,
            "route" to valueMapOf("multicast_waiter" to valueMapOf("compact_waiter" to 1L)),
            "task_struct" to valueMapOf(
                "prio" to 172L, "normal_prio" to 180L, "sched_task_group" to 960L,
                "pi_lock" to 2188L, "pi_waiters" to 2200L, "pi_top_task" to 2216L,
                "pi_blocked_on" to 2224L, "pid" to null, "tgid" to null,
                "atomic_flags" to null, "real_cred" to 1984L, "cred" to 1992L,
                "comm" to 2000L, "tasks" to null, "seccomp" to 2152L,
            ),
            "cred" to valueMapOf("copy_size" to 168L, "caps_count" to 3L),
            "offset" to valueMapOf(
                "init_task" to 1L, "init_cred" to 2L,
                "root_task_group" to 3L, "selinux_enforcing" to 4L,
            ),
        )
        val legacyErrors = ProfileResolver.validateMerged(profile(4L), "multicast_waiter", "none")
        assertEquals(emptyList<ConfigError>(), legacyErrors)
        val modernErrors = ProfileResolver.validateMerged(profile(6L), "multicast_waiter", "none")
        assertTrue(modernErrors.any { it.fieldPath == "task_struct.pid" })
        assertTrue(modernErrors.any { it.fieldPath == "task_struct.tgid" })
        assertTrue(modernErrors.any { it.fieldPath == "task_struct.atomic_flags" })
        assertTrue(modernErrors.any { it.fieldPath == "task_struct.tasks" })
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
