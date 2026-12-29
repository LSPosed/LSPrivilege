package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Handle
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.Remapper
import org.objectweb.asm.signature.SignatureReader
import org.objectweb.asm.signature.SignatureVisitor
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.InvokeDynamicInsnNode
import org.objectweb.asm.tree.InsnList
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeInsnNode
import org.objectweb.asm.tree.VarInsnNode

/** D8 input projection: shared typed APIs and version-private construction/body classes. */
internal object OperationClassProjection {
    class Result(val implementation: Map<String, ByteArray>, val api: Map<String, ByteArray>,
                 val implementationOrigins: Map<String, String>)

    fun project(classes: Map<String, ByteArray>, declarations: JsonNode): Result {
        val nodes = classes.values.associate { bytes ->
            val node = ClassNode()
            ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES)
            node.name to node
        }
        val operations = declarations.filter {
            it.path("kind").asText() == "operation" && it.path("publication").path("sourceKind").asText() in setOf("class", "object")
        }.map { it.path("type").asText().replace('.', '/') }.filter { name ->
            nodes.getValue(name).let { it.access and Opcodes.ACC_INTERFACE == 0 && it.superName == "java/lang/Object" }
        }.toSet()
        val defaultMethods = operations.associateWith { owner ->
            val node = nodes.getValue(owner)
            node.methods.filter { stub ->
                val arguments = Type.getArgumentTypes(stub.desc)
                stub.access and (Opcodes.ACC_STATIC or Opcodes.ACC_SYNTHETIC) == (Opcodes.ACC_STATIC or Opcodes.ACC_SYNTHETIC) &&
                    stub.name.endsWith("\$default") && arguments.firstOrNull() == Type.getObjectType(owner) &&
                    node.methods.any { method ->
                        val ordinary = Type.getArgumentTypes(method.desc)
                        method.access and Opcodes.ACC_STATIC == 0 &&
                            method.access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED) != 0 &&
                            stub.name == method.name + "\$default" && Type.getReturnType(stub.desc) == Type.getReturnType(method.desc) &&
                            arguments.drop(1).take(ordinary.size) == ordinary.toList() &&
                            arguments.drop(ordinary.size + 1).let { tail ->
                                tail.size >= 2 && tail.last() == Type.getType(Object::class.java) && tail.dropLast(1).all { it == Type.INT_TYPE }
                            }
                    }
            }
        }
        fun isContractDefault(owner: String, name: String, descriptor: String): Boolean =
            defaultMethods[owner].orEmpty().any { it.name == name && it.desc == descriptor }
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
                signature(it.signature)
            }
            // DTO serializer/companion implementations are part of the same shared DTO identity.
            if (name !in operations) nodes.keys.filter { it.startsWith("$name$") }.forEach(shared::add)
        }
        val renamed = nodes.keys.filter { it in operations || it !in shared }.mapNotNull { name ->
            operations.firstOrNull { name == it || name.startsWith("$it$") }?.let { operation ->
                name to (operation + "__Implementation" + name.removePrefix(operation))
            }
        }.toMap()
        fun remapper(name: String): Remapper {
            val owner = operations.single { name == it || name.startsWith("$it$") }
            return object : Remapper(Opcodes.ASM9) {
                override fun map(internalName: String): String =
                    if (internalName.startsWith("$owner$")) renamed[internalName] ?: internalName else internalName
            }
        }
        fun bytes(node: ClassNode): ByteArray = ClassWriter(0).also(node::accept).toByteArray()
        fun defaultImplementationDescriptor(owner: String, descriptor: String): String {
            val mapped = remapper(owner).mapMethodDesc(descriptor)
            val arguments = Type.getArgumentTypes(mapped)
            arguments[0] = Type.getObjectType(renamed.getValue(owner))
            return Type.getMethodDescriptor(Type.getReturnType(mapped), *arguments)
        }
        val implementationHandles = object : Remapper(Opcodes.ASM9) {
            override fun mapValue(value: Any): Any {
                if (value !is Handle || value.owner !in operations) return super.mapValue(value)
                val field = value.tag in setOf(Opcodes.H_GETFIELD, Opcodes.H_PUTFIELD, Opcodes.H_GETSTATIC, Opcodes.H_PUTSTATIC)
                val physical = field || value.tag == Opcodes.H_NEWINVOKESPECIAL ||
                    (value.tag == Opcodes.H_INVOKESTATIC && !isContractDefault(value.owner, value.name, value.desc)) ||
                    nodes.getValue(value.owner).methods.any {
                        it.name == value.name && remapper(value.owner).mapMethodDesc(it.desc) == value.desc && it.access and Opcodes.ACC_PRIVATE != 0
                    }
                if (!physical) return value
                val descriptor = if (field && value.name == "INSTANCE" && value.desc == "L${value.owner};")
                    "L${renamed.getValue(value.owner)};" else value.desc
                return Handle(value.tag, renamed.getValue(value.owner), value.name, descriptor, value.isInterface)
            }
        }
        fun implementationBytes(node: ClassNode): ByteArray {
            node.methods.forEach { method ->
                method.instructions.forEach { instruction ->
                    when (instruction) {
                        is InvokeDynamicInsnNode -> {
                            instruction.bsm = implementationHandles.mapValue(instruction.bsm) as Handle
                            instruction.bsmArgs = instruction.bsmArgs.map(implementationHandles::mapValue).toTypedArray()
                        }
                        is LdcInsnNode -> instruction.cst = implementationHandles.mapValue(instruction.cst)
                        is FieldInsnNode -> if (instruction.owner in operations &&
                            instruction.opcode in setOf(Opcodes.GETSTATIC, Opcodes.PUTSTATIC)) {
                            instruction.desc = if (instruction.name == "INSTANCE" && instruction.desc == "L${instruction.owner};")
                                "L${renamed.getValue(instruction.owner)};" else remapper(instruction.owner).mapDesc(instruction.desc)
                            instruction.owner = renamed.getValue(instruction.owner)
                        }
                        is MethodInsnNode -> if (instruction.owner in operations && instruction.opcode == Opcodes.INVOKESTATIC &&
                            !isContractDefault(instruction.owner, instruction.name, instruction.desc)) {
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
                        innerClasses = original.innerClasses.filter { it.name in shared && it.name !in operations }.toMutableList()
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
                    val body = ClassNode()
                    original.accept(ClassRemapper(body, remapper(name)))
                    body.name = renamed.getValue(name)
                    body.superName = name
                    body.fields.filter { it.name == "INSTANCE" && it.desc == "L$name;" }.forEach { it.desc = "L${body.name};" }
                    body.methods.forEach { method ->
                        val defaultReceiver = isContractDefault(name, method.name, method.desc)
                        if (defaultReceiver) method.desc = defaultImplementationDescriptor(name, method.desc)
                        method.instructions.forEach { instruction ->
                            when (instruction) {
                                is FieldInsnNode -> if (instruction.owner == name &&
                                    instruction.opcode in setOf(Opcodes.GETFIELD, Opcodes.PUTFIELD)) instruction.owner = body.name
                                is TypeInsnNode -> if (instruction.opcode == Opcodes.NEW && instruction.desc == name)
                                    instruction.desc = body.name
                                is MethodInsnNode -> if (instruction.owner == name &&
                                    (instruction.name == "<init>" || original.methods.any {
                                        it.name == instruction.name && remapper(name).mapMethodDesc(it.desc) == instruction.desc && it.access and Opcodes.ACC_PRIVATE != 0
                                    })) instruction.owner = body.name
                            }
                        }
                    }
                    // Private layout belongs to this implementation, while ordinary Self values
                    // retain their common type. Cast only at an actual private-layout access.
                    body.methods.forEach { method ->
                        val temporaryBase = method.maxLocals
                        method.instructions.toArray().forEach { instruction ->
                            val arguments = when {
                                instruction is FieldInsnNode && instruction.owner == body.name &&
                                    instruction.opcode == Opcodes.GETFIELD -> emptyArray<Type>()
                                instruction is FieldInsnNode && instruction.owner == body.name &&
                                    instruction.opcode == Opcodes.PUTFIELD -> arrayOf(Type.getType(instruction.desc))
                                instruction is MethodInsnNode && instruction.owner == body.name &&
                                    instruction.opcode != Opcodes.INVOKESTATIC && instruction.name != "<init>" ->
                                    Type.getArgumentTypes(instruction.desc)
                                else -> return@forEach
                            }
                            var next = temporaryBase
                            val slots = arguments.map { type -> next.also { next += type.size } }
                            val prefix = InsnList()
                            arguments.indices.reversed().forEach { index ->
                                prefix.add(VarInsnNode(arguments[index].getOpcode(Opcodes.ISTORE), slots[index]))
                            }
                            prefix.add(TypeInsnNode(Opcodes.CHECKCAST, body.name))
                            arguments.indices.forEach { index ->
                                prefix.add(VarInsnNode(arguments[index].getOpcode(Opcodes.ILOAD), slots[index]))
                            }
                            method.instructions.insertBefore(instruction, prefix)
                            method.maxLocals = maxOf(method.maxLocals, next)
                        }
                    }
                    body.methods.filter { it.name == "<init>" }.forEach { method ->
                        method.instructions.filterIsInstance<MethodInsnNode>().filter {
                            it.opcode == Opcodes.INVOKESPECIAL && it.owner == "java/lang/Object" && it.name == "<init>"
                        }.filter { call ->
                            var receiver = call.previous
                            while (receiver != null && receiver.opcode < 0) receiver = receiver.previous
                            receiver is VarInsnNode && receiver.opcode == Opcodes.ALOAD && receiver.`var` == 0
                        }.forEach { it.owner = name }
                    }
                    defaultMethods.getValue(name).forEach { stub ->
                        val arguments = Type.getArgumentTypes(stub.desc).drop(1).toTypedArray()
                        val result = Type.getReturnType(stub.desc)
                        val bridgeDescriptor = Type.getMethodDescriptor(result, *arguments)
                        val bridgeName = "__default_" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                            .digest((stub.name + stub.desc).toByteArray(Charsets.UTF_8)))
                        require(original.methods.none { it.name == bridgeName && it.desc == bridgeDescriptor }) {
                            "Operation method collides with its generated default bridge: $name.$bridgeName"
                        }
                        canonical.methods.add(MethodNode(Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_SYNTHETIC,
                            bridgeName, bridgeDescriptor, null, stub.exceptions.toTypedArray()))
                        fun forwarding(method: MethodNode, owner: String, target: String, descriptor: String, opcode: Int) {
                            method.instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
                            var slot = 1
                            arguments.forEach { type ->
                                method.instructions.add(VarInsnNode(type.getOpcode(Opcodes.ILOAD), slot))
                                slot += type.size
                            }
                            method.instructions.add(MethodInsnNode(opcode, owner, target, descriptor, false))
                            method.instructions.add(InsnNode(result.getOpcode(Opcodes.IRETURN)))
                            method.maxLocals = slot
                            method.maxStack = slot
                        }
                        val entrance = MethodNode((stub.access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED)) or
                            Opcodes.ACC_STATIC or Opcodes.ACC_SYNTHETIC, stub.name, stub.desc, stub.signature, stub.exceptions.toTypedArray())
                        forwarding(entrance, name, bridgeName, bridgeDescriptor, Opcodes.INVOKEVIRTUAL)
                        canonical.methods.add(entrance)
                        val implementationBridge = MethodNode(Opcodes.ACC_PUBLIC or Opcodes.ACC_SYNTHETIC,
                            bridgeName, bridgeDescriptor, null, stub.exceptions.toTypedArray())
                        forwarding(implementationBridge, body.name, stub.name, defaultImplementationDescriptor(name, stub.desc), Opcodes.INVOKESTATIC)
                        body.methods.add(implementationBridge)
                    }
                    OperationContractMetadata.copy(original, canonical)
                    api["$name.class"] = bytes(canonical)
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
        val origins = nodes.keys.associate { name -> "${renamed[name] ?: name}.class" to "$name.class" }
        check(origins.size == nodes.size) { "Operation implementation class name collides with another input class" }
        return Result(implementation, api, origins.filterKeys(implementation::containsKey))
    }
}
