package org.lsposed.lsprivilege.plugin.ui.platform

import androidx.compose.runtime.Composable

/** Returns the platform-localized affirmative dialog label. */
@Composable
expect fun platformOkText(): String

/** Returns the platform-localized cancel dialog label. */
@Composable
expect fun platformCancelText(): String
