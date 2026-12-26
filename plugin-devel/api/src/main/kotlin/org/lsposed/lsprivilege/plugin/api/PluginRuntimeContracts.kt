package org.lsposed.lsprivilege.plugin.api

import org.apache.logging.log4j.Logger
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.serialization.Serializable

data class PluginRuntimeTarget(
    val platform: PluginPlatform,
    val architecture: PluginArchitecture,
    val minimumPlatformVersion: Int?,
) {
    init {
        require(minimumPlatformVersion == null || minimumPlatformVersion >= 0) {
            "minimumPlatformVersion must not be negative"
        }
    }
}

@Serializable
data class PluginCoordinate(
    val groupId: String,
    val pluginId: String,
) {
    init {
        ApiValidation.manifestId(groupId, "groupId")
        ApiValidation.manifestId(pluginId, "pluginId")
    }
}

data class PluginIdentity(
    val feature: org.osgi.service.feature.ID,
    val archiveSha256: String,
) {
    init { ApiValidation.sha256(archiveSha256) }
}

data class ModuleIdentity(
    val plugin: PluginIdentity,
    val artifact: org.osgi.service.feature.ID,
    val contentSha256: String,
) {
    init { ApiValidation.sha256(contentSha256) }
}

class ExtensionPointName<T : Any>(
    val name: String,
    val type: Class<T>,
) {
    init {
        ApiValidation.manifestId(name, "extension point name")
    }
}

interface ExtensionArea {
    fun <T : Any> extensions(point: ExtensionPointName<T>): List<T>
}

interface PluginContext {
    /** Frozen configuration for this exact publication; independent of mutable user settings. */
    val configuration: kotlinx.serialization.json.JsonObject
        get() = kotlinx.serialization.json.JsonObject(emptyMap())
    val plugin: PluginIdentity
    val module: ModuleIdentity
    val operations: Operations
    val extensions: ExtensionArea
    val localization: PluginLocalization
    val resourceLibrary: ResourceLibrary
    val artifacts: ArtifactStore
    val storage: PluginStorage
    val files: PluginFiles
    val settings: DataStore<Preferences>
    fun logger(name: String): Logger
}

enum class PluginFailurePhase {
    LOAD_CLASS,
    VALIDATE,
    CONSTRUCT,
    CLOSE,
}

class PluginFailure(
    val plugin: PluginIdentity,
    val module: ModuleIdentity,
    val subject: String,
    val phase: PluginFailurePhase,
    val detail: String,
    cause: Throwable? = null,
) : RuntimeException(detail, cause) {
    init {
        require(module.plugin == plugin) { "module must belong to plugin" }
        ApiValidation.stableCode(subject, "failure subject")
        require(detail.isNotBlank()) { "failure detail must not be blank" }
    }
}
