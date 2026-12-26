package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class MmStructSlabSizeProbeReport(
    val status: String,
    val mmStructSlabSize: ULong?,
    val validationAddress: ULong?,
    val canonicalValidationAddress: ULong?,
    val ownerPid: ULong,
    val ownerProcessStartTime: ULong,
    val addressScope: String,
    val runtimeIdentityLabel: String,
    val elapsedNanos: ULong,
    val attempts: List<SlabSizeAttemptReport>,
    val matchingCandidates: List<ULong>,
)
