package org.lsposed.lsprivilege.data

import java.io.File
import java.util.concurrent.TimeUnit

data class RootProbeResult(
    val rooted: Boolean,
    val detail: String? = null,
)

/**
 * Best-effort post-run root check from the app process. The temporary 4.19
 * Magisk handoff pre-grants the LSPrivilege uid, so `/debug_ramdisk/magisk su`
 * answers without a prompt. Permanent KernelSU/APatch/Magisk roots are probed
 * through their usual `su` / `kp` entry points only after a run.
 */
object RootProbe {
    private const val CommandTimeoutMs = 3000L

    fun probe(): RootProbeResult {
        val magisk = File("/debug_ramdisk/magisk")
        val staged = File("/data/local/tmp/.magisk-w/magisk")
        if (magisk.isFile && staged.isFile) {
            if (runUid(listOf(magisk.absolutePath, "su", "-c", "id -u")) == "0") {
                val version = runCommand(listOf(magisk.absolutePath, "-v"))?.trim().orEmpty()
                val detail = if (version.isEmpty()) {
                    "Magisk userspace (temporary)"
                } else {
                    "Magisk userspace $version (temporary)"
                }
                return RootProbeResult(rooted = true, detail = detail)
            }
        }
        for ((path, label) in listOf(
            "/system/bin/su" to "su",
            "/system/xbin/su" to "su",
            "/system/bin/kp" to "APatch",
        )) {
            if (!File(path).isFile) continue
            if (runUid(listOf(path, "-c", "id -u")) == "0") {
                return RootProbeResult(rooted = true, detail = label)
            }
        }
        return RootProbeResult(rooted = false)
    }

    private fun runUid(command: List<String>): String? =
        runCommand(command)?.trim()?.lineSequence()?.firstOrNull()?.trim()

    private fun runCommand(command: List<String>): String? {
        val process = runCatching {
            ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
                .also { runCatching { it.outputStream.close() } }
        }.getOrNull() ?: return null
        return try {
            if (!process.waitFor(CommandTimeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                null
            } else {
                process.inputStream.bufferedReader().use { it.readText() }
            }
        } catch (_: Exception) {
            runCatching { process.destroyForcibly() }
            null
        }
    }
}
