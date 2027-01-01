package org.lsposed.lsprivilege.ui.screen.home

import org.lsposed.lsprivilege.ui.icon.Icons as ProjectIcons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.PluginAttackUiEntry
import org.lsposed.lsprivilege.domain.privilege.AttackExecutorKind
import org.lsposed.lsprivilege.ui.component.WarningLevel
import org.lsposed.lsprivilege.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.ui.LocalMainPagerState
import org.lsposed.lsprivilege.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.ui.component.material.SegmentedColumn
import org.lsposed.lsprivilege.ui.component.material.SegmentedListItem
import org.lsposed.lsprivilege.ui.component.material.TonalCard
import org.lsposed.lsprivilege.ui.component.material.expressiveTopAppBarColors
import org.lsposed.lsprivilege.ui.component.statustag.StatusTag

@Composable
fun HomePagerMaterial(
    state: HomeUiState,
    actions: HomeActions,
    bottomInnerPadding: Dp,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    ExpressiveScaffold(
        topBar = { TopBar(scrollBehavior = scrollBehavior) },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            HomeRunStatusCard(state.run, actions.onOpenRun)
            state.run.definition?.let { definition ->
                CurrentDefinitionCard(definition, actions.onOpenRun)
            }
            if (state.checkUpdateEnabled) {
                UpdateCard(state = state, actions = actions)
            }
            if (state.isPrBuild) {
                WarningCard(stringResource(resource = Res.string.home_pr_build_warning), level = WarningLevel.Notice)
            }
            InfoCard(
                systemInfo = state.systemInfo,
                privilege = state.privilege,
                onOpenPrivilege = actions.onOpenPrivilege,
            )
            SupportLinks(onOpenUrl = actions.onOpenUrl)
            Spacer(Modifier.height(bottomInnerPadding))
        }
    }
}

@Composable
private fun CurrentDefinitionCard(definition: PluginAttackUiEntry, onOpenRun: () -> Unit) {
    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
        item {
            SegmentedListItem(
                onClick = onOpenRun,
                headlineContent = { Text(stringResource(Res.string.home_current_definition)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            definition.name.ifBlank { definition.exactRef.extensionId },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(definition.pluginName)
                        Text("${definition.coordinate} · ${definition.versionName}")
                    }
                },
                leadingContent = { Icon(ProjectIcons.Filled.Extension.material, contentDescription = null) },
                trailingContent = {
                    Icon(ProjectIcons.AutoMirrored.Filled.KeyboardArrowRight.material, contentDescription = null)
                },
            )
        }
    }
}

@Composable
private fun UpdateCard(
    state: HomeUiState,
    actions: HomeActions,
) {
    val newVersion = state.latestVersionInfo
    val title = stringResource(resource = Res.string.app_changelog)
    val updateText = stringResource(resource = Res.string.app_update)

    AnimatedVisibility(
        visible = state.hasUpdate,
        enter = fadeIn() + expandVertically(),
        exit = shrinkVertically() + fadeOut()
    ) {
        val updateDialog = rememberConfirmDialog(onConfirm = { actions.onOpenUrl(newVersion.downloadUrl) })
        WarningCard(
            message = stringResource(resource = Res.string.new_version_available, "${newVersion.releaseName} (${newVersion.versionCode})"),
            level = WarningLevel.Notice
        ) {
            if (newVersion.changelog.isEmpty()) {
                actions.onOpenUrl(newVersion.downloadUrl)
            } else {
                updateDialog.showConfirm(
                    title = title,
                    content = newVersion.changelog,
                    markdown = true,
                    confirm = updateText
                )
            }
        }
    }
}

@Composable
private fun TopBar(
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    LargeFlexibleTopAppBar(
        title = { Text(stringResource(Res.string.app_name)) },
        actions = {},
        colors = expressiveTopAppBarColors(),
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        scrollBehavior = scrollBehavior
    )
}

/**
 * Renders a semantic error or notice card and optionally overrides only its container role.
 *
 * @param message Localized card message.
 * @param level Semantic level used when [containerColorOverride] is absent.
 * @param containerColorOverride Theme role reserved for a presentation-only exception. Its content
 * color is resolved by [contentColorFor], so `surfaceContainerHigh` pairs with `onSurface`.
 * @param onClick Optional whole-card action; a null action keeps the card non-clickable. It remains
 * the final parameter so existing trailing-lambda call sites retain their action semantics.
 * @return Unit after emitting the card into the current composition.
 * @note Requires an active [MaterialTheme]. It performs no I/O and introduces no fallback action.
 * Stage: V0.4b visual correction.
 */
@Composable
private fun WarningCard(
    message: String,
    level: WarningLevel = WarningLevel.Error,
    containerColorOverride: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    val semanticContainerColor = when (level) {
        WarningLevel.Error -> MaterialTheme.colorScheme.errorContainer
        WarningLevel.Notice -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val containerColor = containerColorOverride ?: semanticContainerColor
    val content = @Composable {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.contentColorFor(containerColor)
            )
        }
    }
    if (onClick != null) {
        TonalCard(containerColor = containerColor, onClick = onClick, content = content)
    } else {
        TonalCard(containerColor = containerColor, content = content)
    }
}

@Composable
private fun SupportLinks(
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val learnMoreUrl = stringResource(Res.string.home_learn_lsprivilege_url)

    SegmentedColumn(modifier = modifier.fillMaxWidth()) {
        item {
            SegmentedListItem(
                onClick = { onOpenUrl(learnMoreUrl) },
                headlineContent = { Text(stringResource(Res.string.home_learn_lsprivilege)) },
                supportingContent = { Text(stringResource(Res.string.home_click_to_learn_lsprivilege)) },
                leadingContent = {
                    Icon(ProjectIcons.AutoMirrored.Filled.MenuBook.material, stringResource(Res.string.home_learn_lsprivilege))
                },
                trailingContent = { Icon(ProjectIcons.AutoMirrored.Filled.KeyboardArrowRight.material, null) },
            )
        }
    }
}

