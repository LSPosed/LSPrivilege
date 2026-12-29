package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.attributes.Attribute
import org.gradle.api.artifacts.result.ResolvedVariantResult

/** Coordinate projection from Gradle's resolved artifacts, never from artifact filenames. */
internal data class AndroidBundleArtifact(
    val group: String,
    val artifact: String,
    val version: String,
    val componentId: String,
    val variantName: String,
    val variantAttributes: Map<String, String>,
    val file: File,
    val platform: String = "android",
) {
    val releaseId: String get() = "$group:$artifact:$version"
    val fileName: String get() = "$artifact-$version-$platform.jar"
    val path: String get() = "${group.replace('.', '/')}/$artifact/$version/$fileName"
}
internal data class AndroidArtifactMetadata(val classifier: String?, val extension: String?)

internal fun resolvedAndroidBundles(
    artifacts: Set<ResolvedArtifactResult>,
    metadata: Map<String, AndroidArtifactMetadata>,
    platform: String = "android",
): List<AndroidBundleArtifact> = artifacts.map { result ->
    val artifact = requireNotNull(metadata[result.id.displayName]) { "No resolved artifact metadata for ${result.id}" }
    require(artifact.classifier == (if (platform == "android") "android" else "$platform-plugin") && artifact.extension == "jar") {
        "androidPluginBundles requires an Android-classified JAR: ${result.id}"
    }
    val variantAttributes = result.variant.attributes.keySet().associate { attribute: Attribute<*> ->
        attribute.name to result.variant.attributes.getAttribute(attribute).toString()
    }.toSortedMap()
    val variant = result.variant
    when (val component = result.id.componentIdentifier) {
        is ModuleComponentIdentifier -> AndroidBundleArtifact(
            component.group, component.module, component.version, componentKey(component),
            variant.displayName, variantAttributes, result.file, platform,
        )
        is ProjectComponentIdentifier -> {
            val capability = variant.capabilities.singleOrNull()
                ?: error("Android project bundle needs one publication-coordinate outgoing capability: $component")
            AndroidBundleArtifact(
                capability.group, capability.name, requireNotNull(capability.version), componentKey(component),
                variant.displayName, variantAttributes, result.file, platform,
            )
        }
        else -> error("Android bundle needs published module/project coordinates: $component")
    }
}

internal fun pluginDependencyCandidates(configuration: Configuration, bundles: Configuration): String {
    val mapper = com.fasterxml.jackson.databind.ObjectMapper()
    return mapper.writeValueAsString(mapOf(
        "compileEdges" to directEdges(configuration).map(::dependencyMetadata),
        "androidBundleMembers" to directEdges(bundles).map(::dependencyMetadata),
    ))
}

internal fun hostApiInput(configuration: Configuration, group: String, version: String, expectedBuildPath: String): String {
    val selected = allEdges(configuration)
    fun role(result: ResolvedDependencyResult): String? = when (val component = result.selected.id) {
        is ModuleComponentIdentifier -> when {
            component.group == group && component.module == "lsprivilege-plugin-api" && component.version == version -> "plugin-api"
            component.group == group && component.module == "lsprivilege-plugin-ui-api" -> "plugin-ui-api"
            else -> null
        }
        is ProjectComponentIdentifier -> when {
            component.build.buildPath != expectedBuildPath -> null
            component.projectPath == ":plugin-devel:api" -> "plugin-api"
            component.projectPath == ":plugin-devel:ui-api" -> "plugin-ui-api"
            else -> null
        }
        else -> null
    }
    val artifacts = selected.mapNotNull { result -> role(result)?.let { it to result } }
    require(artifacts.count { it.first == "plugin-api" } == 1) {
        "Selected compile variant must contain exactly one $group:lsprivilege-plugin-api:$version artifact"
    }
    require(artifacts.count { it.first == "plugin-ui-api" } <= 1) {
        "Selected compile variant has multiple Host UI API artifacts"
    }
    val mapper = com.fasterxml.jackson.databind.ObjectMapper()
    return mapper.writeValueAsString(mapOf(
        "contract" to "$group:lsprivilege-plugin-api:$version",
        "artifacts" to artifacts.map { (role, dependency) ->
            val component = dependency.selected.id
            mapOf(
                "role" to role,
                "group" to ((component as? ModuleComponentIdentifier)?.group ?: group),
                "artifact" to when (component) {
                    is ModuleComponentIdentifier -> component.module
                    is ProjectComponentIdentifier -> if (role == "plugin-api") "lsprivilege-plugin-api" else "lsprivilege-plugin-ui-api"
                    else -> error("Unsupported selected Host API component: $component")
                },
                "version" to (component as? ModuleComponentIdentifier)?.version,
                "componentId" to componentKey(component),
                "displayName" to component.displayName,
                "buildPath" to (component as? ProjectComponentIdentifier)?.build?.buildPath,
                "projectPath" to (component as? ProjectComponentIdentifier)?.projectPath,
                "selectedVariant" to mapOf("name" to dependency.resolvedVariant.displayName,
                    "attributes" to attributesOf(dependency.resolvedVariant)),
            )
        },
    ))
}

