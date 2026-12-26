package org.lsposed.lsprivilege.plugin.api

enum class PluginMigrationScopeKind {
    RESOURCE,
    SETTINGS,
    STORAGE,
}

data class PluginMigrationDescriptor(
    val owner: PluginCoordinate,
    val scopeKind: PluginMigrationScopeKind,
    val scopeId: String,
    val fromVersion: Long,
    val toVersion: Long,
    val idempotencyKey: String,
    val implementation: ExactExtensionRef,
    val sourceContract: ResourceContractId? = null,
    val targetContract: ResourceContractId? = null,
    val targetCodec: ExactExtensionRef? = null,
) {
    init {
        ApiValidation.stableCode(scopeId, "migration scope id")
        require(fromVersion >= 0 && toVersion > fromVersion) { "migration versions must increase" }
        ApiValidation.stableCode(idempotencyKey, "migration idempotency key")
        require(implementation.module.plugin.feature.groupId == owner.groupId &&
            implementation.module.plugin.feature.artifactId == owner.pluginId) { "migration implementation must belong to its owner" }
        if (scopeKind == PluginMigrationScopeKind.RESOURCE) {
            require(sourceContract != null && targetContract != null && targetCodec != null) {
                "resource migration must declare source contract, target contract and target codec"
            }
        } else {
            require(sourceContract == null && targetContract == null && targetCodec == null) {
                "settings/storage migration cannot declare resource contract fields"
            }
        }
    }
}

data class PluginMigrationInput(
    val id: String,
    val revision: Long,
    val mediaType: String,
    val payload: ReadablePayload,
    val contract: ResourceContractId? = null,
) {
    init {
        ApiValidation.stableCode(id, "migration input id")
        require(revision >= 0) { "migration input revision must not be negative" }
        ApiValidation.stableCode(mediaType, "migration input media type")
    }
}

data class PluginMigrationOutput(
    val id: String,
    val mediaType: String,
    val payload: ReadablePayload,
    val contract: ResourceContractId? = null,
) {
    init {
        ApiValidation.stableCode(id, "migration output id")
        ApiValidation.stableCode(mediaType, "migration output media type")
    }
}

interface PluginMigrationContext {
    val descriptor: PluginMigrationDescriptor
    val inputs: List<PluginMigrationInput>
}

interface PluginDataMigration {
    suspend fun prepare(context: PluginMigrationContext): List<PluginMigrationOutput>
}
