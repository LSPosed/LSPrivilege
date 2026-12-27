package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.*
import kotlinx.serialization.json.*

internal data class ResourceReaderFacts(
    val keyType: KSType,
    val valueType: KSType,
    val keySchema: JsonObject,
    val valueSchema: JsonObject,
    val origins: List<KSFile>,
) {
    fun projection(): JsonObject = buildJsonObject {
        put("key", keySchema)
        put("value", valueSchema)
    }
}

/** Symbol-side producer of the SDK ResourceDataSchema format; no runtime objects are inspected. */
@OptIn(KspExperimental::class)
internal class ResourceReaderFactsBuilder(private val resolver: Resolver) {
    private val origins = linkedSetOf<KSFile>()

    fun productType(type: KSType): KSType = expand(type)

    fun reader(product: KSType): ResourceReaderFacts {
        val types = arguments(product, READER, 2)
        val key = types[0]
        val value = types[1]
        require(value.nullability != Nullability.NULLABLE) { "ResourceReader value type must be non-null: $value" }
        return ResourceReaderFacts(key, value, schema(key), schema(value), origins.toList())
    }

    fun codec(product: KSType): ResourceCodecFacts {
        val type = arguments(product, "org.lsposed.lsprivilege.plugin.api.ResourceCodec", 1).single()
        return ResourceCodecFacts(type, schema(type), origins.toList())
    }

    private fun arguments(product: KSType, target: String, arity: Int): List<KSType> {
        val found = linkedMapOf<String, KSType>()
        fun dependsOnCapture(type: KSType, captured: Set<KSTypeParameter>): Boolean {
            val expanded = expand(type)
            if (expanded.declaration in captured) return true
            return expanded.arguments.any { it.type?.resolve()?.let { child -> dependsOnCapture(child, captured) } == true }
        }
        fun visit(type: KSType, path: Set<String>, capturedArguments: Set<Int>) {
            val concrete = expand(type)
            val declaration = concrete.declaration as? KSClassDeclaration
                ?: error("ResourceReader product has no class declaration: $concrete")
            declaration.containingFile?.let(origins::add)
            val name = requireNotNull(declaration.qualifiedName).asString()
            require(name !in path) { "ResourceReader inheritance cycle: $name" }
            if (name == target) {
                require(concrete.arguments.size == arity) { "ResourceReader requires concrete K and T: $concrete" }
                require(capturedArguments.isEmpty()) {
                    "ResourceReader K/T depends on a captured factory/ancestor type parameter: $concrete"
                }
                concrete.arguments.forEach { argument ->
                    require(argument.type != null) { "ResourceReader has an unbound type argument: $concrete" }
                    require(argument.variance == Variance.INVARIANT) {
                        "ResourceReader use-site projection does not identify exact K/T: $concrete (${argument.variance})"
                    }
                    requireBound(argument.type!!.resolve())
                }
                found[signature(concrete)] = concrete
                return
            }
            val mapping = declaration.typeParameters.zip(concrete.arguments).associate { (parameter, argument) ->
                parameter to argument
            }
            val captured = declaration.typeParameters.filterIndexed { index, _ ->
                index in capturedArguments || concrete.arguments.getOrNull(index)?.variance != Variance.INVARIANT
            }.toSet()
            declaration.superTypes.forEach { parent ->
                val declaredParent = expand(parent.resolve())
                val affected = declaredParent.arguments.mapIndexedNotNull { index, argument ->
                    index.takeIf { argument.variance != Variance.INVARIANT ||
                        argument.type?.resolve()?.let { dependsOnCapture(it, captured) } == true }
                }.toSet()
                visit(substitute(declaredParent, mapping), path + name, affected)
            }
        }
        val factoryFlow = dataFlow(product, captureAliasProjection = true)
        val root = factoryFlow.type
        visit(root, emptySet(), root.arguments.mapIndexedNotNull { index, argument ->
            index.takeIf { argument.variance != Variance.INVARIANT ||
                factoryFlow.arguments[index]?.origins?.keys?.any { it.frame == -1 } == true }
        }.toSet())
        require(found.size == 1) { "ResourceReader has conflicting or missing concrete K/T paths: ${found.keys}" }
        return found.values.single().arguments.map { expand(requireNotNull(it.type).resolve()) }
    }

