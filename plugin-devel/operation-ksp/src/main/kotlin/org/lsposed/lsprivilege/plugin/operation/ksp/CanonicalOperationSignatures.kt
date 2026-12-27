package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Variance
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.KspExperimental

/** Callable identity and compatibility facts shared by generated bindings and declaration metadata. */
internal object CanonicalOperationSignatures {
    fun shape(entries: Collection<String>): String = entries.sorted().joinToString(";")

    fun defaultArguments(functions: List<KSFunctionDeclaration>, renderType: (KSType) -> String): List<String> =
        functions.filter { function -> function.parameters.any { it.hasDefault } }.map { function ->
            sourceSignature(function, renderType) +
                "|suspend:" + (Modifier.SUSPEND in function.modifiers) +
                "|return:" + function.returnType?.resolve()?.let(renderType) +
                "|jvmName:" + (function.annotations.singleOrNull {
                    it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmName"
                }?.arguments?.singleOrNull { it.name?.asString() == "name" }?.value as? String
                    ?: function.simpleName.asString()) + "|defaults:" + function.parameters.mapIndexedNotNull { index, parameter ->
                index.takeIf { parameter.hasDefault }
            }.joinToString(",")
        }.sorted()

    @OptIn(KspExperimental::class)
    fun sourceSignature(function: KSFunctionDeclaration, renderType: (KSType) -> String): String = buildString {
        append(function.simpleName.asString())
        append("|extension:").append(function.extensionReceiver?.resolve()?.let(renderType))
        append("|context:").append(function.contextParameters.joinToString { renderType(it.type.resolve()) })
        append("|types:").append(function.typeParameters.joinToString { parameter ->
            parameter.name.asString() + ":" + parameter.bounds.joinToString { renderType(it.resolve()) }
        })
        append("|parameters:").append(function.parameters.joinToString {
            "${it.isVararg}:" + renderType(it.type.resolve())
        })
    }

    @OptIn(KspExperimental::class)
    fun jvmDescriptor(resolver: Resolver, function: KSFunctionDeclaration): String? {
        if (function.extensionReceiver != null || function.contextParameters.isNotEmpty() || function.typeParameters.isNotEmpty()) return null
        val mapped = resolver.mapToJvmSignature(function) ?: return null
        if (!mapped.startsWith('(') || ')' !in mapped || "<ERROR>" in mapped) return null
        return if (Modifier.SUSPEND in function.modifiers)
            mapped.substringBefore(')') + "Lkotlin/coroutines/Continuation;)Ljava/lang/Object;" else mapped
    }

    fun entry(contractId: String, function: KSFunctionDeclaration, kind: String,
        mappedDescriptor: String? = null, parameterTypes: List<KSType>? = null, resultType: KSType? = null,
        mappedJvmName: String? = null, missingReturn: () -> Nothing): String {
        val base = dispatchKey(contractId, function, mappedDescriptor, mappedJvmName, missingReturn).second
        val signature = buildString {
            function.extensionReceiver?.resolve()?.let { append("receiver:").append(it.canonicalTypeName()).append(';') }
            function.parameters.forEachIndexed { index, parameter ->
                if (parameter.isVararg) append("vararg:")
                append((parameterTypes?.get(index) ?: parameter.type.resolve()).canonicalTypeName()).append(';')
            }
            append("->").append((resultType ?: function.returnType?.resolve() ?: missingReturn()).canonicalTypeName())
        }
        return "$base|$kind|${if (Modifier.SUSPEND in function.modifiers) "suspend" else "ordinary"}|$signature"
    }

    fun dispatchKey(contractId: String, function: KSFunctionDeclaration, mappedDescriptor: String? = null,
        mappedJvmName: String? = null, missingReturn: () -> Nothing): Pair<String, String> {
        val kotlinName = function.simpleName.asString()
        val jvmName = mappedJvmName ?: function.annotations.singleOrNull {
            it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmName"
        }?.arguments?.singleOrNull { it.name?.asString() == "name" }?.value as? String ?: kotlinName
        val parameterDescriptors = buildString {
            function.extensionReceiver?.resolve()?.let { append(erasedJvmDescriptor(it, returnPosition = false)) }
            function.parameters.forEach { parameter ->
                append(erasedJvmDescriptor(parameter.type.resolve(), returnPosition = false))
            }
        }
        val suspend = Modifier.SUSPEND in function.modifiers
        val returnDescriptor = if (suspend) "Ljava/lang/Object;" else {
            erasedJvmDescriptor(function.returnType?.resolve() ?: missingReturn(), returnPosition = true)
        }
        val continuation = if (suspend) "Lkotlin/coroutines/Continuation;" else ""
        val jvmDescriptor = mappedDescriptor ?: "($parameterDescriptors$continuation)$returnDescriptor"
        val shapeEntry = "$contractId|$kotlinName|$jvmName|$jvmDescriptor"
        val canonical = shapeEntry
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(canonical.toByteArray(Charsets.UTF_8))
        return "op.$encoded" to shapeEntry
    }

    private fun erasedJvmDescriptor(type: com.google.devtools.ksp.symbol.KSType, returnPosition: Boolean): String {
        val name = type.declaration.qualifiedName?.asString() ?: "kotlin.Any"
        return when (name) {
            "kotlin.Unit" -> if (returnPosition) "V" else "Lkotlin/Unit;"
            "kotlin.Boolean" -> "Z"
            "kotlin.Byte" -> "B"
            "kotlin.Char" -> "C"
            "kotlin.Short" -> "S"
            "kotlin.Int" -> "I"
            "kotlin.Long" -> "J"
            "kotlin.Float" -> "F"
            "kotlin.Double" -> "D"
            "kotlin.String" -> "Ljava/lang/String;"
            "kotlin.Any" -> if (returnPosition) "Ljava/lang/Object;" else "Ljava/lang/Object;"
            "kotlin.CharSequence" -> "Ljava/lang/CharSequence;"
            "kotlin.collections.List", "kotlin.collections.MutableList" -> "Ljava/util/List;"
            "kotlin.collections.Set", "kotlin.collections.MutableSet" -> "Ljava/util/Set;"
            "kotlin.collections.Map", "kotlin.collections.MutableMap" -> "Ljava/util/Map;"
            "kotlin.BooleanArray" -> "[Z"
            "kotlin.ByteArray" -> "[B"
            "kotlin.CharArray" -> "[C"
            "kotlin.ShortArray" -> "[S"
            "kotlin.IntArray" -> "[I"
            "kotlin.LongArray" -> "[J"
            "kotlin.FloatArray" -> "[F"
            "kotlin.DoubleArray" -> "[D"
            "kotlin.Array" -> "[Ljava/lang/Object;"
            else -> "L${name.replace('.', '/')};"
        }
    }

    private fun com.google.devtools.ksp.symbol.KSType.canonicalTypeName(): String {
        val declarationName = declaration.qualifiedName?.asString() ?: declaration.simpleName.asString()
        val arguments = arguments.takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "<", postfix = ">") { argument ->
                val argumentType = argument.type?.resolve() ?: return@joinToString "*"
                val variance = when (argument.variance) {
                    Variance.COVARIANT -> "out "
                    Variance.CONTRAVARIANT -> "in "
                    Variance.INVARIANT -> ""
                    Variance.STAR -> ""
                }
                variance + argumentType.canonicalTypeName()
            }.orEmpty()
        val nullable = if (nullability == Nullability.NULLABLE) "?" else ""
        return "$declarationName$arguments$nullable"
    }

}
