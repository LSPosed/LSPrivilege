package org.lsposed.lsprivilege.firstparty.diagnose

class DiagnosePrivateGroup<T>(val displayName: String, val rows: List<T>) {
    val unrequested: Any get() = error("A heading read must not evaluate unrelated fields")
}
