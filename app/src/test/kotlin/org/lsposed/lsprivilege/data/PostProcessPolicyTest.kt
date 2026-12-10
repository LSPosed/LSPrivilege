package org.lsposed.lsprivilege.data

import org.lsposed.lsprivilege.domain.model.SessionStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostProcessPolicyTest {
    private fun status(
        builtinZygisk: Boolean = false,
        zygiskModules: Boolean = false,
        lspModule: Boolean = false,
        lspRunning: Boolean = false,
        zygiskActive: Boolean = builtinZygisk || zygiskModules,
    ) = SessionStatus(
        mode = "magisk",
        magisk = "31.1",
        zygiskBuiltin = builtinZygisk,
        zygiskModules = zygiskModules,
        zygiskActive = zygiskActive,
        lspModule = lspModule,
        lspRunning = lspRunning,
        enforce = "Enforcing",
    )

    @Test
    fun `missing status only auto-runs when forced`() {
        assertFalse(PostProcessPolicy.shouldAutoStart(null, force = false))
        assertTrue(PostProcessPolicy.shouldAutoStart(null, force = true))
        assertTrue(PostProcessPolicy.needsPrompt(null))
    }

    @Test
    fun `an enabled provider pending injection still auto-starts`() {
        val pending = status(
            zygiskModules = true,
            zygiskActive = false,
            lspModule = true,
            lspRunning = false,
        )
        assertTrue(pending.needsPostProcess)
        assertTrue(PostProcessPolicy.shouldAutoStart(pending, force = false))
    }

    @Test
    fun `a first-time user gets the prompt, never the countdown`() {
        val firstRun = status()
        assertFalse(PostProcessPolicy.shouldAutoStart(firstRun, force = false))
        assertTrue(PostProcessPolicy.needsPrompt(firstRun))
    }

    @Test
    fun `an enabled provider auto-starts while post-processing is needed`() {
        val installed = status(builtinZygisk = true, lspModule = true, lspRunning = false)
        assertTrue(PostProcessPolicy.shouldAutoStart(installed, force = false))
        assertTrue(PostProcessPolicy.needsPrompt(installed))
    }

    @Test
    fun `an enabled provider auto-starts even when the session is already active`() {
        val active = status(zygiskModules = true, lspModule = true, lspRunning = true)
        assertFalse(active.needsPostProcess)
        assertTrue(PostProcessPolicy.shouldAutoStart(active, force = false))
        assertFalse(PostProcessPolicy.needsPrompt(active))
    }

    @Test
    fun `the force switch keeps its always-run meaning`() {
        assertTrue(PostProcessPolicy.shouldAutoStart(status(), force = true))
    }
}
