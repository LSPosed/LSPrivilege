package org.lsposed.lsprivilege.data.update

import org.lsposed.lsprivilege.domain.update.AppUpdateInfo
import org.lsposed.lsprivilege.domain.update.AppUpdatePort

/** Explicit data adapter used while remote release lookup is not connected. */
class DisabledAppUpdateAdapter : AppUpdatePort {
    /** @return Empty update data without network or filesystem access. */
    override suspend fun check(): AppUpdateInfo = AppUpdateInfo()
}
