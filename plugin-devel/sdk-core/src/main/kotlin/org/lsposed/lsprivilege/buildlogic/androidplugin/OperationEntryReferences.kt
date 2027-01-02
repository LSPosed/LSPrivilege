package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.objectweb.asm.*
import org.objectweb.asm.tree.*
import org.objectweb.asm.tree.analysis.*
import java.io.File

/** Derived method facts, not a plugin-wide list of required contracts. */
internal object OperationEntryReferences {
    private const val OPERATIONS = "org/lsposed/lsprivilege/plugin/api/Operations"
    private const val ORIGINS = "META-INF/lsprivilege/operation-origins.json"
    private data class MethodId(val owner: String, val name: String, val descriptor: String)
    private data class Request(val type: String, val optional: Boolean, val method: String? = null, val descriptor: String? = null, val dependency: Boolean = false, val conditional: Boolean = false)
    private data class Facts(val requests: LinkedHashSet<Request> = linkedSetOf(), val unknown: LinkedHashSet<String> = linkedSetOf())

    fun write(classes: Map<String, ByteArray>, declarations: JsonNode, compileInputs: Set<File>, analysisClasses: Set<String>, release: JsonNode, moduleOwners: Map<String, String>) {
        val mapper = ObjectMapper()
        val nodes = linkedMapOf<String, ClassNode>()
        val origins = linkedMapOf<String, JsonNode>()
        fun add(bytes: ByteArray, replace: Boolean) {
            val node = ClassNode()
            ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES)
            if (replace || node.name !in nodes) nodes[node.name] = node
        }
        compileInputs.filter { it.isFile && it.extension == "jar" }.forEach { file ->
            java.util.zip.ZipFile(file).use { archive ->
                val entry = archive.getEntry(ORIGINS) ?: return@use
                val source = archive.getInputStream(entry).use(mapper::readTree)
                source.path("contracts").forEach { origin -> origins.putIfAbsent(origin.path("type").asText(), origin) }
                archive.entries().asSequence().filter { it.name.endsWith(".class") }.forEach {
                    archive.getInputStream(it).use { input -> add(input.readBytes(), false) }
                }
            }
        }
        classes.filterKeys { it.removeSuffix(".class") in analysisClasses }.values.forEach { add(it, true) }
        val localOwners = analysisClasses
        declarations.filter { it.path("kind").asText() == "operation" }.forEach { declaration ->
            val type = declaration.path("type").asText()
            origins[type] = OperationReferenceArtifacts.origin(declaration, release, moduleOwners.getValue(type.replace('.', '/')))
        }
        val operationTypes = (declarations.filter { it.path("kind").asText() == "operation" }
            .map { it.path("type").asText() } + origins.keys).toSet()
        fun find(id: MethodId): Pair<ClassNode, MethodNode>? {
            var node = nodes[id.owner]
            val seen = hashSetOf<String>()
            while (node != null && seen.add(node.name)) {
                node.methods.singleOrNull { it.name == id.name && it.desc == id.descriptor }?.let { return node to it }
                node = nodes[node.superName]
            }
            return null
        }
        val interfaceHeaders = hashMapOf<String, ClassNode?>()
        fun header(name: String): ClassNode? = nodes[name] ?: interfaceHeaders.getOrPut(name) {
            val bytes = compileInputs.asSequence().filter { it.isFile && it.extension == "jar" }.mapNotNull { file ->
                java.util.zip.ZipFile(file).use { archive -> archive.getEntry("$name.class")?.let { entry ->
                    archive.getInputStream(entry).use { it.readBytes() }
                } }
            }.firstOrNull() ?: ClassLoader.getSystemResourceAsStream("$name.class")?.use { it.readBytes() }
            bytes?.let { ClassNode().also { node -> ClassReader(it).accept(node, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES) } }
        }
        val callableInterfaces = hashMapOf<String, Boolean>()
        fun callableInterface(name: String): Boolean = callableInterfaces.getOrPut(name) {
            if (name.startsWith("kotlin/jvm/functions/Function")) return@getOrPut true
            val seen = hashSetOf<String>()
            fun abstractMethods(type: String): Set<Pair<String, String>> {
                if (!seen.add(type)) return emptySet()
                val node = header(type) ?: return emptySet()
                return node.methods.filter { it.access and Opcodes.ACC_ABSTRACT != 0 &&
                    (it.name to it.desc) !in setOf("equals" to "(Ljava/lang/Object;)Z", "hashCode" to "()I", "toString" to "()Ljava/lang/String;")
                }.map { it.name to it.desc }.toSet() + node.interfaces.flatMap { abstractMethods(it) }
            }
            header(name)?.access?.and(Opcodes.ACC_INTERFACE) != 0 && header(name) != null && abstractMethods(name).size == 1
        }
        val injectedFields = hashMapOf<Triple<String, String, String>, Boolean>()
        fun injected(field: FieldInsnNode): Boolean = injectedFields.getOrPut(Triple(field.owner, field.name, field.desc)) {
            val node = nodes[field.owner] ?: return@getOrPut false
            if (node.fields.none { it.name == field.name && it.desc == field.desc && it.access and Opcodes.ACC_FINAL != 0 }) return@getOrPut false
            var assigned = false
            var onlyParameters = true
            node.methods.filter { it.name == "<init>" }.forEach { constructor ->
                val sources = object : SourceInterpreter(Opcodes.ASM9) {
                    override fun newParameterValue(isInstanceMethod: Boolean, local: Int, type: Type) =
                        SourceValue(type.size, VarInsnNode(Opcodes.ALOAD, local))
                    override fun copyOperation(insn: AbstractInsnNode, value: SourceValue) = value
                }
                val frames = Analyzer(sources).analyze(node.name, constructor)
                val parameters = linkedMapOf<Int, Type>()
                var slot = 1
                Type.getArgumentTypes(constructor.desc).forEach { parameters[slot] = it; slot += it.size }
                constructor.instructions.toArray().forEachIndexed { index, insn ->
                    if (insn is FieldInsnNode && insn.opcode == Opcodes.PUTFIELD &&
                        insn.owner == field.owner && insn.name == field.name && insn.desc == field.desc) {
                        assigned = true
                        val frame = frames[index]
                        val source = frame?.getStack(frame.stackSize - 1)?.insns?.singleOrNull() as? VarInsnNode
                        onlyParameters = onlyParameters && source != null && parameters[source.`var`]?.descriptor == field.desc
                    }
                }
            }
            assigned && onlyParameters
        }
        fun scan(root: MethodId, construction: Boolean): Facts {
            val result = Facts()
            val visiting = hashSetOf<Triple<MethodId, Boolean, Boolean>>()
            fun visit(id: MethodId, conditional: Boolean, operationsArgument: Boolean = false) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Operation reference generation cancelled")
                if (!visiting.add(Triple(id, conditional, operationsArgument))) return
                val found = find(id)
                if (found == null) {
                    result.unknown += "external:${id.owner}.${id.name}${id.descriptor}"
                    return
                }
                val (owner, method) = found
                if (method.access and (Opcodes.ACC_ABSTRACT or Opcodes.ACC_NATIVE) != 0) {
                    result.unknown += "body:${id.owner}.${id.name}${id.descriptor}"
                    return
                }
                val edges = hashMapOf<Int, MutableSet<Int>>()
                val interpreter = object : SourceInterpreter(Opcodes.ASM9) {
                    override fun copyOperation(insn: AbstractInsnNode, value: SourceValue) = value
                    override fun unaryOperation(insn: AbstractInsnNode, value: SourceValue): SourceValue? =
                        if (insn.opcode == Opcodes.CHECKCAST) value else super.unaryOperation(insn, value)
                }
                val analyzer = object : Analyzer<SourceValue>(interpreter) {
                    override fun newControlFlowEdge(from: Int, to: Int) { edges.getOrPut(from) { linkedSetOf() }.add(to) }
                    override fun newControlFlowExceptionEdge(from: Int, to: Int): Boolean { newControlFlowEdge(from, to); return true }
                }
                val frames = analyzer.analyze(owner.name, method)
                val instructions = method.instructions.toArray()
                fun maySkip(index: Int, nonNullBinding: MethodInsnNode? = null): Boolean {
                    val pending = ArrayDeque<Int>().apply { add(0) }; val seen = hashSetOf<Int>()
                    while (pending.isNotEmpty()) {
                        val at = pending.removeFirst()
                        if (at == index || !seen.add(at)) continue
                        if (instructions[at].opcode in Opcodes.IRETURN..Opcodes.RETURN) return true
                        val jump = instructions[at] as? JumpInsnNode
                        val frame = frames[at]
                        if (nonNullBinding != null && jump != null && jump.opcode in setOf(Opcodes.IFNULL, Opcodes.IFNONNULL) &&
                            frame != null && frame.getStack(frame.stackSize - 1).insns.singleOrNull() === nonNullBinding) {
                            // An available optional binding cannot take its null-only branch.
                            pending.add(if (jump.opcode == Opcodes.IFNULL) at + 1 else method.instructions.indexOf(jump.label))
                        } else pending.addAll(edges[at].orEmpty())
                    }
                    return false
                }
                fun contractAt(call: MethodInsnNode): String? {
                    val at = method.instructions.indexOf(call)
                    val frame = frames[at] ?: return null
                    val source = frame.getStack(frame.stackSize - 1).insns.singleOrNull() as? LdcInsnNode
                    return (source?.cst as? Type)?.takeIf { it.sort == Type.OBJECT }?.className
                }
                fun knownOperations(value: SourceValue): Boolean {
                    if (value.insns.isEmpty()) return operationsArgument
                    val source = value.insns.singleOrNull() as? MethodInsnNode ?: return false
                    if (source.owner != "org/lsposed/lsprivilege/plugin/api/PluginContext" || source.name != "getOperations") return false
                    val frame = frames[method.instructions.indexOf(source)] ?: return false
                    val context = frame.getStack(frame.stackSize - 1)
                    val entry = context.insns.singleOrNull() as? MethodInsnNode
                    if (entry?.name == "getContext" && entry.desc == "()Lorg/lsposed/lsprivilege/plugin/api/PluginContext;" &&
                        nodes[entry.owner]?.let(PluginEnvironmentSources::moduleId) != null) return true
                    val field = context.insns.singleOrNull() as? FieldInsnNode
                    return field?.let(::injected) == true || context.insns.isEmpty() && method.name == "<init>"
                }
                fun knownBinding(call: MethodInsnNode): Boolean {
                    val frame = frames[method.instructions.indexOf(call)] ?: return false
                    return knownOperations(frame.getStack(frame.stackSize - 2))
                }
                fun addRequest(request: Request, uncertain: Boolean) {
                    result.requests += request.copy(conditional = uncertain)
                }
                instructions.forEachIndexed { index, instruction ->
                    if (frames[index] == null) return@forEachIndexed
                    when (instruction) {
                        is MethodInsnNode -> {
                            val uncertain = conditional || maySkip(index)
                            if (instruction.owner == OPERATIONS && instruction.name in setOf("resolve", "resolveOrNull") &&
                                instruction.desc == "(Ljava/lang/Class;)Ljava/lang/Object;") {
                                val type = contractAt(instruction)
                                if (type == null || !knownBinding(instruction)) result.unknown += "dynamic:${owner.name}.${method.name}${method.desc}"
                                else addRequest(Request(type, instruction.name == "resolveOrNull"), uncertain)
                            } else {
                                val frame = frames[index]!!
                                val argumentCount = Type.getArgumentTypes(instruction.desc).size
                                val receiver = if (instruction.opcode == Opcodes.INVOKESTATIC) null
                                    else frame.getStack(frame.stackSize - argumentCount - 1).insns.singleOrNull()
                                val resolvedReceiver = receiver as? MethodInsnNode
                                if (resolvedReceiver?.owner == OPERATIONS && resolvedReceiver.name in setOf("resolve", "resolveOrNull")) {
                                    contractAt(resolvedReceiver)?.takeIf { knownBinding(resolvedReceiver) }?.let { type ->
                                        val optional = resolvedReceiver.name == "resolveOrNull"
                                        addRequest(Request(type, optional, instruction.name, instruction.desc),
                                            conditional || maySkip(index, resolvedReceiver.takeIf { optional }))
                                    }
                                } else if (receiver is InvokeDynamicInsnNode) {
                                    // JVM/SAM callback execution is not implied by merely binding its receiver.
                                    result.unknown += "callable:${owner.name}.${method.name}${method.desc}"
                                } else if (instruction.name == "invoke" && resolvedReceiver != null &&
                                    resolvedReceiver.opcode == Opcodes.INVOKESTATIC &&
                                    resolvedReceiver.owner.substringAfterLast('/').let { it.startsWith("FunctionOperation_") && it.endsWith("Kt") } &&
                                    Type.getArgumentTypes(resolvedReceiver.desc).any { it.sort == Type.OBJECT && it.internalName == OPERATIONS }) {
                                    // Generated bind helpers return a concrete callable; only invocation adds its method body.
                                    val bound = find(MethodId(resolvedReceiver.owner, resolvedReceiver.name, resolvedReceiver.desc))
                                    val callableOwners = bound?.second?.instructions?.toArray()?.filterIsInstance<TypeInsnNode>()
                                        ?.filter { it.opcode == Opcodes.NEW && it.desc.substringAfterLast('/').startsWith("FunctionOperation_") }
                                        ?.map { it.desc }.orEmpty()
                                    val calls = callableOwners.flatMap { callable -> nodes[callable]?.methods.orEmpty()
                                        .filter { it.name == "invoke" }.flatMap { it.instructions.toArray().filterIsInstance<MethodInsnNode>() }
                                    }.filter { it.owner.replace('/', '.') in operationTypes }.distinctBy { it.owner + it.name + it.desc }
                                    val bindings = result.requests.filter { it.method == null && !it.dependency }
                                    if (calls.isEmpty()) result.unknown += "callable:${owner.name}.${method.name}${method.desc}"
                                    calls.forEach { target ->
                                        val binding = bindings.singleOrNull { it.type == target.owner.replace('/', '.') }
                                        if (binding == null) result.unknown += "callable:${owner.name}.${method.name}${method.desc}"
                                        else addRequest(binding.copy(method = target.name, descriptor = target.desc),
                                            conditional || maySkip(index, resolvedReceiver.takeIf { binding.optional }))
                                    }
                                } else if (instruction.name == "invoke" && instruction.owner.startsWith("kotlin/jvm/functions/Function")) {
                                    result.unknown += "callable:${owner.name}.${method.name}${method.desc}"
                                } else if (instruction.owner.replace('/', '.') in operationTypes && receiver is FieldInsnNode) {
                                    if (injected(receiver))
                                        addRequest(Request(instruction.owner.replace('/', '.'), false, instruction.name, instruction.desc, true), uncertain)
                                    else result.unknown += "receiver:${owner.name}.${method.name}${method.desc}:${instruction.owner}"
                                } else if (instruction.owner.replace('/', '.') in operationTypes && instruction.owner != owner.name &&
                                    instruction.name != "<init>") {
                                    result.unknown += "receiver:${owner.name}.${method.name}${method.desc}:${instruction.owner}"
                                } else if (instruction.opcode == Opcodes.INVOKEINTERFACE && callableInterface(instruction.owner) &&
                                    !(construction && owner.name.contains("__Definitions_") &&
                                        instruction.owner == "org/lsposed/lsprivilege/plugin/api/internal/DefinitionLookup" &&
                                        instruction.name == "get" && instruction.desc == "(Ljava/lang/String;)Ljava/lang/Object;")) {
                                    // Constructor dependency lookups already have exact generated metadata; other stored SAMs have no known target here.
                                    result.unknown += "callable:${owner.name}.${method.name}${method.desc}"
                                } else if (instruction.owner in localOwners ||
                                    instruction.opcode == Opcodes.INVOKESTATIC && Type.getArgumentTypes(instruction.desc).any { it.sort == Type.OBJECT && it.internalName == OPERATIONS }) {
                                    // Local helpers and SDK-generated bind functions retain the caller's Context.
                                    val args = Type.getArgumentTypes(instruction.desc)
                                    val suppliedOperations = args.withIndex().filter { it.value.sort == Type.OBJECT && it.value.internalName == OPERATIONS }
                                        .any { knownOperations(frame.getStack(frame.stackSize - args.size + it.index)) }
                                    visit(MethodId(instruction.owner, instruction.name, instruction.desc), uncertain, suppliedOperations)
                                } else if ((0 until argumentCount).any { offset ->
                                    val source = frame.getStack(frame.stackSize - argumentCount + offset).insns.singleOrNull() as? InvokeDynamicInsnNode
                                    source?.bsmArgs?.filterIsInstance<Handle>()?.any { it.owner.replace('/', '.') in operationTypes } == true
                                } || Type.getArgumentTypes(instruction.desc).any {
                                    it.sort == Type.OBJECT && (it.internalName == OPERATIONS ||
                                        it.internalName == "org/lsposed/lsprivilege/plugin/api/PluginContext" || it.className in operationTypes)
                                }) {
                                    result.unknown += "external:${instruction.owner}.${instruction.name}${instruction.desc}"
                                }
                            }
                        }
                        is InvokeDynamicInsnNode -> {
                            // Only the generated definition's create lambda is a construction entry.
                            val handles = instruction.bsmArgs.filterIsInstance<Handle>()
                            if (construction && owner.name.contains("__Definitions_")) handles.forEach {
                                visit(MethodId(it.owner, it.name, it.desc), conditional || maySkip(index))
                            }
                            // Other lambdas are values here. Their invocation is handled at the call site;
                            // creating or retaining an unused callback is not an entry dependency.
                        }
                    }
                }
            }
            visit(root, false)
            return result
        }
        declarations.filter { it.path("publication").isObject }.forEach { declaration ->
            val product = declaration.path("publication").path("declaredProductType").asText().replace('.', '/')
            val entries = (declaration as ObjectNode).putArray("operationEntries")
            fun entry(name: String, descriptor: String, facts: Facts) {
                val out = entries.addObject().put("name", name).put("descriptor", descriptor)
                val requests = out.putArray("requests")
                facts.requests.forEach { request ->
                    val r = requests.addObject().put("type", request.type).put("optional", request.optional)
                    request.method?.let { r.put("method", it).put("descriptor", request.descriptor) }
                    if (request.dependency) r.put("dependency", true)
                    if (request.conditional) r.put("conditional", true)
                    origins[request.type]?.let { r.set<JsonNode>("origin", it) }
                }
                out.putArray("unknown").addAll(facts.unknown.map(mapper::valueToTree))
            }
            val provider = declaration.path("publication").path("definitionProvider").asText().replace('.', '/')
            val create = nodes[provider]?.methods?.singleOrNull { it.name == "definition" }
            if (create != null) entry("<construction>", "", scan(MethodId(provider, create.name, create.desc), true))
            val productNode = nodes[product] ?: return@forEach
            productNode.methods.filter { it.access and Opcodes.ACC_PUBLIC != 0 && it.name != "<init>" }.forEach { method ->
                entry(method.name, method.desc, scan(MethodId(product, method.name, method.desc), false))
            }
        }
    }
}
