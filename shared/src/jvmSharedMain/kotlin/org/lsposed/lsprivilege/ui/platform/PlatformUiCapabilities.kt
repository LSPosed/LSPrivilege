package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

internal expect object PlatformUiCapabilities {
    val supportsBlurEffects: Boolean
    val supportsPredictiveBack: Boolean
}
