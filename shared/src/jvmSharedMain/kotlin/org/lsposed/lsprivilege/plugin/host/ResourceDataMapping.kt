package org.lsposed.lsprivilege.plugin.host

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JavaType
import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.databind.type.LogicalType
import com.fasterxml.jackson.databind.type.TypeFactory
import com.fasterxml.jackson.databind.util.LRUMap
import com.fasterxml.jackson.databind.util.LookupCache
import com.fasterxml.jackson.module.kotlin.KotlinFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.lang.reflect.InvocationTargetException
import java.math.BigDecimal
import java.math.BigInteger
import java.util.IdentityHashMap
import kotlin.reflect.*
import kotlin.reflect.full.*
import kotlin.reflect.jvm.javaConstructor
import kotlin.reflect.jvm.javaField
import kotlin.reflect.jvm.javaGetter
import kotlin.reflect.jvm.javaType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import org.lsposed.lsprivilege.plugin.api.internal.*

internal class ResourceMappingException(val code: String, message: String, cause: Throwable? = null) :
    IllegalArgumentException("$code: $message", cause)

/** Per captured graph: mapper/type caches never escape into a global plugin-Class cache. */
internal class ResourceDataMapping {
    private val json = Json { explicitNulls = true }
    private val mapper = JsonMapper.builder()
        .addModule(KotlinModule.Builder().enable(KotlinFeature.NewStrictNullChecks)
            .enable(KotlinFeature.SingletonSupport).enable(KotlinFeature.KotlinPropertyNameAsImplicitName).build())
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build().also { instance ->
            val cache: LookupCache<Any, JavaType> = LRUMap(16, 200)
            instance.typeFactory = TypeFactory.defaultInstance().withCache(cache)
            fun forbid(target: LogicalType, vararg inputs: CoercionInputShape) {
                inputs.forEach { instance.coercionConfigFor(target).setCoercion(it, CoercionAction.Fail) }
            }
            forbid(LogicalType.Integer, CoercionInputShape.Float, CoercionInputShape.String, CoercionInputShape.Boolean)
            forbid(LogicalType.Float, CoercionInputShape.String, CoercionInputShape.Boolean)
            forbid(LogicalType.Boolean, CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.String)
            forbid(LogicalType.Textual, CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean)
        }

    private data class ParameterOrigin(val frame: Int, val parameter: Int)
    private data class DataFlow(val type: KType, val arguments: List<DataFlow?>, val origins: Map<ParameterOrigin, Boolean>)
    private data class ExpansionFrame(val type: KClass<*>, val serial: Int)

    private fun dataFlow(type: KType, environment: Map<KTypeParameter, DataFlow> = emptyMap()): DataFlow {
        (type.classifier as? KTypeParameter)?.let { parameter ->
            environment[parameter]?.let { value ->
                return if (type.isMarkedNullable) value.copy(type = value.type.withNullability(true)) else value
            }
        }
        val arguments = type.arguments.map { it.type?.let { child -> dataFlow(child, environment) } }
        val cls = type.classifier as? KClass<*>
        val actual = if (type.arguments.isEmpty() || cls == null) type else cls.createType(type.arguments.mapIndexed { index, projection ->
            arguments[index]?.let { KTypeProjection(projection.variance, it.type) } ?: KTypeProjection.STAR
        }, type.isMarkedNullable, type.annotations)
        return DataFlow(actual, arguments, arguments.filterNotNull().flatMap { it.origins.keys }.associateWith { true })
    }

    private fun environment(flow: DataFlow): Map<KTypeParameter, DataFlow> = actualClass(flow.type).typeParameters
        .zip(flow.arguments).mapNotNull { (parameter, value) -> value?.let { parameter to it } }.toMap()

    private fun dataOwner(flow: DataFlow, owner: KClass<*>, seen: Set<KClass<*>> = emptySet()): DataFlow? {
        val cls = actualClass(flow.type)
        if (cls == owner) return flow
        if (cls in seen) return null
        return cls.supertypes.firstNotNullOfOrNull { dataOwner(dataFlow(it, environment(flow)), owner, seen + cls) }
    }

    private fun grows(arguments: List<DataFlow?>, ancestor: ExpansionFrame): Boolean {
        val edges = arguments.flatMapIndexed { target, value -> value?.origins.orEmpty().mapNotNull { (origin, nested) ->
            if (origin.frame == ancestor.serial) Triple(origin.parameter, target, nested) else null
        } }
        fun reaches(from: Int, to: Int, seen: Set<Int>): Boolean = from == to ||
            (from !in seen && edges.filter { it.first == from }.any { reaches(it.second, to, seen + from) })
        return edges.any { it.third && reaches(it.second, it.first, emptySet()) }
    }

