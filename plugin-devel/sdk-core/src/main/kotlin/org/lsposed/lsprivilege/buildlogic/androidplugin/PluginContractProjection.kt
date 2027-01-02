package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import kotlin.metadata.*
import kotlin.metadata.jvm.*
import org.lsposed.lsprivilege.plugin.format.ContractMerkle
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.signature.SignatureReader
import org.objectweb.asm.signature.SignatureVisitor
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode

/** Semantic records use the pre-D8 API projection; executable bytes and implementation dispatch never enter a leaf. */
internal object PluginContractProjection {
    private val mapper = ObjectMapper()
    private fun plain(value: JsonNode): Any? = when {
        value.isNull -> null
        value.isObject -> value.properties().associate { it.key to plain(it.value) }
        value.isArray -> value.map(::plain)
        value.isBoolean -> value.booleanValue()
        value.isIntegralNumber -> value.bigIntegerValue()
        value.isFloatingPointNumber -> value.decimalValue()
        value.isTextual -> value.textValue()
        else -> error("Unsupported contract fact: $value")
    }
    private fun sorted(values: List<Any?>): List<Any?> =
        values.distinctBy(ContractMerkle::canonical).sortedBy(ContractMerkle::canonical)

    /** Imported contract declarations live in the exact modules that publish them. */
    fun assignModules(declarations: JsonNode, owners: Map<String, String>) {
        fun owner(declaration: JsonNode): String? {
            val publication = declaration.path("publication")
            return if (!publication.isMissingNode && !publication.isNull)
                owners[publication.path("source").asText().replace('.', '/')]
                    ?: owners[publication.path("definitionProvider").asText().replace('.', '/')]
            else owners[declaration.path("type").asText().replace('.', '/')]
        }
        val assigned = declarations.flatMap { declaration ->
            val local = owner(declaration)
            val modules = if (local != null) setOf(local) else {
                require(declaration.path("publication").isNull) { "Publication has no exact module owner: $declaration" }
                declarations.filter { it.path("contract").path("type").asText() == declaration.path("type").asText() }
                    .map { requireNotNull(owner(it)) { "Contribution has no exact module owner: $it" } }.toSet()
            }
            require(modules.isNotEmpty()) { "Declaration has no exact module owner: $declaration" }
            modules.sorted().map { module -> declaration.deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>().put("moduleId", module) }
        }
        (declarations as com.fasterxml.jackson.databind.node.ArrayNode).removeAll().addAll(assigned)
    }

