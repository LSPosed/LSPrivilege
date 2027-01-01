package org.lsposed.lsprivilege.plugin.api

import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Type
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KVisibility

object ApiDumpGenerator {
    private const val PACKAGE_PATH = "org/lsposed/lsprivilege/plugin/api"
    private const val PACKAGE_NAME = "org.lsposed.lsprivilege.plugin.api"
    private val topLevelClassName = Regex("[A-Za-z_$][A-Za-z0-9_$]*")

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 2) { "expected classes directory and output path" }
        val packageDirectories = args[0].split(File.pathSeparator)
            .map { Path.of(it).resolve(PACKAGE_PATH) }
            .filter(Files::isDirectory)
        val classNames = packageDirectories.flatMap { directory ->
            Files.walk(directory).use { files ->
                files.filter { it.fileName.toString().endsWith(".class") }
                    .filter { !directory.relativize(it).startsWith("internal") }
                    .filter { !it.fileName.toString().contains('$') }
                    .filter { topLevelClassName.matches(it.fileName.toString().removeSuffix(".class")) && !it.fileName.toString().endsWith("Kt.class") }
                    .map { "$PACKAGE_NAME.${directory.relativize(it).toString().removeSuffix(".class").replace(File.separatorChar, '.')}" }
                    .toList()
            }
        }.distinct().sorted()
        val types = classNames.mapNotNull { name ->
            Class.forName(name).takeIf { type ->
                Modifier.isPublic(type.modifiers) &&
                    (type.getAnnotation(Metadata::class.java) == null || type.kotlin.visibility == KVisibility.PUBLIC)
            }
        }
        val dump = buildString {
            append("# LSPrivilege plugin API public ABI\n")
            types.forEach { dumpType(it) }
        }
        val output = Path.of(args[1])
        Files.createDirectories(output.parent)
        Files.writeString(output, dump, StandardCharsets.UTF_8)
    }

    private fun StringBuilder.dumpType(type: Class<*>) {
        append("\nTYPE ${type.name} ${kind(type)} ${modifiers(type.modifiers)}\n")
        type.superclass?.takeIf { it != Any::class.java && !type.isEnum && !type.isRecord }?.let {
            append("  EXTENDS ${name(type.genericSuperclass)}\n")
        }
        type.genericInterfaces.map(::name).sorted().takeIf { it.isNotEmpty() }?.let {
            append("  IMPLEMENTS ${it.joinToString(",")}\n")
        }
        if (type.isEnum) {
            append("  ENUM_CONSTANTS ${type.enumConstants.joinToString(",")}\n")
        }
        if (type.isSealed) {
            append("  PERMITS ${type.permittedSubclasses.map(::name).sorted().joinToString(",")}\n")
        }
        if (type.isRecord) {
            append("  RECORD_COMPONENTS ${type.recordComponents.joinToString(",") { "${name(it.genericType)} ${it.name}" }}\n")
        }
        type.declaredFields.filter { publicOrProtected(it.modifiers) }
            .sortedBy(Field::getName).forEach { field ->
                append("  FIELD ${modifiers(field.modifiers)} ${name(field.genericType)} ${field.name}")
                if (Modifier.isStatic(field.modifiers) && Modifier.isFinal(field.modifiers)
                    && (field.type.isPrimitive || field.type == String::class.java)
                ) append("=${field.get(null)}")
                append('\n')
            }
        type.declaredConstructors.filter { publicOrProtected(it.modifiers) }
            .sortedBy(::constructorKey).forEach { constructor ->
                append("  CTOR ${modifiers(constructor.modifiers)} ${type.simpleName}(")
                    .append(parameters(constructor.genericParameterTypes))
                    .append(')').append(exceptions(constructor.genericExceptionTypes)).append('\n')
            }
        type.declaredMethods.filter { publicOrProtected(it.modifiers) }
            .filter { !it.isSynthetic && !it.isBridge }
            .sortedBy(::methodKey).forEach { method ->
                append("  METHOD ${modifiers(method.modifiers)} ${name(method.genericReturnType)} ${method.name}(")
                    .append(parameters(method.genericParameterTypes))
                    .append(')').append(exceptions(method.genericExceptionTypes)).append('\n')
            }
        KotlinApiSurfaceDump.append(this, type)
        type.declaredClasses.filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }
            .sortedBy(Class<*>::getName).forEach { dumpType(it) }
    }

    private fun kind(type: Class<*>): String = when {
        type.isAnnotation -> "annotation"
        type.isEnum -> "enum"
        type.isRecord -> "record"
        type.isInterface -> "interface"
        else -> "class"
    }

    private fun modifiers(value: Int): String = Modifier.toString(
        value and (Modifier.PUBLIC or Modifier.PROTECTED or Modifier.ABSTRACT or Modifier.STATIC or Modifier.FINAL),
    )

    private fun publicOrProtected(value: Int): Boolean = Modifier.isPublic(value) || Modifier.isProtected(value)

    private fun constructorKey(value: Constructor<*>): String = parameters(value.parameterTypes)

    private fun methodKey(value: Method): String =
        "${value.name}(${parameters(value.parameterTypes)}):${name(value.returnType)}"

    private fun parameters(types: Array<out Type>): String = types.joinToString(",", transform = ::name)

    private fun exceptions(types: Array<out Type>): String =
        if (types.isEmpty()) "" else " throws ${types.map(::name).sorted().joinToString(",")}"

    private fun name(type: Type?): String = type?.typeName.orEmpty()
}
