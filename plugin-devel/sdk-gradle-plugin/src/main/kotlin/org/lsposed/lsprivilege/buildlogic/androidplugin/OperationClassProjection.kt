package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.Remapper
import org.objectweb.asm.signature.SignatureReader
import org.objectweb.asm.signature.SignatureVisitor
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeInsnNode
import org.objectweb.asm.tree.VarInsnNode

/** D8 input projection: shared typed APIs and version-private construction/body classes. */
internal object OperationClassProjection {
    class Result(val implementation: Map<String, ByteArray>, val api: Map<String, ByteArray>)

    fun project(classes: Map<String, ByteArray>, declarations: JsonNode): Result {
        val nodes = classes.values.associate { bytes ->
            val node = ClassNode()
            ClassReader(bytes).accept(node, 0)
            node.name to node
        }
        val operations = declarations.filter {
            it.path("kind").asText() == "operation" && it.path("publication").path("sourceKind").asText() == "class"
        }.map { it.path("type").asText().replace('.', '/') }.filter { name ->
            nodes.getValue(name).let { it.access and Opcodes.ACC_INTERFACE == 0 && it.superName == "java/lang/Object" }
        }.toSet()
        val shared = linkedSetOf<String>()
        fun includeType(type: Type) {
            when (type.sort) {
                Type.OBJECT -> if (type.internalName in nodes) shared += type.internalName
                Type.ARRAY -> includeType(type.elementType)
                Type.METHOD -> { type.argumentTypes.forEach(::includeType); includeType(type.returnType) }
            }
        }
        fun signature(value: String?) {
            if (value == null) return
            SignatureReader(value).accept(object : SignatureVisitor(Opcodes.ASM9) {
                override fun visitClassType(name: String) { if (name in nodes) shared += name }
            })
        }
        shared += operations
        declarations.filter { it.path("kind").asText() == "operation" }.forEach {
            val name = it.path("type").asText().replace('.', '/')
            if (nodes[name]?.let { node -> node.access and Opcodes.ACC_INTERFACE != 0 } == true) shared += name
        }
        declarations.filter { it.path("kind").asText() == "extension-point" }.forEach {
            it.path("type").asText().replace('.', '/').takeIf(nodes::containsKey)?.let(shared::add)
        }
        val visited = hashSetOf<String>()
        while (true) {
            val name = shared.firstOrNull { it !in visited } ?: break
            visited += name
            val node = nodes.getValue(name)
            node.superName?.takeIf(nodes::containsKey)?.let(shared::add)
            node.interfaces.filter(nodes::containsKey).forEach(shared::add)
            signature(node.signature)
            node.methods.filter { it.access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED) != 0 }.forEach {
                includeType(Type.getMethodType(it.desc))
                signature(it.signature)
            }
            node.fields.filter { it.access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED) != 0 }.forEach {
                includeType(Type.getType(it.desc))
            }
            // DTO serializer/companion implementations are part of the same shared DTO identity.
            if (name !in operations) nodes.keys.filter { it.startsWith("$name$") }.forEach(shared::add)
        }
        val renamed = nodes.keys.mapNotNull { name ->
            operations.firstOrNull { name == it || name.startsWith("$it$") }?.let { operation ->
                name to (operation + "__Implementation" + name.removePrefix(operation))
            }
        }.toMap()
        fun remapper(name: String): Remapper {
            val owner = operations.single { name == it || name.startsWith("$it$") }
            return object : Remapper(Opcodes.ASM9) {
                override fun map(internalName: String): String =
                    if (internalName == owner || internalName.startsWith("$owner$")) renamed[internalName] ?: internalName else internalName
            }
        }
        fun bytes(node: ClassNode): ByteArray = ClassWriter(0).also(node::accept).toByteArray()
        fun implementationBytes(node: ClassNode): ByteArray {
            node.methods.forEach { method ->
                method.instructions.forEach { instruction ->
                    when (instruction) {
                        is FieldInsnNode -> if (instruction.owner in operations &&
                            instruction.opcode in setOf(Opcodes.GETSTATIC, Opcodes.PUTSTATIC)) {
                            instruction.desc = remapper(instruction.owner).mapDesc(instruction.desc)
                            instruction.owner = renamed.getValue(instruction.owner)
                        }
                        is MethodInsnNode -> if (instruction.owner in operations && instruction.opcode == Opcodes.INVOKESTATIC) {
                            instruction.desc = remapper(instruction.owner).mapMethodDesc(instruction.desc)
                            instruction.owner = renamed.getValue(instruction.owner)
                        }
                    }
                }
            }
            return bytes(node)
        }
        val api = linkedMapOf<String, ByteArray>()
        val implementation = linkedMapOf<String, ByteArray>()
        nodes.forEach { (name, original) ->
            when {
                name in operations -> {
                    require(original.superName == "java/lang/Object") {
                        "Concrete Operation superclass projection is not implemented: $name -> ${original.superName}"
                    }
                    val canonical = ClassNode().apply {
                        version = original.version
                        access = Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_SUPER
                        this.name = name
                        superName = "java/lang/Object"
                        signature = original.signature
                        interfaces = original.interfaces.toMutableList()
                        sourceFile = original.sourceFile
                    }
                    val constructor = MethodNode(Opcodes.ACC_PROTECTED, "<init>", "()V", null, null)
                    constructor.instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
                    constructor.instructions.add(MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false))
                    constructor.instructions.add(InsnNode(Opcodes.RETURN))
                    constructor.maxLocals = 1
                    constructor.maxStack = 1
                    canonical.methods.add(constructor)
                    original.methods.filter {
                        !it.name.startsWith('<') && it.access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED) != 0 &&
                            it.access and Opcodes.ACC_STATIC == 0
                    }.forEach { method ->
                        canonical.methods.add(MethodNode((method.access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED or Opcodes.ACC_VARARGS)) or
                            Opcodes.ACC_ABSTRACT, method.name, method.desc, method.signature, method.exceptions.toTypedArray()))
                    }
                    api["$name.class"] = bytes(canonical)
                    val body = ClassNode()
                    original.accept(ClassRemapper(body, remapper(name)))
                    body.superName = name
                    body.methods.filter { it.name == "<init>" }.forEach { method ->
                        method.instructions.filterIsInstance<MethodInsnNode>().filter {
                            it.opcode == Opcodes.INVOKESPECIAL && it.owner == "java/lang/Object" && it.name == "<init>"
                        }.filter { call ->
                            var receiver = call.previous
                            while (receiver != null && receiver.opcode < 0) receiver = receiver.previous
                            receiver is VarInsnNode && receiver.opcode == Opcodes.ALOAD && receiver.`var` == 0
                        }.forEach { it.owner = name }
                    }
                    implementation["${body.name}.class"] = implementationBytes(body)
                }
                name in renamed -> {
                    val body = ClassNode()
                    original.accept(ClassRemapper(body, remapper(name)))
                    implementation["${body.name}.class"] = implementationBytes(body)
                }
                name in shared -> api["$name.class"] = classes.getValue("$name.class")
                else -> {
                    val body = ClassNode()
                    original.accept(ClassRemapper(body, object : Remapper(Opcodes.ASM9) {
                        override fun map(internalName: String): String =
                            if (internalName in operations) internalName else renamed[internalName] ?: internalName
                    }))
                    // Contract literals remain shared. Provider-local singleton helpers stay version-private.
                    body.methods.forEach { method ->
                        method.instructions.forEach { instruction ->
                            when (instruction) {
                                is TypeInsnNode -> if (instruction.opcode == Opcodes.NEW && instruction.desc in operations)
                                    instruction.desc = renamed.getValue(instruction.desc)
                                is MethodInsnNode -> if (instruction.owner in operations &&
                                    instruction.opcode == Opcodes.INVOKESPECIAL && instruction.name == "<init>") {
                                    instruction.owner = renamed.getValue(instruction.owner)
                                }
                                is LdcInsnNode -> if (method.name == "getDeclaredProductType" && instruction.cst is Type) {
                                    val type = instruction.cst as Type
                                    if (type.sort == Type.OBJECT && type.internalName in operations)
                                        instruction.cst = Type.getObjectType(renamed.getValue(type.internalName))
                                }
                            }
                        }
                    }
                    implementation["$name.class"] = implementationBytes(body)
                }
            }
        }
        return Result(implementation, api)
    }
}
