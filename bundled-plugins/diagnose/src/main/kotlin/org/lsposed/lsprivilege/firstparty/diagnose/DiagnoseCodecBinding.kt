package org.lsposed.lsprivilege.firstparty.diagnose

import java.util.concurrent.atomic.AtomicIntegerArray
import org.lsposed.lsprivilege.plugin.api.*

@ExtensionPoint(id = "diagnose.boundCodec", cardinality = ExtensionCardinality.SINGLE)
interface DiagnoseBoundCodec : ResourceCodec<DiagnosePlanDocument>

object DiagnoseCodecCalls {
    val counts = AtomicIntegerArray(5)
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
    setOf(ResourceContractId("diagnose.bound.shared"), ResourceContractId("diagnose.bound.unique")))

@Contribution(id = "diagnose.codec.alternative")
class DiagnoseAlternativeCodec : DiagnoseBindingCodec("alternative", 1,
    setOf(ResourceContractId("diagnose.bound.shared")))

@Contribution(id = "diagnose.codec.broken")
class DiagnoseBrokenCodec : DiagnoseBindingCodec("broken", 2, emptySet())

@Operation(id = "diagnose.codecBinding", domains = [ExecutionDomain.APP_UID])
class DiagnoseCodecBinding(private val context: PluginContext) {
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
