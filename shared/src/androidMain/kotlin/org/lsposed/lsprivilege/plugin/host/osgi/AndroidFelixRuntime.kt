package org.lsposed.lsprivilege.plugin.host.osgi

import android.os.Build
import org.apache.felix.framework.FrameworkFactory
import org.osgi.framework.Bundle
import org.osgi.framework.Constants
import org.osgi.framework.FrameworkEvent
import org.osgi.framework.launch.Framework
import org.osgi.framework.wiring.BundleRevision
import org.osgi.framework.wiring.FrameworkWiring
import java.io.File

/** The execution owner retains frozen files and this handle, even if preparation or stop fails. */
internal class AndroidFelixRuntime private constructor(
    val framework: Framework,
    private val revisions: List<AndroidBundleRevision>,
    private val connector: AndroidModuleConnector,
) {
    private val installed = LinkedHashMap<String, Bundle>()
    val bundles: Map<String, Bundle> get() = synchronized(installed) { installed.toMap() }

    fun start() {
        framework.start()
        val platform = framework.adapt(BundleRevision::class.java).getCapabilities(ANDROID_NAMESPACE)
        check(platform.size == 1 && platform.single().attributes["sdk"] == Build.VERSION.SDK_INT.toLong()) {
            "Android framework capability does not identify the actual device SDK"
        }
        revisions.forEach { revision ->
            // A non-null input stream bypasses ModuleConnector in Felix.
            val bundle = framework.bundleContext.installBundle(revision.location)
            synchronized(installed) { installed[revision.location] = bundle }
        }
    }

    fun resolve() {
        val selected = bundles.values
        check(framework.adapt(FrameworkWiring::class.java).resolveBundles(selected)) {
            "Unresolved Android bundles: " + selected.filter { it.state == Bundle.INSTALLED }.joinToString { it.location }
        }
        connector.freezeResolvedClassSpaces(selected, framework)
    }

    /** Framework stop is not proof that native code or background execution has terminated. */
    fun stop(timeoutMillis: Long): FrameworkEvent {
        require(timeoutMillis > 0)
        framework.stop()
        return framework.waitForStop(timeoutMillis)
    }

    companion object {
        private const val ANDROID_NAMESPACE = "org.lsposed.lsprivilege.android"

        /** Creation does not start execution: the caller owns the handle before any bundle preparation. */
        fun create(
            storage: File,
            revisions: Collection<AndroidBundleRevision>,
            systemPackageExports: List<String>,
            properties: Map<String, String> = emptyMap(),
            materialLifetime: AndroidMaterialLifetime? = null,
        ): AndroidFelixRuntime {
            val frozen = revisions.toList()
            val connector = AndroidModuleConnector(frozen, materialLifetime)
            val configuration = properties + mapOf(
                Constants.FRAMEWORK_STORAGE to storage.absolutePath,
                Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA to systemPackageExports.joinToString(","),
                Constants.FRAMEWORK_SYSTEMCAPABILITIES_EXTRA to listOfNotNull(
                    properties[Constants.FRAMEWORK_SYSTEMCAPABILITIES_EXTRA]?.takeIf { it.isNotBlank() },
                    "$ANDROID_NAMESPACE;sdk:Long=${Build.VERSION.SDK_INT}",
                ).joinToString(","),
            )
            return AndroidFelixRuntime(FrameworkFactory().newFramework(configuration, connector), frozen, connector)
        }
    }
}
