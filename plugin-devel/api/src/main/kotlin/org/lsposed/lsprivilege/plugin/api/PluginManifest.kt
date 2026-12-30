package org.lsposed.lsprivilege.plugin.api

import kotlinx.coroutines.flow.StateFlow

/** Optional plugin-authored display values. The framework supplies the exact PluginContext. */
interface PluginManifest {
    fun displayName(context: PluginContext): String? = null
    fun description(context: PluginContext): String? = null
    /** Resource id declared by the package and owned by this implementation's exact module. */
    fun icon(context: PluginContext): String? = null
}

/** An icon is bound to an exact module, so a later installation cannot retarget the resource. */
class PluginManifestIconRef(
    val owner: ModuleIdentity,
    val resourceId: String,
    private val openResource: () -> PluginFileOpenResult,
) {
    init { require(resourceId.isNotBlank()) { "Plugin icon resource id must not be blank" } }

    /** Opens this captured resource; the caller closes a returned Found.source. */
    fun open(): PluginFileOpenResult = openResource()
}

/** Latest values for one exact Context and locale; static fallbacks are already applied. */
data class PluginManifestPresentation(
    val locale: String,
    val displayName: String,
    val description: String?,
    val icon: PluginManifestIconRef?,
)

/** Read-only package metadata plus the latest presentation values for an existing exact Context. */
interface PluginManifestView {
    val plugin: PluginIdentity
    val versionName: String
    val versionCode: Int?
    val author: String?
    val updateUrl: String?
    val presentation: StateFlow<PluginManifestPresentation>

    val displayName: String get() = presentation.value.displayName
    val description: String? get() = presentation.value.description
    val icon: PluginManifestIconRef? get() = presentation.value.icon
}
