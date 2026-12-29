package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.File

class PluginNativeInput(val directory: String, val module: String, val files: Set<File>) {
    companion object {
        fun isLibrary(name: String): Boolean = name.endsWith(".so") || name.contains(".so.") ||
            name.endsWith(".dylib") || name.endsWith(".dll")
    }
}
