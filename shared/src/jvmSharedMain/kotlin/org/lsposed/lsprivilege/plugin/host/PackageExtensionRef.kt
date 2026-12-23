package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginCoordinate

/** References in the retired package/worker records are not SDK Feature identities. */
internal data class PackageExtensionRef(val plugin: PluginPackageIdentity, val moduleId: String,
    val extensionPointId: String, val extensionId: String) {
    fun stable() = StablePackageExtensionRef(plugin.coordinate, moduleId, extensionPointId, extensionId)
}
internal data class StablePackageExtensionRef(val plugin: PluginCoordinate, val moduleId: String,
    val extensionPointId: String, val extensionId: String)
internal fun InstalledPluginPackage.toPackageReferenceIdentity(): PluginPackageIdentity = identity
internal fun PluginPackageIdentity.toPackageReferenceIdentity(): PluginPackageIdentity = this
internal fun PluginPackageIdentity.toPackageIdentity(): PluginPackageIdentity = this