    private fun requireBound(type: KSType) {
        val concrete = expand(type)
        require(!concrete.isError && concrete.declaration !is KSTypeParameter) {
            "ResourceReader has an unresolved type argument: $concrete"
        }
        concrete.arguments.forEach { argument ->
            require(argument.type != null) { "ResourceReader has a star-projected type argument: $concrete" }
            requireBound(argument.type!!.resolve())
        }
    }

    private fun expand(type: KSType): KSType {
        val alias = type.declaration as? KSTypeAlias ?: return type
        val mapping = alias.typeParameters.zip(type.arguments).toMap()
        val result = expand(substitute(alias.type.resolve(), mapping))
        return if (type.nullability == Nullability.NULLABLE) result.makeNullable() else result
    }

    private fun substitute(type: KSType, mapping: Map<KSTypeParameter, KSTypeArgument>): KSType {
        val parameter = type.declaration as? KSTypeParameter
        if (parameter != null) {
            val argument = mapping[parameter]?.type?.resolve() ?: return type
            return if (type.isMarkedNullable) argument.makeNullable() else argument
        }
        if (type.arguments.isEmpty()) return type
        return type.replace(type.arguments.map { argument ->
            val nested = argument.type?.resolve() ?: return@map argument
            val replacement = (nested.declaration as? KSTypeParameter)?.let(mapping::get)
            if (replacement?.type == null && replacement != null) return@map replacement
            val substituted = substitute(nested, mapping)
            val inheritedVariance = replacement?.variance ?: Variance.INVARIANT
            val variance = when {
                argument.variance == Variance.INVARIANT -> inheritedVariance
                inheritedVariance == Variance.INVARIANT || inheritedVariance == argument.variance -> argument.variance
                else -> error("ResourceReader inheritance has conflicting use-site projections: $type")
            }
            resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(substituted), variance)
        })
    }

    private fun signature(type: KSType): String {
        val actual = expand(type)
        return (actual.declaration.qualifiedName?.asString() ?: actual.declaration.simpleName.asString()) +
            actual.arguments.joinToString(",", "<", ">") { argument ->
                "${argument.variance}:${argument.type?.resolve()?.let(::signature) ?: "*"}"
            } + ":${actual.nullability}"
    }

    private data class ParameterOrigin(val frame: Int, val parameter: Int)
    private data class DataFlow(val type: KSType, val arguments: List<DataFlow?>, val origins: Map<ParameterOrigin, Boolean>)
    private data class ExpansionFrame(val name: String, val serial: Int)

    private fun dataFlow(type: KSType, environment: Map<KSTypeParameter, DataFlow> = emptyMap(),
        captureAliasProjection: Boolean = false): DataFlow {
        (type.declaration as? KSTypeParameter)?.let { parameter ->
            environment[parameter]?.let { value ->
                // An unconstrained T has nullable upper bounds, but substituting Foo for T does not mean Foo?.
                return if (type.isMarkedNullable) value.copy(type = value.type.makeNullable()) else value
            }
        }
        val arguments = type.arguments.map { it.type?.resolve()?.let { child -> dataFlow(child, environment) } }
        (type.declaration as? KSTypeAlias)?.let { alias ->
            val bindings = alias.typeParameters.mapIndexedNotNull { index, parameter ->
                arguments[index]?.let { value ->
                    parameter to if (captureAliasProjection && type.arguments[index].variance != Variance.INVARIANT)
                        value.copy(origins = value.origins + (ParameterOrigin(-1, index) to false)) else value
                }
            }.toMap()
            val result = dataFlow(alias.type.resolve(), bindings, captureAliasProjection)
            return if (type.nullability == Nullability.NULLABLE) result.copy(type = result.type.makeNullable()) else result
        }
        val actual = if (type.arguments.isEmpty()) type else type.replace(type.arguments.mapIndexed { index, argument ->
            arguments[index]?.let { resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(it.type), argument.variance) } ?: argument
        })
        return DataFlow(actual, arguments, arguments.filterNotNull().flatMap { it.origins.keys }.associateWith { true })
    }

    private fun environment(flow: DataFlow): Map<KSTypeParameter, DataFlow> = flow.type.declaration.typeParameters
        .zip(flow.arguments).mapNotNull { (parameter, value) -> value?.let { parameter to it } }.toMap()

    private fun dataOwner(flow: DataFlow, owner: KSClassDeclaration, seen: Set<String> = emptySet()): DataFlow? {
        val declaration = flow.type.declaration as? KSClassDeclaration ?: return null
        if (declaration == owner) return flow
        val name = declaration.qualifiedName?.asString() ?: return null
        if (name in seen) return null
        return declaration.superTypes.firstNotNullOfOrNull { dataOwner(dataFlow(it.resolve(), environment(flow)), owner, seen + name) }
    }

    private fun grows(arguments: List<DataFlow?>, ancestor: ExpansionFrame): Boolean {
        val edges = arguments.flatMapIndexed { target, value -> value?.origins.orEmpty().mapNotNull { (origin, nested) ->
            if (origin.frame == ancestor.serial) Triple(origin.parameter, target, nested) else null
        } }
        fun reaches(from: Int, to: Int, seen: Set<Int>): Boolean = from == to ||
            (from !in seen && edges.filter { it.first == from }.any { reaches(it.second, to, seen + from) })
        return edges.any { it.third && reaches(it.second, it.first, emptySet()) }
    }

    private fun schema(root: KSType): JsonObject {
        val records = linkedMapOf<String, JsonObject>()
        val visited = hashSetOf<String>()
        val gaps = sortedSetOf<String>()
        var serial = 0
        fun node(type: KSType): JsonObject {
            val actual = expand(type)
            val name = actual.declaration.qualifiedName?.asString()
            if (name == null || actual.isError || actual.declaration is KSTypeParameter) gaps += "unresolved data type: $actual"
            return buildJsonObject {
                put("classifier", name ?: actual.declaration.simpleName.asString())
                put("nullable", actual.nullability == Nullability.NULLABLE)
                put("platform", actual.nullability == Nullability.PLATFORM)
                put("arguments", JsonArray(actual.arguments.map { argument -> buildJsonObject {
                    put("variance", when (argument.variance) {
                        Variance.COVARIANT -> "OUT"; Variance.CONTRAVARIANT -> "IN"
                        Variance.INVARIANT -> "INVARIANT"; Variance.STAR -> "STAR"
                    })
                    put("type", argument.type?.resolve()?.let(::node) ?: JsonNull)
                } }))
                put("annotations", annotations(actual.annotations))
            }
        }
        fun collect(flow: DataFlow, path: List<ExpansionFrame>) {
            val actual = flow.type.makeNotNullable()
            val identity = signature(actual)
            if (!visited.add(identity)) return
            flow.arguments.filterNotNull().forEach { collect(it, path) }
            val declaration = actual.declaration as? KSClassDeclaration ?: return
            declaration.containingFile?.let(origins::add)
            val name = declaration.qualifiedName?.asString() ?: return
            if (declaration.classKind == ClassKind.ENUM_CLASS) return
            if (name.startsWith("kotlin.") || name.startsWith("java.")) {
                if (name !in dataLeaves) gaps += "unsupported declared data schema: $identity"
                return
            }
            if (path.filter { it.name == name }.any { grows(flow.arguments, it) }) {
                gaps += "non-converging generic expansion: $identity"
                return
            }
            val frame = ExpansionFrame(name, serial++)
            val scoped = flow.copy(type = actual, arguments = flow.arguments.mapIndexed { index, argument ->
                argument?.copy(origins = argument.origins + (ParameterOrigin(frame.serial, index) to false))
            })
            val fields = declaration.getAllProperties().filter { it.getVisibility() == Visibility.PUBLIC }.map { property ->
                val owner = (property.parentDeclaration as? KSClassDeclaration)?.let { dataOwner(scoped, it) } ?: scoped
                val member = dataFlow(property.type.resolve(), environment(owner))
                collect(member, path + frame)
                buildJsonObject {
                    put("name", property.simpleName.asString())
                    put("type", node(member.type))
                    val parameter = declaration.primaryConstructor?.parameters?.singleOrNull { it.name?.asString() == property.simpleName.asString() }
                    put("annotations", annotations(property.annotations + property.getter?.annotations.orEmpty() + parameter?.annotations.orEmpty()))
                }
            }.toList().sortedBy { it.getValue("name").jsonPrimitive.content }
            val constructors = declaration.getConstructors().filter { it.getVisibility() == Visibility.PUBLIC }.map { constructor ->
                buildJsonObject {
                    put("primary", constructor == declaration.primaryConstructor)
                    put("parameters", JsonArray(constructor.parameters.map { parameter ->
                        val member = dataFlow(parameter.type.resolve(), environment(scoped))
                        collect(member, path + frame)
                        buildJsonObject {
                            put("name", parameter.name?.asString() ?: run { gaps += "unnamed constructor parameter: $identity"; "" })
                            put("type", node(member.type)); put("optional", parameter.hasDefault); put("vararg", parameter.isVararg)
                            put("annotations", annotations(parameter.annotations))
                        }
                    }))
                }
            }.toList()
            records[identity] = buildJsonObject {
                put("type", node(actual)); put("fields", JsonArray(fields)); put("constructors", JsonArray(constructors))
                put("valueClass", Modifier.VALUE in declaration.modifiers); put("annotations", annotations(declaration.annotations))
            }
        }
        collect(dataFlow(root), emptyList())
        return buildJsonObject {
            put("root", node(root)); put("records", JsonArray(records.toSortedMap().values.toList()))
            put("gaps", JsonArray(gaps.map(::JsonPrimitive)))
        }
    }

    private fun annotations(values: Sequence<KSAnnotation>): JsonArray = JsonArray(values.map { annotation ->
        buildJsonObject {
            put("type", requireNotNull(annotation.annotationType.resolve().declaration.qualifiedName).asString())
            put("arguments", buildJsonObject {
                annotation.arguments.sortedBy { it.name?.asString() }.forEach { argument ->
                    put(argument.name?.asString() ?: "", annotationValue(argument.value))
                }
            })
        }
    }.distinct().sortedBy { it.toString() }.toList())

    private fun annotationValue(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Char -> JsonPrimitive(value.toString())
        is KSType -> JsonPrimitive(requireNotNull(value.declaration.qualifiedName).asString())
        is KSName -> JsonPrimitive(value.asString())
        is KSAnnotation -> annotations(sequenceOf(value)).single()
        is List<*> -> JsonArray(value.map(::annotationValue))
        else -> JsonPrimitive(value.toString())
    }

    private companion object {
        const val READER = "org.lsposed.lsprivilege.plugin.api.ResourceReader"
        val dataLeaves = setOf("kotlin.Unit", "kotlin.Boolean", "kotlin.Byte", "kotlin.Short", "kotlin.Int", "kotlin.Long",
            "kotlin.Float", "kotlin.Double", "kotlin.Char", "kotlin.String", "kotlin.UByte", "kotlin.UShort", "kotlin.UInt", "kotlin.ULong",
            "kotlin.Array", "kotlin.BooleanArray", "kotlin.ByteArray", "kotlin.ShortArray", "kotlin.IntArray", "kotlin.LongArray",
            "kotlin.FloatArray", "kotlin.DoubleArray", "kotlin.CharArray", "kotlin.collections.List", "kotlin.collections.MutableList",
            "kotlin.collections.Set", "kotlin.collections.MutableSet", "kotlin.collections.Collection", "kotlin.collections.Iterable",
            "kotlin.collections.Map", "kotlin.collections.MutableMap", "java.math.BigInteger", "java.math.BigDecimal")
    }
}
