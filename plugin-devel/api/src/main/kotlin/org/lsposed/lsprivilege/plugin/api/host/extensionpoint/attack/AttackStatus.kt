package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack

data class AttackStatus(
    val kind: AttackStatusKind = AttackStatusKind.Unavailable,
    val title: String? = null,
    val description: String? = null,
)
