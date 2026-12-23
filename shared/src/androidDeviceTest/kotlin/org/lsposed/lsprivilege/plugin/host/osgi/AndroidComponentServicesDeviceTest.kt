package org.lsposed.lsprivilege.plugin.host.osgi

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.Hashtable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.osgi.framework.FrameworkEvent

/** Uses the normal platform artifact producers, production Connect and actual SCR/ConfigAdmin bundles. */
@RunWith(AndroidJUnit4::class)
class AndroidComponentServicesDeviceTest {
    @Test fun startsStandardComponentServicesAndUpdatesReadsDeletesTypedConfiguration() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "android-components-").toFile()
        val prepared = mutableListOf<MaterializedAndroidBundle>()
        var runtime: AndroidFelixRuntime? = null
        var services: AndroidComponentServices? = null
        try {
            for (name in listOf("configadmin", "scr")) {
                val file = File(root, "$name.jar")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("osgi-runtime/$name.jar")) {
                    "Missing Gradle platform runtime artifact $name"
                }.use { source -> file.outputStream().use(source::copyTo) }
                prepared += AndroidBundleMaterializer.materialize(
                    "platform:$name", file, File(root, "prepared"), android.os.Build.SUPPORTED_ABIS.first(),
                    retainedInputs = AutoCloseable { }, // This test owns the immutable source root until framework termination.
                )
            }
            val opened = AndroidFelixRuntime.create(File(root, "framework"), prepared.map { it.revision }, AndroidComponentServices.systemPackageExports)
            runtime = opened
            opened.start()
            opened.resolve()
            val components = AndroidComponentServices(opened)
            services = components
            components.start("platform:configadmin", "platform:scr", 10_000)
            assertNotNull(components.componentRuntime.getComponentDescriptionDTOs())
            val configuration = components.configurationAdmin.getConfiguration("qualification.android.components", null)
            configuration.update(Hashtable<String, Any>().apply { put("value", "configured") })
            assertEquals("configured", configuration.properties["value"])
            assertEquals(configuration.pid, components.configurationAdmin.getConfiguration(configuration.pid, null).pid)
            configuration.delete()
        } finally {
            try { services?.close() } finally {
            val stopped = runtime?.stop(10_000)?.type ?: FrameworkEvent.STOPPED
            if (stopped == FrameworkEvent.STOPPED) {
                prepared.asReversed().forEach { it.close() }
                root.deleteRecursively()
            }
            assertEquals(FrameworkEvent.STOPPED, stopped)
            }
        }
    }
}
