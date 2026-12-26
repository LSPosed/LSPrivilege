package org.lsposed.lsprivilege.firstparty.diagnose

class DiagnosePrivateDocument(val displayName: String) {
    val unrequested: Any get() = error("A heading read must not evaluate unrelated fields")
}
