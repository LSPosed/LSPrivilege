package org.lsposed.lsprivilege.plugin.host.osgi

import org.osgi.framework.Bundle
import org.osgi.framework.BundleContext
import org.osgi.framework.Constants
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleWiring
import org.osgi.service.cm.ConfigurationAdmin
import org.osgi.service.component.runtime.ServiceComponentRuntime
import org.osgi.util.tracker.ServiceTracker

/** Holds standard service uses; execution ownership and physical termination remain outside DS. */
internal class AndroidComponentServices(private val runtime: AndroidFelixRuntime) : AutoCloseable {
    private var configuration: ServiceTracker<ConfigurationAdmin, ConfigurationAdmin>? = null
    private var components: ServiceTracker<ServiceComponentRuntime, ServiceComponentRuntime>? = null

    /** Called after framework start/resolve and before business bundle activation. Retain this handle on failure. */
    fun start(configAdminLocation: String, scrLocation: String, timeoutMillis: Long) {
        require(timeoutMillis > 0)
        check(configuration == null && components == null) { "Component services already started" }
        val cm = runtime.bundles.getValue(configAdminLocation)
        val scr = runtime.bundles.getValue(scrLocation)
        requireSystemApi(cm, "org.osgi.service.cm")
        requireSystemApi(scr, "org.osgi.service.cm")
        requireSystemApi(scr, "org.osgi.service.component.runtime")
        val configuration = exactPlatformServiceTracker(runtime.framework.bundleContext, ConfigurationAdmin::class.java, cm)
        val components = exactPlatformServiceTracker(runtime.framework.bundleContext, ServiceComponentRuntime::class.java, scr)
        this.configuration = configuration
        this.components = components
        configuration.open()
        components.open()
        cm.start(Bundle.START_TRANSIENT)
        scr.start(Bundle.START_TRANSIENT)
        checkNotNull(configuration.waitForService(timeoutMillis)) { "ConfigurationAdmin did not become available" }
        checkNotNull(components.waitForService(timeoutMillis)) { "ServiceComponentRuntime did not become available" }
        check(configuration.serviceReference.bundle == cm) { "ConfigurationAdmin came from an unexpected bundle" }
        check(components.serviceReference.bundle == scr) { "ServiceComponentRuntime came from an unexpected bundle" }
    }

    val configurationAdmin: ConfigurationAdmin
        get() = checkNotNull(configuration?.service) { "ConfigurationAdmin is unavailable" }
    val componentRuntime: ServiceComponentRuntime
        get() = checkNotNull(components?.service) { "ServiceComponentRuntime is unavailable" }

    override fun close() {
        try { components?.close() } finally { configuration?.close() }
    }

    private fun requireSystemApi(bundle: Bundle, packageName: String) {
        val wire = bundle.adapt(BundleWiring::class.java).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE)
            .singleOrNull { it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == packageName }
        check(wire?.providerWiring?.bundle === runtime.framework) {
            "${bundle.location} must use the Host API class space for $packageName"
        }
    }

    companion object {
        /** Versions of the actual App dependencies; these are not fake JavaSE capabilities. */
        val systemPackageExports = listOf(
            "org.lsposed.lsprivilege.plugin.api.internal",
            "org.koin.core.scope;version=4.2.2",
            "org.koin.core.qualifier;version=4.2.2",
            "kotlin.reflect",
            "org.osgi.service.cm;version=1.6.1",
            "org.osgi.service.component;version=1.5.1",
            "org.osgi.service.component.runtime;version=1.5.0",
            "org.osgi.service.component.runtime.dto;version=1.5.0",
            "org.osgi.util.function;version=1.2.0",
            "org.osgi.util.promise;version=1.3.0",
            "javax.xml.parsers", "org.xml.sax", "org.xml.sax.helpers",
        )
    }
}

/** Registry-owned bundle identity prevents ranking changes from selecting another provider. */
internal fun <S : Any> exactPlatformServiceTracker(
    context: BundleContext,
    type: Class<S>,
    provider: Bundle,
): ServiceTracker<S, S> = ServiceTracker<S, S>(
    context,
    context.createFilter("(&(${Constants.OBJECTCLASS}=${type.name})(${Constants.SERVICE_BUNDLEID}=${provider.bundleId}))"),
    null,
)
