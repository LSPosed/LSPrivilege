package org.lsposed.lsprivilege.data.plugin

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginArchitecture
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginPlatform
import org.lsposed.lsprivilege.plugin.api.PluginRuntimeTarget
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginAttackSelectionUiStateTest {
    @Test
    fun noCandidatesCanBePresentedWithoutChoosingAnAttack() {
        assertTrue(PluginAttackSelectionUiState(emptyList()).isEmpty)
    }

    @Test
    fun multipleCandidatesKeepExactPluginVersionAndRequireExplicitSelection() {
        val first = entry("attack-one", "group.one", "plugin-one", 1)
        val second = entry("attack-two", "group.two", "plugin-two", 8)
        val state = PluginAttackSelectionUiState(listOf(first, second))

        assertFalse(state.isEmpty)
        assertEquals(second.exactRef, state.requireCandidate(second.exactRef).exactRef)
        assertEquals("attack-two · ${second.exactRef.module.plugin.release}", state.label(second))
        assertFailsWith<IllegalStateException> {
            state.requireCandidate(entry("not-shown", "other", "plugin", 1).exactRef)
        }
    }

    private fun entry(id: String, groupId: String, pluginId: String, versionCode: Long) =
        AttackRuntimeEntry(
            id,
            ExactExtensionRef(
                module = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
                    PluginIdentity(org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity(groupId, pluginId, versionCode.toString(), "release"), "a".repeat(64)),
                    "main", "b".repeat(64),
                ),
                extensionPointId = "lsprivilege.attack",
                extensionId = id,
            ),
        )
}
