package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class MmStructSlabSizeProbeRequest(
    val candidates: StrideCandidates,
    val config: KernelSnitchConfig,
    val perSizeDeadlineMillis: Long,
    val overallDeadlineMillis: Long,
    val runtimeIdentityLabel: String,
)
