package org.lsposed.lsprivilege.ui.platform

internal expect object PlatformUiCapabilities {
    val supportsBlurEffects: Boolean
    val supportsPredictiveBack: Boolean
}
