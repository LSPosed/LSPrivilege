package org.lsposed.lsprivilege.firstparty.kernelsnitch

import kotlinx.serialization.Serializable

@Serializable
data class KernelSnitchConfig(
    val mmSlabOrder: Int,
    val threadCount: Int,
    val collisionCount: Int,
    val waiterCount: Int,
    val pinCpu: Int,
    val possibleCpuCount: Int,
    val directMapStart: ULong,
    val directMapEnd: ULong,
    val canonicalAddressMask: ULong,
    val canonicalAddressValue: ULong,
    val mteTagSweep: Boolean,
)

@Serializable
data class ExactMmStructFindRequest(
    val mmStructSlabSize: ULong,
    val config: KernelSnitchConfig,
    val deadlineMillis: Long,
    val runtimeIdentityLabel: String,
)

@Serializable
data class StepCandidateWindow(
    val seedBytes: ULong,
    val seedSource: String,
    val stepBytes: ULong,
    val lowerSteps: Int,
    val upperSteps: Int,
)

@Serializable
data class StrideCandidates(
    val preferSysfs: Boolean,
    val explicitCandidates: List<ULong>,
    val stepWindow: StepCandidateWindow?,
)

@Serializable
data class MmStructSlabSizeProbeRequest(
    val candidates: StrideCandidates,
    val config: KernelSnitchConfig,
    val perSizeDeadlineMillis: Long,
    val overallDeadlineMillis: Long,
    val runtimeIdentityLabel: String,
)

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
