package org.lsposed.lsprivilege.data

/**
 * User-facing native handoff lines. A Magisk session never performs the
 * KernelSU late-load, so the KSU probe's "pending" line is rewritten instead of
 * changing the native probe (the build that skipped it correlated with W1
 * panics in the cold-boot A/B and must not ship).
 */
internal object SessionLog {
    private const val KsuPending = "[-] temporary root ready; KernelSU module load pending"
    private const val MagiskHandedOff = "[mag] temporary root ready; Magisk session handed off"

    fun rewriteNativeLine(line: String, magiskSession: Boolean): String =
        if (magiskSession && line.trim() == KsuPending) MagiskHandedOff else line
}
