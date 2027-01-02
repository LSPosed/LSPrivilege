package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.*
import kotlinx.serialization.json.*

/** Immutable symbol snapshots shared with DS output; this resource is rebuildable, not author input. */
@OptIn(KspExperimental::class)
internal class DeclarationProjectionWriter(private val generator: CodeGenerator) {
    private val records = sortedMapOf<String, JsonObject>()
    private val origins = linkedSetOf<KSFile>()
    private var info: JsonObject? = null

    fun sources(files: Sequence<KSFile>) {
        // getAllFiles supplies the complete current round; KSFile tokens cannot survive a later round.
        origins.clear()
        origins += files.toList()
    }

    fun contract(type: KSClassDeclaration, id: String, binaryName: String, shape: ContractShapeFacts) {
        val point = type.annotation("ExtensionPoint")
        put(record(if (point == null) "operation" else "extension-point", id, binaryName, type, null,
            shape.value, shape.gaps, shape.functions, point?.argument("cardinality")?.toString()?.substringAfterLast('.') ?: if (point != null) "SINGLE" else null))
    }

    fun publication(component: DefinitionProviderPublication, source: KSDeclaration, contract: KSClassDeclaration?, functions: List<KSFunctionDeclaration>) {
        val direct = source.annotation("Operation") != null
        val kind = if (direct) "operation" else "contribution"
        val record = record(kind, if (direct) component.contractId else component.contributionId, component.service,
            contract ?: source, component, component.shape, component.shapeGaps, functions, component.cardinality,
            functionGroup = source is KSFunctionDeclaration && direct,
            sourceKind = when { source is KSFunctionDeclaration && direct -> "function"; component.factory -> "factory";
                (source as? KSClassDeclaration)?.classKind == ClassKind.OBJECT -> "object"; else -> "class" })
        val annotation = source.annotation("Contribution")
        put(if (kind == "contribution" && annotation != null) JsonObject(record + buildJsonObject {
            put("contractLeafId", annotation.argument("id")?.toString().orEmpty())
            listOf("name", "description").forEach { field ->
                val value = annotation.argument(field)?.toString().orEmpty()
                if (value.isNotBlank()) put(field, value)
            }
        }) else record)
    }

    /** Temporary build fact consumed by the SDK bundler; it is not a public business declaration. */
    fun info(implementation: String, definitionProvider: String, declaredProductType: String) {
        require(listOf(implementation, definitionProvider, declaredProductType).all(String::isNotBlank)) {
            "PluginInfo build facts must be nonempty"
        }
        val next = buildJsonObject {
            put("implementation", implementation)
            put("definitionProvider", definitionProvider)
            put("declaredProductType", declaredProductType)
        }
        require(info == null || info == next) { "More than one PluginInfo implementation was projected" }
        info = next
    }

    private fun put(record: JsonObject) {
        val location = (record["publication"] as? JsonObject)?.get("publicationId")?.jsonPrimitive?.content.orEmpty()
        val key = listOf(record.getValue("kind"), record.getValue("id"), record.getValue("type")).joinToString("|") +
            if (record.getValue("kind").jsonPrimitive.content == "contribution") "|$location" else ""
        val previous = records[key]
        require(previous == null || previous == record) {
            "Conflicting declaration records share projection key: $key"
        }
        records[key] = record
    }