@Composable
private fun InfoCard(
    systemInfo: SystemInfo,
    privilege: PrivilegeUiState = previewPrivilegeState,
    onOpenPrivilege: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    @Composable
    fun InfoCardItem(
        icon: ImageVector,
        label: String,
        content: String,
        modifier: Modifier = Modifier,
    ) {
        SegmentedListItem(
            modifier = modifier,
            headlineContent = { Text(text = label, style = MaterialTheme.typography.bodyLarge) },
            leadingContent = { Icon(imageVector = icon, contentDescription = label) },
            supportingContent = {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
    }

    val selinuxDisplay = when (systemInfo.selinuxStatus) {
        "Enforcing" -> stringResource(Res.string.selinux_status_enforcing)
        "Permissive" -> stringResource(Res.string.selinux_status_permissive)
        "Disabled" -> stringResource(Res.string.selinux_status_disabled)
        else -> stringResource(Res.string.selinux_status_unknown)
    }
    val privilegeStatus = stringResource(
        Res.string.privilege_subtitle_format,
        privilege.displayedLabel,
        privilege.displayedUid,
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                InfoCardItem(
                    icon = ProjectIcons.Filled.DeveloperBoard.material,
                    label = stringResource(Res.string.home_processor),
                    content = systemInfo.processor.ifEmpty { stringResource(Res.string.home_processor_unknown) },
                )
            }
            item {
                InfoCardItem(
                    icon = ProjectIcons.Filled.Tag.material,
                    label = stringResource(Res.string.home_manager_version),
                    content = systemInfo.appVersion,
                )
            }
            item {
                InfoCardItem(
                    icon = ProjectIcons.Filled.DeveloperBoard.material,
                    label = stringResource(Res.string.home_kernel),
                    content = systemInfo.kernelVersion,
                )
            }
            item {
                InfoCardItem(
                    icon = ProjectIcons.Filled.Smartphone.material,
                    label = stringResource(Res.string.home_device_model),
                    content = systemInfo.deviceModel,
                )
            }
            item {
                InfoCardItem(
                    icon = ProjectIcons.Filled.Android.material,
                    label = stringResource(Res.string.home_android_version),
                    content = systemInfo.androidVersion.ifBlank { stringResource(Res.string.home_processor_unknown) },
                )
            }
        }
        SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                InfoCardItem(
                    icon = ProjectIcons.Filled.Security.material,
                    label = stringResource(Res.string.home_selinux_status),
                    content = selinuxDisplay,
                )
            }
            item {
                /* 权限状态改成可点行：右侧箭头进子菜单（2026-10-18 用户裁定）。 */
                SegmentedListItem(
                    onClick = onOpenPrivilege,
                    leadingContent = { Icon(ProjectIcons.Filled.SupervisorAccount.material, contentDescription = null) },
                    headlineContent = { Text(stringResource(Res.string.home_privilege_status)) },
                    supportingContent = { Text(privilegeStatus) },
                    trailingContent = { Icon(ProjectIcons.AutoMirrored.Filled.KeyboardArrowRight.material, contentDescription = null) },
                )
            }
        }
    }
}

@Preview(name = "Backend Ready")
@Composable
private fun StatusCardReadyPreview() {
}

@Preview(name = "Backend Not Ready")
@Composable
private fun StatusCardNotReadyPreview() {
}

private val previewSystemInfo = SystemInfo(
    kernelVersion = "6.1.0-android14-0-g123456789000-ab12345678",
    appVersion = "3.0.0 (30000)",
    deviceModel = "Google Pixel 6 Pro",
    fingerprint = "google/raven/raven:14/AP1A.240305.019:user/release-keys",
    selinuxStatus = "Enforcing",
    seccompStatus = 2,
    socManufacturer = "Google",
    socModel = "Tensor",
    androidVersion = "14 (API 34)",
)

private val previewPrivilegeState = PrivilegeUiState(
    selectedExecutor = AttackExecutorKind.APP,
    displayedExecutor = AttackExecutorKind.APP,
    appUid = 10231,
    shizukuAvailable = false,
    shizukuGranted = false,
)

private val previewUriHandler = object : UriHandler {
    override fun openUri(uri: String) {}
}

@Composable
private fun HomeScreenPreviewContent(
    selinuxStatus: String = "Enforcing",
) {
    CompositionLocalProvider(LocalUriHandler provides previewUriHandler) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            InfoCard(previewSystemInfo.copy(selinuxStatus = selinuxStatus))
            SupportLinks(onOpenUrl = {})
        }
    }
}

@Preview(name = "Home Ready", showBackground = true)
@Composable
private fun HomeScreenReadyPreview() {
    HomeScreenPreviewContent()
}

@Preview(name = "Home Not Ready", showBackground = true)
@Composable
private fun HomeScreenNotReadyPreview() {
    HomeScreenPreviewContent()
}

@Preview(name = "Home Permissive", showBackground = true)
@Composable
private fun HomeScreenPermissivePreview() {
    HomeScreenPreviewContent(selinuxStatus = "Permissive")
}

private fun previewHomeScreenState(
    selinuxStatus: String = "Enforcing",
) = HomeUiState(
    isPrBuild = false,
    checkUpdateEnabled = false,
    latestVersionInfo = org.lsposed.lsprivilege.domain.update.AppUpdateInfo(),
    currentAppVersionCode = 10000,
    systemInfo = previewSystemInfo.copy(selinuxStatus = selinuxStatus),
    privilege = previewPrivilegeState,
)
