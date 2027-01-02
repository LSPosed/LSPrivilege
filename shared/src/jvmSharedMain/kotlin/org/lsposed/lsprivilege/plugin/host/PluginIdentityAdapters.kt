package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

internal fun projectIdentity(release: PluginReleaseIdentity): PluginIdentity =
    PluginIdentity(release)

internal fun projectModuleIdentity(plugin: PluginIdentity, moduleId: String): ModuleIdentity =
    ModuleIdentity(plugin, moduleId)

internal fun pluginIdentityFromStored(value: String): PluginIdentity = projectIdentity(projectReleaseFromStored(value))

internal fun moduleIdentityFromStored(plugin: PluginIdentity, value: String): ModuleIdentity {
    val marker = plugin.release.storedReleaseKey() + ":module:"
    require(value.startsWith(marker)) { "Legacy module identity lacks the complete declared identity; rebuild or select its source again" }
    return projectModuleIdentity(plugin, value.removePrefix(marker))
}

internal fun PluginIdentity.storedReleaseKey(): String = release.storedReleaseKey()
internal fun PluginReleaseIdentity.storedReleaseKey(): String =
    "plugin-identity-v2:$authorPackage:$groupPackage:$id:$versionCode:$contractHash"
internal fun ModuleIdentity.storedModuleKey(): String = "${plugin.release.storedReleaseKey()}:module:$moduleId"

internal class LegacyPluginIdentityException(value: String) : IllegalArgumentException(
    "Legacy plugin identity $value has no authorPackage/groupPackage/contractHash; original data is retained and needs an explicit rebuilt source")

internal fun projectReleaseFromStored(value: String): PluginReleaseIdentity {
    val parts = value.split(':')
    if (parts.firstOrNull() != "plugin-identity-v2") throw LegacyPluginIdentityException(value)
    require(parts.size == 6) { "Incomplete declared plugin identity: $value" }
    return PluginReleaseIdentity(parts[1], parts[2], parts[3], parts[4].toLong(), parts[5])
}

/** Transport packages expose declared plugins; only the installation state selects different material. */
internal fun org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution.installation(
    release: PluginReleaseIdentity,
): InstalledFeatureIdentity = InstalledFeatureIdentity(release)

internal fun org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution.materialSource(
    release: PluginReleaseIdentity,
): PluginMaterialSource {
    val plugin = releases.single { it.identity == release }
    val bundle = bundleFor(release, plugin.moduleIds.first())
    require(plugin.moduleIds.all { bundleFor(release, it).let { member ->
        member.path == bundle.path && member.sha256 == bundle.sha256 && member.size == bundle.size
    } }) { "Plugin modules do not belong to one complete release JAR: $release" }
    return PluginMaterialSource(archiveSha256, bundle.path, bundle.sha256, bundle.size)
}

internal expect fun pluginMaterialPlatform(): String

/** Returns only a proved current plugin; legacy conflicts are reported separately by the same state. */
internal fun pluginInstallations(
    inventory: List<org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution>,
    state: FeatureManagementState,
): Map<InstalledFeatureIdentity, org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution> =
    inventory.map { it.platformView() }.flatMap { source -> source.releases.map { source.installation(it.identity) to source } }
        .groupBy({ it.first }, { it.second }).mapNotNull { (identity, sources) ->
            if (identity in state.diagnostics) return@mapNotNull null
            val selected = state.materials[identity]
            val matching = if (selected != null) sources.filter { source -> source.materialSource(identity.release).let {
                it.sha256 == selected.sha256 && it.size == selected.size && it.relativePath == selected.relativePath
            } }.sortedBy { if (it.archiveSha256 == selected.archiveSha256) 0 else 1 }
                else {
                    val bytes = sources.map { it.materialSource(identity.release).let { material -> material.sha256 to material.size } }.distinct()
                    if (bytes.size != 1) return@mapNotNull null
                    sources
                }
            // Equal verified bytes have interchangeable readers; their ZIP does not affect runtime semantics.
            matching.firstOrNull()?.let { identity to it }
        }.toMap()

internal fun pluginMaterialDiagnostics(
    inventory: List<org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution>, state: FeatureManagementState,
): Map<InstalledFeatureIdentity, String> = inventory.map { it.platformView() }.flatMap { source -> source.releases.map { source.installation(it.identity) to source } }
    .groupBy({ it.first }, { it.second }).mapNotNull { (plugin, sources) ->
        val expected = state.materials[plugin]
        val facts = sources.map { it.materialSource(plugin.release) }
        val detail = when {
            expected != null && facts.none { it.sha256 == expected.sha256 && it.size == expected.size && it.relativePath == expected.relativePath } ->
                "Current material for ${plugin.release} is unavailable; install the selected product again"
            expected == null && facts.map { it.sha256 to it.size }.distinct().size > 1 ->
                "Different installed products declare ${plugin.release}; choose the current material through installation"
            else -> null
        }
        detail?.let { plugin to it }
    }.toMap()