internal fun compileArtifactFiles(configuration: Configuration) = configuration.incoming.artifactView {
    attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE) }
}.files

internal fun hostApiArtifactFiles(
    configuration: Configuration,
    role: String,
    group: String,
    version: String,
    expectedBuildPath: String,
) =
    configuration.incoming.artifactView {
        componentFilter { component ->
            when (component) {
                is ModuleComponentIdentifier -> when (role) {
                    "plugin-api" -> component.group == group && component.module == "lsprivilege-plugin-api" && component.version == version
                    "plugin-ui-api" -> component.group == group && component.module == "lsprivilege-plugin-ui-api"
                    else -> false
                }
                is ProjectComponentIdentifier -> component.build.buildPath == expectedBuildPath && component.projectPath == when (role) {
                    "plugin-api" -> ":plugin-devel:api"
                    "plugin-ui-api" -> ":plugin-devel:ui-api"
                    else -> ""
                }
                else -> false
            }
        }
        attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE) }
    }.files

internal fun resolvedPluginDependencies(
    candidateJson: String,
    compileFiles: Set<File>,
    bundleFiles: Set<File>,
    sourceModules: List<String>,
): String {
    val mapper = com.fasterxml.jackson.databind.ObjectMapper()
    val candidates = mapper.readTree(candidateJson)
    val compileCandidates = candidates.path("compileEdges").toList()
    val bundleCandidates = uniqueCandidateIndex(candidates.path("androidBundleMembers").toList(), "androidPluginBundles")
    val compileMarkers = compileFiles.mapNotNull { file -> readProducerMetadata(file)?.let { file to it } }
    val matched = linkedMapOf<String, Pair<File, com.fasterxml.jackson.databind.JsonNode>>()
    val dependencies = compileMarkers.mapNotNull { (file, producer) ->
        val possible = producerCandidates(producer, compileCandidates)
        if (possible.isEmpty()) return@mapNotNull null
        val direct = possible.singleOrNull() ?: error(
            "SDK producer ${producer.path("group").asText()}:${producer.path("artifact").asText()}:" +
                "${producer.path("version").asText()} maps to multiple selected compile components: " +
                possible.joinToString { it.path("displayName").asText() },
        )
        val componentId = componentKey(direct)
        val componentLabel = direct.path("displayName").asText(componentId)
        require(matched.put(componentId, file to producer) == null) {
            "Selected compile component $componentLabel has multiple SDK producer marker artifacts"
        }
        val bundleCandidate = bundleCandidates[componentId] ?: error(
            "Plugin SDK compile component $componentLabel (${producer.path("group").asText()}:" +
                "${producer.path("artifact").asText()}:${producer.path("version").asText()}) " +
                "must map to exactly one resolved androidPluginBundles JAR",
        )
        val compileArtifact = file
        val group = bundleCandidate.path("group").asText()
        val artifactName = bundleCandidate.path("artifact").asText()
        val version = bundleCandidate.path("version").asText()
        val producerIdentity = listOf(
            producer.path("group").asText(),
            producer.path("artifact").asText(),
            producer.path("version").asText(),
        )
        val expectedIdentity = listOf(group, artifactName, version).filter(String::isNotEmpty)
        require(expectedIdentity.isEmpty() || expectedIdentity == producerIdentity) {
            "Resolved bundle component $componentLabel does not match its JVM producer coordinates"
        }
        val matchingBundles = bundleFiles.mapNotNull { bundleFile -> readPluginDescriptor(bundleFile)?.let { bundleFile to it } }
            .filter { (_, descriptor) ->
                val release = descriptor.path("release")
                listOf(release.path("group").asText(), release.path("artifact").asText(), release.path("version").asText()) == producerIdentity
            }
        val (bundleFile, descriptor) = matchingBundles.singleOrNull() ?: error(
            "Resolved Android bundle for $componentLabel must map to exactly one plugin.conf by release identity; found ${matchingBundles.size}",
        )
        val release = descriptor.path("release")
        require(release.path("variant").asText() == producer.path("variant").asText()) {
            "Resolved Android bundle $componentLabel plugin.conf.release.variant disagrees with its JVM producer"
        }
        val modules = descriptor.path("modules")
        require(modules.isArray && modules.size() > 0) {
            "Resolved Android bundle $componentLabel plugin.conf has no module table"
        }
        val compileDigest = sha256(compileArtifact)
        require(descriptor.path("sourceArtifactSha256").asText() == compileDigest) {
            "Resolved Android bundle $componentLabel was not produced from the exact selected compile artifact " +
                "${compileArtifact.name} ($compileDigest)"
        }
        mapOf(
            "id" to componentId,
            "release" to mapOf("group" to release.path("group").asText(), "artifact" to release.path("artifact").asText(), "version" to release.path("version").asText(),
                "variant" to release.path("variant").asText()),
            "componentId" to componentId,
            "displayName" to componentLabel,
            "buildPath" to direct.path("buildPath").asText(),
            "projectPath" to direct.path("projectPath").asText(),
            "sourceModules" to sourceModules,
            "compileArtifactSha256" to compileDigest,
            "compileVariant" to mapOf(
                "name" to direct.path("variantName").asText(),
                "attributes" to mapper.convertValue(direct.path("variantAttributes"), Map::class.java),
            ),
            "androidVariant" to mapOf(
                "name" to bundleCandidate.path("variantName").asText(),
                "attributes" to mapper.convertValue(bundleCandidate.path("variantAttributes"), Map::class.java),
            ),
            "artifactSha256" to sha256(bundleFile),
            "modules" to modules.map { module -> mapOf("id" to module.path("id").asText(),
                "artifact" to module.path("artifact").asText()) },
        )
    }
    val missingMarker = candidates.path("compileEdges").filter { edge ->
        componentKey(edge) in bundleCandidates && componentKey(edge) !in matched
    }
    require(missingMarker.isEmpty()) {
        val details = compileFiles.sortedBy { it.absolutePath }.joinToString { file ->
            val marker = readProducerMetadata(file)
            "${file.name}=${marker?.let { it.path("projectPath").asText() + "/" + it.path("artifact").asText() } ?: "no producer marker"}"
        }
        "SDK producer metadata is missing from compile component ${missingMarker.first().path("displayName").asText()}; " +
            "selected task inputs: [$details]"
    }
    val sortedDependencies = dependencies.distinctBy { it["componentId"] }.sortedBy { it["componentId"].toString() }
    return mapper.writeValueAsString(sortedDependencies)
}

