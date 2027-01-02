package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.component.material.TonalCard

/** Catalog summary layout adapted from KernelSU's ModuleRepoMaterial/ModuleRepoMiuix. */
@Composable
fun CatalogItemCard(
    title: String,
    metadata: List<String>,
    description: String = "",
    footer: String = "",
    onClick: () -> Unit,
) {
    when (LocalUiMode.current) {
        UiMode.Material -> TonalCard(Modifier.fillMaxWidth(), onClick = onClick) {
            Column(Modifier.fillMaxWidth().padding(16.dp, 14.dp, 16.dp, 10.dp)) {
                androidx.compose.material3.Text(title,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                metadata.forEach {
                    androidx.compose.material3.Text(it,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (description.isNotBlank()) androidx.compose.material3.Text(description,
                    modifier = Modifier.padding(top = 8.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                if (footer.isNotBlank()) androidx.compose.material3.Text(footer,
                    modifier = Modifier.padding(top = 12.dp),
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Card(
            modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp),
            showIndication = true, onClick = onClick,
        ) {
            Column {
                top.yukonga.miuix.kmp.basic.Text(title, fontSize = 17.sp, fontWeight = FontWeight(550),
                    color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface)
                metadata.forEach {
                    top.yukonga.miuix.kmp.basic.Text(it, fontSize = 12.sp,
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
                if (description.isNotBlank()) top.yukonga.miuix.kmp.basic.Text(description,
                    modifier = Modifier.padding(top = 8.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    fontSize = 14.sp, color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary)
                if (footer.isNotBlank()) top.yukonga.miuix.kmp.basic.Text(footer,
                    modifier = Modifier.padding(top = 12.dp), fontSize = 12.sp,
                    color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}
