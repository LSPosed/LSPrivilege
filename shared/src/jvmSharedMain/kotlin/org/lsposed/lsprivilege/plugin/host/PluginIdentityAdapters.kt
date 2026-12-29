package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

internal fun projectIdentity(release: PluginReleaseIdentity, archiveSha256: String): PluginIdentity =
    PluginIdentity(release, archiveSha256)

internal fun projectModuleIdentity(plugin: PluginIdentity, moduleId: String, contentSha256: String): ModuleIdentity =
    ModuleIdentity(plugin, moduleId, contentSha256)

internal fun pluginIdentityFromStored(value: String, archiveSha256: String): PluginIdentity = projectIdentity(projectReleaseFromStored(value), archiveSha256)

internal fun moduleIdentityFromStored(plugin: PluginIdentity, value: String, contentSha256: String): ModuleIdentity {
    if (value.startsWith("plugin-module-v1:")) {
        val parts = value.split(':')
        require(parts.size == 6 && parts[1] == plugin.release.groupId && parts[2] == plugin.release.artifactId &&
            parts[3] == plugin.release.version && parts[4] == plugin.release.variant) { "Stored module release identity differs" }
        return projectModuleIdentity(plugin, parts[5], contentSha256)
    }
    val artifact = legacyStoredCoordinates(value)
    val moduleId = when {
        artifact[1] == plugin.release.artifactId -> "main"
        artifact[1].startsWith("${plugin.release.artifactId}-") -> artifact[1].removePrefix("${plugin.release.artifactId}-")
        else -> error("Stored module identity is outside its release: $value")
    }
    return projectModuleIdentity(plugin, moduleId, contentSha256)
}

/** Existing host records keep their established key encoding while runtime identities use project values. */
internal fun PluginIdentity.storedReleaseKey(): String = release.storedReleaseKey()

internal fun org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity.storedReleaseKey(): String =
    "plugin-release-v1:$groupId:$artifactId:$version:$variant"

internal fun ModuleIdentity.storedModuleKey(): String =
    "plugin-module-v1:${plugin.release.groupId}:${plugin.release.artifactId}:${plugin.release.version}:${plugin.release.variant}:$moduleId"

internal fun projectReleaseFromStored(value: String): PluginReleaseIdentity {
    if (value.startsWith("plugin-release-v1:")) {
        val parts = value.split(':')
        require(parts.size == 5 && parts.drop(1).all(String::isNotBlank)) { "Invalid stored project release identity" }
        return PluginReleaseIdentity(parts[1], parts[2], parts[3], parts[4])
    }
    val legacy = legacyStoredCoordinates(value)
    return PluginReleaseIdentity(legacy[0], legacy[1], legacy.last(), "release")
}

/** Read old persisted Maven-coordinate keys only; no OSGi model or dependency resolution remains. */
private fun legacyStoredCoordinates(value: String): List<String> = value.split(':').also {
    require(it.size in 3..5 && it.all(String::isNotBlank)) { "Invalid stored legacy identity" }
}
