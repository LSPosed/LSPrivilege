package org.lsposed.lsprivilege.plugin.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginRuntimeContractsTest {
    @Test
    fun `runtime keys preserve exact JVM class identity`() {
        val point = ExtensionPointName("dev.fixture.point", Contract::class.java)

        assertSame(Contract::class.java, point.type)
    }

    @Test
    fun `failure identity cannot cross plugin ownership`() {
        val plugin = PluginIdentity(PluginReleaseIdentity("dev.fixture", "fixture", "1.0.0", "release"), "a".repeat(64))
        val other = PluginIdentity(PluginReleaseIdentity("dev.other", "fixture", "1.0.0", "release"), "b".repeat(64))

        assertThrows(IllegalArgumentException::class.java) {
            PluginFailure(
                plugin,
                ModuleIdentity(other, "main", "c".repeat(64)),
                "operation",
                PluginFailurePhase.CONSTRUCT,
                "failed",
            )
        }
    }

    private interface Contract

}
