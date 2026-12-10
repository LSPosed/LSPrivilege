package org.lsposed.lsprivilege.data

import java.io.File

/** The one shell invocation shared by the direct root path and the Shizuku service. */
internal object PostProcessCommand {
    fun build(
        plan: SessionPlan,
        home: File,
        script: File,
        force: Boolean,
        apply: Boolean,
    ): String {
        val managerEnv = if (plan.softRebootCli.isEmpty()) {
            ""
        } else {
            "MANAGER=${plan.manager.label} SOFT_REBOOT='${plan.softRebootCli}' "
        }
        return "LSPRIVILEGE_HOME='${home.absolutePath}' MODE=${plan.postProcessMode} " +
            managerEnv +
            "FORCE=${if (force) 1 else 0} APPLY=${if (apply) 1 else 0} " +
            "sh '${script.absolutePath}'"
    }
}
