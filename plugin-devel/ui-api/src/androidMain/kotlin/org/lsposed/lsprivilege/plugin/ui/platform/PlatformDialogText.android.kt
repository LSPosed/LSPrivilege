package org.lsposed.lsprivilege.plugin.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun platformOkText(): String = LocalContext.current.getString(android.R.string.ok)

@Composable
actual fun platformCancelText(): String = LocalContext.current.getString(android.R.string.cancel)
