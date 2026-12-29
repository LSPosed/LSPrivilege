package org.lsposed.lsprivilege.buildlogic.factory

import org.jetbrains.kotlin.backend.jvm.extensions.ClassGenerator
import org.jetbrains.kotlin.backend.jvm.extensions.ClassGeneratorExtension
import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.declarations.IrFunction
import org.jetbrains.kotlin.ir.util.hasAnnotation
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.org.objectweb.asm.MethodVisitor
import org.jetbrains.org.objectweb.asm.Opcodes
import org.jetbrains.org.objectweb.asm.Type
import org.jetbrains.org.objectweb.asm.tree.*

/** Preserve the compiler's omission masks and delegate evaluation to the original provider stub. */
internal class OperationDefaultGenerator : ClassGeneratorExtension {
    private val annotation = "Lorg/lsposed/lsprivilege/plugin/api/internal/GeneratedOperationDefault;"

    override fun generateClass(generator: ClassGenerator, declaration: IrClass?): ClassGenerator {
        if (declaration?.declarations?.filterIsInstance<IrFunction>()?.none {
            it.hasAnnotation(FqName("org.lsposed.lsprivilege.plugin.api.internal.GeneratedOperationDefault"))
        } != false) return generator
        return object : ClassGenerator by generator {
            private val methods = mutableListOf<Pair<MethodNode, MethodVisitor>>()
            override fun newMethod(declaration: IrFunction?, access: Int, name: String, desc: String,
                signature: String?, exceptions: Array<out String>?): MethodVisitor {
                val output = generator.newMethod(declaration, access, name, desc, signature, exceptions)
                return MethodNode(Opcodes.ASM9, access, name, desc, signature, exceptions).also { methods += it to output }
            }
            override fun done(generateSmapCopyToAnnotation: Boolean) {
                val nodes = methods.map { it.first }
                nodes.forEach { method ->
                    val facts = facts(method) ?: return@forEach
                    when (facts.role) {
                        "provider" -> provider(method, nodes, facts)
                        "caller" -> if (!method.name.endsWith("\$default")) caller(method, nodes, facts)
                        else -> error("Unknown generated Operation default role: ${facts.role}")
                    }
                }
                methods.forEach { (method, output) -> method.accept(output) }
                generator.done(generateSmapCopyToAnnotation)
            }
        }
    }

    private data class Facts(val role: String, val target: String, val count: Int, val offset: Int, val suspending: Boolean) {
        val masks: Int get() = (count + offset + 31) / 32
    }

    private fun facts(method: MethodNode): Facts? {
        val marker = method.invisibleAnnotations.orEmpty().singleOrNull { it.desc == annotation } ?: return null
        val values = marker.values.chunked(2).associate { it[0] as String to it[1] }
        return Facts(values.getValue("role") as String, values.getValue("target") as String,
            values.getValue("parameterCount") as Int, values.getValue("extensionOffset") as Int, values.getValue("suspending") as Boolean)
    }

    private fun slots(args: Array<Type>, start: Int): List<Int> {
        var slot = start
        return args.map { type -> slot.also { slot += type.size } }
    }
    private fun maskStart(args: Array<Type>, facts: Facts): Int = args.size - facts.masks - if (facts.suspending) 1 else 0

