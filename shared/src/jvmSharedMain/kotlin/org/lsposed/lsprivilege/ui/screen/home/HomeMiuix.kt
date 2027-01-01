package org.lsposed.lsprivilege.ui.screen.home

import org.lsposed.lsprivilege.ui.icon.Icons as ProjectIcons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.focusRestorer
import org.lsposed.lsprivilege.ui.component.bottombar.*
import org.lsposed.lsprivilege.ui.util.overScrollTopAppBar
import org.lsposed.lsprivilege.ui.util.shouldShowSplitPane
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.PluginAttackUiEntry
import org.lsposed.lsprivilege.domain.privilege.AttackExecutorKind
import org.lsposed.lsprivilege.ui.component.WarningLevel
import org.lsposed.lsprivilege.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.ui.component.miuix.WarningCard
import org.lsposed.lsprivilege.ui.component.statustag.StatusTag
import org.lsposed.lsprivilege.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.ui.theme.isInDarkTheme
import org.lsposed.lsprivilege.domain.update.AppUpdateInfo
import org.lsposed.lsprivilege.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.isDynamicColor
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun HomePagerMiuix(
    state: HomeUiState,
    actions: HomeActions,
    bottomInnerPadding: Dp,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    Scaffold(
        topBar = {
            TopBar(
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
            )
        },
        popupHost = { },
        contentWindowInsets = miuixPageHorizontalInsets()
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .focusRestorer()
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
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
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SupportLinks(
                            onOpenUrl = actions.onOpenUrl,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(bottomInnerPadding))
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentDefinitionCard(definition: PluginAttackUiEntry, onOpenRun: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ArrowPreference(
            title = stringResource(Res.string.home_current_definition),
            summary = buildString {
                appendLine(definition.name.ifBlank { definition.exactRef.extensionId })
                appendLine(definition.pluginName)
                append("${definition.coordinate} · ${definition.versionName}")
            },
            startAction = {
                Icon(
                    ProjectIcons.Filled.Extension.miuix,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                    tint = colorScheme.onBackground,
                )
            },
            onClick = onOpenRun,
        )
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
    val updateDialog = rememberConfirmDialog(onConfirm = { actions.onOpenUrl(newVersion.downloadUrl) })

    AnimatedVisibility(
        visible = state.hasUpdate,
        enter = fadeIn() + expandVertically(),
        exit = shrinkVertically() + fadeOut()
    ) {
        WarningCard(
            message = stringResource(resource = Res.string.new_version_available, "${newVersion.releaseName} (${newVersion.versionCode})"),
            level = WarningLevel.Notice,
            onClick = {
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
        )
    }
}

@Composable
private fun TopBar(
    scrollBehavior: ScrollBehavior,
    backdrop: LayerBackdrop?,
) {
    GlassTopAppBar(
        expandable = !shouldShowSplitPane(),
        titleAlpha = LocalRailTitleAlpha.current,
        centerObstructionStart = LocalRailCenterObstructionStart.current(),
        contentModifier = Modifier.miuixPageTopBarInsets(),
        defaultWindowInsetsPadding = false,
        backdrop = backdrop,
        progressiveBlur = true,
        title = stringResource(Res.string.app_name),
        actions = {},
        scrollBehavior = scrollBehavior,
    )
}

@Composable
private fun SupportLinks(
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val learnMoreUrl = stringResource(Res.string.home_learn_lsprivilege_url)

    Card(modifier = modifier) {
        ArrowPreference(
            title = stringResource(Res.string.home_learn_lsprivilege),
            summary = stringResource(Res.string.home_click_to_learn_lsprivilege),
            startAction = {
                Icon(
                    imageVector = ProjectIcons.AutoMirrored.Filled.MenuBook.miuix,
                    contentDescription = stringResource(Res.string.home_learn_lsprivilege),
                    modifier = Modifier.padding(end = 6.dp),
                    tint = colorScheme.onBackground,
                )
            },
            onClick = { onOpenUrl(learnMoreUrl) },
        )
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
    fun InfoText(
        icon: ImageVector,
        title: String,
        content: String,
        bottomPadding: Dp = 24.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(24.dp),
                tint = colorScheme.onSurface,
            )
            Column {
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.headline1,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = content,
                    style = MiuixTheme.textStyles.body2,
                    color = colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                InfoText(
                    icon = ProjectIcons.Filled.DeveloperBoard.miuix,
                    title = stringResource(Res.string.home_processor),
                    content = systemInfo.processor.ifEmpty { stringResource(Res.string.home_processor_unknown) },
                )
                InfoText(
                    icon = ProjectIcons.Filled.Tag.miuix,
                    title = stringResource(Res.string.home_manager_version),
                    content = systemInfo.appVersion,
                )
                InfoText(
                    icon = ProjectIcons.Filled.DeveloperBoard.miuix,
                    title = stringResource(Res.string.home_kernel),
                    content = systemInfo.kernelVersion,
                )
                InfoText(
                    icon = ProjectIcons.Filled.Smartphone.miuix,
                    title = stringResource(Res.string.home_device_model),
                    content = systemInfo.deviceModel,
                )
                InfoText(
                    icon = ProjectIcons.Filled.Android.miuix,
                    title = stringResource(Res.string.home_android_version),
                    content = systemInfo.androidVersion.ifBlank { stringResource(Res.string.home_processor_unknown) },
                    bottomPadding = 0.dp,
                )
            }
        }
        /* SELinux 与权限状态放同一张卡片（2026-10-18 用户裁定）。
         * 两行都用带默认 insideMargin 的 miuix 组件，padding 与「了解 LSPrivilege」一致。 */
        Card(modifier = Modifier.fillMaxWidth()) {
            top.yukonga.miuix.kmp.basic.BasicComponent(
                title = stringResource(Res.string.home_selinux_status),
                summary = selinuxDisplay,
                startAction = {
                    Icon(
                        imageVector = ProjectIcons.Filled.Security.miuix,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                        tint = colorScheme.onBackground,
                    )
                },
            )
            ArrowPreference(
                title = stringResource(Res.string.home_privilege_status),
                summary = privilegeStatus,
                startAction = {
                    Icon(
                        imageVector = ProjectIcons.Filled.SupervisorAccount.miuix,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                        tint = colorScheme.onBackground,
                    )
                },
                onClick = onOpenPrivilege,
            )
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
    kernelVersion = "6.12.23-android16-5-g123456789000-abogki123456789-4k",
    appVersion = "3.0.0 (30000)",
    deviceModel = "Xiaomi 17 Pro Max",
    fingerprint = "Xiaomi/popsicle/popsicle:16/BQ2A.250705.001-BP2A.250605.031.A3/OS3.0.313.0.WPBCNXM:user/release-keys",
    selinuxStatus = "Enforcing",
    seccompStatus = 2,
    socManufacturer = "Qualcomm",
    socModel = "SM8850",
    androidVersion = "16 (API 36)",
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
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoCard(
                systemInfo = previewSystemInfo.copy(selinuxStatus = selinuxStatus),
                modifier = Modifier.fillMaxWidth(),
            )
            SupportLinks(
                onOpenUrl = {},
                modifier = Modifier.fillMaxWidth(),
            )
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
    latestVersionInfo = AppUpdateInfo(),
    currentAppVersionCode = 10000,
    systemInfo = previewSystemInfo.copy(selinuxStatus = selinuxStatus),
    privilege = previewPrivilegeState,
)
