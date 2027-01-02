package org.lsposed.lsprivilege.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootLockTest {

    private val tolerance = BootLock.EpochToleranceMs

    /** A boot the lock was marked in: bootCount 30, began at 1_000_000 ms. */
    private fun locked(
        bootId: String? = null,
        storedBootId: String? = null,
        count: Int = -1, storedCount: Int = -1,
        epoch: Long = 1_000_000, storedEpoch: Long = 1_000_000,
    ) = BootLock.locked(bootId, storedBootId, count, storedCount, epoch, storedEpoch, tolerance)

    @Test
    fun nothingStoredYet_isNotLocked() {
        assertFalse(locked(count = 30, storedCount = -1, epoch = 1_000_000, storedEpoch = -1L))
    }

    @Test
    fun sameBoot_isLocked() {
        assertTrue(locked(bootId = "aaaa", storedBootId = "aaaa", count = 30, storedCount = 30))
    }

    @Test
    fun reboot_isNotLocked() {
        assertFalse(
            locked(
                bootId = "bbbb", storedBootId = "aaaa",
                count = 31, storedCount = 30,
                epoch = 2_000_000, storedEpoch = 1_000_000,
            )
        )
    }

    /** A ROM that never bumps BOOT_COUNT must not lock every later boot. */
    @Test
    fun rebootWithFrozenBootCount_isNotLocked() {
        assertFalse(
            locked(
                bootId = "bbbb", storedBootId = "aaaa",
                count = 30, storedCount = 30,
                epoch = 2_000_000, storedEpoch = 1_000_000,
            )
        )
    }

    /** A restarted system_server bumps BOOT_COUNT but keeps the kernel's boot_id. */
    @Test
    fun frameworkRestart_isStillLocked() {
        assertTrue(locked(bootId = "aaaa", storedBootId = "aaaa", count = 31, storedCount = 30))
    }

    @Test
    fun clockSetBackwardsInTheSameBoot_isStillLocked() {
        assertTrue(locked(count = 30, storedCount = 30, epoch = 900_000, storedEpoch = 1_000_000))
    }

    /**
     * The one hole that survives without a readable boot_id: a framework
     * restart (BOOT_COUNT moves on) plus a forward clock correction past the
     * tolerance reads as a new boot.
     */
    @Test
    fun clockJumpedForwardAfterFrameworkRestart_readsAsNewBoot() {
        assertFalse(locked(count = 31, storedCount = 30, epoch = 1_500_000, storedEpoch = 1_000_000))
    }

    /** Same jump, but the kernel's own boot_id settles it: no false unlock. */
    @Test
    fun clockJumpedForward_sameBootIdStillLocks() {
        assertTrue(locked(bootId = "aaaa", storedBootId = "aaaa", count = 31, storedCount = 30, epoch = 1_500_000))
    }
}
