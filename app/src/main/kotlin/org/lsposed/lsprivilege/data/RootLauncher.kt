package org.lsposed.lsprivilege.data

import java.io.File

/**
 * Root command transport shared by the direct path and the Shizuku
 * UserService. The session plan selects Magisk's own su, APatch's kp, or the
 * generic su wrapper.
 */
internal object RootLauncher {
    private val magisk = File("/debug_ramdisk/magisk")
    private val apatch = File("/system/bin/kp")

    fun command(command: String, plan: SessionPlan): List<String> = when {
        plan.manager == SessionManager.MAGISK && magisk.canExecute() ->
            listOf(magisk.absolutePath, "su", "-c", command)

        plan.manager == SessionManager.APATCH && apatch.canExecute() ->
            listOf(apatch.absolutePath, "-c", command)

        /* Match the manager's own `ksud debug su -g` shell: execute the
         * manager's bundled libksud.so directly, without an extra su hop. */
        plan.manager == SessionManager.KERNELSU && plan.daemon != null ->
            listOf(plan.daemon.absolutePath, "debug", "su", "-g")

        /* Fallback to the manager's global-mount shell. */
        plan.manager == SessionManager.KERNELSU ->
            listOf("su", "-mm", "-c", command)

        else -> listOf("su", "-c", command)
    }

    /** Feed the command into the interactive `ksud debug su -g` shell. */
    fun feed(process: Process, command: String, plan: SessionPlan) {
        if (plan.manager != SessionManager.KERNELSU || plan.daemon == null) return
        process.outputStream.bufferedWriter().use {
            it.write(command)
            it.write("\nexit\n")
        }
    }
}