    fun generate(api: Map<String, ByteArray>, declarations: JsonNode, owners: Map<String, String>, annotationDefaults: JsonNode? = null): JsonNode {
        @Suppress("UNCHECKED_CAST")
        val defaults = annotationDefaults?.let(::plain) as? Map<String, Map<String, Any?>> ?: emptyMap()
        val nodes = api.values.associate { bytes -> ClassNode().also {
            ClassReader(bytes).accept(it, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
        }.let { it.name to it } }
        val records = declarations.filter { it.path("kind").asText() in setOf("operation", "extension-point", "contribution") }.map { declaration ->
            val kind = declaration.path("kind").asText()
            val type = declaration.path("type").asText()
            val publication = declaration.path("publication")
            val module = declaration.get("moduleId")?.asText()
                ?: owners[publication.path("source").asText().replace('.', '/')]
                ?: owners[publication.path("definitionProvider").asText().replace('.', '/')]
                ?: owners[type.replace('.', '/')] ?: error("Public declaration has no exact module owner: $type")
            val target = declaration.path("contract")
            val id = if (kind == "contribution") declaration.path("contractLeafId").asText() else declaration.path("id").asText()
            val key = listOf(module, kind, id, target.path("kind").asText(kind),
                target.path("id").asText(declaration.path("id").asText()), type)
            val visited = linkedSetOf<String>()
            fun include(name: String) {
                val node = nodes[name] ?: return
                if (!visited.add(name)) return
                fun referenced(type: Type) {
                    when (type.sort) {
                        Type.OBJECT -> include(type.internalName)
                        Type.ARRAY -> if (type.elementType.sort == Type.OBJECT) include(type.elementType.internalName)
                    }
                }
                fun signature(value: String?) {
                    if (value != null) SignatureReader(value).accept(object : SignatureVisitor(Opcodes.ASM9) {
                        override fun visitClassType(name: String) { include(name) }
                    })
                }
                signature(node.signature)
                node.superName?.let(::include)
                node.interfaces.forEach(::include)
                node.methods.filter { public(it.access) }.forEach { method ->
                    signature(method.signature)
                    Type.getArgumentTypes(method.desc).forEach(::referenced)
                    referenced(Type.getReturnType(method.desc))
                }
                node.fields.filter { public(it.access) }.forEach { signature(it.signature); referenced(Type.getType(it.desc)) }
            }
            include(type.replace('.', '/'))
            val shape = declaration.path("shape")
            val surface = visited.sorted().map { publicSurface(nodes.getValue(it), defaults) }
            val sourceSurface = declaration.get("contractSurface")?.let(::plain)
            require(surface.isNotEmpty() || sourceSurface != null || declaration.has("resourceReader")) {
                "ContractProjectionUnavailable: $key; no canonical public surface"
            }
            linkedMapOf<String, Any?>(
                "format" to 1, "key" to key,
                "cardinality" to declaration.path("cardinality").takeUnless(JsonNode::isNull)?.asText(),
                "domains" to sorted(declaration.path("domains").map { it.asText() }),
                "defaults" to sorted(shape.path("defaultArguments").map { it.asText() }),
                "callables" to sorted(declaration.path("callables").map { callable -> mapOf(
                    "name" to callable.path("name").asText(), "domains" to sorted(callable.path("domains").map { it.asText() })) }),
                "types" to surface,
                "sourceSurface" to if (surface.isEmpty()) sourceSurface else null,
                "resourceReader" to declaration.get("resourceReader")?.let { normalizeResourceFacts(plain(it)) },
            )
        }.groupBy { ContractMerkle.canonical(it.getValue("key")) }.map { (_, variants) ->
            mapOf("format" to 1, "key" to variants.first().getValue("key"), "contracts" to sorted(variants))
        }.sortedBy { ContractMerkle.canonical(it.getValue("key")) }
        return mapper.valueToTree(mapOf("format" to 1, "contracts" to records))
    }

    fun hash(projection: JsonNode): String = ContractMerkle.root(projection.path("contracts").map { node ->
        @Suppress("UNCHECKED_CAST")
        val record = plain(node) as Map<String, Any?>
        ContractMerkle.Leaf(ContractMerkle.canonical(record.getValue("key")), record)
    })

    private fun public(access: Int): Boolean = access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED) != 0 &&
        access and Opcodes.ACC_SYNTHETIC == 0
    private fun visibility(access: Int): String = if (access and Opcodes.ACC_PUBLIC != 0) "PUBLIC" else "PROTECTED"
    private fun semanticAnnotation(name: String): Boolean =
        listOf("kotlin.", "kotlinx.", "com.fasterxml.jackson.", "java.lang.",
            "org.lsposed.lsprivilege.plugin.api.").none(name::startsWith)

    private fun annotations(values: List<AnnotationNode>?, defaults: Map<String, Map<String, Any?>> = emptyMap()): List<Any?> = sorted(values.orEmpty().mapNotNull { annotation ->
        val name = Type.getType(annotation.desc).className
        if (!semanticAnnotation(name)) null else mapOf("type" to name, "arguments" to (defaults[name].orEmpty() + annotation.values.orEmpty().chunked(2)
            .associate { it[0] as String to annotationValue(it[1], defaults) }))
    })
    private fun annotationValue(value: Any?, defaults: Map<String, Map<String, Any?>> = emptyMap()): Any? = when (value) {
        is AnnotationNode -> annotations(listOf(value), defaults).singleOrNull()
        is Type -> value.className
        is Char -> value.toString()
        is Float -> { require(value.isFinite()); value.toString().toBigDecimal() }
        is Double -> { require(value.isFinite()); value.toString().toBigDecimal() }
        is Array<*> -> if (value.size == 2 && value[0] is String && (value[0] as String).startsWith("L"))
            Type.getType(value[0] as String).className + "." + value[1] else value.map { annotationValue(it, defaults) }
        is List<*> -> value.map { annotationValue(it, defaults) }
        else -> if (value != null && value.javaClass.isArray) (0 until java.lang.reflect.Array.getLength(value)).map {
            annotationValue(java.lang.reflect.Array.get(value, it), defaults)
        } else value
    }

