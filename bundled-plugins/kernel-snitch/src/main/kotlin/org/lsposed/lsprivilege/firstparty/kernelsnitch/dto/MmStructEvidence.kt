package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class MmStructEvidence(
    val nativeStatus: String,
    val terminalStage: String,
    val cleanupComplete: Boolean,
    val systemErrno: Int,
    val collisionsFound: Int,
    val attemptedAddresses: ULong,
    val futexTableSize: ULong,
)
