package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class ExactMmStructFindRequest(
    val mmStructSlabSize: ULong,
    val config: KernelSnitchConfig,
    val deadlineMillis: Long,
    val runtimeIdentityLabel: String,
)
