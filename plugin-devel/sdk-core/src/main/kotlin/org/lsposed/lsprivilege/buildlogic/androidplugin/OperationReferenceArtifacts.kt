package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.File
import java.security.MessageDigest
import org.objectweb.asm.ClassReader

/** Contract publication and compile-only materials derived from the original producer once. */
object OperationReferenceArtifacts {
    const val API_PATH = "META-INF/lsprivilege/api.jar"
    const val RUNTIME_TYPES_PATH = "META-INF/lsprivilege/runtime-types.jar"
    private const val PRODUCER_PATH = "META-INF/lsprivilege/plugin-producer.json"

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size in 3..4) {
            "Usage: OperationReferenceArtifacts <producer.jar> <api.jar> <compile-only.jar> [identity.json]"
        }
        val identity = args.getOrNull(3)?.let { File(it).readText() }
        generate(File(args[0]), File(args[1]), File(args[2]), identityJson = identity)
    }

    @JvmStatic
    fun generate(input: File, apiOutput: File, compileOutput: File, modulesJson: String = "[{\"id\":\"main\"}]", identityJson: String? = null) {
        val original = input.readBytes()
        val entries = readAndroidArchive(original)
        val mapper = ObjectMapper()
        val declarations = entries["META-INF/lsprivilege/declarations.json"]?.let(mapper::readTree)?.path("declarations")
            ?: mapper.createArrayNode()
        val requestedIdentity = identityJson?.let(mapper::readTree)
        val producer = entries[PRODUCER_PATH]?.let(mapper::readTree) as? ObjectNode ?: mapper.createObjectNode()
        val identityInput = requestedIdentity ?: producer.get("identity") ?: error("Supply the four identity fields for $input")
        PluginIdentityDeclaration.requireInput(identityInput)
        producer.get("identity")?.let { existing -> require(PluginIdentityDeclaration.sameInput(existing, identityInput)) {
            "Compiled producer identity differs from the supplied identity: $input"
        } }
        val layout = PluginSourceLayout(entries, modulesJson)
        val roots = layout.originalRoots.map { it.root }
        val classes = linkedMapOf<String, ByteArray>()
        val metadata = linkedMapOf<String, ByteArray>()
        roots.forEach { root ->
            root.classes.forEach { (_, bytes) ->
                val name = ClassReader(bytes).className + ".class"
                val previous = classes.putIfAbsent(name, bytes)
                require(previous == null || previous.contentEquals(bytes)) { "Conflicting development class: $name" }
            }
            root.entries.filterKeys { it.startsWith("META-INF/") && it.endsWith(".kotlin_module") }.forEach { (name, bytes) ->
                val previous = metadata.putIfAbsent(name, bytes)
                require(previous == null || previous.contentEquals(bytes)) { "Conflicting Kotlin module metadata: $name" }
            }
        }
        PluginContractProjection.assignModules(declarations, layout.classModuleOwners)
        val projection = OperationClassProjection.project(classes, declarations)
        val contracts = PluginContractProjection.generate(projection.api, declarations, layout.classModuleOwners,
            entries["META-INF/lsprivilege/declarations.json"]?.let(mapper::readTree)?.get("annotationDefaults"))
        producer.set<JsonNode>("identity", PluginIdentityDeclaration.complete(identityInput, contracts))
        val api = contract(projection, declarations, producer, digest(original), layout.classModuleOwners)
        val contractClasses = readAndroidArchive(api).filterKeys { it.endsWith(".class") }
        val compile = LinkedHashMap(classes).apply { putAll(contractClasses) }
        compile.putAll(metadata)
        compile["META-INF/lsprivilege/operation-origins.json"] = readAndroidArchive(api).getValue("META-INF/lsprivilege/operation-origins.json")
        producer.put("sourceArtifactSha256", digest(original))
        producer.put("operationApiSha256", digest(api))
        compile[PRODUCER_PATH] = mapper.writeValueAsBytes(producer)
        apiOutput.parentFile.mkdirs()
        compileOutput.parentFile.mkdirs()
        apiOutput.writeBytes(api)
        compileOutput.writeBytes(writeAndroidArchive(compile.toSortedMap()))
    }

    internal fun contract(projection: OperationClassProjection.Result, declarations: JsonNode,
                          producer: JsonNode, sourceDigest: String, classModuleOwners: Map<String, String>): ByteArray {
        val mapper = ObjectMapper()
        val entries = linkedMapOf<String, ByteArray>()
        val origins = mapper.createObjectNode().put("schemaVersion", 1).put("sourceArtifactSha256", sourceDigest)
        val records = origins.putArray("contracts")
        declarations.filter { it.path("kind").asText() == "operation" }.forEach { declaration ->
            val name = declaration.path("type").asText().replace('.', '/') + ".class"
            entries[name] = requireNotNull(projection.api[name]) { "Operation contract was not projected: $name" }
            records.add(origin(declaration, producer, classModuleOwners.getValue(name.removeSuffix(".class"))))
        }
        entries["META-INF/lsprivilege/operation-origins.json"] = mapper.writeValueAsBytes(origins)
        return writeAndroidArchive(entries.toSortedMap())
    }

    internal fun origin(declaration: JsonNode, producer: JsonNode, module: String): ObjectNode =
        ObjectMapper().createObjectNode().put("id", declaration.path("id").asText()).put("type", declaration.path("type").asText())
            .put("module", module).put("publication", declaration.path("publication").path("publicationId").asText()).also {
                it.set<JsonNode>("identity", producer.get("identity"))
            }

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
