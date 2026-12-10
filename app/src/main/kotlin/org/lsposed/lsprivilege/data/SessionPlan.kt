package org.lsposed.lsprivilege.data

import java.io.File

/**
 * The manager family that owns one session. The kernel family selects the
 * route: non-GKI kernels bootstrap Magisk, GKI kernels use the selected
 * KernelSU/APatch daemon. A retained package preference never changes the
 * route.
 */
internal enum class SessionManager(val label: String) {
    MAGISK("magisk"),
    KERNELSU("kernelsu"),
    APATCH("apatch"),
}

/** One place that answers "which session is this?" for both transports. */
internal data class SessionPlan(
    val nonGki: Boolean,
    val manager: SessionManager,
    val daemon: File?,
    val selectedPackage: String?,
) {
    val magiskSession: Boolean get() = manager == SessionManager.MAGISK

    /** App-log prefix for the manager that actually owns the session. */
    val logTag: String
        get() = when (manager) {
            SessionManager.MAGISK -> "[mag]"
            SessionManager.KERNELSU -> "[ksu]"
            SessionManager.APATCH -> "[apd]"
        }

    /** Native `--manager-package`: Magisk on non-GKI, the selection otherwise. */
    val nativeManagerPackage: String?
        get() = if (magiskSession) {
            ManagerScanner.MAGISK_PACKAGE
        } else {
            selectedPackage?.takeIf { it.isNotEmpty() }
        }

    /** `post-process.sh` route: the Magisk script path or the GKI soft reboot. */
    val postProcessMode: String
        get() = if (nonGki) "magisk" else "gki"

    /** GKI manager CLI for the script; empty on the Magisk route. */
    val softRebootCli: String
        get() = when (manager) {
            SessionManager.MAGISK -> ""
            SessionManager.KERNELSU -> "/data/adb/ksud"
            SessionManager.APATCH -> "/data/adb/apd"
        }
}

internal object SessionPlanner {
    fun plan(kernelRelease: String, selectedPackage: String?, daemon: File?): SessionPlan {
        val nonGki = ManagerScanner.isNonGki(kernelRelease)
        if (nonGki) {
            return SessionPlan(
                nonGki = true,
                manager = SessionManager.MAGISK,
                daemon = null,
                selectedPackage = selectedPackage,
            )
        }
        val manager = if (ManagerScanner.isApatch(daemon)) {
            SessionManager.APATCH
        } else {
            SessionManager.KERNELSU
        }
        return SessionPlan(
            nonGki = false,
            manager = manager,
            daemon = daemon,
            selectedPackage = selectedPackage,
        )
    }
}
