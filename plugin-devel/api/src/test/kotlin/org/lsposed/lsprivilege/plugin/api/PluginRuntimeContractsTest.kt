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
        val features = java.util.ServiceLoader.load(org.osgi.service.feature.FeatureService::class.java).first()
        val plugin = PluginIdentity(features.getIDfromMavenCoordinates("dev.fixture:fixture:osgifeature:1.0.0"), "a".repeat(64))
        val other = PluginIdentity(features.getIDfromMavenCoordinates("dev.other:fixture:osgifeature:1.0.0"), "b".repeat(64))

        assertThrows(IllegalArgumentException::class.java) {
            PluginFailure(
                plugin,
                ModuleIdentity(other, features.getIDfromMavenCoordinates("dev.other:main:jar:1.0.0"), "c".repeat(64)),
                "operation",
                PluginFailurePhase.CONSTRUCT,
                "failed",
            )
        }
    }

    private interface Contract

}