internal fun resolvedHostApi(inputJson: String, pluginApiFiles: Set<File>, uiApiFiles: Set<File>): String {
    val mapper = com.fasterxml.jackson.databind.ObjectMapper()
    val input = mapper.readTree(inputJson)
    val artifacts = input.path("artifacts").map { selected ->
        val files = when (selected.path("role").asText()) {
            "plugin-api" -> pluginApiFiles
            "plugin-ui-api" -> uiApiFiles
            else -> error("Unsupported Host API role: ${selected.path("role").asText()}")
        }
        val file = files.singleOrNull()
            ?: error("Selected Host API artifact ${selected.path("componentId").asText()} must map to one selected input file; found ${files.size}")
        mapOf(
            "group" to selected.path("group").asText(),
            "artifact" to selected.path("artifact").asText(),
            "version" to selected.path("version").takeUnless { it.isNull || it.isMissingNode }?.asText(),
            "componentId" to selected.path("componentId").asText(),
            "buildPath" to selected.path("buildPath").asText(),
            "projectPath" to selected.path("projectPath").asText(),
            "selectedVariant" to mapper.convertValue(selected.path("selectedVariant"), Map::class.java),
            "artifactSha256" to sha256(file),
        )
    }
    return mapper.writeValueAsString(mapOf(
        "contract" to input.path("contract").asText(),
        "artifacts" to artifacts,
    ))
}

private fun resolvedCompileArtifacts(configuration: Configuration): Set<ResolvedArtifactResult> =
    configuration.incoming.artifactView {
        attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE) }
    }.artifacts.artifacts

private fun readProducerMetadata(file: File): com.fasterxml.jackson.databind.JsonNode? {
    if (!file.isFile) return null
    return when (file.extension.lowercase()) {
        "jar" -> ZipFile(file).use { zip ->
            zip.getEntry("META-INF/lsprivilege/plugin-producer.json")?.let { entry ->
                zip.getInputStream(entry).use(com.fasterxml.jackson.databind.ObjectMapper()::readTree)
            }
        }
        "aar" -> ZipFile(file).use { archive ->
            val classes = archive.getEntry("classes.jar") ?: return null
            readAndroidArchive(archive.getInputStream(classes).use { it.readBytes() })
                .get("META-INF/lsprivilege/plugin-producer.json")?.let(com.fasterxml.jackson.databind.ObjectMapper()::readTree)
        }
        else -> null
    }
}

private fun readPluginDescriptor(file: File): com.fasterxml.jackson.databind.JsonNode? = ZipFile(file).use { zip ->
    zip.getEntry("META-INF/lsprivilege/plugin.conf")?.let { entry ->
        zip.getInputStream(entry).use(com.fasterxml.jackson.databind.ObjectMapper()::readTree)
    }
}

