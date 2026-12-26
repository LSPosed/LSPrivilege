package org.lsposed.lsprivilege.firstparty.kernelsnitch

import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.KernelSnitchConfig
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.SlabSizeCandidate
import org.lsposed.lsprivilege.firstparty.kernelsnitch.dto.StrideCandidates
import java.io.File

object SlabSizeCandidatePolicy {
    fun generate(
        input: StrideCandidates,
        config: KernelSnitchConfig,
        sysfsReader: () -> String? = ::readSysfsStride,
    ): List<SlabSizeCandidate> {
        val raw = mutableListOf<Pair<ULong, String>>()
        if (input.preferSysfs) {
            sysfsReader()?.trim()?.takeIf(String::isNotEmpty)?.toULongOrNull()?.let {
                raw += it to "SYSFS"
            }
        }
        input.explicitCandidates.forEach { raw += it to "EXPLICIT" }
        input.stepWindow?.let { window ->
            require(window.seedSource == "BTF_TYPE_SIZE" || window.seedSource == "CALLER_SEED") {
                "seedSource must be BTF_TYPE_SIZE or CALLER_SEED"
            }
            require(window.stepBytes > 0UL) { "stepBytes must be positive" }
            require(window.lowerSteps >= 0 && window.upperSteps >= 0) { "step counts must be non-negative" }
            require(window.lowerSteps <= 4096 && window.upperSteps <= 4096) { "step window is too large" }
            val remainder = window.seedBytes % window.stepBytes
            val base = if (remainder == 0UL) {
                window.seedBytes
            } else {
                window.seedBytes.checkedAdd(window.stepBytes - remainder)
            }
            val lowerDelta = window.stepBytes.checkedMultiply(window.lowerSteps.toULong())
            require(base >= lowerDelta) { "step window underflows zero" }
            val first = base - lowerDelta
            val count = window.lowerSteps.toLong() + window.upperSteps.toLong() + 1L
            repeat(count.toInt()) { index ->
                raw += first.checkedAdd(window.stepBytes.checkedMultiply(index.toULong())) to window.seedSource
            }
        }
        val allocationSize = 4096UL shl config.mmSlabOrder
        val seen = linkedSetOf<ULong>()
        return raw.mapNotNull { (value, source) ->
            if (!seen.add(value)) return@mapNotNull null
            val refusal = when {
                value == 0UL -> "ZERO"
                value > allocationSize -> "EXCEEDS_SLAB_ALLOCATION"
                allocationSize / value == 0UL -> "NO_OBJECTS_PER_SLAB"
                else -> null
            }
            SlabSizeCandidate(value, source, refusal)
        }
    }

    private fun readSysfsStride(): String? =
        runCatching { File("/sys/kernel/slab/mm_struct/slab_size").readText() }.getOrNull()

    private fun ULong.checkedAdd(other: ULong): ULong {
        require(ULong.MAX_VALUE - this >= other) { "candidate arithmetic overflows" }
        return this + other
    }

    private fun ULong.checkedMultiply(other: ULong): ULong {
        if (this == 0UL || other == 0UL) return 0UL
        require(ULong.MAX_VALUE / this >= other) { "candidate arithmetic overflows" }
        return this * other
    }
}
