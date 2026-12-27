package org.lsposed.lsprivilege.plugin.operation.ksp

import kotlinx.serialization.json.JsonObject

internal data class DefinitionProviderPublication(
    val implementation: String,
    val service: String,
    val contractId: String,
    val contributionId: String,
    val extension: Boolean,
    val cardinality: String?,
    val shape: String?,
    val shapeGaps: List<String>,
    val definitionProvider: String,
    val declaredProductType: String,
    val factory: Boolean,
    val resourceReader: JsonObject? = null,
    val resourceCodec: JsonObject? = null,
    val dataMigration: Boolean = false,
    val settingsMigration: Boolean = false,
    val defaultArguments: List<String> = emptyList(),
)
