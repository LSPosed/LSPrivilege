package org.lsposed.lsprivilege.firstparty.kernelsnitch

import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.KernelSnitchFindRequest
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.KernelSnitchFindResult

import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.KernelSnitchConfig
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.StrideCandidates
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.MmStructSlabSizeProbeRequest
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.MmStructEvidence
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.MmStructFindReport
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.MmStructSlabSizeProbeReport

import org.lsposed.lsprivilege.firstparty.kernelsnitch.KernelSnitchToolOperation.exactOutcomeFor
import org.lsposed.lsprivilege.firstparty.kernelsnitch.KernelSnitchToolOperation.runProbe
import org.lsposed.lsprivilege.firstparty.kernelsnitch.KernelSnitchToolOperation.ADDRESS_SCOPE
import org.lsposed.lsprivilege.firstparty.kernelsnitch.KernelSnitchToolOperation.deadlineAfter
import org.lsposed.lsprivilege.firstparty.kernelsnitch.KernelSnitchNativeRunner.kernelSnitchStatusName

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.KernelSnitchResult

class KernelSnitchContractTest {
    private val config = KernelSnitchConfig(
        3,
        2,
        4,
        16,
        0,
        8,
        0xffffff8000000000UL,
        0xffffff9000000000UL,
        0x0f00000000000000UL,
        0x0f00000000000000UL,
        true,
    )

    @Test
    fun publicContractHasExactlyTwoOrdinaryBlockingMethods() {
        val methods = KernelSnitchToolOperation::class.java.declaredMethods
            .filter { java.lang.reflect.Modifier.isPublic(it.modifiers) && !it.isSynthetic && '$' !in it.name }
            .sortedBy { it.name }
        assertEquals(listOf("findMmStruct", "probeMmStructSlabSize"), methods.map { it.name })
        assertFalse(methods.any { method ->
            method.parameterTypes.any { it.name == "kotlin.coroutines.Continuation" }
        })
    }

    @Test
    fun deadlineArithmeticSaturates() {
        assertEquals(Long.MAX_VALUE, deadlineAfter(Long.MAX_VALUE - 10L, Long.MAX_VALUE))
    }

    @Test
    fun jnaStructuresMatchTheVersionedCAbi() {
        val request = KernelSnitchFindRequest()
        val result = KernelSnitchFindResult()
        assertEquals(88, request.size())
        assertEquals(8, request.offsetOf("mmStructSlabSize"))
        assertEquals(48, request.offsetOf("directMapStart"))
        assertEquals(64, request.offsetOf("canonicalAddressMask"))
        assertEquals(72, request.offsetOf("canonicalAddressValue"))
        assertEquals(88, result.size())
        assertEquals(24, result.offsetOf("mmStructAddress"))
        assertEquals(32, result.offsetOf("canonicalMmStructAddress"))
        assertEquals(80, result.offsetOf("collisionCount"))
    }

    @Test
    fun exactOutcomeDoesNotFoldDeadlineOrSystemFailureIntoCompleted() {
        assertIs<KernelSnitchResult.Completed<*>>(exactOutcomeFor(report("NOT_FOUND")))
        assertIs<KernelSnitchResult.Failed>(exactOutcomeFor(report("DEADLINE", stage = "SCAN")))
        assertIs<KernelSnitchResult.Failed>(exactOutcomeFor(report("SYSTEM_ERROR", stage = "SETUP")))
        assertIs<KernelSnitchResult.Unknown>(
            exactOutcomeFor(report("CLEANUP_UNKNOWN", cleanupComplete = false, stage = "CLEANUP")),
        )
    }

    @Test
    fun probeStopsOnNativeInfrastructureFailure() {
        var calls = 0
        val outcome = runProbe(probeRequest()) {
            calls++
            report("NATIVE_LOAD_FAILED", it.mmStructSlabSize, stage = "LOAD")
        }

        assertIs<KernelSnitchResult.Failed>(outcome)
        assertEquals(1, calls)
    }

    @Test
    fun probeReportsAllNativeMatchesWithoutInferringSlabSize() {
        val calls = mutableListOf<ULong>()
        val outcome = runProbe(probeRequest()) {
            calls += it.mmStructSlabSize
            if (it.mmStructSlabSize == 768UL) {
                report("DEADLINE", it.mmStructSlabSize, stage = "SCAN")
            } else {
                report(
                    "FOUND",
                    it.mmStructSlabSize,
                    address = 0x0fffff892e3df800UL,
                    canonicalAddress = 0xffffff892e3df800UL,
                )
            }
        }

        val completed = assertIs<KernelSnitchResult.Completed<MmStructSlabSizeProbeReport>>(outcome)
        assertEquals(listOf(768UL, 832UL, 896UL), calls)
        assertEquals("CANDIDATE_MATCHES", completed.value.status)
        assertEquals(null, completed.value.mmStructSlabSize)
        assertEquals(listOf(832UL, 896UL), completed.value.matchingCandidates)
        assertEquals(
            listOf("DEADLINE", "FOUND", "FOUND"),
            completed.value.attempts.map { it.status },
        )
    }

    @Test
    fun probeOverallDeadlineIsFailedInsteadOfCompleted() {
        var now = 0L
        val outcome = runProbe(
            probeRequest().copy(overallDeadlineMillis = 1L),
            exactRunner = {
                now = 2_000_000L
                report("DEADLINE", it.mmStructSlabSize, stage = "SCAN")
            },
            nanoTime = { now },
        )

        assertIs<KernelSnitchResult.Failed>(outcome)
    }

    @Test
    fun invalidAddressRemainsAReachableFatalExactStatus() {
        assertEquals("INVALID_ADDRESS", kernelSnitchStatusName(6))
        assertIs<KernelSnitchResult.Failed>(exactOutcomeFor(report("INVALID_ADDRESS", stage = "SCAN")))
    }

    private fun probeRequest() = MmStructSlabSizeProbeRequest(
        StrideCandidates(false, listOf(768UL, 832UL, 896UL), null),
        config,
        1_000L,
        10_000L,
        "test",
    )

    private fun report(
        status: String,
        size: ULong = 960UL,
        cleanupComplete: Boolean = true,
        stage: String = "COMPLETE",
        address: ULong? = null,
        canonicalAddress: ULong? = null,
    ) = MmStructFindReport(
        status,
        address,
        canonicalAddress,
        size,
        123UL,
        456UL,
        ADDRESS_SCOPE,
        "test",
        1UL,
        MmStructEvidence(status, stage, cleanupComplete, 0, 4, 10UL, 2048UL),
    )
}
