package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import java.io.File

data class RuntimeIdentity(val pid: ULong, val startTime: ULong) {
    companion object {
        fun capture(): RuntimeIdentity {
            val fields = runCatching {
                val text = File("/proc/self/stat").readText()
                text.substringBefore(' ').toULong() to text.substringAfterLast(") ").split(' ')[19].toULong()
            }.getOrDefault(0UL to 0UL)
            return RuntimeIdentity(fields.first, fields.second)
        }
    }
}
