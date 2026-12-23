package org.lsposed.lsprivilege.plugin.host.osgi

import java.util.Hashtable
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.osgi.framework.BundleContext
import org.osgi.framework.Constants
import org.osgi.framework.ServiceRegistration
import org.osgi.service.cm.Configuration
import org.osgi.service.cm.ConfigurationAdmin

/** Prepare before starting the consumer bundle. Configuration Admin and SCR perform the binding. */
internal class OsgiContextBinding private constructor(
    private val registration: ServiceRegistration<PluginContext>,
    private val configuration: Configuration,
) : AutoCloseable {
    val configurationPid: String get() = configuration.pid
    val serviceId: Long get() = registration.reference.getProperty(Constants.SERVICE_ID) as Long

    override fun close() {
        var failure: Throwable? = null
        listOf<() -> Unit>({ configuration.delete() }, { registration.unregister() }).forEach { close ->
            try { close() } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    companion object {
        fun prepare(context: BundleContext, admin: ConfigurationAdmin, componentPid: String,
                    bundleLocation: String, pluginContext: PluginContext): OsgiContextBinding {
            val registration = context.registerService(PluginContext::class.java, pluginContext, null)
            var ownedConfiguration: Configuration? = null
            try {
                val configuration = admin.createFactoryConfiguration(componentPid, bundleLocation)
                ownedConfiguration = configuration
                val properties = Hashtable<String, Any>()
                properties["pluginContext.target"] = "(${Constants.SERVICE_ID}=${registration.reference.getProperty(Constants.SERVICE_ID)})"
                configuration.update(properties)
                return OsgiContextBinding(registration, configuration)
            } catch (failure: Throwable) {
                ownedConfiguration?.let { runCatching { it.delete() }.onFailure(failure::addSuppressed) }
                runCatching { registration.unregister() }.onFailure(failure::addSuppressed)
                throw failure
            }
        }
    }
}
