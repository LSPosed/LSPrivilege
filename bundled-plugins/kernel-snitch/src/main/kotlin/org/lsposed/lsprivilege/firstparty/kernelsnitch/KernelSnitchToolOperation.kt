package org.lsposed.lsprivilege.firstparty.kernelsnitch

import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.*
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.OperationOutcome

@Operation(id = "kernel.snitch.tool.v1", domains = [ExecutionDomain.APP_UID])
class KernelSnitchToolOperation {
    fun findMmStruct(request: ExactMmStructFindRequest): OperationOutcome<MmStructFindReport> {
        validateConfig(request.config)?.let {
            return OperationOutcome.Refused("kernel-snitch.request.invalid", it)
        }
        val allocationSize = 4096UL shl request.config.mmSlabOrder
        if (request.mmStructSlabSize == 0UL || request.mmStructSlabSize > allocationSize ||
            request.deadlineMillis <= 0L
        ) {
            return OperationOutcome.Refused(
                "kernel-snitch.request.invalid",
                "mmStructSlabSize must fit the slab allocation and deadlineMillis must be positive",
            )
        }
        return exactOutcomeFor(KernelSnitchNativeRunner.run(request))
    }

    fun probeMmStructSlabSize(
        request: MmStructSlabSizeProbeRequest,
    ): OperationOutcome<MmStructSlabSizeProbeReport> {
        return runProbe(request, exactRunner = KernelSnitchNativeRunner::run)
    }

