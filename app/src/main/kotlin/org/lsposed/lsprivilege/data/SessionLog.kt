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
    private val Ansi = Regex("\u001B\\[[0-9;]*[A-Za-z]")

    fun rewriteNativeLine(line: String, magiskSession: Boolean): String {
        val normalized = line.replace(Ansi, "").trim()
        return if (magiskSession && normalized == KsuPending) MagiskHandedOff else line
    }
}