    private fun record(kind: String, id: String, type: String, intent: KSDeclaration, component: DefinitionProviderPublication?,
        shape: String?, gaps: List<String>, functions: List<KSFunctionDeclaration>, cardinality: String?, functionGroup: Boolean = false,
        sourceKind: String = "class"): JsonObject = buildJsonObject {
        put("kind", kind); put("id", id); put("type", type)
        val operation = intent.annotation("Operation")
        put("displayNameKey", if (kind != "operation") JsonNull else JsonPrimitive(if (functionGroup) "$id.title" else operation?.argument("displayNameKey")?.toString().orEmpty().ifBlank { "$id.title" }))
        val inherited = if (functionGroup) listOf("APP_UID") else if (kind == "extension-point" || component?.extension == true) emptyList() else operation.domains()
        put("domains", strings(if (functionGroup) emptyList() else inherited))
        put("cardinality", cardinality?.let(::JsonPrimitive) ?: JsonNull)
        put("contract", if (kind != "contribution") JsonNull else buildJsonObject {
            put("kind", if (component!!.extension) "extension-point" else "operation")
            put("id", component.contractId); put("type", component.service)
        })
        // Build-only public facts also cover contracts imported from another SDK artifact.
        put("contractSurface", JsonArray(functions.map(::contractFunction).distinct().sortedBy(JsonElement::toString)))
        put("shape", buildJsonObject {
            put("format", "canonical-callable-v1"); put("status", if (shape == null) "UNAVAILABLE" else "AVAILABLE")
            put("value", shape?.let(::JsonPrimitive) ?: JsonNull); put("gaps", strings(gaps))
            val defaults = CanonicalOperationSignatures.defaultArguments(functions, DefinitionProviderRenderer(generator)::renderType)
            if (defaults.isNotEmpty()) put("defaultArguments", strings(defaults))
        })
        put("publication", component?.let { buildJsonObject {
            put("sourceKind", sourceKind)
            put("source", component.implementation); put("declaredProductType", component.declaredProductType)
            put("definitionProvider", component.definitionProvider); put("publicationId", component.implementation)
        } } ?: JsonNull)
        component?.resourceReader?.let { put("resourceReader", it) }
        put("callables", JsonArray(functions.map { function ->
            val annotation = function.annotation("Operation")
            buildJsonObject {
                put("name", function.simpleName.asString())
                put("signature", listOf(function.qualifiedName?.asString(), function.extensionReceiver?.resolve()?.toString(),
                    function.contextParameters.joinToString { it.type.resolve().toString() }, function.parameters.joinToString { it.type.resolve().toString() },
                    function.returnType?.resolve()?.toString()).joinToString("|"))
                put("displayNameKey", annotation?.argument("displayNameKey")?.toString().orEmpty().ifBlank { "${component?.contractId ?: id}.${function.simpleName.asString()}" })
                put("domains", strings(annotation.domains(inherited)))
            }
        }.sortedBy { it.getValue("signature").jsonPrimitive.content }))
    }


    private fun contractFunction(function: KSFunctionDeclaration): JsonObject = buildJsonObject {
        put("name", function.simpleName.asString())
        put("visibility", function.getVisibility().name)
        put("suspend", Modifier.SUSPEND in function.modifiers)
        put("receiver", function.extensionReceiver?.resolve()?.let(::contractType) ?: JsonNull)
        put("context", JsonArray(function.contextParameters.map { contractType(it.type.resolve()) }))
        put("types", JsonArray(function.typeParameters.map { parameter -> buildJsonObject {
            put("name", parameter.name.asString()); put("variance", parameter.variance.name)
            put("bounds", JsonArray(parameter.bounds.map { contractType(it.resolve()) }.toList().sortedBy(JsonElement::toString)))
        } }))
        put("parameters", JsonArray(function.parameters.map { parameter -> buildJsonObject {
            put("name", parameter.name?.asString().orEmpty()); put("type", contractType(parameter.type.resolve()))
            put("default", parameter.hasDefault); put("vararg", parameter.isVararg)
        } }))
        put("return", contractType(requireNotNull(function.returnType).resolve()))
    }

    private fun contractType(value: KSType): JsonObject = buildJsonObject {
        require(!value.isError) { "ContractProjectionUnavailable: unresolved public type $value" }
        put("classifier", value.declaration.qualifiedName?.asString() ?: value.declaration.simpleName.asString())
        put("nullable", value.nullability == Nullability.NULLABLE)
        put("arguments", JsonArray(value.arguments.map { argument -> buildJsonObject {
            put("variance", argument.variance.name)
            put("type", argument.type?.resolve()?.let(::contractType) ?: JsonNull)
        } }))
    }

