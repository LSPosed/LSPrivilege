package org.lsposed.lsprivilege.plugin.host.osgi

internal data class StandardBindingDiagnostic(val code: String, val subject: String, val detail: String) {
    override fun toString() = "$code: $subject: $detail"
}
