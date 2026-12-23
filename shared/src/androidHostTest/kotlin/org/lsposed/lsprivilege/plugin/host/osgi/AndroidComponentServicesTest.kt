package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.framework.FrameworkFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.osgi.framework.Constants
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Hashtable
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

class AndroidComponentServicesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun exactProviderSurvivesCompetingRankingAndDoesNotFallbackAfterRemoval() {
        val framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path))
        try {
            framework.start()
            val selected = framework.bundleContext.installBundle("selected", ByteArrayInputStream(bundle("selected")))
            val competitor = framework.bundleContext.installBundle("competitor", ByteArrayInputStream(bundle("competitor")))
            selected.start()
            competitor.start()
            val tracker = exactPlatformServiceTracker(framework.bundleContext, Runnable::class.java, selected)
            tracker.open()
            try {
                val original = Runnable { }
                val registration = selected.bundleContext.registerService(Runnable::class.java, original, null)
                assertSame(original, tracker.waitForService(1_000))
                val competing = competitor.bundleContext.registerService(Runnable::class.java, Runnable { },
                    Hashtable<String, Any>().apply { put(Constants.SERVICE_RANKING, Int.MAX_VALUE) })
                assertSame(original, tracker.service)
                assertSame(selected, tracker.serviceReference.bundle)
                registration.unregister()
                assertNull(tracker.service)
                assertTrue(runCatching { checkNotNull(tracker.service) }.exceptionOrNull() is IllegalStateException)
                competing.unregister()
            } finally { tracker.close() }
        } finally {
            framework.stop()
            framework.waitForStop(10_000)
        }
    }

    private fun bundle(name: String): ByteArray {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue(Constants.BUNDLE_MANIFESTVERSION, "2")
            mainAttributes.putValue(Constants.BUNDLE_SYMBOLICNAME, name)
        }
        return ByteArrayOutputStream().also { output -> JarOutputStream(output, manifest).close() }.toByteArray()
    }
}
