package org.lsposed.lsprivilege.ui.navigation3

import kotlinx.serialization.Serializable
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

/** Only immutable identity travels in saved navigation; prepared objects stay in the entry owner. */
@Serializable
data class PluginEntryIdentity(
    val authorPackage: String,
    val groupPackage: String,
    val id: String,
    val versionCode: Long,
    val contractHash: String,
    val module: String,
    val point: String,
    val publication: String,
) {
    fun exactRef() = ExactExtensionRef(
        ModuleIdentity(PluginIdentity(PluginReleaseIdentity(authorPackage, groupPackage, id, versionCode, contractHash)), module),
        point, publication,
    )

    companion object {
        fun from(ref: ExactExtensionRef) = PluginEntryIdentity(
            ref.module.plugin.release.authorPackage, ref.module.plugin.release.groupPackage, ref.module.plugin.release.id,
            ref.module.plugin.release.versionCode, ref.module.plugin.release.contractHash,
            ref.module.moduleId,
            ref.extensionPointId, ref.extensionId,
        )
    }
}
