package org.lsposed.lsprivilege.firstparty.kernelsnitch

import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.KernelSnitchConfig
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.StepCandidateWindow
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.StrideCandidates

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SlabSizeCandidatePolicyTest {
    private val config = KernelSnitchConfig(
        3,
        4,
        8,
        128,
        0,
        8,
        0xffffff8000000000UL,
        0xffffff9000000000UL,
        0x0f00000000000000UL,
        0x0f00000000000000UL,
        true,
    )

    @Test
    fun preservesSysfsExplicitAndSteppedOrderWhileDeduplicating() {
        val candidates = SlabSizeCandidatePolicy.generate(
            StrideCandidates(
                true,
                listOf(768UL, 832UL, 896UL, 960UL),
                StepCandidateWindow(896UL, "BTF_TYPE_SIZE", 64UL, 2, 1),
            ),
            config,
        ) { "960\n" }

        assertEquals(listOf(960UL, 768UL, 832UL, 896UL), candidates.map { it.value })
        assertEquals(listOf("SYSFS", "EXPLICIT", "EXPLICIT", "EXPLICIT"), candidates.map { it.source })
    }

    @Test
    fun roundsSeedUpAndStepsAcrossWindow() {
        val candidates = SlabSizeCandidatePolicy.generate(
            StrideCandidates(false, emptyList(), StepCandidateWindow(897UL, "CALLER_SEED", 64UL, 2, 2)),
            config,
        ) { null }

        assertEquals(listOf(832UL, 896UL, 960UL, 1024UL, 1088UL), candidates.map { it.value })
    }

    @Test
    fun rejectsOverflowInsteadOfWrapping() {
        assertFailsWith<IllegalArgumentException> {
            SlabSizeCandidatePolicy.generate(
                StrideCandidates(
                    false,
                    emptyList(),
                    StepCandidateWindow(ULong.MAX_VALUE, "CALLER_SEED", 64UL, 0, 1),
                ),
                config,
            ) { null }
        }
    }

    @Test
    fun marksGeometricallyImpossibleCandidateWithoutNativeWork() {
        val candidates = SlabSizeCandidatePolicy.generate(
            StrideCandidates(false, listOf(0UL, 65536UL), null),
            config,
        ) { null }

        assertEquals(listOf("ZERO", "EXCEEDS_SLAB_ALLOCATION"), candidates.map { it.refusal })
    }
}
