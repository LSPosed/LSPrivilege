package org.lsposed.lsprivilege.buildlogic.androidplugin

import kotlin.metadata.isInline
import kotlin.metadata.isSuspend
import kotlin.metadata.jvm.Metadata
import kotlin.metadata.jvm.KotlinClassMetadata
import kotlin.metadata.jvm.signature
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.commons.InstructionAdapter
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FrameNode
import org.objectweb.asm.tree.MethodNode

internal object TransferEntryInstrumentation {
    private const val ANNOTATION = "Lorg/lsposed/lsprivilege/plugin/api/Container\$Callback;"
    private const val IGNORE = "Lorg/lsposed/lsprivilege/plugin/api/Container\$Ignore;"
    private const val BRIDGE = "org/lsposed/lsprivilege/plugin/api/internal/TransferRuntime"
    private val continuation = Type.getObjectType("kotlin/coroutines/Continuation")
    private val any = Type.getType(Any::class.java)

    private fun marked(method: MethodNode) =
        (method.visibleAnnotations.orEmpty() + method.invisibleAnnotations.orEmpty()).any { it.desc == ANNOTATION }

    @Suppress("UNCHECKED_CAST")
    fun validate(classes: Map<String, ByteArray>): Int = classes.values.sumOf { bytes ->
        val node = ClassNode().also { ClassReader(bytes).accept(it, 0) }
        node.fields.forEach { field ->
            if ((field.visibleAnnotations.orEmpty() + field.invisibleAnnotations.orEmpty()).any { it.desc == IGNORE }) {
                require(field.access and Opcodes.ACC_STATIC == 0) {
                    "UnsupportedContainerIgnoreDeclaration: ${node.name}.${field.name}: static fields are not part of the object graph"
                }
            }
        }
        val methods = node.methods.filter(::marked)
        if (methods.isEmpty()) return@sumOf 0
        fun unsupported(detail: String): Nothing = error("UnsupportedTransferDeclaration: ${node.name}: $detail")
        val annotation = node.visibleAnnotations.orEmpty().singleOrNull { it.desc == "Lkotlin/Metadata;" }
            ?: unsupported("Kotlin class metadata is missing")
        val values = annotation.values.chunked(2).associate { it[0] as String to it[1] }
        val metadata = Metadata(kind = values["k"] as Int?, metadataVersion = (values["mv"] as List<Int>?)?.toIntArray(),
            data1 = (values["d1"] as List<String>?)?.toTypedArray(), data2 = (values["d2"] as List<String>?)?.toTypedArray(),
            extraString = values["xs"] as String?, packageName = values["pn"] as String?, extraInt = values["xi"] as Int?)
        val model = (KotlinClassMetadata.readStrict(metadata) as? KotlinClassMetadata.Class)?.kmClass
            ?: unsupported("only class/object suspend members are supported")
        methods.forEach { method ->
            val function = model.functions.singleOrNull { it.signature?.let { signature ->
                signature.name == method.name && signature.descriptor == method.desc
            } == true } ?: unsupported("no suspend declaration for ${method.name}${method.desc}")
            require(function.isSuspend && !function.isInline &&
                method.access and (Opcodes.ACC_STATIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_NATIVE) == 0 &&
                Type.getArgumentTypes(method.desc).lastOrNull() == continuation && Type.getReturnType(method.desc) == any) {
                "UnsupportedTransferDeclaration: ${node.name}.${method.name}${method.desc}: expected a non-inline suspend instance method"
            }
        }
        methods.size
    }

    fun rewrite(classes: Map<String, ByteArray>, expected: Int): Map<String, ByteArray> {
        var rewritten = 0
        val result = classes.mapValues { (_, bytes) ->
            val node = ClassNode().also { ClassReader(bytes).accept(it, 0) }
            val methods = node.methods.filter(::marked)
            if (methods.isEmpty()) return@mapValues bytes
            methods.forEach { method ->
                val arguments = Type.getArgumentTypes(method.desc)
                val slots = arguments.runningFold(1) { slot, type -> slot + type.size }
                val prefix = MethodNode()
                InstructionAdapter(prefix).apply {
                    load(slots[arguments.lastIndex], continuation)
                    invokestatic(BRIDGE, "isRemote", "(Lkotlin/coroutines/Continuation;)Z", false)
                    val local = org.objectweb.asm.Label()
                    ifeq(local)
                    load(0, any)
                    aconst(Type.getObjectType(node.name))
                    aconst(method.name)
                    aconst(method.desc)
                    iconst(arguments.size - 1)
                    newarray(any)
                    arguments.dropLast(1).forEachIndexed { index, type ->
                        dup(); iconst(index); load(slots[index], type)
                        if (type.sort in Type.BOOLEAN..Type.DOUBLE) {
                            val boxed = when (type.sort) {
                                Type.BOOLEAN -> "java/lang/Boolean"; Type.CHAR -> "java/lang/Character"
                                Type.BYTE -> "java/lang/Byte"; Type.SHORT -> "java/lang/Short"
                                Type.INT -> "java/lang/Integer"; Type.FLOAT -> "java/lang/Float"
                                Type.LONG -> "java/lang/Long"; else -> "java/lang/Double"
                            }
                            invokestatic(boxed, "valueOf", "(${type.descriptor})L$boxed;", false)
                        }
                        astore(any)
                    }
                    load(slots[arguments.lastIndex], continuation)
                    invokestatic(BRIDGE, "invoke", "(Ljava/lang/Object;Ljava/lang/Class;Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;", false)
                    areturn(any)
                    mark(local)
                }
                // No local slots change before the original Kotlin continuation prologue.
                prefix.instructions.add(FrameNode(Opcodes.F_SAME, 0, null, 0, null))
                method.instructions.insert(prefix.instructions)
                rewritten++
            }
            ClassWriter(ClassWriter.COMPUTE_MAXS).also(node::accept).toByteArray()
        }
        require(rewritten == expected) {
            "UnsupportedTransferDeclaration: a marked member has no private implementation body ($rewritten/$expected)"
        }
        return result
    }
}
