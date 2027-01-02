package org.lsposed.lsprivilege.data

/**
 * The decision behind the per-boot run lock, kept free of Android types so it
 * can be exercised on the host.
 *
 * A 98260 run leaves a parked child and reclaimed pages inside the kernel and
 * only a reboot clears them, so the lock has to answer "did a run already start
 * in the boot the kernel is in now?". Up to three tokens are stored and a match
 * on any one of them keeps the lock closed:
 *
 *  - boot_id is a UUID the kernel regenerates on every boot. It survives a
 *    framework restart and ignores clock changes, so when both sides can read
 *    it, it decides alone.
 *  - BOOT_COUNT is bumped by a framework restart as well as by a reboot, so it
 *    can keep a restarted system_server from unlocking -- but it can never
 *    unlock on its own.
 *  - the wall-clock instant the boot began survives a framework restart but
 *    moves on a real reboot. A clock correction moves it too, hence the
 *    tolerance and the one-sided test: a clock set backwards still reads as the
 *    same boot.
 *
 * Erring towards "already ran" costs a reboot; erring towards "did not run"
 * costs a second run on a dirty kernel. With no boot id to read, the epoch test
 * is the weak side: a reboot that lands inside the tolerance reads as the same
 * boot, so clearing that false lock can take a second reboot.
 */
internal object BootLock {

    /** How far the boot epoch may move and still pass as the same boot. */
    internal const val EpochToleranceMs = 120_000L

    fun locked(
        bootId: String?,
        storedBootId: String?,
        count: Int,
        storedCount: Int,
        epoch: Long,
        storedEpoch: Long,
        toleranceMs: Long,
    ): Boolean {
        if (bootId != null && storedBootId != null) return bootId == storedBootId
        val sameCount = count >= 0 && storedCount >= 0 && count == storedCount
        val sameEpoch = storedEpoch >= 0 && epoch <= storedEpoch + toleranceMs
        return sameCount || sameEpoch
    }
}