    fun schema(type: KType): ResourceDataSchema = guarded("RESOURCE_SCHEMA_FAILED") {
        val records = linkedMapOf<String, ResourceDataRecord>()
        val seen = hashSetOf<KType>()
        val gaps = sortedSetOf<String>()
        var serial = 0
        fun node(value: KType): ResourceDataType {
            val classifier = value.classifier
            if (classifier !is KClass<*>) gaps += "unresolved type: $value"
            return ResourceDataType((classifier as? KClass<*>)?.qualifiedName ?: classifier.toString(),
                value.isMarkedNullable, value.arguments.map {
                    ResourceDataArgument(it.variance?.name ?: "STAR", it.type?.let(::node))
                }, annotations = annotationFacts(value.annotations))
        }
        fun collect(flow: DataFlow, path: List<ExpansionFrame>) {
            val value = flow.type.withNullability(false)
            if (!seen.add(value)) return
            val cls = value.classifier as? KClass<*> ?: return
            flow.arguments.forEachIndexed { index, argument ->
                if (argument == null) gaps += "star-projected type: $value[$index]" else collect(argument, path)
            }
            if (cls.java.isEnum) return
            if (cls.qualifiedName.orEmpty().startsWith("kotlin.") || cls.qualifiedName.orEmpty().startsWith("java.")) {
                if (!scalar(cls) && !container(cls) && cls != Unit::class) gaps += "unsupported declared data schema: $value"
                return
            }
            if (path.filter { it.type == cls }.any { grows(flow.arguments, it) }) {
                gaps += "non-converging generic expansion: $value"
                return
            }
            val frame = ExpansionFrame(cls, serial++)
            val scoped = flow.copy(type = value, arguments = flow.arguments.mapIndexed { index, argument ->
                argument?.copy(origins = argument.origins + (ParameterOrigin(frame.serial, index) to false))
            })
            val fields = cls.memberProperties.filter { it.visibility == KVisibility.PUBLIC }.map { property ->
                val ownerClass = property.javaGetter?.declaringClass?.kotlin ?: property.javaField?.declaringClass?.kotlin ?: cls
                val owner = dataOwner(scoped, ownerClass) ?: scoped
                val member = dataFlow(property.returnType, environment(owner))
                collect(member, path + frame)
                val parameter = cls.primaryConstructor?.parameters?.singleOrNull { it.name == property.name }
                ResourceDataField(property.name, node(member.type), annotationFacts(
                    property.annotations + property.getter.annotations + parameter?.annotations.orEmpty()))
            }.sortedBy { it.name }
            val constructors = cls.constructors.filter { it.visibility == KVisibility.PUBLIC }.map { constructor ->
                ResourceDataConstructor(constructor == cls.primaryConstructor, constructor.parameters.map { parameter ->
                    val member = dataFlow(parameter.type, environment(scoped))
                    collect(member, path + frame)
                    ResourceDataParameter(parameter.name ?: "", node(member.type), parameter.isOptional, parameter.isVararg,
                        annotationFacts(parameter.annotations))
                })
            }
            val shape = node(value)
            records[typeIdentity(shape)] = ResourceDataRecord(shape, fields, constructors, cls.isValue, annotationFacts(cls.annotations))
        }
        collect(dataFlow(type), emptyList())
        ResourceDataSchema(node(type), records.toSortedMap().values.toList(), gaps.toList())
    }

    fun coverage(sourceSchema: ResourceDataSchema, requestedSchema: ResourceDataSchema): List<String> {
        val problems = mutableListOf<String>()
        problems += requestedSchema.gaps.map { "request: $it" }
        val active = hashSetOf<Pair<ResourceDataType, ResourceDataType>>()
        fun check(source: ResourceDataType, target: ResourceDataType, path: String) {
            if (!active.add(source to target)) return
            if (source.platform || target.platform) problems += "$path: unresolved platform nullability"
            if (source.nullable && !target.nullable) problems += "$path: nullable source"
            checkAnnotations(source.annotations, target.annotations, path, problems)
            val sourceRecord = record(sourceSchema, source)
            val targetRecord = record(requestedSchema, target)
            if (targetRecord != null && sourceRecord != null) {
                checkAnnotations(sourceRecord.annotations, targetRecord.annotations, path, problems)
                val fields = sourceRecord.fields.associateBy { it.name }
                targetRecord.fields.forEach { needed ->
                    val actual = fields[needed.name]
                    if (actual == null) problems += "$path.${needed.name}: missing field" else {
                        checkAnnotations(actual.annotations, needed.annotations, "$path.${needed.name}", problems)
                        check(requireNotNull(actual.type), requireNotNull(needed.type), "$path.${needed.name}")
                    }
                }
            } else if (sourceRecord != null || targetRecord != null) {
                problems += "$path: missing record field schema"
            } else if (!classifierCovers(source.classifier, target.classifier) || source.arguments.size != target.arguments.size) {
                problems += "$path: ${source.classifier} does not cover ${target.classifier}"
            } else source.arguments.zip(target.arguments).forEachIndexed { index, (actual, needed) ->
                if (actual.type == null || needed.type == null || actual.variance != needed.variance) {
                    problems += "$path[$index]: unresolved or different generic projection"
                } else check(requireNotNull(actual.type), requireNotNull(needed.type), "$path[$index]")
            }
        }
        check(sourceSchema.root, requestedSchema.root, "$")
        return problems.distinct()
    }

