package org.lsposed.lsprivilege.data

import java.io.File

/** Owns the names and cleanup of files created for one exploit run. */
internal object RunArtifacts {
    const val ShizukuWorkDir = "/data/local/tmp/lsprivilege"

    /* The detached session script keeps writing to the per-run log while it
     * runs, so only the dotfiles are removed here. */
    private val homePrefixes = listOf(".lsprivilege")

    /** Removes the per-run native state, keeping the detached session payloads
     * and logs: the root child's session script may still be running. */
    fun cleanup(directory: File): Boolean {
        if (!directory.exists()) return true
        var ok = true
        directory.listFiles()?.forEach { file ->
            if (homePrefixes.any(file.name::startsWith)) {
                ok = file.deleteRecursively() && ok
            }
        }
        return ok
    }
}
