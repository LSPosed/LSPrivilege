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
import org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph

/** Provider-specific inputs held by the caller's ordinary object graph. */
internal class OsgiPluginContext(
    override val plugin: PluginIdentity,
    override val module: ModuleIdentity,
    configuration: kotlinx.serialization.json.JsonObject,
    override val operations: Operations,
    override val extensions: ExtensionArea,
    override val localization: PluginLocalization,
    override val resourceLibrary: ResourceLibrary,
    override val storage: PluginStorage,
    override val files: PluginFiles,
    override val settings: DataStore<Preferences>,
    private val loggers: (String) -> Logger,
) : PluginContext {
    private val configurationText = configuration.toString()
    override val configuration: kotlinx.serialization.json.JsonObject
        get() = kotlinx.serialization.json.Json.parseToJsonElement(configurationText) as kotlinx.serialization.json.JsonObject
    init { require(module.plugin == plugin) }
    override fun logger(name: String): Logger = loggers(name)
}

/** A frozen point-to-definition selection, never a framework-held business instance cache. */
internal class OsgiExtensionArea(
    private val graph: () -> CallerDefinitionGraph,
    selected: Map<String, List<String>>,
    diagnostics: Map<String, StandardBindingDiagnostic> = emptyMap(),
) : ExtensionArea {
    private val selected = selected.mapValues { it.value.toList() }
    private val diagnostics = diagnostics.toMap()

    override fun <T : Any> extensions(point: ExtensionPointName<T>): List<T> {
        check(diagnostics[point.name] == null) { diagnostics.getValue(point.name).toString() }
        return checkNotNull(selected[point.name]) { "MissingExtensionSelection: no frozen collection for ${point.name}" }.map { key ->
            val service = graph().get(key)
            check(point.type.isInstance(service)) { "Contribution class space does not match ${point.name}: $key" }
            checkNotNull(point.type.cast(service))
        }
    }
}
