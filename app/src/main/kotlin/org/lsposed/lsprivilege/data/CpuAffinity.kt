package org.lsposed.lsprivilege.data

import java.io.File

/**
 * The cpuset the native child inherits. A background-restricted UserService
 * can exclude the validated big cores; the native then silently falls back to
 * the profile default, which is unsafe on this kernel. Preflight the pair
 * before spawning and refuse to degrade.
 */
internal object CpuAffinity {
    fun allowed(status: String = File("/proc/self/status").readText()): Set<Int> {
        val line = status.lineSequence().firstOrNull {
            it.startsWith("Cpus_allowed_list:")
        } ?: return emptySet()
        return line.substringAfter(':').trim().split(',').flatMap { part ->
            val range = part.split('-')
            val first = range.getOrNull(0)?.toIntOrNull() ?: return@flatMap emptyList()
            val last = range.getOrNull(1)?.toIntOrNull() ?: first
            first..last
        }.toSet()
    }

    fun describe(cpus: Set<Int>): String =
        if (cpus.isEmpty()) "unknown" else cpus.sorted().joinToString(",")

    fun contains(cpus: Set<Int>, primary: Int, consumer: Int): Boolean =
        primary in cpus && consumer in cpus
}
