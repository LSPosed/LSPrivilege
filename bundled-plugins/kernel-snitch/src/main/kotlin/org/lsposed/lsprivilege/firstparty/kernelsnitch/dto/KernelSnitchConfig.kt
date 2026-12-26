package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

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