    private fun classifierCovers(source: String, target: String): Boolean {
        val actual = resourceDataClassifier(source)
        val requested = resourceDataClassifier(target)
        if (actual == requested) return true
        // Preserve collection semantics: widening to an iterable does not authorize List/Set conversion.
        return when (actual) {
            "kotlin.collections.List", "kotlin.collections.Set" ->
                requested == "kotlin.collections.Collection" || requested == "kotlin.collections.Iterable"
            "kotlin.collections.Collection" -> requested == "kotlin.collections.Iterable"
            else -> false
        }
    }

    /** Only type and mapper metadata are inspected; no target or key is instantiated. */
    fun prepare(type: KType) = guarded("RESOURCE_TARGET_UNREPRESENTABLE") {
        val description = schema(type)
        if (description.gaps.isNotEmpty()) fail("RESOURCE_TARGET_UNREPRESENTABLE", description.gaps.joinToString())
        val seen = hashSetOf<KType>()
        fun visit(value: KType) {
            if (!seen.add(value)) return
            val cls = actualClass(value)
            value.arguments.forEach { visit(it.type ?: fail("RESOURCE_TARGET_UNREPRESENTABLE", "star type $value")) }
            if (scalar(cls) || cls == Unit::class || cls.java.isEnum) return
            if (container(cls)) {
                if (map(cls) && value.arguments.firstOrNull()?.type?.classifier != String::class)
                    fail("RESOURCE_TARGET_UNREPRESENTABLE", "JSON object keys must be String: $value")
                return
            }
            val bean = mapper.deserializationConfig.introspect(javaType(value))
            if (cls.isAbstract || cls.java.isInterface) fail("RESOURCE_TARGET_UNREPRESENTABLE", "abstract target $value")
            val singleton = cls.java.declaredFields.any { it.name == "INSTANCE" && it.type == cls.java }
            if (!cls.isValue && !singleton && bean.constructors.isEmpty() && bean.findDefaultConstructor() == null && bean.factoryMethods.isEmpty())
                fail("RESOURCE_TARGET_UNREPRESENTABLE", "no mapper construction metadata for $value")
            if (!cls.isValue) delegateProperty(value)
            properties(value).forEach { visit(it.type) }
        }
        visit(type)
    }

    fun structuredDocument(bytes: ByteArray): String = guarded("RESOURCE_DOCUMENT_INVALID") {
        val tree = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(bytes)
        require(tree != null && tree.isObject) { "Structured Resource must be a JSON object" }
        mapper.writeValueAsString(tree)
    }

    fun encode(value: Any?, declaredKType: KType): String = guarded("RESOURCE_ENCODING_FAILED") {
        captureTree(value, declaredKType, declaredKType, IdentityHashMap()).toString()
    }

    fun capture(value: Any?, sourceKType: KType, requestedKType: KType): String = guarded("RESOURCE_CAPTURE_FAILED") {
        val problems = coverage(schema(sourceKType), schema(requestedKType))
        if (problems.isNotEmpty()) fail("RESOURCE_NOT_COVERED", problems.joinToString())
        captureTree(value, sourceKType, requestedKType, IdentityHashMap()).toString()
    }

    fun validate(logicalJson: String, requestedKType: KType) {
        validateJson(json.parseToJsonElement(logicalJson), requestedKType, false, "$")
    }

    fun construct(logicalJson: String, requestedKType: KType): Any? = guarded("RESOURCE_CONSTRUCTION_FAILED") {
        prepare(requestedKType)
        val tree = json.parseToJsonElement(logicalJson)
        validateJson(tree, requestedKType, false, "$")
        if (requestedKType.classifier == Unit::class) Unit else {
            val result: Any? = mapper.readValue(mapperInput(tree, requestedKType).toString(), javaType(requestedKType))
            if (!sameLogicalValue(tree, captureTree(result, requestedKType, requestedKType, IdentityHashMap())))
                fail("RESOURCE_CONSTRUCTION_MISMATCH", "mapper result does not preserve the requested fields")
            result
        }
    }

    fun normalizeKey(value: Any?): Any? = guarded("RESOURCE_KEY_NORMALIZATION_FAILED") {
        normalize(value, IdentityHashMap())
    }

    fun keyProblems(normalized: Any?, keyType: KType): List<String> = guarded("RESOURCE_KEY_METADATA_FAILED") {
        if (normalized == null) return@guarded if (keyType.isMarkedNullable) emptyList() else listOf("$: null for $keyType")
        try { prepare(keyType) } catch (error: ResourceMappingException) {
            return@guarded listOf(error.message ?: error.code)
        }
        val result = mutableListOf<String>()
        checkKey(normalized, keyType, "$", result)
        result
    }