    /** Resource schema annotation sets are unordered; argument arrays and generic arguments remain ordered. */
    private fun normalizeResourceFacts(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries.associate { (key, item) -> key as String to
            if (key == "annotations") sorted((item as List<*>).filter { annotation ->
                semanticAnnotation((annotation as Map<*, *>)["type"] as String)
            }.map(::normalizeResourceFacts)) else normalizeResourceFacts(item) }
        is List<*> -> value.map(::normalizeResourceFacts)
        else -> value
    }

    @OptIn(ExperimentalContextParameters::class)
    private fun publicSurface(node: ClassNode, defaults: Map<String, Map<String, Any?>>): Map<String, Any?> {
        fun annotations(values: List<AnnotationNode>?) = PluginContractProjection.annotations(values, defaults)
        fun type(value: KmType) = PluginContractProjection.type(value, defaults)
        fun parameter(value: KmTypeParameter) = PluginContractProjection.parameter(value, defaults)
        fun valueParameter(value: KmValueParameter) = PluginContractProjection.valueParameter(value, defaults)
        fun methodAnnotations(signature: JvmMethodSignature?): List<Any?> {
            val method = node.methods.singleOrNull { it.name == signature?.name && it.desc == signature.descriptor }
            return annotations(method?.visibleAnnotations.orEmpty() + method?.invisibleAnnotations.orEmpty())
        }
        return mapOf(
            "name" to node.name.replace('/', '.'), "visibility" to visibility(node.access),
            "generic" to signature(node.signature, "class"), "super" to node.superName,
            "interfaces" to node.interfaces.sorted(), "annotations" to annotations(node.visibleAnnotations.orEmpty() + node.invisibleAnnotations.orEmpty()),
            "methods" to node.methods.filter { public(it.access) && it.name != "<clinit>" &&
                !it.name.endsWith("\$default") && !it.name.startsWith("__default_") }.map { method -> mapOf(
                    "name" to method.name, "descriptor" to method.desc, "generic" to signature(method.signature, "method"),
                    "visibility" to visibility(method.access), "static" to (method.access and Opcodes.ACC_STATIC != 0),
                    "exceptions" to method.exceptions.sorted(),
                    "types" to annotations(method.visibleTypeAnnotations.orEmpty() + method.invisibleTypeAnnotations.orEmpty()),
                    "parameters" to (Type.getArgumentTypes(method.desc).indices).map { index ->
                        annotations(method.visibleParameterAnnotations?.getOrNull(index).orEmpty() + method.invisibleParameterAnnotations?.getOrNull(index).orEmpty())
                    },
                ) }.sortedBy(ContractMerkle::canonical),
            "fields" to node.fields.filter { public(it.access) }.map { field -> mapOf(
                "name" to field.name, "descriptor" to field.desc, "generic" to signature(field.signature, "type"),
                "visibility" to visibility(field.access), "static" to (field.access and Opcodes.ACC_STATIC != 0),
                "annotations" to annotations(field.visibleAnnotations.orEmpty() + field.invisibleAnnotations.orEmpty()),
                "types" to annotations(field.visibleTypeAnnotations.orEmpty() + field.invisibleTypeAnnotations.orEmpty()),
            ) }.sortedBy(ContractMerkle::canonical),
            "kotlin" to metadata(node)?.let { model -> mapOf(
                "parameters" to model.typeParameters.map(::parameter),
                "supertypes" to model.supertypes.map(::type).sortedBy(ContractMerkle::canonical),
                "functions" to model.functions.filter { it.visibility in setOf(Visibility.PUBLIC, Visibility.PROTECTED) }.map { function -> mapOf(
                    "name" to function.name, "visibility" to function.visibility.name, "types" to function.typeParameters.map(::parameter),
                    "receiver" to function.receiverParameterType?.let(::type), "context" to function.contextParameters.map(::valueParameter),
                    "parameters" to function.valueParameters.map(::valueParameter), "return" to type(function.returnType), "suspend" to function.isSuspend,
                ) }.sortedBy(ContractMerkle::canonical),
                "properties" to model.properties.filter { it.visibility in setOf(Visibility.PUBLIC, Visibility.PROTECTED) }.map { property -> mapOf(
                    "name" to property.name, "visibility" to property.visibility.name, "type" to type(property.returnType), "mutable" to property.isVar,
                    "types" to property.typeParameters.map(::parameter), "receiver" to property.receiverParameterType?.let(::type),
                    "context" to property.contextParameters.map(::valueParameter), "getter" to property.getter.visibility.name,
                    "setter" to property.setter?.visibility?.name,
                    "annotations" to sorted(methodAnnotations(property.syntheticMethodForAnnotations) + methodAnnotations(property.getterSignature)),
                ) }.sortedBy(ContractMerkle::canonical),
                "constructors" to model.constructors.filter { it.visibility in setOf(Visibility.PUBLIC, Visibility.PROTECTED) }
                    .map { mapOf("visibility" to it.visibility.name, "parameters" to it.valueParameters.map(::valueParameter)) }
                    .sortedBy(ContractMerkle::canonical),
            ) },
        )
    }

