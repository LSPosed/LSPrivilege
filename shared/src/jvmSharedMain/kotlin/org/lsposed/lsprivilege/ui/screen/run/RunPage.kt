package org.lsposed.lsprivilege.ui.screen.run

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.PluginRunController
import org.lsposed.lsprivilege.PluginRunPhase
import org.lsposed.lsprivilege.PluginRunReadiness
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.ui.component.material.expressiveTopAppBarColors
import org.lsposed.lsprivilege.shared.generated.resources.*
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Host-owned attack page. Plugin readiness and execution are reported by the plugin panel. */
@Composable
fun RunPage(
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val application = LocalUiCompositionOwner.current
    var controller by remember {
        mutableStateOf(PluginRunController(PluginRunReadiness.Loading, PluginRunPhase.Idle))
    }
    when (LocalUiMode.current) {
        UiMode.Material -> RunPageMaterial(
            controller = controller,
            bottomInnerPadding = bottomInnerPadding,
            onRun = { controller.requestRunIfReady() },
            panel = { application.PluginRunPanel { controller = it } },
        )
        UiMode.Miuix -> RunPageMiuix(
            controller = controller,
            bottomInnerPadding = bottomInnerPadding,
            onRun = { controller.requestRunIfReady() },
            panel = { application.PluginRunPanel { controller = it } },
        )
    }
}

@Composable
internal fun RunPageMaterial(
    controller: PluginRunController,
    bottomInnerPadding: Dp,
    onRun: () -> Unit,
    panel: @Composable () -> Unit,
) {
    val label = stringResource(Res.string.run_state_start)
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    ExpressiveScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(Res.string.run_page_title)) },
                colors = expressiveTopAppBarColors(),
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                scrollBehavior = scroll,
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .padding(horizontal = 16.dp)
                .padding(bottom = bottomInnerPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            ) { panel() }
            Button(
                modifier = Modifier.fillMaxWidth().testTag("run.start"),
                enabled = controller.canRequestRun,
                onClick = onRun,
            ) { Text(label) }
        }
    }
}

@Composable
internal fun RunPageMiuix(
    controller: PluginRunController,
    bottomInnerPadding: Dp,
    onRun: () -> Unit,
    panel: @Composable () -> Unit,
) {
    val label = stringResource(Res.string.run_state_start)
    MiuixScaffold(
        topBar = { MiuixTopAppBar(title = stringResource(Res.string.run_page_title), scrollBehavior = MiuixScrollBehavior()) },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .padding(horizontal = 16.dp)
                .padding(bottom = bottomInnerPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            ) { panel() }
            MiuixButton(
                modifier = Modifier.fillMaxWidth().testTag("run.start"),
                enabled = controller.canRequestRun,
                onClick = onRun,
            ) { MiuixText(label, style = MiuixTheme.textStyles.button) }
        }
    }
}
