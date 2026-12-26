package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class StepCandidateWindow(
    val seedBytes: ULong,
    val seedSource: String,
    val stepBytes: ULong,
    val lowerSteps: Int,
    val upperSteps: Int,
)
