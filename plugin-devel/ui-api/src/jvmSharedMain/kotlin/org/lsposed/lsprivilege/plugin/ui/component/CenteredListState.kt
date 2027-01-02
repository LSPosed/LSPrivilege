package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode

/** Centered empty/loading state used by browsable lists, following KernelSU's repository page. */
@Composable
fun CenteredListState(message: String, loading: Boolean, modifier: Modifier = Modifier, detail: String? = null) {
    Box(modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (LocalUiMode.current) {
                UiMode.Material -> {
                    if (loading) androidx.compose.material3.CircularProgressIndicator()
                    androidx.compose.material3.Text(message, textAlign = TextAlign.Center,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                    detail?.let { androidx.compose.material3.Text(it, textAlign = TextAlign.Center,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                UiMode.Miuix -> {
                    if (loading) top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator()
                    top.yukonga.miuix.kmp.basic.Text(message, textAlign = TextAlign.Center, fontSize = 16.sp,
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    detail?.let { top.yukonga.miuix.kmp.basic.Text(it, textAlign = TextAlign.Center, fontSize = 12.sp,
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary) }
                }
            }
        }
    }
}
