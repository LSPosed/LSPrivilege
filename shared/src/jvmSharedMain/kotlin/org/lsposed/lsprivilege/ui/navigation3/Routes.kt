package org.lsposed.lsprivilege.ui.navigation3

import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * Type-safe navigation keys for miuix-nav.
 * Each destination is a NavKey (data object/data class) and can be saved/restored in the back stack.
 */
@Serializable
sealed interface Route : NavKey {
    @Serializable
    data object Main : Route

    @Serializable
    data object About : Route

    @Serializable
    data object ColorPalette : Route

    @Serializable
    data class PluginDetails(val pluginKey: String) : Route

    @Serializable
    data class PluginUi(val entry: PluginEntryIdentity) : Route

    @Serializable
    data class PluginEntrySelection(val entry: PluginEntryIdentity) : Route

    @Serializable
    data object PluginSelectionDirectory : Route

    @Serializable
    data object PluginLoadIssues : Route

    @Serializable
    data class PluginSelectionManagement(val target: org.lsposed.lsprivilege.PluginEntrySelectionTarget) : Route

    @Serializable
    data object PluginRepository : Route

    @Serializable
    data object PluginInstallation : Route

    @Serializable
    data class PluginInstallationDetails(val kind: String) : Route

    @Serializable
    data class PluginRepositorySource(val repositoryId: String? = null) : Route

    @Serializable
    data class PluginRepositoryRelease(val releaseKey: String) : Route

}
