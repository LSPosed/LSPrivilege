package org.lsposed.lsprivilege

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiagnoseContextServicesDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun diagnoseConsumesContextServicesAcrossAppAndWorkerProcesses() {
        val controller = AtomicReference<PluginRunController>()
        compose.activity.setShowWhenLocked(true)
        compose.activity.setTurnScreenOn(true)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        val application = compose.activity.application as LSPrivilegeApp
        compose.setContent {
            application.container.PluginRunPanel(controller::set)
        }

        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithTag("plugin.attack.candidate").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithTag("diagnose.create-plan").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithTag("plugin.attack.candidate").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("plugin.attack.candidate").performClick()
        }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithTag("diagnose.create-plan").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("diagnose.create-plan").performClick()

        val submitted = AtomicBoolean(false)
        compose.waitUntil(timeoutMillis = 60_000) {
            if (submitted.get()) {
                true
            } else {
                var accepted = false
                compose.runOnUiThread {
                    accepted = runCatching {
                        controller.get()?.requestRunIfReady() == true
                    }.getOrDefault(false)
                }
                if (accepted) submitted.set(true)
                accepted
            }
        }
        assertTrue("Diagnose run must be accepted after provider preparation", submitted.get())

        compose.waitUntil(timeoutMillis = 60_000) {
            controller.get()?.phase in setOf(PluginRunPhase.Outcome, PluginRunPhase.InfrastructureFailure)
        }
        assertEquals(
            "Diagnose context checks must return a business outcome",
            PluginRunPhase.Outcome,
            controller.get().phase,
        )
        compose.onNodeWithTag("diagnose.runtime-result")
            .assertTextContains("plugin-file", substring = true)
            .assertTextContains("plugin-localization", substring = true)
            .assertTextContains("plugin-storage", substring = true)
            .assertTextContains("plugin-settings", substring = true)
        listOf("plugin-file", "plugin-localization", "plugin-storage", "plugin-settings").forEach { id ->
            compose.onNodeWithTag("diagnose.check.$id").assertTextContains("$id: PASS", substring = true)
        }
    }
}
