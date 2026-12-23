package org.lsposed.lsprivilege.plugin.host.osgi

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.osgi.framework.FrameworkEvent
import org.osgi.framework.wiring.BundleWiring

/** Exercises the production Connect startup on Android, including resource-only revisions. */
@RunWith(AndroidJUnit4::class)
class AndroidFelixRuntimeDeviceTest {
    @Test
    fun startsFrameworkAndRetainsDistinctResourcesForTwoBundleVersions() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "felix-android-").toFile()
        val revisions = listOf("1.0.0", "2.0.0").map { version ->
            val archive = File(root, "resources-$version.jar")
            val manifest = Manifest().apply {
                mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
                mainAttributes.putValue("Bundle-ManifestVersion", "2")
                mainAttributes.putValue("Bundle-SymbolicName", "example.resources")
                mainAttributes.putValue("Bundle-Version", version)
            }
            JarOutputStream(archive.outputStream(), manifest).use { output ->
                output.putNextEntry(JarEntry("version.txt"))
                output.write(version.toByteArray())
                output.closeEntry()
            }
            AndroidBundleRevision("test:resources:$version", archive, listOf(archive))
        }
        val runtime = AndroidFelixRuntime.create(File(root, "framework"), revisions, emptyList())
        try {
            runtime.start()
            runtime.resolve()
            val first = runtime.bundles.getValue("test:resources:1.0.0")
            val second = runtime.bundles.getValue("test:resources:2.0.0")
            assertNotSame(first, second)
            assertNotSame(first.adapt(BundleWiring::class.java).classLoader, second.adapt(BundleWiring::class.java).classLoader)
            assertEquals("1.0.0", first.getResource("version.txt").openStream().bufferedReader().use { it.readText() })
            assertEquals("2.0.0", second.getResource("version.txt").openStream().bufferedReader().use { it.readText() })
        } finally {
            // Retain artifacts if stop times out; deleting them would hide a live-framework failure.
            val event = runtime.stop(10_000)
            val stopped = event.type == FrameworkEvent.STOPPED
            if (stopped) root.deleteRecursively()
            assertEquals(FrameworkEvent.STOPPED, event.type)
        }
    }
}
