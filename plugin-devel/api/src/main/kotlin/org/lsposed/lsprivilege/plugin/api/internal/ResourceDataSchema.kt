package org.lsposed.lsprivilege.plugin.api.internal

import kotlin.reflect.KType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Pure type facts in the publication's actual class space, without a business instance. */
data class ResourceReaderTypes(val keyType: KType, val valueType: KType)

@Serializable
data class ResourceDataAnnotation(val type: String, val arguments: Map<String, JsonElement> = emptyMap())

@Serializable
data class ResourceDataArgument(val variance: String, val type: ResourceDataType? = null)

@Serializable
data class ResourceDataType(
    val classifier: String,
    val nullable: Boolean,
    val arguments: List<ResourceDataArgument> = emptyList(),
    val platform: Boolean = false,
    val annotations: List<ResourceDataAnnotation> = emptyList(),
)

@Serializable
data class ResourceDataField(val name: String, val type: ResourceDataType, val annotations: List<ResourceDataAnnotation> = emptyList())

@Serializable
data class ResourceDataParameter(
    val name: String,
    val type: ResourceDataType,
    val optional: Boolean,
    val `vararg`: Boolean,
    val annotations: List<ResourceDataAnnotation> = emptyList(),
)

@Serializable
data class ResourceDataConstructor(val primary: Boolean, val parameters: List<ResourceDataParameter>)

@Serializable
data class ResourceDataRecord(
    val type: ResourceDataType,
    val fields: List<ResourceDataField>,
    val constructors: List<ResourceDataConstructor> = emptyList(),
    val valueClass: Boolean = false,
    val annotations: List<ResourceDataAnnotation> = emptyList(),
)

@Serializable
data class ResourceDataSchema(val root: ResourceDataType, val records: List<ResourceDataRecord>, val gaps: List<String> = emptyList())