    fun constructKey(normalized: Any?, keyType: KType): Any? = guarded("RESOURCE_KEY_CONSTRUCTION_FAILED") {
        val problems = keyProblems(normalized, keyType)
        if (problems.isNotEmpty()) fail("RESOURCE_INVALID_KEY", problems.joinToString())
        if (normalized == null) null else if (keyType.classifier == Unit::class) Unit else {
            prepare(keyType)
            val tree = keyTree(normalized)
            validateJson(tree, keyType, true, "$")
            val delegate = delegateProperty(keyType)
            if (delegate != null && tree is JsonObject && delegate.name !in tree) {
                val constructor = requireNotNull(actualClass(keyType).primaryConstructor)
                require(constructor.parameters.single().isOptional)
                return@guarded constructor.callBy(emptyMap())
            }
            mapper.readValue<Any?>(mapperInput(tree, keyType).toString(), javaType(keyType))
        }
    }

    /** SQLite removes only object properties; array elements are never removed or reindexed. */
    fun sqlProjection(requestedSchema: ResourceDataSchema, requestedType: KType, bodyExpression: String): String {
        if (requestedSchema.gaps.isNotEmpty()) fail("RESOURCE_SQL_SCHEMA_UNAVAILABLE", requestedSchema.gaps.joinToString())
        val nodes = linkedMapOf<String, Pair<Int, ResourceDataType>>()
        val edges = mutableListOf<Triple<Int, String, Int>>()
        val kinds = mutableMapOf<Int, Pair<String, Int?>>()
        fun register(type: ResourceDataType, actual: KType): Int {
            val identity = typeIdentity(type)
            nodes[identity]?.let { return it.first }
            val id = nodes.size
            nodes[identity] = id to type
            val definition = record(requestedSchema, type)
            val cls = actualClass(actual)
            when {
                map(cls) -> {
                    if (actualClass(argument(actual, 0)) != String::class)
                        fail("RESOURCE_SQL_SCHEMA_UNAVAILABLE", "non-string map key")
                    val element = argument(actual, 1)
                    kinds[id] = "map" to register(schema(element).root, element)
                }
                container(cls) -> {
                    val element = elementType(actual)
                    kinds[id] = "array" to register(schema(element).root, element)
                }
                definition != null -> {
                    kinds[id] = "record" to null
                    val fields = properties(actual).associateBy { it.name }
                    definition.fields.forEach { field ->
                        edges += Triple(id, field.name, register(field.type, requireNotNull(fields[field.name]).type))
                    }
                }
                else -> kinds[id] = "scalar" to null
            }
            return id
        }
        val root = register(requestedSchema.root, requestedType)
        val types = kinds.toSortedMap().entries.joinToString(",") { (id, kind) -> "($id,${sqlLiteral(kind.first)},${kind.second ?: "NULL"})" }
        val fields = if (edges.isEmpty()) "SELECT NULL,NULL,NULL WHERE 0" else "VALUES " +
            edges.joinToString(",") { "(${it.first},${sqlLiteral(it.second)},${it.third})" }
        return """(WITH RECURSIVE
            __rm_types(id,kind,element) AS (VALUES $types),
            __rm_fields(owner,name,child) AS ($fields),
            __rm_walk(body,path,shape) AS (
                SELECT ($bodyExpression), '$', $root
                UNION ALL
                SELECT w.body -> e.fullkey, w.path || substr(e.fullkey,2),
                    CASE WHEN t.kind='record' THEN f.child ELSE t.element END
                FROM __rm_walk w JOIN __rm_types t ON t.id=w.shape
                JOIN json_each(w.body) e LEFT JOIN __rm_fields f ON f.owner=t.id AND f.name=e.key
                WHERE (t.kind='record' AND json_type(w.body)='object' AND f.child IS NOT NULL)
                   OR (t.kind='array' AND json_type(w.body)='array')
                   OR (t.kind='map' AND json_type(w.body)='object')
            ),
            __rm_remove AS (
                SELECT row_number() OVER (ORDER BY length(path) DESC,path) AS n,path FROM (
                    SELECT w.path || substr(e.fullkey,2) AS path
                    FROM __rm_walk w JOIN __rm_types t ON t.id=w.shape
                    JOIN json_each(w.body) e LEFT JOIN __rm_fields f ON f.owner=t.id AND f.name=e.key
                    WHERE t.kind='record' AND json_type(w.body)='object' AND f.child IS NULL
                )
            ),
            __rm_result(n,body) AS (
                SELECT 0,($bodyExpression)
                UNION ALL
                SELECT r.n,json_remove(p.body,r.path) FROM __rm_result p JOIN __rm_remove r ON r.n=p.n+1
            ) SELECT body FROM __rm_result ORDER BY n DESC LIMIT 1)""".trimIndent()
    }

    private data class Property(val name: String, val property: KProperty1<Any, *>, val type: KType)

    @Suppress("UNCHECKED_CAST")
    private fun properties(type: KType): List<Property> = actualClass(type).memberProperties
        .filter { it.visibility == KVisibility.PUBLIC }.map { property ->
            val owner = property.javaGetter?.declaringClass?.kotlin ?: property.javaField?.declaringClass?.kotlin ?: actualClass(type)
            val ownerType = supertype(type, owner) ?: type
            val mapping = owner.typeParameters.zip(ownerType.arguments.map { it.type }).toMap()
            Property(property.name, property as KProperty1<Any, *>, substitute(property.returnType, mapping))
        }.sortedBy { it.name }

