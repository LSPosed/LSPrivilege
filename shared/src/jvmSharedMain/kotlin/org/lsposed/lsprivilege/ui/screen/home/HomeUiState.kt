package org.lsposed.lsprivilege.ui.screen.home

import androidx.compose.runtime.Immutable
import org.lsposed.lsprivilege.PluginAttackUiEntry
import org.lsposed.lsprivilege.domain.privilege.AttackExecutorKind
import org.lsposed.lsprivilege.domain.update.AppUpdateInfo

/** Renderer-neutral executor facts shared by the home summary and privilege dialog. */
@Immutable
data class PrivilegeUiState(
    val selectedExecutor: AttackExecutorKind,
    val displayedExecutor: AttackExecutorKind,
    val appUid: Int,
    val shizukuAvailable: Boolean,
    val shizukuGranted: Boolean,
) {
    /** @return Stable executor label consumed by existing localized format resources. */
    val displayedLabel: String
        get() = if (displayedExecutor == AttackExecutorKind.SHIZUKU) "shizuku" else "app"

    /** @return Persisted executor label used by the semantic dialog selection marker. */
    val selectedLabel: String
        get() = if (selectedExecutor == AttackExecutorKind.SHIZUKU) "shizuku" else "app"

    /** @return Linux uid displayed for the currently usable compact-summary executor. */
    val displayedUid: Int
        get() = if (displayedExecutor == AttackExecutorKind.SHIZUKU) 2000 else appUid
}

/** Renderer-neutral home-page state shared by Material and Miuix implementations. */
@Immutable
data class HomeUiState(
    val isPrBuild: Boolean,
    val checkUpdateEnabled: Boolean,
    val latestVersionInfo: AppUpdateInfo,
    val currentAppVersionCode: Long,
    val systemInfo: SystemInfo,
    val privilege: PrivilegeUiState,
    val run: HomeRunUiState = HomeRunUiState(),
) {
    /** @return True when the update source reports a newer application build. */
    val hasUpdate: Boolean
        get() = latestVersionInfo.versionCode > currentAppVersionCode
}

/** Renderer callbacks that remain external to the immutable home state. */
@Immutable
data class HomeActions(
    val onOpenUrl: (String) -> Unit,
    val onOpenPrivilege: () -> Unit,
    val onOpenRun: () -> Unit = {},
)

@Immutable
data class HomeRunUiState(
    val kind: HomeRunStatusKind = HomeRunStatusKind.Unknown,
    val title: String? = null,
    val description: String? = null,
    val selectionError: String? = null,
    val definition: PluginAttackUiEntry? = null,
)

enum class HomeRunStatusKind {
    Loading,
    NoAttackSelected,
    UiProfileRequired,
    NeedsSelection,
    Unavailable,
    Unknown,
    Supported,
    Unsupported,
    MissingConfiguration,
}
