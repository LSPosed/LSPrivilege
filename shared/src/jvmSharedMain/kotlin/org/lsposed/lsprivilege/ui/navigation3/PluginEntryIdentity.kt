package org.lsposed.lsprivilege.ui.navigation3

import kotlinx.serialization.Serializable
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

/** Only immutable identity travels in saved navigation; prepared objects stay in the entry owner. */
@Serializable
data class PluginEntryIdentity(
    val group: String,
    val artifact: String,
    val version: String,
    val variant: String,
    val archiveDigest: String,
    val module: String,
    val moduleDigest: String,
    val point: String,
    val publication: String,
) {
    fun exactRef() = ExactExtensionRef(
        ModuleIdentity(PluginIdentity(PluginReleaseIdentity(group, artifact, version, variant), archiveDigest), module, moduleDigest),
        point, publication,
    )

    companion object {
        fun from(ref: ExactExtensionRef) = PluginEntryIdentity(
            ref.module.plugin.release.groupId, ref.module.plugin.release.artifactId,
            ref.module.plugin.release.version, ref.module.plugin.release.variant,
            ref.module.plugin.archiveSha256, ref.module.moduleId, ref.module.contentSha256,
            ref.extensionPointId, ref.extensionId,
        )
    }
}
