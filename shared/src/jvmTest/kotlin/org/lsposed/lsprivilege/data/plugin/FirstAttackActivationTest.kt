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
import kotlin.test.assertNull

class FirstAttackActivationTest {
    @Test
    fun automaticActivationRequiresExactlyOneEligibleAttack() {
        val one = entry("only", "group.one", "attack", 1)

        assertNull(singleAttackForFirstActivation(emptyList()), "zero candidates remain unselected")
        assertEquals(one, singleAttackForFirstActivation(listOf(one)))
        assertNull(
            singleAttackForFirstActivation(listOf(one, entry("other", "group.two", "attack", 2))),
            "multiple candidates require an explicit exact selection",
        )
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
