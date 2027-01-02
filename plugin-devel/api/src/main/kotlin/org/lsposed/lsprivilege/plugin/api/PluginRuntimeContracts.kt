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
    val authorPackage: String,
    val groupPackage: String,
    val id: String,
) {
    init {
        identityPackage(authorPackage, "authorPackage")
        identityPackage(groupPackage, "groupPackage")
        ApiValidation.manifestId(id, "plugin local id")
    }
}

data class PluginIdentity(val release: PluginReleaseIdentity) {
    /** Version independent ordinary data family; all three namespaces keep separate boundaries. */
    val stableFamily: String get() = familyHash(familyKey(release.authorPackage, release.groupPackage, release.id, "plugin"))
}

/** The complete declaration identity; target and material digests are not identity dimensions. */
data class PluginReleaseIdentity(
    val authorPackage: String,
    val groupPackage: String,
    val id: String,
    val versionCode: Long,
    val contractHash: String,
) {
    val coordinate: PluginCoordinate get() = PluginCoordinate(authorPackage, groupPackage, id)
    init {
        identityPackage(authorPackage, "authorPackage")
        identityPackage(groupPackage, "groupPackage")
        ApiValidation.manifestId(id, "plugin local id")
        ApiValidation.sha256(contractHash)
    }
}

private fun identityPackage(value: String, field: String) {
    require(value.split('.').all { it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) }) { "$field must be a package name" }
}

private fun familyKey(vararg values: String): String = values.joinToString(":") { "${it.length}:$it" }

data class ModuleIdentity(
    val plugin: PluginIdentity,
    val moduleId: String,
) {
    /** Version independent storage family for this release module. */
    val stableFamily: String get() = familyHash(familyKey(plugin.release.authorPackage,
        plugin.release.groupPackage, plugin.release.id, "module", moduleId))

    init {
        ApiValidation.manifestId(moduleId, "module id")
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
    /** The same frozen members and order as extensions(point), without constructing them. */
    fun <T : Any> references(point: ExtensionPointName<T>): List<ExactExtensionRef>
}

interface PluginContext {
    val plugin: PluginIdentity
    val operations: Operations
    val extensions: ExtensionArea
    val localization: PluginLocalization
    val files: PluginFiles
    /** Static package information and the most recent values computed for this exact Context. */
    val manifest: PluginManifestView
    val resourceLibrary: ResourceLibrary
    val artifacts: ArtifactStore
}

/** Services whose source and persistent paths belong to one exact code module. */
interface PluginModule {
    val identity: ModuleIdentity
    val storage: PluginStorage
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
