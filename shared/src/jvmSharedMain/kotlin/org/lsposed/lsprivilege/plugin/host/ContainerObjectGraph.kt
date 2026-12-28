package org.lsposed.lsprivilege.plugin.host

import com.esotericsoftware.kryo.Kryo
import com.esotericsoftware.kryo.Registration
import com.esotericsoftware.kryo.Serializer
import com.esotericsoftware.kryo.io.Input
import com.esotericsoftware.kryo.io.Output
import com.esotericsoftware.kryo.serializers.FieldSerializer
import com.esotericsoftware.kryo.util.DefaultClassResolver
import com.esotericsoftware.kryo.util.DefaultInstantiatorStrategy
import com.esotericsoftware.kryo.util.MapReferenceResolver
import kotlinx.serialization.Serializable
import org.objenesis.strategy.StdInstantiatorStrategy
import kotlin.reflect.full.createType

@Serializable
data class ContainerObjectGraph(
    val types: List<ContainerGraphType>,
    val bytes: ByteArray,
    val services: List<ContainerGraphServiceBinding> = emptyList(),
)

@Serializable
data class ContainerGraphServiceBinding(
    val id: Int,
    val contextId: Int,
    val exactKey: String,
    val kind: String,
    val argument: String? = null,
    val settingsFile: String,
    val dataRoot: String,
    val cacheRoot: String,
    val temporaryRoot: String,
    val resourceRoot: String,
)

@Serializable
data class ContainerGraphType(val id: Int, val source: String, val name: String)

@Serializable
data class ContainerExecutionResult(val kind: Kind, val value: ContainerObjectGraph?, val detail: String? = null,
    val remoteStack: List<ContainerStackFrame> = emptyList()) {
    enum class Kind { RETURNED, THREW, CANCELLED }
}

@Serializable
data class ContainerStackFrame(val className: String, val methodName: String, val fileName: String?, val line: Int)

