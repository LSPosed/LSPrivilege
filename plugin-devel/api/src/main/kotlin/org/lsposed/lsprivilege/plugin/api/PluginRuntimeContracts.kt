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
    val release: PluginReleaseIdentity,
    val archiveSha256: String,
) {
    internal val defaultManifest: PluginManifestView by lazy { StaticPluginManifestView(this) }
    /** Version independent storage family for ordinary Context state. */
    val stableFamily: String get() = familyHash("${release.groupId}|${release.artifactId}|osgifeature|android")

    init {
        ApiValidation.sha256(archiveSha256)
    }
}

data class PluginReleaseIdentity(
    val groupId: String,
    val artifactId: String,
    val version: String,
    val variant: String,
) {
    init {
        ApiValidation.manifestId(groupId, "release group")
        ApiValidation.manifestId(artifactId, "release artifact")
        require(version.isNotBlank() && version.none(Char::isWhitespace)) { "release version must be nonempty and contain no spaces" }
        ApiValidation.manifestId(variant, "release variant")
    }
}

data class ModuleIdentity(
    val plugin: PluginIdentity,
    val moduleId: String,
    val contentSha256: String,
) {
    /** Version independent storage family for this release module. */
    val stableFamily: String get() = if (moduleId == "main")
        familyHash("${plugin.release.groupId}|${plugin.release.artifactId}|jar|android")
    else familyHash("${plugin.release.groupId}|${plugin.release.artifactId}|plugin-module|$moduleId")

    init {
        ApiValidation.manifestId(moduleId, "module id")
        ApiValidation.sha256(contentSha256)
    }
}

private fun familyHash(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.encodeToByteArray()).joinToString("") { "%02x".format(it) }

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
    /** Static package information and the most recent values computed for this exact Context. */
    val manifest: PluginManifestView
        get() = plugin.defaultManifest
    val resourceLibrary: ResourceLibrary
    val artifacts: ArtifactStore
    val storage: PluginStorage
    val files: PluginFiles
    val settings: DataStore<Preferences>
    fun logger(name: String): Logger
}

private class StaticPluginManifestView(override val plugin: PluginIdentity) : PluginManifestView {
    override val versionName: String get() = plugin.release.version
    override val versionCode: Int? get() = null
    override val author: String? get() = null
    override val updateUrl: String? get() = null
    override val presentation = kotlinx.coroutines.flow.MutableStateFlow(
        PluginManifestPresentation("", plugin.release.artifactId, null, null),
    )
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