    private fun parameter(value: KmTypeParameter, defaults: Map<String, Map<String, Any?>>): Map<String, Any?> = mapOf("name" to value.name, "id" to value.id,
        "variance" to value.variance.name, "bounds" to value.upperBounds.map { type(it, defaults) }.sortedBy(ContractMerkle::canonical))
    private fun valueParameter(value: KmValueParameter, defaults: Map<String, Map<String, Any?>>): Map<String, Any?> = mapOf("name" to value.name,
        "type" to type(value.type, defaults), "default" to value.declaresDefaultValue, "vararg" to value.varargElementType?.let { type(it, defaults) })
    private fun type(value: KmType, defaults: Map<String, Map<String, Any?>>): Map<String, Any?> = mapOf(
        "classifier" to when (val classifier = value.classifier) {
            is KmClassifier.Class -> listOf("class", classifier.name)
            is KmClassifier.TypeAlias -> listOf("alias", classifier.name)
            is KmClassifier.TypeParameter -> listOf("parameter", classifier.id)
        }, "nullable" to value.isNullable,
        "arguments" to value.arguments.map { mapOf("variance" to it.variance?.name, "type" to it.type?.let { type(it, defaults) }) },
        "annotations" to sorted(value.annotations.filter { semanticAnnotation(it.className.replace('/', '.')) }.map { annotation ->
            mapOf("type" to annotationClassName(annotation.className), "arguments" to (defaults[annotationClassName(annotation.className)].orEmpty() + annotation.arguments.mapValues { kmAnnotationValue(it.value, defaults) }))
        }),
    )
    private fun annotationClassName(value: String): String = value.replace('.', '$').replace('/', '.')
    private fun kmAnnotationValue(value: KmAnnotationArgument, defaults: Map<String, Map<String, Any?>>): Any? = when (value) {
        is KmAnnotationArgument.ArrayValue -> value.elements.map { kmAnnotationValue(it, defaults) }
        is KmAnnotationArgument.AnnotationValue -> mapOf("type" to annotationClassName(value.annotation.className),
            "arguments" to (defaults[annotationClassName(value.annotation.className)].orEmpty() + value.annotation.arguments.mapValues { kmAnnotationValue(it.value, defaults) }))
        is KmAnnotationArgument.KClassValue -> annotationClassName(value.className)
        is KmAnnotationArgument.EnumValue -> annotationClassName(value.enumClassName) + "." + value.enumEntryName
        is KmAnnotationArgument.LiteralValue<*> -> annotationValue(value.value, defaults)
        else -> error("ContractProjectionUnavailable: annotation argument $value")
    }