    private fun supertype(type: KType, owner: KClass<*>, seen: Set<KClass<*>> = emptySet()): KType? {
        val cls = actualClass(type)
        if (cls == owner) return type
        if (cls in seen) return null
        val mapping = cls.typeParameters.zip(type.arguments.map { it.type }).toMap()
        return cls.supertypes.firstNotNullOfOrNull { supertype(substitute(it, mapping), owner, seen + cls) }
    }

    private fun substitute(type: KType, mapping: Map<KTypeParameter, KType?>): KType {
        (type.classifier as? KTypeParameter)?.let { parameter ->
            return mapping[parameter]?.let { if (type.isMarkedNullable) it.withNullability(true) else it } ?: type
        }
        val cls = type.classifier as? KClass<*> ?: return type
        if (type.arguments.isEmpty()) return type
        return cls.createType(type.arguments.map { argument ->
            argument.type?.let { KTypeProjection(argument.variance, substitute(it, mapping)) } ?: KTypeProjection.STAR
        }, type.isMarkedNullable, type.annotations)
    }

    private fun captureTree(value: Any?, source: KType, target: KType, active: IdentityHashMap<Any, Boolean>): JsonElement {
        if (value == null) {
            if (!target.isMarkedNullable) fail("RESOURCE_NULL_MISMATCH", "$target")
            return JsonNull
        }
        val cls = actualClass(target)
        if (scalar(cls) || cls.java.isEnum) {
            if (!actualClass(source).isInstance(value)) fail("RESOURCE_VALUE_TYPE_MISMATCH", "$source")
            return scalarTree(value)
        }
        if (cls == Unit::class) return JsonObject(emptyMap())
        if (active.put(value, true) != null) fail("RESOURCE_CYCLIC_VALUE", "$source")
        try {
            if (map(cls)) {
                if (actualClass(argument(target, 0)) != String::class) fail("RESOURCE_MAP_KEY_UNSUPPORTED", "$target")
                val entries = value as? Map<*, *> ?: fail("RESOURCE_VALUE_TYPE_MISMATCH", "$source")
                return JsonObject(entries.entries.associate { (key, item) ->
                    (key as? String ?: fail("RESOURCE_MAP_KEY_UNSUPPORTED", "$key")) to
                        captureTree(item, argument(source, 1), argument(target, 1), active)
                })
            }
            if (container(cls)) return JsonArray(elements(value).map {
                captureTree(it, elementType(source), elementType(target), active)
            })
            val sourceProperties = properties(source).associateBy { it.name }
            return JsonObject(properties(target).associate { wanted ->
                val actual = sourceProperties[wanted.name] ?: fail("RESOURCE_MISSING_FIELD", wanted.name)
                wanted.name to captureTree(actual.property.get(value), actual.type, wanted.type, active)
            })
        } finally { active.remove(value) }
    }

    private fun normalize(value: Any?, active: IdentityHashMap<Any, Boolean>): Any? {
        if (value == null || value === Unit || scalar(value::class) || value is Enum<*>) return value
        if (active.put(value, true) != null) fail("RESOURCE_CYCLIC_KEY", value.javaClass.name)
        try {
            return when (value) {
                is Map<*, *> -> value.entries.associate { (key, child) ->
                    (key as? String ?: fail("RESOURCE_INVALID_KEY", "map key must be String")) to normalize(child, active)
                }
                is Iterable<*> -> value.map { normalize(it, active) }
                else -> if (value.javaClass.isArray) elements(value).map { normalize(it, active) } else
                    properties(value::class.starProjectedType).associate { it.name to normalize(it.property.get(value), active) }
            }
        } finally { active.remove(value) }
    }

    private fun checkKey(value: Any?, type: KType, path: String, problems: MutableList<String>) {
        if (value == null) { if (!type.isMarkedNullable) problems += "$path: null for $type"; return }
        val cls = actualClass(type)
        if (cls == Unit::class) { if (value !== Unit) problems += "$path: unexpected key for Unit"; return }
        if (scalar(cls) || cls.java.isEnum) {
            if (!cls.isInstance(value)) problems += "$path: ${value::class} is not $type"
            if (value is Double && !value.isFinite() || value is Float && !value.isFinite()) problems += "$path: non-finite number"
            return
        }
        if (map(cls)) {
            val entries = value as? Map<*, *> ?: run { problems += "$path: expected object"; return }
            if (actualClass(argument(type, 0)) != String::class) problems += "$path: non-string map key"
            entries.forEach { (key, child) -> checkKey(child, argument(type, 1), "$path.$key", problems) }
            return
        }
        if (container(cls)) {
            val values = value as? List<*> ?: run { problems += "$path: expected list"; return }
            if (Set::class.java.isAssignableFrom(cls.java) && values.distinct().size != values.size) problems += "$path: duplicate set elements"
            values.forEachIndexed { index, child -> checkKey(child, elementType(type), "$path[$index]", problems) }
            return
        }
        val fields = value as? Map<*, *> ?: run { problems += "$path: expected logical object"; return }
        val inputs = keyInputs(type)
        fields.keys.filter { it !in inputs }.forEach { problems += "$path.$it: unknown key" }
        inputs.forEach { (name, input) ->
            if (!fields.containsKey(name)) {
                if (!input.second) problems += "$path.$name: missing key"
            } else checkKey(fields[name], input.first, "$path.$name", problems)
        }
    }