private fun sha256(file: File): String = file.inputStream().use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

private fun attributesOf(result: ResolvedArtifactResult): Map<String, String> =
    result.variant.attributes.keySet().associate { attribute: Attribute<*> ->
        attribute.name to result.variant.attributes.getAttribute(attribute).toString()
    }.toSortedMap()

private fun attributesOf(result: ResolvedVariantResult): Map<String, String> =
    result.attributes.keySet().associate { attribute: Attribute<*> ->
        attribute.name to result.attributes.getAttribute(attribute).toString()
    }.toSortedMap()

private fun directEdges(configuration: Configuration): List<ResolvedDependencyResult> =
    configuration.incoming.resolutionResult.rootComponent.get().dependencies.filterIsInstance<ResolvedDependencyResult>()

private fun allEdges(configuration: Configuration): List<ResolvedDependencyResult> {
    val root = configuration.incoming.resolutionResult.rootComponent.get()
    val pending = ArrayDeque<ResolvedComponentResult>().apply { add(root) }
    val visited = linkedSetOf<String>()
    val edges = linkedMapOf<String, ResolvedDependencyResult>()
    while (pending.isNotEmpty()) {
        val component = pending.removeFirst()
        if (!visited.add(componentKey(component.id))) continue
        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { edge ->
            val key = componentKey(edge.selected.id)
            edges.putIfAbsent(key, edge)
            pending.add(edge.selected)
        }
    }
    return edges.values.toList()
}

private fun dependencyMetadata(result: ResolvedDependencyResult): Map<String, Any> {
    val component = result.selected.id
    val capability = result.resolvedVariant.capabilities.singleOrNull()
    val (group, artifact, version) = when (component) {
        is ModuleComponentIdentifier -> Triple(component.group, component.module, component.version)
        is ProjectComponentIdentifier -> Triple(capability?.group.orEmpty(), capability?.name.orEmpty(), capability?.version.orEmpty())
        else -> Triple("", "", "")
    }
    return mapOf(
        "componentId" to componentKey(component),
        "displayName" to component.displayName,
        "buildPath" to ((component as? ProjectComponentIdentifier)?.build?.buildPath ?: ""),
        "projectPath" to ((component as? ProjectComponentIdentifier)?.projectPath ?: ""),
        "group" to group,
        "artifact" to artifact,
        "version" to version,
        "variantName" to result.resolvedVariant.displayName,
        "variantAttributes" to attributesOf(result.resolvedVariant),
    )
}

private fun componentKey(node: com.fasterxml.jackson.databind.JsonNode): String =
    node.path("projectPath").asText().takeIf(String::isNotEmpty)?.let { "project:${node.path("buildPath").asText()}:$it" }
        ?: listOf("group", "artifact", "version").joinToString(":") { node.path(it).asText() }

private fun componentKey(component: ComponentIdentifier): String = when (component) {
    is ProjectComponentIdentifier -> "project:${component.build.buildPath}:${component.projectPath}"
    is ModuleComponentIdentifier -> "${component.group}:${component.module}:${component.version}"
    else -> "component:${component.displayName}"
}

private fun producerCandidates(
    producer: com.fasterxml.jackson.databind.JsonNode,
    candidates: List<com.fasterxml.jackson.databind.JsonNode>,
): List<com.fasterxml.jackson.databind.JsonNode> {
    val producerCoordinates = listOf("group", "artifact", "version").map { producer.path(it).asText() }
    val sameCoordinates = candidates.filter { candidate ->
        listOf("group", "artifact", "version").map { candidate.path(it).asText() } == producerCoordinates
    }
    val projectCandidates = sameCoordinates.filter { it.path("projectPath").asText().isNotEmpty() }
    if (projectCandidates.isEmpty()) return sameCoordinates
    val exactProjectCandidates = projectCandidates.filter { candidate ->
        candidate.path("buildPath").asText() == producer.path("buildPath").asText() &&
            candidate.path("projectPath").asText() == producer.path("projectPath").asText()
    }
    require(exactProjectCandidates.isNotEmpty()) {
        "Selected project SDK producer ${producer.path("group").asText()}:${producer.path("artifact").asText()}:" +
            "${producer.path("version").asText()} does not match its resolved buildPath/projectPath"
    }
    return exactProjectCandidates
}

private fun uniqueCandidateIndex(
    candidates: List<com.fasterxml.jackson.databind.JsonNode>,
    label: String,
): Map<String, com.fasterxml.jackson.databind.JsonNode> = candidates.groupBy(::componentKey).mapValues { (key, values) ->
    require(values.size == 1) { "$label selects component $key through multiple variants" }
    values.single()
}
