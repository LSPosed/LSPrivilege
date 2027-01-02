package org.lsposed.lsprivilege.ui.screen.about

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.dropUnlessResumed
import org.lsposed.lsprivilege.AppBuildInfo
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.LocalAppBuildInfo
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator

/** One renderer-neutral external link shown in the About page. */
data class AboutLinkUiState(
    val title: String,
    val summary: String,
    val url: String,
)

/** One ordered About-page section shared by both appearance renderers. */
data class AboutSectionUiState(
    val title: String,
    val links: List<AboutLinkUiState>,
)

/** Shared About-page content; renderers own layout only. */
data class AboutUiState(
    val versionLabel: String,
    val sections: List<AboutSectionUiState>,
    val openSourceInfo: String,
)

/** Shared About-page actions. */
data class AboutActions(
    val onBack: () -> Unit,
    val onOpenUrl: (String) -> Unit,
)

/** About-page binding that constructs content and actions once before the appearance branch. */
@Composable
fun AboutScreen() {
    val navigator = LocalNavigator.current
    val uriHandler = LocalUriHandler.current
    val state = defaultAboutUiState(LocalAppBuildInfo.current)
    val actions = AboutActions(
        onBack = dropUnlessResumed { navigator.pop() },
        onOpenUrl = uriHandler::openUri,
    )
    when (LocalUiMode.current) {
        UiMode.Miuix -> AboutScreenMiuix(state, actions)
        UiMode.Material -> AboutScreenMaterial(state, actions)
    }
}

/** @return Localized About-page content with one authoritative ordered URL list. */
@Composable
internal fun defaultAboutUiState(buildInfo: AppBuildInfo): AboutUiState = AboutUiState(
    versionLabel = "${buildInfo.versionName} (${buildInfo.versionCode})",
    sections = listOf(
        AboutSectionUiState(
            title = stringResource(Res.string.about_project),
            links = listOf(
                AboutLinkUiState(
                    stringResource(Res.string.about_source_code),
                    "github.com/LSPosed/LSPrivilege",
                    "https://github.com/LSPosed/LSPrivilege",
                ),
            ),
        ),
        AboutSectionUiState(
            title = stringResource(Res.string.about_origins),
            links = listOf(
                AboutLinkUiState(
                    "CyberMeowfia",
                    "github.com/NebuSec/CyberMeowfia",
                    "https://github.com/NebuSec/CyberMeowfia",
                ),
                AboutLinkUiState(
                    "OnePlus adaptation by JoinChang",
                    "github.com/JoinChang",
                    "https://github.com/JoinChang",
                ),
                AboutLinkUiState(
                    "CVE-2026-43499-popsicle",
                    "github.com/x-spy/CVE-2026-43499-popsicle",
                    "https://github.com/x-spy/CVE-2026-43499-popsicle",
                ),
            ),
        ),
        AboutSectionUiState(
            title = stringResource(Res.string.about_open_source),
            links = listOf(
                AboutLinkUiState(
                    "Apache License 2.0",
                    "github.com/LSPosed/LSPrivilege/LICENSE",
                    "https://github.com/LSPosed/LSPrivilege/blob/main/LICENSE",
                ),
                AboutLinkUiState(
                    "miuix",
                    "github.com/compose-miuix-ui/miuix",
                    "https://github.com/compose-miuix-ui/miuix",
                ),
                AboutLinkUiState(
                    "Shizuku",
                    "github.com/RikkaApps/Shizuku",
                    "https://github.com/RikkaApps/Shizuku",
                ),
                AboutLinkUiState(
                    "Typesafe Config",
                    "github.com/lightbend/config",
                    "https://github.com/lightbend/config",
                ),
                AboutLinkUiState(
                    "Apache Commons Compress",
                    "commons.apache.org/proper/commons-compress",
                    "https://commons.apache.org/proper/commons-compress/",
                ),
            ),
        ),
    ),
    openSourceInfo = stringResource(Res.string.opensource_info),
)
