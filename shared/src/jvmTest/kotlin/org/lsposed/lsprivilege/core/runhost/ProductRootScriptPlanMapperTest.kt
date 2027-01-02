package org.lsposed.lsprivilege.core.runhost

import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptFinishKind
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptPayloadAcceptance
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptPayloadKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Pure request-to-plan mapping tests with exact staged artifact resolution. */
class ProductRootScriptPlanMapperTest {
    /** Ordered Payload and Finish fields map without filesystem access or token rewriting. */
    @Test
    fun mapsExactOrderedPlanAndArtifactPaths() {
        val request = request()
        val plan = ProductRootScriptPlanMapper().map(IDENTITY, request, artifacts())

        assertEquals(IDENTITY.runId, plan.runId)
        assertEquals(IDENTITY.generation, plan.generation)
        assertEquals(
            listOf(RootScriptPayloadKind.COMMAND, RootScriptPayloadKind.SCRIPT),
            plan.payload.map { item -> item.kind },
        )
        assertEquals(listOf("echo", "two words"), plan.payload.first().args)
        assertEquals("/workspace/script", plan.payload.last().stagedPath)
        assertEquals(RootScriptPayloadAcceptance.EXIT_ZERO, plan.payload.last().acceptance)
        assertEquals(RootScriptFinishKind.SCRIPT, plan.finish.single().kind)
        assertEquals("/workspace/finish", plan.finish.single().stagedPath)
        assertEquals(listOf("--final"), plan.finish.single().args)
        assertEquals(emptyList<String>(), plan.retainedArtifacts)
    }

    /** Missing referenced Payload or Finish objects fail before publication. */
    @Test
    fun rejectsMissingReferencedArtifacts() {
        val mapper = ProductRootScriptPlanMapper()
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(IDENTITY, request(), artifacts() - "payload-script")
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(IDENTITY, request(), artifacts() - "finish-script")
        }
    }

    /** Returns one structurally valid request with two artifact-backed operations. */
    private fun request(): ProductRootScriptPlanInput = ProductRootScriptPlanInput(
        payloadItems = listOf(
            ProductPayloadItem(
                itemId = "payload-command",
                kind = ProductPayloadKind.COMMAND,
                required = true,
                artifactId = null,
                args = listOf("echo", "two words"),
                acceptance = ProductPayloadAcceptance.EXIT_ZERO,
            ),
            ProductPayloadItem(
                itemId = "payload-script-item",
                kind = ProductPayloadKind.SCRIPT,
                required = false,
                artifactId = "payload-script",
                args = listOf("arg"),
                acceptance = ProductPayloadAcceptance.EXIT_ZERO,
            ),
        ),
        finishItems = listOf(
            ProductFinishItem(
                itemId = "finish-script-item",
                kind = ProductFinishKind.SCRIPT,
                severity = ProductFinishSeverity.SAFETY_CRITICAL,
                alwaysRun = true,
                artifactId = "finish-script",
                args = listOf("--final"),
            ),
        ),
    )

    /** Returns exact staged paths with immutable placeholder identities. */
    private fun artifacts(): Map<String, String> = mapOf(
        "profile" to "/workspace/profile",
        "payload-script" to "/workspace/script",
        "finish-script" to "/workspace/finish",
    )

    private companion object {
        val IDENTITY = RunHostIdentity("0123456789abcdef0123456789abcdef", 7L)
    }
}
