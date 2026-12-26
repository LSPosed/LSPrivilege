package org.lsposed.lsprivilege.firstparty.kernelsnitch

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import java.io.File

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
internal class KernelSnitchFindRequest : Structure() {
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
internal class KernelSnitchFindResult : Structure() {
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

internal interface KernelSnitchNativeLibrary : Library {
    fun ks_find_mm_struct_exact(request: KernelSnitchFindRequest, result: KernelSnitchFindResult): Int
}

internal object KernelSnitchNativeRunner {
    fun run(request: ExactMmStructFindRequest): MmStructFindReport {
        val started = System.nanoTime()
        val nativeRequest = KernelSnitchFindRequest().apply {
            mmStructSlabSize = request.mmStructSlabSize.toLong()
            mmSlabOrder = request.config.mmSlabOrder
            threadCount = request.config.threadCount
            collisionCount = request.config.collisionCount
            waiterCount = request.config.waiterCount
            pinCpu = request.config.pinCpu
            possibleCpuCount = request.config.possibleCpuCount
            flags = if (request.config.mteTagSweep) 1 else 0
            directMapStart = request.config.directMapStart.toLong()
            directMapEnd = request.config.directMapEnd.toLong()
            canonicalAddressMask = request.config.canonicalAddressMask.toLong()
            canonicalAddressValue = request.config.canonicalAddressValue.toLong()
            deadlineMonotonicNanos = deadlineAfter(started, request.deadlineMillis)
            write()
        }
        val nativeResult = KernelSnitchFindResult().apply { write() }
        val transport = runCatching {
            loadKernelSnitchLibrary()
                .ks_find_mm_struct_exact(nativeRequest, nativeResult)
        }.getOrElse { throwable ->
            return failedLoadReport(request, started, throwable)
        }
        nativeResult.read()
        val status = if (transport == 0) kernelSnitchStatusName(nativeResult.status) else "ABI_ERROR"
        val hasCandidate = status == "FOUND" || status == "INVALID_ADDRESS"
        val nativeCanonicalAddress = nativeResult.canonicalMmStructAddress.toULong().takeIf { hasCandidate }
        val address = nativeResult.mmStructAddress.toULong().takeIf { hasCandidate }
        val canonicalAddress = nativeCanonicalAddress
        val reportedStatus = if (
            status == "FOUND" &&
            (canonicalAddress == null || canonicalAddress < request.config.directMapStart ||
                canonicalAddress >= request.config.directMapEnd)
        ) {
            "INVALID_ADDRESS"
        } else {
            status
        }
        return MmStructFindReport(
            status = reportedStatus,
            address = address,
            canonicalAddress = canonicalAddress,
            mmStructSlabSize = request.mmStructSlabSize,
            ownerPid = nativeResult.ownerPid.toULong(),
            ownerProcessStartTime = nativeResult.ownerStartTimeTicks.toULong(),
            addressScope = ADDRESS_SCOPE,
            runtimeIdentityLabel = request.runtimeIdentityLabel,
            elapsedNanos = nativeResult.elapsedNanos.toULong(),
            evidence = MmStructEvidence(
                nativeStatus = status,
                terminalStage = stageName(nativeResult.stage),
                cleanupComplete = nativeResult.cleanupComplete != 0,
                systemErrno = nativeResult.systemErrno,
                collisionsFound = nativeResult.collisionCount,
                attemptedAddresses = nativeResult.attemptedCandidates.toULong(),
                futexTableSize = nativeResult.futexTableSize.toULong(),
            ),
        )
    }

    private fun failedLoadReport(
        request: ExactMmStructFindRequest,
        started: Long,
        throwable: Throwable,
    ): MmStructFindReport {
        val owner = RuntimeIdentity.capture()
        return MmStructFindReport(
            "NATIVE_LOAD_FAILED:${throwable::class.java.simpleName}",
            null,
            null,
            request.mmStructSlabSize,
            owner.pid,
            owner.startTime,
            ADDRESS_SCOPE,
            request.runtimeIdentityLabel,
            elapsedSince(started),
            MmStructEvidence("NATIVE_LOAD_FAILED", "LOAD", true, 0, 0, 0UL, 0UL),
        )
    }

    private fun stageName(stage: Int): String = when (stage) {
        0 -> "VALIDATE"
        1 -> "SETUP"
        2 -> "COLLISIONS"
        3 -> "SCAN"
        4 -> "CLEANUP"
        5 -> "COMPLETE"
        else -> "UNKNOWN"
    }
}

internal fun loadKernelSnitchLibrary(): KernelSnitchNativeLibrary {
    val resourceName = System.mapLibraryName("lsprivilege_kernel_snitch")
    val classLoader = requireNotNull(KernelSnitchNativeLibrary::class.java.classLoader)
    val resource = requireNotNull(classLoader.getResource(resourceName)) {
        "Selected KernelSnitch native resource is missing: $resourceName"
    }
    require(resource.protocol == "file") { "Selected KernelSnitch native resource is not an extracted file: $resource" }
    return Native.load(File(resource.toURI()).absolutePath, KernelSnitchNativeLibrary::class.java)
}

internal fun kernelSnitchStatusName(status: Int): String = when (status) {
    0 -> "FOUND"
    1 -> "NOT_FOUND"
    2 -> "INVALID_REQUEST"
    3 -> "SYSTEM_ERROR"
    4 -> "DEADLINE"
    5 -> "CLEANUP_UNKNOWN"
    6 -> "INVALID_ADDRESS"
    else -> "UNKNOWN_NATIVE_STATUS"
}

internal data class RuntimeIdentity(val pid: ULong, val startTime: ULong) {
    companion object {
        fun capture(): RuntimeIdentity {
            val fields = runCatching {
                val text = File("/proc/self/stat").readText()
                text.substringBefore(' ').toULong() to text.substringAfterLast(") ").split(' ')[19].toULong()
            }.getOrDefault(0UL to 0UL)
            return RuntimeIdentity(fields.first, fields.second)
        }
    }
}
