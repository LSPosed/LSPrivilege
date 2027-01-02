package org.lsposed.lsprivilege.plugin.ui.component


import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.plugin.ui.resources.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode

data class PluginInformationField(val label: String, val value: String)

@Composable
fun PluginInformationGroup(title: String, fields: List<PluginInformationField>) {
    PluginInformationGroup(title) {
        fields.forEach { field ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PluginInformationText(field.label, secondary = true)
                SelectionContainer { PluginInformationText(field.value) }
            }
        }
    }
}

@Composable
fun PluginInformationGroup(title: String, rows: (@Composable () -> Unit)? = null, content: (@Composable () -> Unit)? = null) {
    when (LocalUiMode.current) {
        UiMode.Material -> org.lsposed.lsprivilege.plugin.ui.component.material.PluginInformationGroupMaterial(title, rows, content)
        UiMode.Miuix -> org.lsposed.lsprivilege.plugin.ui.component.miuix.PluginInformationGroupMiuix(title, rows, content)
    }
}

/** Text in a mixed group uses the same inset as a native list row. */
@Composable
fun PluginInformationContent(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        content()
    }
}

/** Native rows own their content insets; this surface only groups and clips them. */
@Composable
fun PluginInformationRows(content: @Composable () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Material -> org.lsposed.lsprivilege.plugin.ui.component.material.TonalCard(Modifier.fillMaxWidth()) { content() }
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Card(Modifier.fillMaxWidth()) { content() }
    }
}

/** Heading inside an object card, using the same hierarchy as the plugin list. */
@Composable
fun PluginInformationTitle(text: String) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.Text(text,
            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Text(text,
            style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body1,
            fontWeight = androidx.compose.ui.text.font.FontWeight(550))
    }
}

@Composable
fun PluginInformationText(text: String, secondary: Boolean = false) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.Text(
            text, style = if (secondary) androidx.compose.material3.MaterialTheme.typography.bodySmall
                else androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = if (secondary) androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                else androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Text(
            text, style = if (secondary) top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body2
                else top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body1,
            color = if (secondary) top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary
                else top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun PluginInformationDisclosure(title: String, modifier: Modifier = Modifier, inGroup: Boolean = false, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val state = stringResource(if (expanded) Res.string.plugin_details_expanded else Res.string.plugin_details_collapsed)
        val action = stringResource(if (expanded) Res.string.plugin_details_collapse else Res.string.plugin_details_expand)
        when (LocalUiMode.current) {
            UiMode.Material -> androidx.compose.material3.TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.semantics { stateDescription = state },
                contentPadding = PaddingValues(horizontal = if (inGroup) 0.dp else 16.dp, vertical = 8.dp),
            ) { androidx.compose.material3.Text("$title · $action") }
            UiMode.Miuix -> top.yukonga.miuix.kmp.basic.TextButton(
                text = "$title · $action",
                onClick = { expanded = !expanded },
                modifier = Modifier.semantics { stateDescription = state },
                minHeight = 48.dp,
                insideMargin = PaddingValues(horizontal = if (inGroup) 0.dp else 16.dp, vertical = 8.dp),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    textColor = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.primary,
                ),
            )
        }
        if (expanded) content()
    }
}

/** Native preference groups: segmented Material rows, joined Miuix rows or separate object cards. */
@Composable
fun PluginPreferenceGroup(
    title: String = "",
    objects: Boolean = false,
    rows: List<@Composable () -> Unit>,
) {
    if (rows.isEmpty()) return
    when (LocalUiMode.current) {
        UiMode.Material -> org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedColumn(title = title, content = rows)
        UiMode.Miuix -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title.isNotEmpty()) top.yukonga.miuix.kmp.basic.Text(title,
                modifier = Modifier.padding(horizontal = 16.dp),
                style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.subtitle,
                color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onBackgroundVariant)
            if (objects) rows.forEach { row ->
                top.yukonga.miuix.kmp.basic.Card(Modifier.fillMaxWidth()) { row() }
            } else top.yukonga.miuix.kmp.basic.Card(Modifier.fillMaxWidth()) { rows.forEach { it() } }
        }
    }
}

@Composable
fun PluginInformationRow(label: String, value: String) {
    when (LocalUiMode.current) {
        UiMode.Material -> org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedListItem(
            headlineContent = { androidx.compose.material3.Text(label) },
            supportingContent = { SelectionContainer { androidx.compose.material3.Text(value) } },
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.BasicComponent {
            top.yukonga.miuix.kmp.basic.Text(label, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body1)
            SelectionContainer {
                top.yukonga.miuix.kmp.basic.Text(value, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body2,
                    color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

/** Non-row content inside a native preference group, without nesting another card. */
@Composable
fun PluginPreferenceContent(content: @Composable () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Material -> org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedItemContainer {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
        UiMode.Miuix -> Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
fun DownloadProgress(progress: Float?) {
    when (LocalUiMode.current) {
        UiMode.Material -> if (progress == null) androidx.compose.material3.CircularProgressIndicator()
            else androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        UiMode.Miuix -> if (progress == null) top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator()
            else top.yukonga.miuix.kmp.basic.LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth())
    }
}