    private fun annotationDefaults(): JsonObject {
        val facts = sortedMapOf<String, JsonObject>()
        fun remember(annotation: KSAnnotation) {
            val name = (annotation.annotationType.resolve().declaration as KSClassDeclaration).binaryName()
            if (listOf("kotlin.", "kotlinx.", "com.fasterxml.jackson.", "java.lang.",
                    "org.lsposed.lsprivilege.plugin.api.").any(name::startsWith)) return
            val defaults = buildJsonObject { annotation.defaultArguments.forEach { argument ->
                put(argument.name?.asString().orEmpty(), annotationValue(argument.value))
            } }
            require(facts.put(name, defaults).let { it == null || it == defaults }) { "Conflicting semantic annotation defaults: $name" }
        }
        fun value(type: KSType) {
            type.annotations.forEach(::remember)
            type.arguments.forEach { it.type?.resolve()?.let(::value) }
        }
        fun declaration(item: KSDeclaration) {
            item.annotations.forEach(::remember)
            when (item) {
                is KSClassDeclaration -> item.declarations.forEach(::declaration)
                is KSFunctionDeclaration -> {
                    item.parameters.forEach { parameter -> parameter.annotations.forEach(::remember); value(parameter.type.resolve()) }
                    item.returnType?.resolve()?.let(::value)
                }
                is KSPropertyDeclaration -> {
                    item.getter?.annotations?.forEach(::remember); item.setter?.annotations?.forEach(::remember)
                    value(item.type.resolve())
                }
            }
        }
        origins.forEach { it.declarations.forEach(::declaration) }
        return JsonObject(facts)
    }

    private fun annotationValue(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Char -> JsonPrimitive(value.toString())
        is KSType -> JsonPrimitive((value.declaration as? KSClassDeclaration)?.binaryName()
            ?: requireNotNull(value.declaration.qualifiedName).asString())
        is KSName -> JsonPrimitive(value.asString())
        is KSAnnotation -> buildJsonObject {
            put("type", (value.annotationType.resolve().declaration as KSClassDeclaration).binaryName())
            put("arguments", buildJsonObject { value.arguments.forEach { put(it.name?.asString().orEmpty(), annotationValue(it.value)) } })
        }
        is List<*> -> JsonArray(value.map(::annotationValue))
        else -> error("ContractProjectionUnavailable: unsupported annotation argument $value")
    }

    fun finish() {
        val tree = buildJsonObject {
            put("schemaVersion", 1)
            put("annotationDefaults", annotationDefaults())
            put("declarations", JsonArray(records.values.toList()))
            info?.let { put("info", it) }
        }
        generator.createNewFileByPath(Dependencies(true, *origins.toTypedArray()), "META-INF/lsprivilege/declarations.json", "")
            .use { it.write(tree.toString().toByteArray(Charsets.UTF_8)) }
    }

    private fun KSClassDeclaration.binaryName(): String = (parentDeclaration as? KSClassDeclaration)?.let {
        it.binaryName() + "$" + simpleName.asString()
    } ?: requireNotNull(qualifiedName).asString()

    private fun KSAnnotated.annotation(simple: String) = annotations.singleOrNull {
        it.annotationType.resolve().declaration.qualifiedName?.asString() == "org.lsposed.lsprivilege.plugin.api.$simple"
    }
    private fun KSAnnotation.argument(name: String) = arguments.singleOrNull { it.name?.asString() == name }?.value
    private fun KSAnnotation?.domains(inherited: List<String> = listOf("APP_UID")): List<String> {
        val values = this?.argument("domains") as? List<*>
        return values.orEmpty().map { it.toString().substringAfterLast('.') }.ifEmpty { inherited }.distinct().sorted()
    }
    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))
}
