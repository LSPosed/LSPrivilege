package org.lsposed.lsprivilege

import kotlin.test.Test
import kotlin.test.assertEquals

class HostRunActionAdapterTest {
    @Test
    fun nonReadyStatesNeverExposeAnExecutionAction() {
        val calls = mutableListOf<String>()
        listOf(
            PluginRunReadiness.Loading,
            PluginRunReadiness.NoAttackSelected,
            PluginRunReadiness.Unavailable,
        ).forEach { readiness ->
            HostRunActionAdapter.primaryAction(
                PluginRunController(readiness, PluginRunPhase.Idle, requestRun = { calls += "attack" }),
            ).invoke()
        }
        HostRunActionAdapter.primaryAction(
            PluginRunController(PluginRunReadiness.Ready, PluginRunPhase.Running, requestRun = { calls += "attack" }),
        ).invoke()

        assertEquals(emptyList(), calls)
    }

    @Test
    fun readyIdleAttackOwnsThePrimaryAction() {
        val calls = mutableListOf<String>()
        HostRunActionAdapter.primaryAction(
            PluginRunController(PluginRunReadiness.Ready, PluginRunPhase.Idle, requestRun = { calls += "attack" }),
        ).invoke()

        assertEquals(listOf("attack"), calls)
    }
}
