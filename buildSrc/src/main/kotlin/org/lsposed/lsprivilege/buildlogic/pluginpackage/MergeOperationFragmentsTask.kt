package org.lsposed.lsprivilege.buildlogic.pluginpackage

import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.json.JsonMapper
import java.nio.file.Files
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class MergeOperationFragmentsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceManifestFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val operationFragments: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val operationDescriptors: ConfigurableFileCollection

    @get:OutputFile
    abstract val generatedOperationsFile: RegularFileProperty

    @TaskAction
    fun merge() {
        val output = generatedOperationsFile.get().asFile
        Files.deleteIfExists(output.toPath())
        val authorBytes = sourceManifestFile.get().asFile.readBytes()
        val root = HoconManifestCodec.parseObject(authorBytes, "source manifest")
        val pluginId = root.path("plugin").path("pluginId").textValue()
        val fragments = operationFragments.files.filter { it.isFile }.sortedBy { it.name }
        val descriptors = operationDescriptors.files.filter { it.isFile }.sortedBy { it.name }
        val modules = buildList {
            root.get("main")?.takeIf(JsonNode::isObject)?.let { add(it as ObjectNode) }
            root.get("content")?.takeIf(JsonNode::isArray)?.forEach { node ->
                if (node.isObject) add(node as ObjectNode)
            }
        }
        val authoredOperationExtensions = modules.flatMap { descriptorModule ->
            descriptorModule.path("extensions").takeIf(JsonNode::isArray)?.filter {
                it.path("point").textValue() == OPERATION_POINT
            }.orEmpty()
        }
        requireBuild(authoredOperationExtensions.isEmpty()) {
            "$OPERATION_POINT extensions are generated and must not be declared by the author descriptor"
        }

        if (fragments.isEmpty() && descriptors.isEmpty()) {
            output.parentFile.mkdirs()
            output.writeBytes(MAPPER.writeValueAsBytes(MAPPER.createObjectNode()
                .set<ArrayNode>("modules", MAPPER.createArrayNode())))
            return
        }
        requireBuild(!pluginId.isNullOrBlank()) { "source manifest must declare plugin.pluginId" }

        requireBuild(root.path("plugin").path("pluginId").textValue() == pluginId) {
            "operation plugin identity does not match descriptor plugin.pluginId: $pluginId"
        }
        val modulesById = modules.groupBy { it.path("id").textValue() }

        val descriptorByName = linkedMapOf<String, Pair<java.io.File, ObjectNode>>()
        descriptors.forEach { file ->
            val parsed = parseJsonObject(file.readBytes(), file.name)
            requireBuild(descriptorByName.put(file.name, file to parsed) == null) {
                "duplicate generated operation descriptor filename: ${file.name}"
            }
        }
        val referencedDescriptors = linkedSetOf<String>()
        val generatedIds = linkedSetOf<String>()
        val generatedExtensionsByModule = linkedMapOf<String, MutableList<ObjectNode>>()
        fragments.forEach { file ->
            val fragment = parseJsonObject(file.readBytes(), file.name)
            requireBuild(fragment.fieldNames().asSequence().toSet() == setOf("moduleId", "point", "id", "properties")) {
                "generated operation fragment has unexpected fields: ${file.name}"
            }
            val moduleId = fragment.path("moduleId").textValue()
                ?: fail("generated operation fragment moduleId must be a string: ${file.name}")
            val matchingModules = modulesById[moduleId].orEmpty()
            requireBuild(matchingModules.size == 1) {
                "generated operation module is not declared exactly once in source manifest: $moduleId"
            }
            val module = matchingModules.single()
            requireBuild(fragment.path("point").textValue() == OPERATION_POINT) {
                "generated operation fragment has wrong point: ${file.name}"
            }
            val localId = fragment.path("id").textValue()
                ?: fail("generated operation fragment id must be a string: ${file.name}")
            requireBuild(generatedIds.add(localId)) {
                "duplicate generated operation surface: $pluginId/$localId"
            }
            val properties = fragment.get("properties") as? ObjectNode
                ?: fail("generated operation fragment properties must be an object: $pluginId/$localId")
            requireBuild(
                properties.fieldNames().asSequence().toSet() ==
                    setOf("contractId", "contributionClass", "dispatcherClass", "requestEncoderClass", "descriptorResource"),
            ) { "generated operation fragment has unexpected properties: $pluginId/$localId" }
            requireBuild(properties.path("contractId").textValue() == localId) {
                "generated operation contract identity mismatch: $localId"
            }
            val contributionClass = properties.path("contributionClass").textValue()
                ?: fail("generated operation contributionClass must be a string: $pluginId/$localId")
            requireBuild(contributionClass.isNotBlank()) {
                "generated operation contributionClass must not be blank: $pluginId/$localId"
            }
            val dispatcherClass = properties.path("dispatcherClass").textValue()
                ?: fail("generated operation dispatcherClass must be a string: $pluginId/$localId")
            requireBuild(dispatcherClass.isNotBlank()) {
                "generated operation dispatcherClass must not be blank: $pluginId/$localId"
            }
            val requestEncoderClass = properties.path("requestEncoderClass").textValue()
                ?: fail("generated operation requestEncoderClass must be a string: $pluginId/$localId")
            requireBuild(requestEncoderClass.isNotBlank()) {
                "generated operation requestEncoderClass must not be blank: $pluginId/$localId"
            }
            val descriptorResource = properties.path("descriptorResource").textValue()
                ?: fail("generated operation descriptorResource must be a string: $pluginId/$localId")
            val expectedName = resourceName(pluginId!!, moduleId, localId)
            requireBuild(descriptorResource == "$DESCRIPTOR_PREFIX$expectedName") {
                "generated operation descriptorResource does not match plugin/module/surface identity: $descriptorResource"
            }
            val generatedDescriptor = descriptorByName[expectedName]?.second
                ?: fail("generated operation descriptor is missing: $descriptorResource")
            requireBuild(referencedDescriptors.add(expectedName)) {
                "generated operation descriptor is referenced more than once: $descriptorResource"
            }
            requireBuild(
                generatedDescriptor.path("contractId").textValue() == localId &&
                    generatedDescriptor.path("contributionClass").textValue() == contributionClass,
            ) { "generated operation descriptor identity mismatch: $descriptorResource" }
            generatedExtensionsByModule.getOrPut(moduleId) { mutableListOf() }
                .add(fragment.deepCopy().also { it.remove("moduleId") })
        }
        val orphanDescriptors = descriptorByName.keys - referencedDescriptors
        requireBuild(orphanDescriptors.isEmpty()) {
            "stale generated operation descriptors: ${orphanDescriptors.sorted().joinToString()}"
        }
        val outputRoot = MAPPER.createObjectNode()
        val outputModules = outputRoot.putArray("modules")
        generatedExtensionsByModule.toSortedMap().forEach { (moduleId, generatedExtensions) ->
            val generatedModule = outputModules.addObject().put("moduleId", moduleId)
            val outputExtensions = generatedModule.putArray("extensions")
            generatedExtensions.sortedBy { it.path("id").textValue() }.forEach(outputExtensions::add)
        }
        output.parentFile.mkdirs()
        output.writeBytes(MAPPER.writeValueAsBytes(outputRoot))
    }

    private fun parseJsonObject(bytes: ByteArray, label: String): ObjectNode = try {
        MAPPER.readTree(bytes)?.takeIf(JsonNode::isObject) as? ObjectNode
            ?: fail("$label must contain one JSON object")
    } catch (failure: GradleException) {
        throw failure
    } catch (failure: Exception) {
        fail("$label is not strict JSON: ${failure.message}", failure)
    }

    private fun resourceName(pluginId: String, moduleId: String, localId: String): String =
        (pluginId + "_" + moduleId + "_" + localId)
            .replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json"

    private fun requireBuild(condition: Boolean, message: () -> String) {
        if (!condition) fail(message())
    }

    private fun fail(message: String, cause: Throwable? = null): Nothing = throw GradleException(message, cause)

    private companion object {
        const val OPERATION_POINT = "lsprivilege.operationSurface"
        const val DESCRIPTOR_PREFIX = "META-INF/lsprivilege/operation-descriptors/"
        val MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build()
    }
}
