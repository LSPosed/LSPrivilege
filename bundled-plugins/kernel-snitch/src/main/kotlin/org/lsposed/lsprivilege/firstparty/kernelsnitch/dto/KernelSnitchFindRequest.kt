package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import com.sun.jna.Structure

@Structure.FieldOrder(
    "structSize",
    "abiVersion",
    "mmStructSlabSize",
    "mmSlabOrder",
    "threadCount",
    "collisionCount",
    "waiterCount",
    "pinCpu",
    "possibleCpuCount",
    "flags",
    "directMapStart",
    "directMapEnd",
    "canonicalAddressMask",
    "canonicalAddressValue",
    "deadlineMonotonicNanos",
)
class KernelSnitchFindRequest : Structure() {
    @JvmField var structSize: Int = size()
    @JvmField var abiVersion: Int = 1
    @JvmField var mmStructSlabSize: Long = 0
    @JvmField var mmSlabOrder: Int = 0
    @JvmField var threadCount: Int = 0
    @JvmField var collisionCount: Int = 0
    @JvmField var waiterCount: Int = 0
    @JvmField var pinCpu: Int = 0
    @JvmField var possibleCpuCount: Int = 0
    @JvmField var flags: Int = 0
    @JvmField var directMapStart: Long = 0
    @JvmField var directMapEnd: Long = 0
    @JvmField var canonicalAddressMask: Long = 0
    @JvmField var canonicalAddressValue: Long = 0
    @JvmField var deadlineMonotonicNanos: Long = 0

    internal fun offsetOf(field: String): Int = fieldOffset(field)
}
