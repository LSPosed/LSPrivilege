package org.lsposed.lsprivilege.plugin.api

import java.util.Collections
import java.util.LinkedHashSet

class OperationDescriptor(
    val ref: OperationRef<*, *>,
    val displayNameKey: String,
    val requestType: OperationType,
    val successValueType: OperationType,
    domains: Set<ExecutionDomain>,
) {
    val domains: Set<ExecutionDomain> = Collections.unmodifiableSet(LinkedHashSet(domains))

    init {
        ApiValidation.manifestId(displayNameKey, "displayNameKey")
        require(this.domains.isNotEmpty()) { "domains must not be empty" }
        this.domains.forEach { java.util.Objects.requireNonNull(it, "domains must not contain null") }
    }

    operator fun component1(): OperationRef<*, *> = ref

    operator fun component2(): String = displayNameKey

    operator fun component3(): OperationType = requestType

    operator fun component4(): OperationType = successValueType

    operator fun component5(): Set<ExecutionDomain> = domains

    fun copy(
        ref: OperationRef<*, *> = this.ref,
        displayNameKey: String = this.displayNameKey,
        requestType: OperationType = this.requestType,
        successValueType: OperationType = this.successValueType,
        domains: Set<ExecutionDomain> = this.domains,
    ): OperationDescriptor = OperationDescriptor(
        ref,
        displayNameKey,
        requestType,
        successValueType,
        domains,
    )

    override fun equals(other: Any?): Boolean = other is OperationDescriptor &&
        ref == other.ref &&
        displayNameKey == other.displayNameKey &&
        requestType == other.requestType &&
        successValueType == other.successValueType &&
        domains == other.domains

    override fun hashCode(): Int = arrayOf(ref, displayNameKey, requestType, successValueType, domains).contentHashCode()

    override fun toString(): String =
        "OperationDescriptor(ref=$ref, displayNameKey=$displayNameKey, requestType=$requestType, " +
            "successValueType=$successValueType, domains=$domains)"
}

class OperationSurfaceDescriptor(
    val contractId: String,
    val shape: String,
    val displayNameKey: String,
    operations: List<OperationDescriptor>,
) {
    val operations: List<OperationDescriptor> = java.util.List.copyOf(operations)

    init {
        ApiValidation.manifestId(contractId, "contractId")
        ApiValidation.text(shape, "shape")
        ApiValidation.manifestId(displayNameKey, "displayNameKey")
        require(this.operations.isNotEmpty()) { "operations must not be empty" }
        require(this.operations.all { it.ref.contractId == contractId }) {
            "all operations in a generated contract must share its contract id"
        }
        require(this.operations.map { it.ref.dispatchKey }.toSet().size == this.operations.size) {
            "operation dispatch keys must be unique within a contract"
        }
    }

    operator fun component1(): String = contractId
    operator fun component2(): String = shape
    operator fun component3(): String = displayNameKey
    operator fun component4(): List<OperationDescriptor> = operations

    fun copy(
        contractId: String = this.contractId,
        shape: String = this.shape,
        displayNameKey: String = this.displayNameKey,
        operations: List<OperationDescriptor> = this.operations,
    ): OperationSurfaceDescriptor = OperationSurfaceDescriptor(contractId, shape, displayNameKey, operations)

    override fun equals(other: Any?): Boolean = other is OperationSurfaceDescriptor &&
        contractId == other.contractId && shape == other.shape &&
        displayNameKey == other.displayNameKey && operations == other.operations

    override fun hashCode(): Int = arrayOf(contractId, shape, displayNameKey, operations).contentHashCode()

    override fun toString(): String =
        "OperationSurfaceDescriptor(contractId=$contractId, shape=$shape, displayNameKey=$displayNameKey, " +
            "operations=$operations)"
}

data class OperationCall(
    val ref: OperationRef<*, *>,
    val request: OperationValue,
)

typealias OperationCallResult = OperationOutcome<OperationValue>

class EncodedOperationRequest(
    val operation: OperationRef<*, *>,
    val value: OperationValue,
    artifactRefs: List<ArtifactRef>,
    resourceRefs: List<EncodedResourceRef> = emptyList(),
) {
    val artifactRefs: List<ArtifactRef> = java.util.List.copyOf(artifactRefs)
    val resourceRefs: List<EncodedResourceRef> = java.util.List.copyOf(resourceRefs)
}

interface OperationRequestEncoder {
    val descriptor: OperationSurfaceDescriptor

    fun encode(operation: OperationRef<*, *>, request: Any): EncodedOperationRequest

    /** Decodes a container result back to the typed OperationOutcome declared by the contract. */
    fun decodeResult(operation: OperationRef<*, *>, result: OperationCallResult): Any?

    fun requestBinder(operation: OperationRef<*, *>): RootRequestBinder<*>? = null
}
