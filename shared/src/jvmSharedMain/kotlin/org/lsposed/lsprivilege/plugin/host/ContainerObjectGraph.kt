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

@Serializable
data class ContainerObjectGraph(
    val types: List<ContainerGraphType>,
    val bytes: ByteArray,
    val services: List<ContainerGraphServiceBinding> = emptyList(),
)

@Serializable
data class ContainerGraphServiceBinding(
    val id: Int,
    val contextId: String,
    val exactKey: String,
    val kind: String,
    val argument: String? = null,
    val settingsFile: String,
    val dataRoot: String,
    val cacheRoot: String,
    val temporaryRoot: String,
    val resourceRoot: String,
    val graphId: Int = 0,
    val moduleLocation: String? = null,
)

@Serializable
data class ContainerGraphType(val id: Int, val source: String, val name: String, val graphId: Int = 0)

@Serializable
data class ContainerExecutionResult(val kind: Kind, val value: ContainerObjectGraph?, val detail: String? = null,
    val remoteStack: List<ContainerStackFrame> = emptyList()) {
    enum class Kind { RETURNED, THREW, CANCELLED }
}

@Serializable
data class ContainerStackFrame(val className: String, val methodName: String, val fileName: String?, val line: Int)

/** One codec per message; registration identity includes the defining frozen class space. */
internal class ContainerGraphCodec(runtime: PluginRuntimeSet? = null,
    private val deliveredPayloads: Map<String, ContainerFrozenPayload> = runtime?.containerPayloads.orEmpty(),
    private val origins: LinkedHashMap<Int, PluginRuntimeSet> = linkedMapOf<Int, PluginRuntimeSet>().apply {
        runtime?.let { put(1, it) }
    },
    private val executionDirectory: java.nio.file.Path? = null,
) : AutoCloseable {
    private var originsSealed = false
    internal fun capturedOrigins(): Map<Int, PluginRuntimeSet> { originsSealed = true; return origins.toMap() }
    private fun graphId(runtime: PluginRuntimeSet): Int = origins.entries.firstOrNull { it.value === runtime }?.key
        ?: run {
            check(!originsSealed) { "Container result introduced an uncaptured runtime" }
            (origins.size + 1).also { origins[it] = runtime }
        }
    private fun origin(id: Int): PluginRuntimeSet = origins[id] ?: error("Missing captured runtime graph: $id")
    private val hostLoader = ContainerGraphCodec::class.java.classLoader
    private var originalReferences: Map<Int, Any> = emptyMap()
    private var writingServices: java.util.IdentityHashMap<Any, ContainerGraphServiceBinding>? = null
    private var writtenServiceBindings: LinkedHashMap<Int, ContainerGraphServiceBinding>? = null
    private var readingServiceBindings: Map<Int, ContainerGraphServiceBinding>? = null
    private val restoredContextIdentities = HashMap<Triple<Int, String, String?>, FrozenContextServiceIdentity>()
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

    internal fun transferCapturedServiceOwner(callerContext: kotlin.coroutines.CoroutineContext): ContainerCapturedServiceOwner? {
        if (origins.isEmpty() && writingServices.isNullOrEmpty() && originalReferences.isEmpty()) return null
        val retained = writingServices?.entries?.associate { it.value.id to it.key }.orEmpty()
        originalServices = writingServices?.entries?.map { it.value to it.key }.orEmpty()
        writingServices = null
        val receivers = originalReferences.also { originalReferences = emptyMap() }
        return ContainerCapturedServiceOwner(capturedOrigins(), retained, writtenServiceBindings.orEmpty().toMap(), capturedReferences.toList(),
            receivers, callerContext) {
                id, payload -> dynamicPayloads[id] = payload.retainForContainer()
        }
    }

    fun encode(value: Any?, captureReferences: Boolean = false): ContainerObjectGraph {
        writingServices = java.util.IdentityHashMap()
        writtenServiceBindings = linkedMapOf()
        nextServiceId = 1
        capturedReferences = arrayListOf()
        val types = arrayListOf<ContainerGraphType>()
        val resolver = object : DefaultClassResolver() {
            override fun registerImplicit(type: Class<*>): Registration {
                val source = classSource(type)
                val id = kryo.nextRegistrationId
                types += ContainerGraphType(id, source.second, type.name, source.first)
                return kryo.register(type, kryo.getDefaultSerializer(type), id)
            }
        }
        val references = linkedMapOf<Int, Any>()
        val kryo = configured(resolver, object : MapReferenceResolver() {
            override fun addWrittenObject(value: Any): Int = super.addWrittenObject(value).also {
                if (captureReferences) references[it] = value
            }
        })
        val bytes = Output(4096, -1).use { output -> kryo.writeClassAndObject(output, value); output.toBytes() }
        if (captureReferences) origins.toMap().forEach { (graphId, origin) ->
            origin.capturedEnvironmentServices().forEach service@{ service ->
                if (writingServices!!.containsKey(service)) return@service
                val binding = service.containerBinding().copy(id = nextServiceId++, graphId = graphId)
                writingServices!![service] = binding
                writtenServiceBindings!![binding.id] = binding
            }
        }
        if (captureReferences) originalReferences = references.toMap()
        return ContainerObjectGraph(types.toList(), bytes, writtenServiceBindings!!.values.toList())
    }

    fun decode(graph: ContainerObjectGraph, restoredReferences: java.util.IdentityHashMap<Any, Int>? = null): Any? {
        require(graph.services.map { it.id }.distinct().size == graph.services.size) { "Duplicate Container service ID" }
        readingServiceBindings = graph.services.associateBy(ContainerGraphServiceBinding::id)
        graph.services.forEach { binding ->
            requireContextIdentity(binding)
            origin(binding.graphId).bindFrozenEnvironment(binding)
        }
        val kryo = configured(DefaultClassResolver(), object : MapReferenceResolver() {
            override fun setReadObject(id: Int, value: Any) {
                super.setReadObject(id, value)
                restoredReferences?.put(value, id)
            }
        })
        require(graph.types.map { it.id }.distinct().size == graph.types.size) { "Duplicate Container type ID" }
        require(graph.types.map { Triple(it.graphId, it.source, it.name) }.distinct().size == graph.types.size) { "Duplicate Container type identity" }
        graph.types.forEach { entry ->
            val type = resolveType(entry.graphId, entry.source, entry.name)
            require(kryo.classResolver.getRegistration(entry.id) == null) { "Container type ID shadows a built-in" }
            kryo.register(type, kryo.getDefaultSerializer(type), entry.id)
        }
        kryo.isRegistrationRequired = true
        return Input(graph.bytes).use { input ->
            kryo.readClassAndObject(input).also { require(input.position() == graph.bytes.size) { "Trailing Container object data" } }
        }
    }

    private fun classSource(type: Class<*>): Pair<Int, String> {
        origins.forEach { (id, origin) -> origin.modules.sourceOf(type)?.let { return id to it } }
        val runtime = (type.classLoader as? CapturedRuntimeClassLoader)?.containerOrigin
        if (runtime != null) return graphId(runtime) to requireNotNull(runtime.modules.sourceOf(type)) {
            "Type escaped its captured runtime: ${type.name}"
        }
        val hostType = try { Class.forName(type.name, false, hostLoader) } catch (_: ClassNotFoundException) { null }
        require(hostType === type) { "Type is outside the captured code graph: ${type.name}" }
        return 0 to "host"
    }

    private fun resolveType(graphId: Int, source: String, name: String): Class<*> = if (source == "host") {
        require(graphId == 0) { "Host type has a plugin graph identity" }
        Class.forName(name, false, hostLoader)
    } else origin(graphId).modules.resolveType(source, name)

    internal fun transferType(type: Class<*>): ContainerGraphType = classSource(type).let {
        ContainerGraphType(0, it.second, type.name, it.first)
    }

    internal fun transferType(type: ContainerGraphType): Class<*> = resolveType(type.graphId, type.source, type.name)

    private fun writeType(output: Output, type: kotlin.reflect.KType) {
        val klass = (type.classifier as? kotlin.reflect.KClass<*>)?.javaObjectType
            ?: error("Container type contains an unbound type parameter: $type")
        val source = classSource(klass)
        output.writeInt(source.first, true)
        output.writeString(source.second)
        output.writeString(klass.name)
        output.writeBoolean(type.isMarkedNullable)
        output.writeInt(type.arguments.size, true)
        type.arguments.forEach { argument ->
            output.writeInt(argument.variance?.ordinal ?: -1)
            argument.type?.let { writeType(output, it) }
        }
    }

    private fun readType(input: Input): kotlin.reflect.KType {
        val graphId = input.readInt(true)
        val source = input.readString()
        val name = input.readString()
        val klass = resolveType(graphId, source, name)
        val nullable = input.readBoolean()
        val arguments = List(input.readInt(true)) {
            val variance = input.readInt()
            if (variance == -1) kotlin.reflect.KTypeProjection.STAR
            else kotlin.reflect.KTypeProjection(kotlin.reflect.KVariance.entries[variance], readType(input))
        }
        // Rebuild the transported type through the same runtime entrypoint as Kotlin typeOf.
        // createType additionally resolves declarations, which projected nested classes need not expose.
        return if (nullable) kotlin.jvm.internal.Reflection.nullableTypeOf(klass, *arguments.toTypedArray())
            else kotlin.jvm.internal.Reflection.typeOf(klass, *arguments.toTypedArray())
    }

    private fun requireContextIdentity(binding: ContainerGraphServiceBinding) {
        val identity = FrozenContextServiceIdentity(binding.contextId, binding.exactKey,
            FrozenContextServicePaths(binding.settingsFile, binding.dataRoot, binding.cacheRoot,
                binding.temporaryRoot, binding.resourceRoot))
        val prior = restoredContextIdentities.putIfAbsent(Triple(binding.graphId, binding.contextId, binding.moduleLocation), identity)
        require(prior == null || prior == identity) { "Container Context identity was rebound to different frozen data" }
    }

    private fun configured(resolver: DefaultClassResolver, referenceResolver: MapReferenceResolver): Kryo = Kryo(resolver, referenceResolver).apply {
        isRegistrationRequired = false
        references = true
        instantiatorStrategy = DefaultInstantiatorStrategy(StdInstantiatorStrategy())
        val fields = object : com.esotericsoftware.kryo.SerializerFactory<Serializer<Any>> {
            override fun isSupported(type: Class<*>) = true
            override fun newSerializer(kryo: Kryo, type: Class<*>): Serializer<Any> {
                val allocation = StdInstantiatorStrategy().newInstantiatorOf(type)
                return object : FieldSerializer<Any>(kryo, type,
                    FieldSerializer.FieldSerializerConfig().apply { ignoreSyntheticFields = false }) {
                    override fun initializeCachedFields() {
                        getFields().filter { it.field.isAnnotationPresent(org.lsposed.lsprivilege.plugin.api.Container.Ignore::class.java) }
                            .forEach { removeField(it) }
                    }
                    // A captured value already ran its constructor. Restore fields without replaying business initialization.
                    override fun create(kryo: Kryo, input: Input, type: Class<out Any>): Any = allocation.newInstance()
                }
            }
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
        addDefaultSerializer(org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts::class.java,
            object : Serializer<org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts>() {
                override fun write(kryo: Kryo, output: Output, value: org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts) {
                    output.writeString(value.payload)
                    output.writeString(value.finish)
                    kryo.writeClassAndObject(output, value.plan)
                    kryo.writeClassAndObject(output, value.materials)
                }
                override fun read(kryo: Kryo, input: Input, type: Class<out org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts>): org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts {
                    val payload = input.readString()
                    val finish = input.readString()
                    val plan = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptExecutionPlan
                    @Suppress("UNCHECKED_CAST")
                    val materials = kryo.readClassAndObject(input) as List<org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScriptMaterial>
                    val directory = executionDirectory
                    if (directory != null) {
                        java.nio.file.Files.createDirectories(directory)
                        materials.forEach { material ->
                            val target = directory.resolve(material.relativePath).normalize()
                            require(target.startsWith(directory) && target != directory) { "Attack material escaped its worker directory" }
                            java.nio.file.Files.createDirectories(target.parent)
                            material.source.open().use { source ->
                                java.nio.file.Files.newOutputStream(target, java.nio.file.StandardOpenOption.CREATE_NEW).use { sink ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    while (true) {
                                        val count = source.read(buffer, 0, buffer.size)
                                        if (count < 0) break
                                        if (count > 0) sink.write(buffer, 0, count)
                                    }
                                }
                            }
                            check(target.toFile().setExecutable(true, true)) { "Cannot prepare Attack material permissions" }
                        }
                    }
                    return PreparedAttackScripts(payload, finish, plan, materials, directory)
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
        val exportSource = object : Serializer<org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource>() {
            override fun write(kryo: Kryo, output: Output, value: org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource) {
                output.writeString(value.mediaType)
                output.writeString(value.suggestedName)
                when (value) {
                    is org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource.Resource -> {
                        output.writeInt(0, true)
                        kryo.writeClassAndObject(output, value.ref)
                        kryo.writeClassAndObject(output, value.view)
                        kryo.writeClassAndObject(output, value.contract)
                    }
                    is org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource.Artifact -> {
                        output.writeInt(1, true)
                        kryo.writeClassAndObject(output, value.ref)
                    }
                    is org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource.RunResult -> {
                        output.writeInt(2, true)
                        output.writeString(value.runId)
                        output.writeString(value.descriptor)
                    }
                }
                kryo.writeClassAndObject(output, value.payload)
            }
            override fun read(kryo: Kryo, input: Input, type: Class<out org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource>): org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource {
                val mediaType = input.readString()
                val name = input.readString()
                return when (input.readInt(true)) {
                    0 -> {
                        val ref = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.ResourceRef<*>
                        val view = kryo.readClassAndObject(input) as org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ResourceExportView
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
            override fun write(kryo: Kryo, output: Output, value: ResourceReaderCandidate) {
                output.writeInt(graphId(requireNotNull(value.origin) { "Resource reader has no captured origin" }), true)
                output.writeString(value.identity)
            }
            override fun read(kryo: Kryo, input: Input, actual: Class<out ResourceReaderCandidate>): ResourceReaderCandidate {
                val runtime = origin(input.readInt(true))
                val identity = input.readString()
                val route = runtime.plan.providers.single { it.exactKey == identity }
                return ResourceReaderCandidate(route.exactKey, requireNotNull(route.metadata.resourceReaderTypes),
                    requireNotNull(route.metadata.resourceReader), runtime) {
                    @Suppress("UNCHECKED_CAST")
                    (runtime.create(route.publication, route.metadata.serviceType) as org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader<Any?, Any>)
                }
            }
        })
        val serviceTypes = listOf(
            org.lsposed.lsprivilege.plugin.api.PluginContext::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginModule::class.java,
            org.lsposed.lsprivilege.plugin.api.Operations::class.java, org.lsposed.lsprivilege.plugin.api.ExtensionArea::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginFiles::class.java, org.lsposed.lsprivilege.plugin.api.PluginLocalization::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginStorage::class.java, androidx.datastore.core.DataStore::class.java,
            org.lsposed.lsprivilege.plugin.api.ResourceLibrary::class.java, org.lsposed.lsprivilege.plugin.api.ArtifactStore::class.java,
            org.apache.logging.log4j.Logger::class.java)
        serviceTypes.forEach { type -> addDefaultSerializer(type, object : Serializer<Any>() {
            override fun write(kryo: Kryo, output: Output, value: Any) {
                val existing = writingServices?.get(value)
                val captured = value as? CapturedContextService
                    ?: error("Container service has no captured owner binding: ${type.name}")
                val binding = existing ?: captured.containerBinding().copy(id = nextServiceId++, graphId = graphId(captured.containerContext.containerOrigin))
                    .also {
                        writingServices?.put(value, it)
                        writtenServiceBindings?.put(it.id, it)
                    }
                requireContextIdentity(binding)
                output.writeInt(binding.id, true)
            }
            override fun read(kryo: Kryo, input: Input, actual: Class<out Any>): Any {
                val binding = readingServiceBindings?.get(input.readInt(true))
                    ?: error("Missing frozen service binding: ${type.name}")
                requireContextIdentity(binding)
                val original = originalServices.firstOrNull { (fact, _) ->
                    fact.graphId == binding.graphId && fact.contextId == binding.contextId && fact.exactKey == binding.exactKey && fact.moduleLocation == binding.moduleLocation && fact.kind == binding.kind && fact.argument == binding.argument
                }?.second
                val originalContext = originalServices.firstOrNull { (fact, value) ->
                    fact.graphId == binding.graphId && fact.contextId == binding.contextId && fact.exactKey == binding.exactKey && value is ScopedPluginContext
                }?.second as? ScopedPluginContext
                val runtime = origin(binding.graphId)
                val service = original ?: originalContext?.let { runtime.containerContextService(it, binding) }
                    ?: runtime.resolveContainerService(binding)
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
