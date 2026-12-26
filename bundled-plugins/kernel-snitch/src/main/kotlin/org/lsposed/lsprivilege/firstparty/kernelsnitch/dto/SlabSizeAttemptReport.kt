package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class SlabSizeAttemptReport(
    val candidate: ULong,
    val source: String,
    val status: String,
    val validationAddress: ULong?,
    val canonicalValidationAddress: ULong?,
    val elapsedNanos: ULong,
    val evidence: MmStructEvidence?,
)