    /** Generic class interfaces are a set; type arguments, method parameters and formal parameters are sequences. */
    private fun signature(value: String?, kind: String): Any? {
        if (value == null) return null
        val facts = linkedMapOf<String, Any?>()
        val formal = mutableListOf<MutableMap<String, Any?>>()
        val interfaces = mutableListOf<Any?>()
        val arguments = mutableListOf<Any?>()
        val exceptions = mutableListOf<Any?>()
        fun typeVisitor(put: (Any?) -> Unit): SignatureVisitor = object : SignatureVisitor(Opcodes.ASM9) {
            private val parts = mutableListOf<MutableMap<String, Any?>>()
            override fun visitBaseType(descriptor: Char) = put(mapOf("primitive" to descriptor.toString()))
            override fun visitTypeVariable(name: String) = put(mapOf("parameter" to name))
            override fun visitArrayType(): SignatureVisitor = typeVisitor { put(mapOf("array" to it)) }
            override fun visitClassType(name: String) { parts += linkedMapOf("class" to name, "arguments" to mutableListOf<Any?>()) }
            override fun visitInnerClassType(name: String) { parts += linkedMapOf("inner" to name, "arguments" to mutableListOf<Any?>()) }
            @Suppress("UNCHECKED_CAST")
            private fun args() = parts.last().getValue("arguments") as MutableList<Any?>
            override fun visitTypeArgument() { args() += mapOf("variance" to "*") }
            override fun visitTypeArgument(wildcard: Char): SignatureVisitor = typeVisitor { args() += mapOf("variance" to wildcard.toString(), "type" to it) }
            override fun visitEnd() = put(parts)
        }
        if (kind == "type") {
            SignatureReader(value).acceptType(typeVisitor { facts["type"] = it })
        } else SignatureReader(value).accept(object : SignatureVisitor(Opcodes.ASM9) {
            override fun visitFormalTypeParameter(name: String) { formal += linkedMapOf("name" to name, "bounds" to mutableListOf<Any?>()) }
            @Suppress("UNCHECKED_CAST")
            private fun bound() = typeVisitor { (formal.last().getValue("bounds") as MutableList<Any?>).add(it) }
            override fun visitClassBound() = bound()
            override fun visitInterfaceBound() = bound()
            override fun visitSuperclass() = typeVisitor { facts["super"] = it }
            override fun visitInterface() = typeVisitor { interfaces.add(it) }
            override fun visitParameterType() = typeVisitor { arguments.add(it) }
            override fun visitReturnType() = typeVisitor { facts["return"] = it }
            override fun visitExceptionType() = typeVisitor { exceptions.add(it) }
        })
        facts["parameters"] = formal.map { parameter -> parameter + ("bounds" to sorted(parameter.getValue("bounds") as List<*>)) }
        if (kind == "class") facts["interfaces"] = sorted(interfaces)
        if (kind == "method") { facts["arguments"] = arguments; facts["exceptions"] = sorted(exceptions) }
        return facts
    }

    @Suppress("UNCHECKED_CAST")
    private fun metadata(node: ClassNode): KmClass? {
        val annotation = node.visibleAnnotations?.singleOrNull { it.desc == "Lkotlin/Metadata;" } ?: return null
        val values = annotation.values.chunked(2).associate { it[0] as String to it[1] }
        val parsed = KotlinClassMetadata.readStrict(Metadata(kind = values["k"] as Int?,
            metadataVersion = (values["mv"] as List<Int>?)?.toIntArray(), data1 = (values["d1"] as List<String>?)?.toTypedArray(),
            data2 = (values["d2"] as List<String>?)?.toTypedArray(), extraString = values["xs"] as String?,
            packageName = values["pn"] as String?, extraInt = values["xi"] as Int?))
        return (parsed as? KotlinClassMetadata.Class)?.kmClass
    }
}