/** One codec per message; registration identity includes the defining frozen class space. */
internal class ContainerGraphCodec(private val runtime: PluginRuntimeSet? = null,
    private val deliveredPayloads: Map<String, ContainerFrozenPayload> = runtime?.containerPayloads.orEmpty(),
) : AutoCloseable {
    private val modules get() = runtime?.modules
    private val hostLoader = ContainerGraphCodec::class.java.classLoader
    private var writingServices: java.util.IdentityHashMap<Any, ContainerGraphServiceBinding>? = null
    private var writtenServiceBindings: LinkedHashMap<Int, ContainerGraphServiceBinding>? = null
    private var readingServiceBindings: Map<Int, ContainerGraphServiceBinding>? = null
    private var restoredContexts = HashMap<Int, ScopedPluginContext>()
    private var restoredContextIdentities = HashMap<Int, FrozenContextServiceIdentity>()
    private var originalServices: List<Pair<ContainerGraphServiceBinding, Any>> = emptyList()
    private var capturedReferences = arrayListOf<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>()
    private var nextServiceId = 1
    private val capturedPayloads = java.util.IdentityHashMap<ContainerFrozenPayload, CapturedContainerPayload>()
    private val dynamicPayloads = java.util.concurrent.ConcurrentHashMap<String, ContainerFrozenPayload>()

    internal fun physicalPayloads(): List<CapturedContainerPayload> = capturedPayloads.values.toList()

    internal fun retainPhysicalPayloads(): Map<String, ContainerFrozenPayload> {
        val inputs = linkedMapOf<String, ContainerFrozenPayload>()
        try {
            capturedPayloads.values.forEach { inputs[it.id] = it.payload.retainForContainer() }
            return inputs
        } catch (failure: Throwable) {
            inputs.values.forEach { runCatching(it::close).onFailure(failure::addSuppressed) }
            throw failure
        }
    }

    override fun close() {
        val failure = arrayListOf<Throwable>()
        capturedPayloads.values.forEach { runCatching(it.payload::close).onFailure(failure::add) }
        capturedPayloads.clear()
        dynamicPayloads.values.forEach { runCatching(it::close).onFailure(failure::add) }
        dynamicPayloads.clear()
        if (failure.isNotEmpty()) throw PluginRuntimeCloseException("Container payload owners failed to close", failure)
    }

    internal fun transferCapturedServiceOwner(): ContainerCapturedServiceOwner? {
        if (runtime == null) return null
        // Freeze the source view now; worker storage requests must not initialize Host plugin codecs.
        writingServices?.keys?.filterIsInstance<org.lsposed.lsprivilege.plugin.api.PluginContext>()?.forEach { it.resourceLibrary }
        val retained = writingServices?.entries?.associate { it.value.id to it.key }.orEmpty()
        originalServices = writingServices?.entries?.map { it.value to it.key }.orEmpty()
        writingServices = null
        return ContainerCapturedServiceOwner(runtime, retained, writtenServiceBindings.orEmpty().toMap(), capturedReferences.toList()) {
                id, payload -> dynamicPayloads[id] = payload.retainForContainer()
        }
    }

    fun encode(value: Any?): ContainerObjectGraph {
        writingServices = java.util.IdentityHashMap()
        writtenServiceBindings = linkedMapOf()
        nextServiceId = 1
        capturedReferences = arrayListOf()
        val types = arrayListOf<ContainerGraphType>()
        val resolver = object : DefaultClassResolver() {
            override fun registerImplicit(type: Class<*>): Registration {
                val source = classSource(type)
                val id = kryo.nextRegistrationId
                types += ContainerGraphType(id, source, type.name)
                return kryo.register(type, kryo.getDefaultSerializer(type), id)
            }
        }
        val kryo = configured(resolver)
        val bytes = Output(4096, -1).use { output -> kryo.writeClassAndObject(output, value); output.toBytes() }
        return ContainerObjectGraph(types.toList(), bytes, writtenServiceBindings!!.values.toList())
    }

    fun decode(graph: ContainerObjectGraph): Any? {
        require(graph.services.map { it.id }.distinct().size == graph.services.size) { "Duplicate Container service ID" }
        readingServiceBindings = graph.services.associateBy(ContainerGraphServiceBinding::id)
        restoredContexts = HashMap()
        restoredContextIdentities = HashMap()
        val kryo = configured(DefaultClassResolver())
        require(graph.types.map { it.id }.distinct().size == graph.types.size) { "Duplicate Container type ID" }
        require(graph.types.map { it.source to it.name }.distinct().size == graph.types.size) { "Duplicate Container type identity" }
        graph.types.forEach { entry ->
            val type = if (entry.source == "host") Class.forName(entry.name, false, hostLoader)
                else requireNotNull(modules) { "Plugin type has no captured code graph: ${entry.name}" }.resolveType(entry.source, entry.name)
            require(kryo.classResolver.getRegistration(entry.id) == null) { "Container type ID shadows a built-in" }
            kryo.register(type, kryo.getDefaultSerializer(type), entry.id)
        }
        kryo.isRegistrationRequired = true
        return Input(graph.bytes).use { input ->
            kryo.readClassAndObject(input).also { require(input.position() == graph.bytes.size) { "Trailing Container object data" } }
        }
    }

    private fun classSource(type: Class<*>): String = modules?.sourceOf(type) ?: run {
        val hostType = try { Class.forName(type.name, false, hostLoader) } catch (_: ClassNotFoundException) { null }
        require(hostType === type) { "Type is outside the captured code graph: ${type.name}" }
        "host"
    }

    private fun writeType(output: Output, type: kotlin.reflect.KType) {
        val klass = (type.classifier as? kotlin.reflect.KClass<*>)?.javaObjectType
            ?: error("Container type contains an unbound type parameter: $type")
        output.writeString(classSource(klass))
        output.writeString(klass.name)
        output.writeBoolean(type.isMarkedNullable)
        output.writeInt(type.arguments.size, true)
        type.arguments.forEach { argument ->
            output.writeInt(argument.variance?.ordinal ?: -1)
            argument.type?.let { writeType(output, it) }
        }
    }

    private fun readType(input: Input): kotlin.reflect.KType {
        val source = input.readString()
        val name = input.readString()
        val klass = if (source == "host") Class.forName(name, false, hostLoader)
            else requireNotNull(modules) { "Plugin type has no captured code graph: $name" }.resolveType(source, name)
        val nullable = input.readBoolean()
        val arguments = List(input.readInt(true)) {
            val variance = input.readInt()
            if (variance == -1) kotlin.reflect.KTypeProjection.STAR
            else kotlin.reflect.KTypeProjection(kotlin.reflect.KVariance.entries[variance], readType(input))
        }
        return klass.kotlin.createType(arguments, nullable)
    }

    private fun configured(resolver: DefaultClassResolver): Kryo = Kryo(resolver, MapReferenceResolver()).apply {
        isRegistrationRequired = false
        references = true
        instantiatorStrategy = DefaultInstantiatorStrategy(StdInstantiatorStrategy())
        val fields = object : com.esotericsoftware.kryo.SerializerFactory<Serializer<Any>> {
            override fun isSupported(type: Class<*>) = true
            override fun newSerializer(kryo: Kryo, type: Class<*>): Serializer<Any> =
                FieldSerializer(kryo, type, FieldSerializer.FieldSerializerConfig().apply { ignoreSyntheticFields = false })
        }
        setDefaultSerializer(fields)
        // Existing DEX function classes use ordinary fields, not Java SerializedLambda.
        addDefaultSerializer(kotlin.Function::class.java, fields)
        addDefaultSerializer(Unit::class.java, object : Serializer<Unit>() {
            override fun write(kryo: Kryo, output: Output, value: Unit) = Unit
            override fun read(kryo: Kryo, input: Input, type: Class<out Unit>): Unit = Unit
        })
        addDefaultSerializer(ContainerFrozenPayload::class.java, object : Serializer<ContainerFrozenPayload>() {
            override fun write(kryo: Kryo, output: Output, value: ContainerFrozenPayload) {
                val id = if (value is MaterializedContainerPayload) value.identityForContainer() else {
                    capturedPayloads[value]?.id ?: CapturedContainerPayload(
                        "payload:${java.util.UUID.randomUUID()}", value.retainForContainer(),
                    ).also { capturedPayloads[value] = it }.id
                }
                output.writeString(id)
            }
            override fun read(kryo: Kryo, input: Input, type: Class<out ContainerFrozenPayload>): ContainerFrozenPayload {
                val id = input.readString()
                val payload = capturedPayloads.values.singleOrNull { it.id == id }?.payload
                    ?: deliveredPayloads[id] ?: dynamicPayloads[id]
                    ?: error("Frozen Container payload was not delivered: $id")
                return payload.retainForContainer()
            }
        })
        val artifactSnapshot = object : Serializer<org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot>() {
            override fun write(kryo: Kryo, output: Output, value: org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot) {
                kryo.writeClassAndObject(output, value.ref)
                output.writeString(value.mediaType)
                kryo.writeClassAndObject(output, value.source)
            }
            override fun read(kryo: Kryo, input: Input, type: Class<out org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot>): org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot =
                ContainerArtifactSnapshot(kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ArtifactRef,
                    input.readString(), kryo.readClassAndObject(input) as ContainerFrozenPayload)
        }
        addDefaultSerializer(RuntimeArtifactSnapshot::class.java, artifactSnapshot)
        addDefaultSerializer(ContainerArtifactSnapshot::class.java, artifactSnapshot)
        val exportSource = object : Serializer<org.lsposed.lsprivilege.plugin.api.FrozenExportSource>() {
            override fun write(kryo: Kryo, output: Output, value: org.lsposed.lsprivilege.plugin.api.FrozenExportSource) {
                output.writeString(value.mediaType)
                output.writeString(value.suggestedName)
                when (value) {
                    is org.lsposed.lsprivilege.plugin.api.FrozenExportSource.Resource -> {
                        output.writeInt(0, true)
                        kryo.writeClassAndObject(output, value.ref)
                        kryo.writeClassAndObject(output, value.view)
                        kryo.writeClassAndObject(output, value.contract)
                    }
                    is org.lsposed.lsprivilege.plugin.api.FrozenExportSource.Artifact -> {
                        output.writeInt(1, true)
                        kryo.writeClassAndObject(output, value.ref)
                    }
                    is org.lsposed.lsprivilege.plugin.api.FrozenExportSource.RunResult -> {
                        output.writeInt(2, true)
                        output.writeString(value.runId)
                        output.writeString(value.descriptor)
                    }
                }
                kryo.writeClassAndObject(output, value.payload)
            }
            override fun read(kryo: Kryo, input: Input, type: Class<out org.lsposed.lsprivilege.plugin.api.FrozenExportSource>): org.lsposed.lsprivilege.plugin.api.FrozenExportSource {
                val mediaType = input.readString()
                val name = input.readString()
                return when (input.readInt(true)) {
                    0 -> {
                        val ref = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ResourceRef<*>
                        val view = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ResourceExportView
                        val contract = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ResourceContractId
                        ContainerResourceExportSource(ref, view, contract, mediaType, name,
                            kryo.readClassAndObject(input) as ContainerFrozenPayload)
                    }
                    1 -> ContainerArtifactExportSource(kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ArtifactRef,
                        mediaType, name, kryo.readClassAndObject(input) as ContainerFrozenPayload)
                    2 -> ContainerRunResultExportSource(input.readString(), input.readString(), mediaType, name,
                        kryo.readClassAndObject(input) as ContainerFrozenPayload)
                    else -> error("Unknown frozen export source")
                }
            }
        }
        addDefaultSerializer(LeasedResourceExportSource::class.java, exportSource)
        addDefaultSerializer(FrozenArtifactExportSource::class.java, exportSource)
        addDefaultSerializer(FrozenRunResultExportSource::class.java, exportSource)
        addDefaultSerializer(ContainerFrozenExportSource::class.java, exportSource)
        addDefaultSerializer(org.lsposed.lsprivilege.plugin.api.ResourceRef::class.java,
            object : Serializer<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>() {
                private val referenceFields = FieldSerializer<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>(this@apply, org.lsposed.lsprivilege.plugin.api.ResourceRef::class.java)
                override fun write(kryo: Kryo, output: Output, value: org.lsposed.lsprivilege.plugin.api.ResourceRef<*>) {
                    capturedReferences += value
                    referenceFields.write(kryo, output, value)
                }
                override fun read(kryo: Kryo, input: Input, actual: Class<out org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>) = referenceFields.read(kryo, input, actual)
            })
        addDefaultSerializer(MaterializedResourceSnapshot::class.java, object : Serializer<MaterializedResourceSnapshot<*>>() {
            override fun write(kryo: Kryo, output: Output, value: MaterializedResourceSnapshot<*>) {
                output.writeString(value.logical)
                writeType(output, value.requested)
                kryo.writeClassAndObject(output, value.source)
            }
            override fun read(kryo: Kryo, input: Input, actual: Class<out MaterializedResourceSnapshot<*>>): MaterializedResourceSnapshot<*> {
                val logical = input.readString()
                val type = readType(input)
                val source = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ResourceSourceRef
                return MaterializedResourceSnapshot<Any>(logical, type, source)
            }
        })
        addDefaultSerializer(kotlin.reflect.KType::class.java, object : Serializer<kotlin.reflect.KType>() {
            override fun write(kryo: Kryo, output: Output, value: kotlin.reflect.KType) = writeType(output, value)
            override fun read(kryo: Kryo, input: Input, actual: Class<out kotlin.reflect.KType>) = readType(input)
        })
        addDefaultSerializer(ResourceReaderCandidate::class.java, object : Serializer<ResourceReaderCandidate>() {
            override fun write(kryo: Kryo, output: Output, value: ResourceReaderCandidate) = output.writeString(value.identity)
            override fun read(kryo: Kryo, input: Input, actual: Class<out ResourceReaderCandidate>): ResourceReaderCandidate {
                val identity = input.readString()
                val runtime = requireNotNull(runtime) { "Resource reader has no captured plugin graph" }
                val route = runtime.plan.providers.single { it.exactKey == identity }
                return ResourceReaderCandidate(route.exactKey, requireNotNull(route.metadata.resourceReaderTypes),
                    requireNotNull(route.metadata.resourceReader)) {
                    @Suppress("UNCHECKED_CAST")
                    (runtime.create(route.publication, route.metadata.serviceType) as org.lsposed.lsprivilege.plugin.api.ResourceReader<Any?, Any>)
                }
            }
        })
        val serviceTypes = listOf(
            org.lsposed.lsprivilege.plugin.api.PluginContext::class.java,
            org.lsposed.lsprivilege.plugin.api.Operations::class.java, org.lsposed.lsprivilege.plugin.api.ExtensionArea::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginFiles::class.java, org.lsposed.lsprivilege.plugin.api.PluginLocalization::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginStorage::class.java, androidx.datastore.core.DataStore::class.java,
            org.lsposed.lsprivilege.plugin.api.ResourceLibrary::class.java, org.lsposed.lsprivilege.plugin.api.ArtifactStore::class.java,
            org.apache.logging.log4j.Logger::class.java)
        serviceTypes.forEach { type -> addDefaultSerializer(type, object : Serializer<Any>() {
            override fun write(kryo: Kryo, output: Output, value: Any) {
                val existing = writingServices?.get(value)
                val binding = existing ?: (runtime?.captureContainerService(value)
                    ?: error("Container service has no captured owner binding: ${type.name}")).copy(id = nextServiceId++)
                    .also {
                        writingServices?.put(value, it)
                        writtenServiceBindings?.put(it.id, it)
                    }
                output.writeInt(binding.id, true)
            }
            override fun read(kryo: Kryo, input: Input, actual: Class<out Any>): Any {
                val binding = readingServiceBindings?.get(input.readInt(true))
                    ?: error("Missing frozen service binding: ${type.name}")
                val identity = FrozenContextServiceIdentity(binding.contextId, binding.exactKey,
                    FrozenContextServicePaths(binding.settingsFile, binding.dataRoot, binding.cacheRoot,
                        binding.temporaryRoot, binding.resourceRoot))
                val prior = restoredContextIdentities.putIfAbsent(binding.contextId, identity)
                require(prior == null || prior == identity) { "Container context identity conflicts within one graph" }
                val original = originalServices.firstOrNull { (fact, _) ->
                    fact.contextId == binding.contextId && fact.exactKey == binding.exactKey && fact.kind == binding.kind && fact.argument == binding.argument
                }?.second
                val originalContext = originalServices.firstOrNull { (fact, value) ->
                    fact.contextId == binding.contextId && fact.exactKey == binding.exactKey && value is ScopedPluginContext
                }?.second as? ScopedPluginContext
                val runtime = requireNotNull(runtime) { "Plugin service has no captured plugin graph: ${type.name}" }
                val service = original ?: originalContext?.let { runtime.containerContextService(it, binding) }
                    ?: runtime.resolveContainerService(binding, restoredContexts)
                require(type.isInstance(service)) { "Restored service differs from its SDK interface: ${type.name}" }
                return service
            }
        }) }
        addDefaultSerializer(org.lsposed.lsprivilege.plugin.api.Container::class.java, object : Serializer<Any>() {
            override fun write(kryo: Kryo, output: Output, value: Any) =
                error("Container coordinator is not a transferable service")
            override fun read(kryo: Kryo, input: Input, type: Class<out Any>): Any =
                error("Missing Container coordinator for the restored graph")
        })
    }
}
