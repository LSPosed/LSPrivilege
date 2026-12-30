package org.lsposed.lsprivilege.data.update

import org.lsposed.lsprivilege.domain.update.AppUpdateInfo
import org.lsposed.lsprivilege.domain.update.AppUpdatePort
import org.lsposed.lsprivilege.domain.update.AppUpdateStatus

/** Temporary no-update policy while remote release lookup is deferred. */
class DisabledAppUpdateAdapter : AppUpdatePort {
    // TODO: Connect the approved release source and version/asset identity checks when networking resumes.
    override suspend fun check(): AppUpdateInfo = AppUpdateInfo(status = AppUpdateStatus.NO_UPDATE)
}
