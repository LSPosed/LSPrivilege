package org.lsposed.lsprivilege.ui.platform

import androidx.compose.runtime.Composable

/** Remembers the platform's short user-notification surface. */
@Composable
expect fun rememberPlatformMessage(): (String) -> Unit
