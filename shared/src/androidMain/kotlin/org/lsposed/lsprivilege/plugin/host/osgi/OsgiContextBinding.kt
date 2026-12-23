package org.lsposed.lsprivilege.plugin.host.osgi

import java.util.Hashtable
import org.osgi.service.cm.Configuration
import org.osgi.service.cm.ConfigurationAdmin

/** Prepare before starting the consumer bundle. Configuration Admin and SCR perform the binding. */
internal class OsgiContextBinding private constructor(
    private val configuration: Configuration,
) : AutoCloseable {
    val configurationPid: String get() = configuration.pid

    override fun close() = configuration.delete()

    companion object {
        fun prepare(admin: ConfigurationAdmin, componentPid: String,
                    bundleLocation: String): OsgiContextBinding {
            var ownedConfiguration: Configuration? = null
            try {
                val configuration = admin.createFactoryConfiguration(componentPid, bundleLocation)
                ownedConfiguration = configuration
                val properties = Hashtable<String, Any>()
                configuration.update(properties)
                return OsgiContextBinding(configuration)
            } catch (failure: Throwable) {
                ownedConfiguration?.let { runCatching { it.delete() }.onFailure(failure::addSuppressed) }
                throw failure
            }
        }
    }
}