    private fun provider(bridge: MethodNode, methods: List<MethodNode>, facts: Facts) {
        val bridgeArgs = Type.getArgumentTypes(bridge.desc)
        val maskIndex = maskStart(bridgeArgs, facts)
        val ordinaryArgs = bridgeArgs.filterIndexed { index, _ -> index !in maskIndex until maskIndex + facts.masks }.toTypedArray()
        val ordinary = methods.single { it.name == facts.target && it.desc == Type.getMethodDescriptor(Type.getReturnType(bridge.desc), *ordinaryArgs) }
        val calls = ordinary.instructions.toArray().filterIsInstance<MethodInsnNode>()
            .filter { it.desc == ordinary.desc && it.owner != "kotlin/jvm/internal/Intrinsics" }
        val source = calls.singleOrNull() ?: error("Cannot identify exact source call for Operation default bridge: ${ordinary.name}${ordinary.desc}")
        val sourceMaskCount = (facts.count + 31) / 32
        val sourceArgs = buildList {
            if (source.opcode != Opcodes.INVOKESTATIC) add(Type.getObjectType(source.owner))
            addAll(Type.getArgumentTypes(source.desc))
            repeat(sourceMaskCount) { add(Type.INT_TYPE) }
            add(Type.getType(Object::class.java))
        }
        val sourceDescriptor = Type.getMethodDescriptor(Type.getReturnType(source.desc), *sourceArgs.toTypedArray())
        val copy = MethodNode(Opcodes.ASM9, bridge.access, bridge.name, bridge.desc, bridge.signature, bridge.exceptions.toTypedArray())
        val labels = ordinary.instructions.toArray().filterIsInstance<LabelNode>().associateWith { LabelNode() }
        ordinary.instructions.toArray().forEach { copy.instructions.add(it.clone(labels)) }
        copy.maxLocals = ordinary.maxLocals
        copy.maxStack = ordinary.maxStack
        copy.tryCatchBlocks = ordinary.tryCatchBlocks.map {
            TryCatchBlockNode(labels.getValue(it.start), labels.getValue(it.end), labels.getValue(it.handler), it.type)
        }.toMutableList()
        // Omitted reference arguments are null until the provider's native default stub fills them.
        // The original source method retains its own checks after evaluating those defaults.
        copy.instructions.toArray().filterIsInstance<MethodInsnNode>().filter {
            it.owner == "kotlin/jvm/internal/Intrinsics" && it.name == "checkNotNullParameter" &&
                it.desc == "(Ljava/lang/Object;Ljava/lang/String;)V"
        }.forEach { check ->
            val name = check.previous as? LdcInsnNode ?: error("Unexpected generated parameter check")
            val value = name.previous as? VarInsnNode ?: error("Unexpected generated parameter check argument")
            require(value.opcode == Opcodes.ALOAD && value.`var` > 0)
            copy.instructions.remove(value)
            copy.instructions.remove(name)
            copy.instructions.remove(check)
        }
        val oldSlots = slots(ordinaryArgs, 1)
        val newSlots = slots(bridgeArgs, 1)
        val ordinaryNewSlots = newSlots.filterIndexed { index, _ -> index !in maskIndex until maskIndex + facts.masks }
        val remap = oldSlots.zip(ordinaryNewSlots).toMap()
        val oldEnd = 1 + ordinaryArgs.sumOf { it.size }
        copy.instructions.toArray().forEach { instruction ->
            when (instruction) {
                is VarInsnNode -> instruction.`var` = remap[instruction.`var`] ?: if (instruction.`var` >= oldEnd) instruction.`var` + facts.masks else instruction.`var`
                is IincInsnNode -> instruction.`var` = remap[instruction.`var`] ?: if (instruction.`var` >= oldEnd) instruction.`var` + facts.masks else instruction.`var`
                is FrameNode -> copy.instructions.remove(instruction)
                is MethodInsnNode -> if (instruction.owner == source.owner && instruction.name == source.name && instruction.desc == source.desc) {
                    val masks = InsnList()
                    repeat(sourceMaskCount) { index ->
                        masks.add(VarInsnNode(Opcodes.ILOAD, newSlots[maskIndex + index]))
                        if (facts.offset != 0) {
                            masks.add(LdcInsnNode(facts.offset)); masks.add(InsnNode(Opcodes.IUSHR))
                            if (index + 1 < facts.masks) {
                                masks.add(VarInsnNode(Opcodes.ILOAD, newSlots[maskIndex + index + 1]))
                                masks.add(LdcInsnNode(32 - facts.offset)); masks.add(InsnNode(Opcodes.ISHL)); masks.add(InsnNode(Opcodes.IOR))
                            }
                        }
                    }
                    masks.add(InsnNode(Opcodes.ACONST_NULL))
                    copy.instructions.insertBefore(instruction, masks)
                    copy.instructions.set(instruction, MethodInsnNode(Opcodes.INVOKESTATIC,
                        instruction.owner, instruction.name + "\$default", sourceDescriptor, instruction.itf))
                }
            }
        }
        bridge.instructions = copy.instructions
        bridge.tryCatchBlocks = copy.tryCatchBlocks
        bridge.localVariables = null
        bridge.maxLocals = copy.maxLocals + facts.masks
        bridge.maxStack = copy.maxStack + sourceMaskCount + 3
    }

    private fun caller(ordinary: MethodNode, methods: List<MethodNode>, facts: Facts) {
        val field = ordinary.instructions.toArray().filterIsInstance<FieldInsnNode>().single {
            it.opcode == Opcodes.GETFIELD
        }
        val args = Type.getArgumentTypes(ordinary.desc)
        val nativeArgs = arrayOf(Type.getObjectType(field.owner), *args, *Array(facts.masks) { Type.INT_TYPE }, Type.getType(Object::class.java))
        val nativeDescriptor = Type.getMethodDescriptor(Type.getReturnType(ordinary.desc), *nativeArgs)
        val stub = methods.single { it.name == ordinary.name + "\$default" && it.desc == nativeDescriptor }
        val bridgeArgs = args.toMutableList().apply {
            addAll(size - if (facts.suspending) 1 else 0, List(facts.masks) { Type.INT_TYPE })
        }.toTypedArray()
        val positions = slots(nativeArgs, 0)
        val instructions = InsnList()
        instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
        instructions.add(FieldInsnNode(Opcodes.GETFIELD, field.owner, field.name, field.desc))
        val regularCount = args.size - if (facts.suspending) 1 else 0
        repeat(regularCount) { index -> instructions.add(VarInsnNode(args[index].getOpcode(Opcodes.ILOAD), positions[index + 1])) }
        repeat(facts.masks) { index -> instructions.add(VarInsnNode(Opcodes.ILOAD, positions[1 + args.size + index])) }
        if (facts.suspending) instructions.add(VarInsnNode(Opcodes.ALOAD, positions[args.size]))
        instructions.add(MethodInsnNode(Opcodes.INVOKEINTERFACE, Type.getType(field.desc).internalName, facts.target,
            Type.getMethodDescriptor(Type.getReturnType(ordinary.desc), *bridgeArgs), true))
        instructions.add(InsnNode(Type.getReturnType(ordinary.desc).getOpcode(Opcodes.IRETURN)))
        stub.instructions = instructions
        stub.tryCatchBlocks.clear()
        stub.localVariables = null
        stub.maxStack = 1 + bridgeArgs.sumOf { it.size }
    }
}
