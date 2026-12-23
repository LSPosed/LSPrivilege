package org.lsposed.lsprivilege.plugin.host.osgi

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import org.apache.logging.log4j.Logger
import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.Operations
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginFiles
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginLocalization
import org.lsposed.lsprivilege.plugin.api.PluginStorage
import org.lsposed.lsprivilege.plugin.api.ResourceLibrary
import org.osgi.framework.BundleContext
import org.osgi.framework.ServiceReference

/** Composition of existing product services; SCR still owns all plugin component instances. */
internal class OsgiPluginContext(
    override val plugin: PluginIdentity,
    override val module: ModuleIdentity,
    override val operations: Operations,
    override val extensions: ExtensionArea,
    override val localization: PluginLocalization,
    override val resourceLibrary: ResourceLibrary,
    override val storage: PluginStorage,
    override val files: PluginFiles,
    override val settings: DataStore<Preferences>,
    private val loggers: (String) -> Logger,
) : PluginContext {
    init { require(module.plugin == plugin) }
    override fun logger(name: String): Logger = loggers(name)
}

/** A prepared selection of exact registry references. This is not an implementation instance container. */
internal class OsgiExtensionArea(
    private val context: BundleContext,
    selected: Collection<ServiceReference<*>>,
) : ExtensionArea, AutoCloseable {
    private val selected = selected.toList()
    private val borrowed = ArrayList<ServiceReference<*>>()
    private var closed = false

    @Synchronized override fun <T : Any> extensions(point: ExtensionPointName<T>): List<T> {
        check(!closed) { "Extension selection is closed" }
        return selected.filter { it.getProperty("lsprivilege.extension.point") == point.name }.map { reference ->
            val service = checkNotNull(context.getService(reference)) { "Selected contribution is unavailable: $reference" }
            borrowed += reference
            check(point.type.isInstance(service)) { "Contribution class space does not match ${point.name}: $reference" }
            point.type.cast(service)
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        borrowed.asReversed().forEach { context.ungetService(it) }
        borrowed.clear()
    }
}
