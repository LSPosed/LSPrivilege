package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import kotlinx.serialization.Serializable

@Serializable
data class StrideCandidates(
    val preferSysfs: Boolean,
    val explicitCandidates: List<ULong>,
    val stepWindow: StepCandidateWindow?,
)
