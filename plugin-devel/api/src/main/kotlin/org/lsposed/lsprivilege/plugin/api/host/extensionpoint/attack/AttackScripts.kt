package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack

import java.nio.file.Path
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptExecutionPlan

/** Frozen Host scripts accepted with this run. Both scripts take [directory] as their first argument. */
interface AttackScripts {
    val payload: String
    val finish: String
    val plan: RootScriptExecutionPlan
    val materials: List<AttackScriptMaterial>

    /** Worker-local writable directory owned by this Container's existing physical workspace. */
    val directory: Path
}

/** A frozen input written beneath [AttackScripts.directory] before invoking either script. */
data class AttackScriptMaterial(val relativePath: String, val source: ReadablePayload)
