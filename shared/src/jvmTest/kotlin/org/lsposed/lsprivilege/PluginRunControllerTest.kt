package org.lsposed.lsprivilege

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRunControllerTest {
    @Test
    fun nonReadyControllerNeverSubmitsRun() {
        var submissions = 0
        val controller = PluginRunController(
            readiness = PluginRunReadiness.Unavailable,
            phase = PluginRunPhase.Idle,
            requestRun = { submissions++ },
        )

        assertFalse(controller.canRequestRun)
        assertFalse(controller.requestRunIfReady())
        assertTrue(submissions == 0)
    }

    @Test
    fun readyIdleControllerSubmitsItsV2RunActionOnce() {
        var submissions = 0
        val controller = PluginRunController(
            readiness = PluginRunReadiness.Ready,
            phase = PluginRunPhase.Idle,
            requestRun = { submissions++ },
        )

        assertTrue(controller.canRequestRun)
        assertTrue(controller.requestRunIfReady())
        assertTrue(submissions == 1)
    }
}
