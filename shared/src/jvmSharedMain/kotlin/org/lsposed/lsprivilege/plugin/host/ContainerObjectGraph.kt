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
data class ContainerObjectGraph(val types: List<ContainerGraphType>, val bytes: ByteArray)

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
internal class ContainerGraphCodec(private val modules: PluginModuleRuntime) {
    private val hostLoader = ContainerGraphCodec::class.java.classLoader

    fun encode(value: Any?): ContainerObjectGraph {
        val types = arrayListOf<ContainerGraphType>()
        val resolver = object : DefaultClassResolver() {
            override fun registerImplicit(type: Class<*>): Registration {
                val source = modules.sourceOf(type) ?: run {
                    require(Class.forName(type.name, false, hostLoader) === type) { "Type is outside the captured code graph: ${type.name}" }
                    "host"
                }
                val id = kryo.nextRegistrationId
                types += ContainerGraphType(id, source, type.name)
                return kryo.register(type, kryo.getDefaultSerializer(type), id)
            }
        }
        val kryo = configured(resolver)
        val bytes = Output(4096, -1).use { output -> kryo.writeClassAndObject(output, value); output.toBytes() }
        return ContainerObjectGraph(types.toList(), bytes)
    }

    fun decode(graph: ContainerObjectGraph): Any? {
        val kryo = configured(DefaultClassResolver())
        require(graph.types.map { it.id }.distinct().size == graph.types.size) { "Duplicate Container type ID" }
        require(graph.types.map { it.source to it.name }.distinct().size == graph.types.size) { "Duplicate Container type identity" }
        graph.types.forEach { entry ->
            val type = if (entry.source == "host") Class.forName(entry.name, false, hostLoader)
                else modules.resolveType(entry.source, entry.name)
            require(kryo.classResolver.getRegistration(entry.id) == null) { "Container type ID shadows a built-in" }
            kryo.register(type, kryo.getDefaultSerializer(type), entry.id)
        }
        kryo.isRegistrationRequired = true
        return Input(graph.bytes).use { input ->
            kryo.readClassAndObject(input).also { require(input.position() == graph.bytes.size) { "Trailing Container object data" } }
        }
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
        val services = listOf(org.lsposed.lsprivilege.plugin.api.Container::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginContext::class.java,
            org.lsposed.lsprivilege.plugin.api.Operations::class.java, org.lsposed.lsprivilege.plugin.api.ExtensionArea::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginFiles::class.java, org.lsposed.lsprivilege.plugin.api.PluginLocalization::class.java,
            org.lsposed.lsprivilege.plugin.api.PluginStorage::class.java, androidx.datastore.core.DataStore::class.java,
            org.lsposed.lsprivilege.plugin.api.ResourceLibrary::class.java, org.lsposed.lsprivilege.plugin.api.ArtifactStore::class.java,
            org.apache.logging.log4j.Logger::class.java)
        services.forEach { type -> addDefaultSerializer(type, object : Serializer<Any>() {
            override fun write(kryo: Kryo, output: Output, value: Any) {
                error("Container frozen service rebinding is not implemented for ${type.name}; the service graph cannot be copied by value")
            }
            override fun read(kryo: Kryo, input: Input, actual: Class<out Any>): Any = error("Missing frozen service binding: ${type.name}")
        }) }
    }
}