    private fun validateJson(value: JsonElement, type: KType, inputDefaults: Boolean, path: String) {
        if (value === JsonNull) {
            if (!type.isMarkedNullable) fail("RESOURCE_NULL_MISMATCH", "$path: $type")
            return
        }
        val cls = actualClass(type)
        if (scalar(cls) || cls.java.isEnum) {
            val scalar = value as? JsonPrimitive ?: fail("RESOURCE_VALUE_TYPE_MISMATCH", path)
            val good = when (cls) {
                String::class -> scalar.isString
                Char::class -> scalar.isString && scalar.content.length == 1
                Boolean::class -> !scalar.isString && scalar.booleanOrNull != null
                else -> if (cls.java.isEnum) scalar.isString && cls.java.enumConstants.any { (it as Enum<*>).name == scalar.content }
                else !scalar.isString && when (cls) {
                    Byte::class -> scalar.content.toByteOrNull() != null
                    Short::class -> scalar.content.toShortOrNull() != null
                    Int::class -> scalar.content.toIntOrNull() != null
                    Long::class -> scalar.content.toLongOrNull() != null
                    UByte::class -> scalar.content.toUByteOrNull() != null
                    UShort::class -> scalar.content.toUShortOrNull() != null
                    UInt::class -> scalar.content.toUIntOrNull() != null
                    ULong::class -> scalar.content.toULongOrNull() != null
                    BigInteger::class -> scalar.content.toBigIntegerOrNull() != null
                    Float::class -> scalar.content.toFloatOrNull()?.let {
                        it.isFinite() && scalar.content.toBigDecimalOrNull()?.compareTo(it.toString().toBigDecimal()) == 0
                    } == true
                    Double::class -> scalar.content.toDoubleOrNull()?.let {
                        it.isFinite() && scalar.content.toBigDecimalOrNull()?.compareTo(it.toString().toBigDecimal()) == 0
                    } == true
                    else -> scalar.content.toBigDecimalOrNull() != null
                }
            }
            if (!good) fail("RESOURCE_VALUE_TYPE_MISMATCH", "$path: $type")
            return
        }
        if (cls == Unit::class) {
            if (value !is JsonObject || value.isNotEmpty()) fail("RESOURCE_VALUE_TYPE_MISMATCH", "$path: Unit")
            return
        }
        if (container(cls) && !map(cls)) {
            val array = value as? JsonArray ?: fail("RESOURCE_VALUE_TYPE_MISMATCH", path)
            array.forEachIndexed { index, item -> validateJson(item, elementType(type), inputDefaults, "$path[$index]") }
            return
        }
        val fields = value as? JsonObject ?: fail("RESOURCE_VALUE_TYPE_MISMATCH", path)
        if (map(cls)) { fields.forEach { (name, item) -> validateJson(item, argument(type, 1), inputDefaults, "$path.$name") }; return }
        val props = if (inputDefaults) keyInputs(type) else properties(type).associate { it.name to (it.type to false) }
        fields.keys.filter { it !in props }.forEach { fail("RESOURCE_UNKNOWN_FIELD", "$path.$it") }
        props.forEach { (name, property) ->
            val item = fields[name]
            if (item == null) { if (!property.second) fail("RESOURCE_MISSING_FIELD", "$path.$name") }
            else validateJson(item, property.first, inputDefaults, "$path.$name")
        }
    }

    private fun delegateProperty(type: KType): Property? {
        val cls = actualClass(type)
        if (scalar(cls) || container(cls) || cls.java.isEnum || cls.isValue || cls == Unit::class) return null
        val bean = mapper.deserializationConfig.introspect(javaType(type))
        val creators = bean.potentialCreators
        if (creators.hasPropertiesBased()) return null
        val delegates = creators.explicitDelegating + creators.implicitDelegatingConstructors + creators.implicitDelegatingFactories
        if (delegates.isEmpty()) return null
        val creator = delegates.singleOrNull()
            ?: fail("RESOURCE_TARGET_UNREPRESENTABLE", "no unique delegate representation for $type")
        val primary = cls.primaryConstructor
        val parameter = primary?.parameters?.singleOrNull()
        if (creator.paramCount() != 1 || primary?.javaConstructor != creator.creator().annotated || parameter?.name == null)
            fail("RESOURCE_TARGET_UNREPRESENTABLE", "delegate has no declared logical property for $type")
        val property = properties(type).singleOrNull { it.name == parameter.name }
            ?: fail("RESOURCE_TARGET_UNREPRESENTABLE", "delegate property is absent for $type")
        if (javaType(property.type) != creator.param(0).type)
            fail("RESOURCE_TARGET_UNREPRESENTABLE", "delegate property type differs for $type.${property.name}")
        return property
    }

