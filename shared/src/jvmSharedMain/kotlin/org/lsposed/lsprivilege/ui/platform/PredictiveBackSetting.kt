package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.compose.runtime.Composable

@Composable
internal expect fun rememberPredictiveBackSettingApplier(): ((Boolean) -> Unit)?
