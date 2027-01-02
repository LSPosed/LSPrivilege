package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

internal actual object PlatformUiCapabilities {
    actual val supportsBlurEffects: Boolean
        get() = isRuntimeShaderSupported()

    actual val supportsPredictiveBack: Boolean = false
}