    private fun mapperInput(value: JsonElement, type: KType): JsonElement {
        if (value === JsonNull) return value
        val cls = actualClass(type)
        if (scalar(cls) || cls.java.isEnum || cls == Unit::class) return value
        if (map(cls)) return JsonObject(value.jsonObject.mapValues { mapperInput(it.value, argument(type, 1)) })
        if (container(cls)) return JsonArray(value.jsonArray.map { mapperInput(it, elementType(type)) })
        val props = properties(type).associateBy { it.name }
        if (cls.isValue) {
            val name = cls.primaryConstructor?.parameters?.singleOrNull()?.name
                ?: fail("RESOURCE_VALUE_CLASS_SHAPE", "$type")
            val underlying = props[name] ?: fail("RESOURCE_VALUE_CLASS_SHAPE", "$type.$name")
            return mapperInput(value.jsonObject[name] ?: fail("RESOURCE_MISSING_FIELD", name), underlying.type)
        }
        delegateProperty(type)?.let { delegate ->
            return mapperInput(value.jsonObject[delegate.name] ?: fail("RESOURCE_MISSING_FIELD", delegate.name), delegate.type)
        }
        val aliases = mapper.deserializationConfig.introspect(javaType(type)).findProperties().associate { it.internalName to it.name }
        val types = keyInputs(type).mapValues { it.value.first } + props.mapValues { it.value.type }
        return JsonObject(value.jsonObject.map { (name, item) ->
            (aliases[name] ?: name) to mapperInput(item, requireNotNull(types[name]))
        }.toMap())
    }

    private fun keyInputs(type: KType): Map<String, Pair<KType, Boolean>> {
        val cls = actualClass(type)
        val mapping = cls.typeParameters.zip(type.arguments.map { it.type }).toMap()
        val constructor = cls.primaryConstructor ?: cls.constructors.singleOrNull { it.visibility == KVisibility.PUBLIC }
        val inputs = linkedMapOf<String, Pair<KType, Boolean>>()
        constructor?.parameters?.forEach { parameter ->
            parameter.name?.let { inputs[it] = substitute(parameter.type, mapping) to parameter.isOptional }
        }
        val writable = mapper.deserializationConfig.introspect(javaType(type)).findProperties()
            .filter { it.couldDeserialize() }.map { it.internalName }.toSet()
        properties(type).forEach { property ->
            if (property.name !in inputs && property.name in writable) inputs[property.name] = property.type to !property.property.isLateinit
        }
        return inputs
    }

    private fun keyTree(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        Unit -> JsonObject(emptyMap())
        is Map<*, *> -> JsonObject(value.entries.associate { (key, child) ->
            (key as? String ?: fail("RESOURCE_INVALID_KEY", "non-string map key")) to keyTree(child)
        })
        is List<*> -> JsonArray(value.map(::keyTree))
        else -> scalarTree(value)
    }

    private fun scalarTree(value: Any): JsonPrimitive = when (value) {
        is String -> JsonPrimitive(value)
        is Char -> JsonPrimitive(value.toString())
        is Boolean -> JsonPrimitive(value)
        is Float -> if (value.isFinite()) JsonPrimitive(value) else fail("RESOURCE_NONFINITE_NUMBER", "$value")
        is Double -> if (value.isFinite()) JsonPrimitive(value) else fail("RESOURCE_NONFINITE_NUMBER", "$value")
        is Number -> JsonPrimitive(value)
        is UByte, is UShort, is UInt, is ULong -> json.parseToJsonElement(value.toString()).jsonPrimitive
        is Enum<*> -> JsonPrimitive(value.name)
        else -> fail("RESOURCE_SCALAR_UNSUPPORTED", value.javaClass.name)
    }

