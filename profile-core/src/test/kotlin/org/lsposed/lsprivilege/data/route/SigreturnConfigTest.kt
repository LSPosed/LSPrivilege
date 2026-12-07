package org.lsposed.lsprivilege.data.route

import org.lsposed.lsprivilege.data.NativeProfileDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SigreturnConfigTest {
    private val fields = linkedMapOf(
        "waiter_shift" to 16uL,
        "waiter_off" to 0x100uL,
        "rt_sigreturn_off" to 0xb448uL,
        "probe_low" to 0xa1e0uL,
        "probe_high" to 0xb500uL,
        "holder_get_fd_set_off" to 0x227d70uL,
        "holder_core_select_off" to 0x227b68uL,
        "holder_do_select_off" to 0x227e78uL,
        "ashmem_misc_fops" to 0x25110a8uL,
        "ashmem_fops" to 0x17fa350uL,
        "cred_uid_off" to 4uL,
        "cred_securebits_off" to 36uL,
        "cred_caps_off" to 40uL,
        "cred_security_off" to 120uL,
        "caps_slots" to 3uL,
        "futex_wake_off" to 0xfe5b0uL,
        "futex_wake_size" to 0x3c8uL,
        "kaslr_align" to 0x200000uL,
        "configfs_read_off" to 0x2b8d50uL,
        "configfs_write_off" to 0x2b9200uL,
        "ashmem_ioctl_off" to 0xd89aa8uL,
        "ashmem_compat_ioctl_off" to 0xd8a380uL,
        "ashmem_mmap_off" to 0xd8a3d0uL,
        "ashmem_open_off" to 0xd8a538uL,
        "ashmem_release_off" to 0xd8a5b0uL,
        "noop_llseek_off" to 0x209488uL,
        "generic_splice_read_off" to 0x24c9e0uL,
    )
    private val narrowKeys = listOf(
        "cred_uid_off", "cred_securebits_off", "cred_caps_off", "cred_security_off", "caps_slots",
    )

    @Test
    fun `empty configuration omits every field`() {
        assertTrue(SigreturnConfig.EMPTY.entries().isEmpty())
        assertEquals(SigreturnConfig.EMPTY, SigreturnConfig.from { null })
        assertEquals(SigreturnConfig.EMPTY, RouteKind.SIGRETURN_STACK.emptyConfig())
    }

    @Test
    fun `profile paths and wire keys restore the same fields`() {
        val values = fields.mapKeys { "route.sigreturn_stack.${it.key}" }.mapValues { it.value.toLong() }
        val fromProfile = SigreturnConfig.from(values::get)
        var fromWire: RouteConfig = SigreturnConfig.EMPTY
        for ((key, value) in fields) {
            fromWire = fromWire.apply(key, value)
        }
        assertEquals(fields.toList(), fromProfile.entries())
        assertEquals(fromProfile, fromWire)
        assertEquals(fromProfile, RouteKind.SIGRETURN_STACK.buildConfig(values::get))
        assertSame(fromProfile, fromProfile.apply("unknown_key", ULong.MAX_VALUE))
    }

    @Test
    fun `present zero is distinct from an absent field`() {
        val config = SigreturnConfig.from { path ->
            if (path == "route.sigreturn_stack.waiter_off") 0L else null
        }
        assertEquals(listOf("waiter_off" to 0uL), config.entries())
    }

    @Test
    fun `narrow signed fields reject overflow instead of truncating`() {
        assertThrows(IllegalArgumentException::class.java) {
            SigreturnConfig.EMPTY.apply("waiter_off", 4294967552uL)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SigreturnConfig.from { path ->
                if (path == "route.sigreturn_stack.waiter_off") 4294967552L else null
            }
        }
    }

    @Test
    fun `signed shift keeps two's complement bits`() {
        val config = SigreturnConfig.EMPTY.apply("waiter_shift", (-2L).toULong())
        assertEquals(listOf("waiter_shift" to (-2L).toULong()), config.entries())
        assertEquals(-2, SigreturnConfig.from {
            if (it == "route.sigreturn_stack.waiter_shift") -2L else null
        }.waiterShift)
    }

    @Test
    fun `narrow fields preserve UInt bounds`() {
        for (key in narrowKeys) {
            val config = SigreturnConfig.EMPTY.apply(key, UInt.MAX_VALUE.toULong())
            assertEquals(listOf(key to UInt.MAX_VALUE.toULong()), config.entries())
        }
    }

    @Test
    fun `narrow fields reject unsigned overflow on wire input`() {
        for (key in narrowKeys) {
            for (value in listOf(UInt.MAX_VALUE.toULong() + 1uL, ULong.MAX_VALUE)) {
                assertThrows(IllegalArgumentException::class.java) {
                    SigreturnConfig.EMPTY.apply(key, value)
                }
            }
        }
    }

    @Test
    fun `route 5 keeps every field through the binary document`() {
        val values = fields.mapKeys { "route.sigreturn_stack.${it.key}" }.mapValues { it.value.toLong() }
        val original = NativeProfileDocument.from(
            release = "4.14.190-contract-test",
            route = "sigreturn_stack",
            fallbackTo = null,
            value = values::get,
        )
        val decoded = requireNotNull(NativeProfileDocument.fromBinary(original.toBinary()))
        assertEquals(5u, decoded.routeKind)
        assertEquals(fields.toList(), decoded.routeConfig.entries())
        assertEquals(original, decoded)
    }
}
