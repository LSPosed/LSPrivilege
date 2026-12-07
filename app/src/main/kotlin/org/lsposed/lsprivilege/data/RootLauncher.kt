package org.lsposed.lsprivilege.data

import java.io.File

/**
 * Root command transport shared by the direct path and the Shizuku
 * UserService. Magisk's own su is the non-GKI default; APatch's kp is a
 * supported entry point when no su wrapper exists.
 */
internal object RootLauncher {
    private val magisk = File("/debug_ramdisk/magisk")
    private val apatch = File("/system/bin/kp")

    fun command(command: String, softReboot: Boolean): List<String> {
        if (!softReboot && magisk.canExecute()) {
            return listOf(magisk.absolutePath, "su", "-c", command)
        }
        if (apatch.canExecute()) {
            return listOf(apatch.absolutePath, "-c", command)
        }
        return listOf("su", "-c", command)
    }
}
