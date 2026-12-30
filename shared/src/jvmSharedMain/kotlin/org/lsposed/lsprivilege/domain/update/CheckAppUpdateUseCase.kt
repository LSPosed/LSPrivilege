package org.lsposed.lsprivilege.domain.update

/** Checks the configured application update source through a transport-neutral port. */
class CheckAppUpdateUseCase(
    private val port: AppUpdatePort,
) {
    /** @return Latest release information and the outcome of checking its applicability. */
    suspend operator fun invoke(): AppUpdateInfo = port.check()
}