    private fun javaType(type: KType): JavaType = mapper.typeFactory.constructType(type.javaType)
    private fun sameLogicalValue(left: JsonElement, right: JsonElement): Boolean = when {
        left is JsonObject && right is JsonObject -> left.keys == right.keys && left.all { (key, value) -> sameLogicalValue(value, right.getValue(key)) }
        left is JsonArray && right is JsonArray -> left.size == right.size && left.zip(right).all { sameLogicalValue(it.first, it.second) }
        left is JsonPrimitive && right is JsonPrimitive && left !== JsonNull && right !== JsonNull &&
            !left.isString && !right.isString && left.booleanOrNull == null && right.booleanOrNull == null ->
                left.content.toBigDecimalOrNull()?.compareTo(right.content.toBigDecimalOrNull()) == 0
        else -> left == right
    }
    private fun actualClass(type: KType): KClass<*> = type.classifier as? KClass<*>
        ?: fail("RESOURCE_TYPE_UNRESOLVED", "$type")
    private fun argument(type: KType, index: Int): KType = type.arguments.getOrNull(index)?.type
        ?: fail("RESOURCE_TYPE_UNRESOLVED", "$type[$index]")
    private fun elementType(type: KType): KType = when (actualClass(type)) {
        BooleanArray::class -> typeOf<Boolean>(); ByteArray::class -> typeOf<Byte>(); ShortArray::class -> typeOf<Short>()
        IntArray::class -> typeOf<Int>(); LongArray::class -> typeOf<Long>(); FloatArray::class -> typeOf<Float>()
        DoubleArray::class -> typeOf<Double>(); CharArray::class -> typeOf<Char>(); else -> argument(type, 0)
    }
    private fun elements(value: Any): List<Any?> = if (value is Iterable<*>) value.toList() else {
        if (!value.javaClass.isArray) fail("RESOURCE_VALUE_TYPE_MISMATCH", value.javaClass.name)
        List(java.lang.reflect.Array.getLength(value)) { java.lang.reflect.Array.get(value, it) }
    }
    private fun scalar(cls: KClass<*>) = cls in scalarClasses
    private fun map(cls: KClass<*>) = Map::class.java.isAssignableFrom(cls.java)
    private fun container(cls: KClass<*>) = map(cls) || Iterable::class.java.isAssignableFrom(cls.java) || cls.java.isArray
    private fun record(schema: ResourceDataSchema, type: ResourceDataType) = schema.records.firstOrNull { typeIdentity(it.type) == typeIdentity(type) }
    private fun typeIdentity(type: ResourceDataType): String = type.classifier + type.arguments.joinToString(",", "<", ">") {
        "${it.variance}:${it.type?.let { child -> typeIdentity(child) + if (child.nullable) "?" else "" } ?: "*"}"
    }
    private fun sqlLiteral(value: String) = "'" + value.replace("'", "''") + "'"

    private fun checkAnnotations(source: List<ResourceDataAnnotation>, requested: List<ResourceDataAnnotation>, path: String, problems: MutableList<String>) {
        val actual = source.associateBy { it.type }
        requested.filterNot { infrastructureAnnotation(it.type) }.forEach {
            if (actual[it.type] != it) problems += "$path: declared semantic annotation ${it.type} differs or is absent"
        }
    }
    private fun infrastructureAnnotation(name: String) = listOf("kotlin.", "kotlinx.", "com.fasterxml.jackson.", "java.lang.").any(name::startsWith)
    private fun annotationFacts(values: List<Annotation>): List<ResourceDataAnnotation> = values.map { annotation ->
        ResourceDataAnnotation(requireNotNull(annotation.annotationClass.qualifiedName), annotation.annotationClass.java.declaredMethods
            .sortedBy { it.name }.associate { it.name to annotationValue(it.invoke(annotation)) })
    }.distinct().sortedBy { it.type }
    private fun annotationValue(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Annotation -> {
            val fact = annotationFacts(listOf(value)).single()
            buildJsonObject { put("type", fact.type); put("arguments", JsonObject(fact.arguments)) }
        }
        is Class<*> -> JsonPrimitive(value.kotlin.qualifiedName ?: value.name)
        is KClass<*> -> JsonPrimitive(value.qualifiedName)
        is Enum<*> -> JsonPrimitive(requireNotNull(value.declaringJavaClass.kotlin.qualifiedName) + "." + value.name)
        else -> if (value.javaClass.isArray) JsonArray(elements(value).map(::annotationValue)) else scalarTree(value)
    }
    private fun fail(code: String, message: String): Nothing = throw ResourceMappingException(code, message)
    private inline fun <T> guarded(code: String, block: () -> T): T = try { block() } catch (error: Throwable) {
        var cause: Throwable? = error
        val visited = hashSetOf<Throwable>()
        while (cause != null && visited.add(cause)) {
            if (cause is CancellationException) throw cause
            cause = if (cause is InvocationTargetException) cause.targetException else cause.cause
        }
        if (error is ResourceMappingException) throw error
        throw ResourceMappingException(code, error.message ?: error.javaClass.name, error)
    }

    private companion object {
        val scalarClasses = setOf(String::class, Char::class, Boolean::class, Byte::class, Short::class, Int::class,
            Long::class, Float::class, Double::class, BigInteger::class, BigDecimal::class,
            UByte::class, UShort::class, UInt::class, ULong::class)
    }
}

internal fun resourceDataClassifier(name: String): String = when (name) {
    "kotlin.collections.MutableIterable" -> "kotlin.collections.Iterable"
    "kotlin.collections.MutableIterator" -> "kotlin.collections.Iterator"
    "kotlin.collections.MutableCollection" -> "kotlin.collections.Collection"
    "kotlin.collections.MutableList" -> "kotlin.collections.List"
    "kotlin.collections.MutableListIterator" -> "kotlin.collections.ListIterator"
    "kotlin.collections.MutableSet" -> "kotlin.collections.Set"
    "kotlin.collections.MutableMap" -> "kotlin.collections.Map"
    "kotlin.collections.MutableMap.MutableEntry" -> "kotlin.collections.Map.Entry"
    else -> name
}
