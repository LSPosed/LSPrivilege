package org.lsposed.lsprivilege

import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

data class PluginRepositoryUiState(
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val sources: List<PluginRepositorySourceUi> = emptyList(),
    val releases: List<PluginRepositoryReleaseUi> = emptyList(),
    val downloads: List<PluginRepositoryDownloadUi> = emptyList(),
    val failure: String? = null,
)

data class PluginRepositoryKeyUi(val keyId: String, val publicKeyBase64: String)

data class PluginRepositorySourceUi(
    val repositoryId: String,
    val baseUrl: String?,
    val enabled: Boolean,
    val revision: Long?,
    val pinnedKeys: List<PluginRepositoryKeyUi>,
    val configurationFailure: String?,
    val catalogGeneration: Long?,
    val stale: Boolean,
    val lastFailure: String?,
)

data class PluginRepositoryConfigInput(
    val repositoryId: String,
    val baseUrl: String,
    val enabled: Boolean,
    val pinnedKeys: List<PluginRepositoryKeyUi>,
    val expectedRevision: Long? = null,
)

data class PluginRepositoryReleaseUi(
    val repositoryId: String,
    val catalogGeneration: Long,
    val release: PluginReleaseIdentity,
    val descriptionSha256: String,
    val archiveSha256: String,
    val archiveLength: Long,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val author: String,
    val description: String,
    val installed: Boolean?,
    val verifiedPlugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity? = null,
) {
    val key: String get() = listOf(repositoryId, catalogGeneration.toString(), release.groupPackage,
        release.authorPackage, release.id, release.versionCode.toString(), release.contractHash, descriptionSha256, archiveSha256)
        .joinToString(":") { "${it.length}:$it" }
}

/** Status and byte counts come from the existing download coordinator, without a parallel job model. */
data class PluginRepositoryDownloadUi(
    val downloadId: String,
    val repositoryId: String,
    val release: PluginReleaseIdentity,
    val status: String,
    val bytesRead: Long,
    val totalBytes: Long,
    val diagnostic: String?,
    val versionName: String,
    val versionCode: Long,
)
