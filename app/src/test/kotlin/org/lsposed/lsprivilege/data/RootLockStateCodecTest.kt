package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RootLockStateCodecTest {
    private val record = RootLockRecord(
        bootId = "boot-1",
        release = "4.19.157-perf+",
        rooted = true,
        detail = "Magisk userspace 31.1 (temporary)",
        reason = "exploit ran successfully this boot; reboot before running again",
        recordedAt = 123456789L,
    )

    @Test
    fun `round trips root lock record`() {
        assertEquals(record, RootLockStateCodec.decode(RootLockStateCodec.encode(record)))
    }

    @Test
    fun `active lock is cleared by a new boot id`() {
        val text = RootLockStateCodec.encode(record)
        assertEquals(record, RootLockStateCodec.activeForBoot(text, "boot-1"))
        assertNull(RootLockStateCodec.activeForBoot(text, "boot-2"))
        assertNull(RootLockStateCodec.activeForBoot("not json", "boot-1"))
    }
}
