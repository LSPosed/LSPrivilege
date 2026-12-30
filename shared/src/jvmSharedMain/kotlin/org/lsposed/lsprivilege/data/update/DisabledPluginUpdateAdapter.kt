package org.lsposed.lsprivilege.data.update

import org.lsposed.lsprivilege.domain.update.PluginUpdatePort
import org.lsposed.lsprivilege.domain.update.PluginUpdateStatus

internal class DisabledPluginUpdateAdapter : PluginUpdatePort {
    // TODO: Use the existing catalog and exact candidate checks when networking resumes.
    override suspend fun check(installedKey: String): PluginUpdateStatus = PluginUpdateStatus.NO_UPDATE
}