    companion object {
        internal fun exactOutcomeFor(report: MmStructFindReport): OperationOutcome<MmStructFindReport> = when {
            !report.evidence.cleanupComplete -> OperationOutcome.Unknown(
                "kernel-snitch.cleanup.unknown",
                "native invocation resources did not reach a proven terminal state",
                ExternalEffectState.HELD,
            )

            report.status == "FOUND" || report.status == "NOT_FOUND" ->
                OperationOutcome.Completed(report, ExternalEffectState.NONE)

            report.status == "DEADLINE" -> OperationOutcome.Failed(
                "kernel-snitch.deadline",
                "native exact-size lookup reached its caller-declared deadline at ${report.evidence.terminalStage}",
                ExternalEffectState.NONE,
            )

            else -> OperationOutcome.Failed(
                "kernel-snitch.native.failure",
                "native exact-size lookup failed with ${report.status} at ${report.evidence.terminalStage} " +
                        "(errno=${report.evidence.systemErrno})",
                ExternalEffectState.NONE,
            )
        }

        internal fun runProbe(
            request: MmStructSlabSizeProbeRequest,
            nanoTime: () -> Long = System::nanoTime,
            exactRunner: (ExactMmStructFindRequest) -> MmStructFindReport,
        ): OperationOutcome<MmStructSlabSizeProbeReport> {
            validateConfig(request.config)?.let {
                return OperationOutcome.Refused("kernel-snitch.request.invalid", it)
            }
            if (request.perSizeDeadlineMillis <= 0L || request.overallDeadlineMillis <= 0L) {
                return OperationOutcome.Refused(
                    "kernel-snitch.request.invalid",
                    "probe deadlines must be positive",
                )
            }
            val started = nanoTime()
            val overallDeadline = deadlineAfter(started, request.overallDeadlineMillis)
            val generated = runCatching { SlabSizeCandidatePolicy.generate(request.candidates, request.config) }
                .getOrElse {
                    return OperationOutcome.Refused(
                        "kernel-snitch.candidates.invalid",
                        it.message ?: "candidate policy is invalid",
                    )
                }
            val attempts = mutableListOf<SlabSizeAttemptReport>()
            val matchingCandidates = mutableListOf<ULong>()
            var terminalOwner = RuntimeIdentity.capture()
            for (candidate in generated) {
                val remaining = overallDeadline - nanoTime()
                if (remaining <= 0L) break
                if (candidate.refusal != null) {
                    attempts += SlabSizeAttemptReport(
                        candidate.value,
                        candidate.source,
                        "REFUSED_INPUT:${candidate.refusal}",
                        null,
                        null,
                        0UL,
                        null,
                    )
                    continue
                }
                val perSizeNanos = millisToNanosSaturated(request.perSizeDeadlineMillis)
                val deadlineNanos = nanoTime() + minOf(remaining, perSizeNanos)
                val report = exactRunner(
                    ExactMmStructFindRequest(
                        candidate.value,
                        request.config,
                        nanosUntil(deadlineNanos, nanoTime()),
                        request.runtimeIdentityLabel,
                    ),
                )
                terminalOwner = RuntimeIdentity(report.ownerPid, report.ownerProcessStartTime)
                attempts += SlabSizeAttemptReport(
                    candidate.value,
                    candidate.source,
                    report.status,
                    report.address,
                    report.canonicalAddress,
                    report.elapsedNanos,
                    report.evidence,
                )
                if (!report.evidence.cleanupComplete) {
                    return OperationOutcome.Unknown(
                        "kernel-snitch.cleanup.unknown",
                        "native candidate resources did not reach a proven terminal state",
                        ExternalEffectState.HELD,
                    )
                }
                if (report.address != null && report.status == "FOUND") {
                    matchingCandidates += candidate.value
                    continue
                }
                if (report.status !in setOf("NOT_FOUND", "DEADLINE", "INVALID_ADDRESS")) {
                    return OperationOutcome.Failed(
                        "kernel-snitch.native.failure",
                        "probe stopped after ${report.status} at ${report.evidence.terminalStage} " +
                                "(errno=${report.evidence.systemErrno})",
                        ExternalEffectState.NONE,
                    )
                }
            }
            if (nanoTime() >= overallDeadline) {
                return OperationOutcome.Failed(
                    "kernel-snitch.deadline",
                    "slab-size probe exhausted its overall deadline after ${attempts.size} attempts",
                    ExternalEffectState.NONE,
                )
            }
            if (matchingCandidates.isNotEmpty()) {
                return OperationOutcome.Completed(
                    MmStructSlabSizeProbeReport(
                        "CANDIDATE_MATCHES",
                        null,
                        null,
                        null,
                        terminalOwner.pid,
                        terminalOwner.startTime,
                        ADDRESS_SCOPE,
                        request.runtimeIdentityLabel,
                        elapsedSince(started, nanoTime()),
                        attempts,
                        matchingCandidates,
                    ),
                    ExternalEffectState.NONE,
                )
            }
            return OperationOutcome.Completed(
                MmStructSlabSizeProbeReport(
                    "NOT_FOUND",
                    null,
                    null,
                    null,
                    terminalOwner.pid,
                    terminalOwner.startTime,
                    ADDRESS_SCOPE,
                    request.runtimeIdentityLabel,
                    elapsedSince(started, nanoTime()),
                    attempts,
                    emptyList(),
                ),
                ExternalEffectState.NONE,
            )
        }

        internal const val ADDRESS_SCOPE = "CURRENT_RUNHOST_PROCESS"

        internal fun validateConfig(config: KernelSnitchConfig): String? {
            val allocationSize = if (config.mmSlabOrder in 0..20) 4096UL shl config.mmSlabOrder else 0UL
            return when {
                allocationSize == 0UL -> "mmSlabOrder must be between 0 and 20"
                config.threadCount !in 1..256 -> "threadCount must be between 1 and 256"
                config.collisionCount !in 2..64 -> "collisionCount must be between 2 and 64"
                config.waiterCount !in 1..8192 -> "waiterCount must be between 1 and 8192"
                config.pinCpu !in 0..1023 -> "pinCpu must be between 0 and 1023"
                config.possibleCpuCount !in 0..1_000_000 -> "possibleCpuCount is out of range"
                config.directMapStart >= config.directMapEnd -> "direct-map interval must be increasing"
                config.canonicalAddressValue and config.canonicalAddressMask.inv() != 0UL ->
                    "canonical address value must not set bits outside its mask"

                config.directMapStart % 4096UL != 0UL || config.directMapEnd % 4096UL != 0UL ->
                    "direct-map bounds must be page aligned"

                else -> null
            }
        }

        internal fun deadlineAfter(now: Long, millis: Long): Long {
            val delta = millisToNanosSaturated(millis)
            return if (Long.MAX_VALUE - now < delta) Long.MAX_VALUE else now + delta
        }

        internal fun millisToNanosSaturated(millis: Long): Long =
            if (millis >= Long.MAX_VALUE / 1_000_000L) Long.MAX_VALUE else millis * 1_000_000L

        internal fun nanosUntil(deadline: Long, now: Long = System.nanoTime()): Long =
            ((deadline - now).coerceAtLeast(1L) / 1_000_000L).coerceAtLeast(1L)

        internal fun elapsedSince(started: Long, now: Long = System.nanoTime()): ULong =
            (now - started).coerceAtLeast(0L).toULong()
    }
}
