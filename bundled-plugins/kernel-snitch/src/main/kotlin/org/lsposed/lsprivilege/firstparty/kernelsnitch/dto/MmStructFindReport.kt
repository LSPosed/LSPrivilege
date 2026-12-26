package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class MmStructFindReport(
    val status: String,
    val address: ULong?,
    val canonicalAddress: ULong?,
    val mmStructSlabSize: ULong,
    val ownerPid: ULong,
    val ownerProcessStartTime: ULong,
    val addressScope: String,
    val runtimeIdentityLabel: String,
    val elapsedNanos: ULong,
    val evidence: MmStructEvidence,
)
