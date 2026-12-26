package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

import com.sun.jna.Structure

@Structure.FieldOrder(
    "structSize",
    "abiVersion",
    "status",
    "stage",
    "systemErrno",
    "cleanupComplete",
    "mmStructAddress",
    "canonicalMmStructAddress",
    "elapsedNanos",
    "ownerPid",
    "ownerStartTimeTicks",
    "attemptedCandidates",
    "futexTableSize",
    "collisionCount",
    "reserved",
)
class KernelSnitchFindResult : Structure() {
    @JvmField var structSize: Int = size()
    @JvmField var abiVersion: Int = 1
    @JvmField var status: Int = 0
    @JvmField var stage: Int = 0
    @JvmField var systemErrno: Int = 0
    @JvmField var cleanupComplete: Int = 0
    @JvmField var mmStructAddress: Long = 0
    @JvmField var canonicalMmStructAddress: Long = 0
    @JvmField var elapsedNanos: Long = 0
    @JvmField var ownerPid: Long = 0
    @JvmField var ownerStartTimeTicks: Long = 0
    @JvmField var attemptedCandidates: Long = 0
    @JvmField var futexTableSize: Long = 0
    @JvmField var collisionCount: Int = 0
    @JvmField var reserved: Int = 0

    internal fun offsetOf(field: String): Int = fieldOffset(field)
}
