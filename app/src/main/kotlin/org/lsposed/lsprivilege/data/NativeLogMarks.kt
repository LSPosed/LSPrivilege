package org.lsposed.lsprivilege.data

/**
 * Native log lines the app interprets instead of only displaying. Native logs
 * one line per decision; the manager name in it is provider-specific, so the
 * predicates match the invariant part only.
 */
internal object NativeLogMarks {
    /**
     * The shared setup stage prints `<manager> already has root; skipping
     * exploit` for KernelSU, Magisk and APatch. A skipped run did not touch the
     * device, so post-processing must not start from it.
     */
    fun exploitSkipped(line: String): Boolean =
        line.contains("already has root") && line.contains("skipping exploit")
}