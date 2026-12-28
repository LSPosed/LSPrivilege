package org.lsposed.lsprivilege.firstparty.diagnose

import java.util.concurrent.atomic.AtomicIntegerArray
import org.lsposed.lsprivilege.plugin.api.*

@ExtensionPoint(id = "diagnose.boundCodec", cardinality = ExtensionCardinality.SINGLE)
interface DiagnoseBoundCodec : ResourceCodec<DiagnosePlanDocument>

object DiagnoseCodecCalls {
    val counts = AtomicIntegerArray(5)
    val bindingCounts = AtomicIntegerArray(6)
}

abstract class DiagnoseBindingCodec(
    private val marker: String,
    index: Int,
    override val supportedContracts: Set<ResourceContractId>,
) : DiagnoseBoundCodec {
    init { DiagnoseCodecCalls.counts.incrementAndGet(index) }

    override fun encode(value: DiagnosePlanDocument): ByteArray {
        DiagnoseCodecCalls.counts.incrementAndGet(3)
        return "$marker:".encodeToByteArray() + DiagnosePlanCodec.encode(value)
    }

    override fun decode(bytes: ByteArray): DiagnosePlanDocument {
        DiagnoseCodecCalls.counts.incrementAndGet(4)
        val text = bytes.decodeToString()
        require(text.startsWith("$marker:"))
        return DiagnosePlanCodec.decode(text.removePrefix("$marker:").encodeToByteArray())
    }
}

@Contribution(id = "diagnose.codec.primary")
class DiagnosePrimaryCodec : DiagnoseBindingCodec("primary", 0,
    setOf(ResourceContractId("diagnose.bound.shared"), ResourceContractId("diagnose.bound.unique"),
        ResourceContractId("diagnose.bound.undeclared")))

@Contribution(id = "diagnose.codec.alternative")
class DiagnoseAlternativeCodec : DiagnoseBindingCodec("alternative", 1,
    setOf(ResourceContractId("diagnose.bound.shared")))

@Contribution(id = "diagnose.codec.broken")
class DiagnoseBrokenCodec : DiagnoseBindingCodec("broken", 2, emptySet())

@ExtensionPoint(id = "diagnose.boundMatcher", cardinality = ExtensionCardinality.SINGLE)
interface DiagnoseBoundMatcher : ResourceMatcher<DiagnosePlanDocument>

@ExtensionPoint(id = "diagnose.boundHooks", cardinality = ExtensionCardinality.SINGLE)
interface DiagnoseBoundHooks : ResourceCrudHooks<DiagnosePlanDocument>

@Contribution(id = "diagnose.matcher.accept")
class DiagnoseAcceptingMatcher : DiagnoseBoundMatcher {
    init { DiagnoseCodecCalls.bindingCounts.incrementAndGet(0) }
    override fun matches(value: DiagnosePlanDocument): Boolean {
        DiagnoseCodecCalls.bindingCounts.incrementAndGet(2)
        return value.displayName.startsWith("normalized:")
    }
}

@Contribution(id = "diagnose.matcher.reject")
class DiagnoseRejectingMatcher : DiagnoseBoundMatcher {
    init { DiagnoseCodecCalls.bindingCounts.incrementAndGet(1) }
    override fun matches(value: DiagnosePlanDocument): Boolean {
        DiagnoseCodecCalls.bindingCounts.incrementAndGet(3)
        return false
    }
}

@Contribution(id = "diagnose.hooks")
class DiagnoseNormalizingHooks : DiagnoseBoundHooks {
    companion object { var failAfterCommit = false }

    override fun beforeCommit(request: ResourceCommitRequest<DiagnosePlanDocument>): ResourceHookResult<DiagnosePlanDocument> {
        DiagnoseCodecCalls.bindingCounts.incrementAndGet(4)
        return ResourceHookResult.Accept(request.value.copy(displayName = "normalized:" + request.value.displayName))
    }

    override fun afterCommit(record: ResourceRecord<DiagnosePlanDocument>) {
        DiagnoseCodecCalls.bindingCounts.incrementAndGet(5)
        if (failAfterCommit) error("Diagnose afterCommit failure")
    }
}

@Operation(id = "diagnose.codecBinding", domains = [ExecutionDomain.APP_UID])
class DiagnoseCodecBinding(private val context: PluginContext) {
    fun bindingCounts(): List<Int> = (0 until 6).map(DiagnoseCodecCalls.bindingCounts::get)

    @Suppress("UNCHECKED_CAST")
    private fun hookedType() = ResourceType.of<DiagnosePlanDocument>(
        "diagnose.hooked", ResourceContractId("diagnose.bound.unique"),
        codecPoint = ExtensionPointName("diagnose.boundCodec", DiagnoseBoundCodec::class.java as Class<ResourceCodec<DiagnosePlanDocument>>),
        matcherPoint = ExtensionPointName("diagnose.boundMatcher", DiagnoseBoundMatcher::class.java as Class<ResourceMatcher<DiagnosePlanDocument>>),
        hooksPoint = ExtensionPointName("diagnose.boundHooks", DiagnoseBoundHooks::class.java as Class<ResourceCrudHooks<DiagnosePlanDocument>>),
    )

    suspend fun boundRecordCount(): Int = context.resourceLibrary.query(hookedType()).size

    suspend fun roundTripWithHooks(failAfterCommit: Boolean): List<String> {
        val type = hookedType()
        val library = context.resourceLibrary
        DiagnoseNormalizingHooks.failAfterCommit = failAfterCommit
        try {
            val result = library.create(type, ResourceCreateRequest(DiagnosePlanDocument.defaultPlan()))
            if (result is ResourceMutationResult.ValidationFailed) return listOf(result.code)
            check(result is ResourceMutationResult.Committed) { "$result" }
            check(result.record.origin == ResourceOrigin.UserCreated)
            val read = library.read(type, result.record.ref, result.record.ref.revision)
            check(read is ResourceReadResult.Value && read.value.displayName.startsWith("normalized:"))
            return listOf(read.value.displayName, library.freeze(result.record.ref).bytes.decodeToString())
        } finally {
            DiagnoseNormalizingHooks.failAfterCommit = false
        }
    }

    fun counts(): List<Int> = (0 until 5).map(DiagnoseCodecCalls.counts::get)

    suspend fun roundTrip(contractName: String): String {
        val contract = ResourceContractId(contractName)
        @Suppress("UNCHECKED_CAST")
        val point = ExtensionPointName("diagnose.boundCodec", DiagnoseBoundCodec::class.java as Class<ResourceCodec<DiagnosePlanDocument>>)
        val type = ResourceType.of<DiagnosePlanDocument>("diagnose.bound", contract, codecPoint = point)
        val value = DiagnosePlanDocument.defaultPlan()
        val library = context.resourceLibrary
        val created = library.create(type, ResourceCreateRequest(value))
        check(created is ResourceMutationResult.Committed) { "$created" }
        val read = library.read(type, created.record.ref, created.record.ref.revision)
        check(read is ResourceReadResult.Value && read.value == value) { "$read" }
        return library.freeze(created.record.ref).bytes.decodeToString().substringBefore(':')
    }
}
