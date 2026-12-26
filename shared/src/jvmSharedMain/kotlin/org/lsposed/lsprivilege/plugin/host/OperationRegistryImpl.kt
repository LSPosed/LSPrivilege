package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.OperationType
import org.lsposed.lsprivilege.plugin.api.OperationValue

internal fun operationValueMatches(type: OperationType, value: OperationValue): Boolean {
    if (value === OperationValue.Null) return type.nullable
    return when (type) {
        is OperationType.Builtin -> when (type.kind) {
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.UNIT ->
                value is OperationValue.ObjectValue && value.value.isEmpty()
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.BOOLEAN -> value is OperationValue.BooleanValue
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.INT8 ->
                (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()
                    ?.let { it in Byte.MIN_VALUE.toLong()..Byte.MAX_VALUE.toLong() } == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.INT16 ->
                (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()
                    ?.let { it in Short.MIN_VALUE.toLong()..Short.MAX_VALUE.toLong() } == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.INT32 ->
                (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()
                    ?.let { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() } == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.INT64 -> value is OperationValue.SignedIntegerValue
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.UINT8 ->
                (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()
                    ?.let { it <= UByte.MAX_VALUE.toULong() } == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.UINT16 ->
                (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()
                    ?.let { it <= UShort.MAX_VALUE.toULong() } == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.UINT32 ->
                (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()
                    ?.let { it <= UInt.MAX_VALUE.toULong() } == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.UINT64 -> value is OperationValue.UnsignedIntegerValue
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.FLOAT32 ->
                (value as? OperationValue.DecimalValue)?.canonicalDecimal?.toFloatOrNull()?.isFinite() == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.FLOAT64 ->
                (value as? OperationValue.DecimalValue)?.canonicalDecimal?.toDoubleOrNull()?.isFinite() == true
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.DECIMAL -> value is OperationValue.DecimalValue
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.STRING -> value is OperationValue.StringValue
            org.lsposed.lsprivilege.plugin.api.BuiltinOperationType.BYTES -> value is OperationValue.BytesValue
        }
        is OperationType.ListType -> value is OperationValue.ListValue &&
            value.value.all { operationValueMatches(type.element, it) }
        is OperationType.StringMapType -> value is OperationValue.ObjectValue &&
            value.value.values.all { operationValueMatches(type.value, it) }
        is OperationType.PluginDto -> value is OperationValue.ObjectValue
        is OperationType.ResourceRefType -> value.exactResourceRefObject()
        is OperationType.ArtifactRefType -> value.exactStringObject("id", "kind", "digest")
    }
}

private fun OperationValue.exactStringObject(vararg fields: String): Boolean =
    this is OperationValue.ObjectValue && value.keys == fields.toSet() &&
        value.values.all { it is OperationValue.StringValue }

private fun OperationValue.exactResourceRefObject(): Boolean {
    val fields = (this as? OperationValue.ObjectValue)?.value ?: return false
    return fields.keys == setOf("id", "revision", "typeId", "contract") &&
        (fields["id"] as? OperationValue.StringValue)?.value?.isNotBlank() == true &&
        (fields["typeId"] as? OperationValue.StringValue)?.value?.isNotBlank() == true &&
        (fields["contract"] as? OperationValue.StringValue)?.value?.isNotBlank() == true &&
        (fields["revision"] as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()?.let { it > 0 } == true
}
