package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

fun resolvedPluginDependencies(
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
        val assigned = compileCandidates.filter { candidate ->
            candidate.path("artifactFiles").any { File(it.asText()).canonicalFile == file.canonicalFile }
        }
        val possible = assigned.ifEmpty { producerCandidates(producer, compileCandidates) }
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
        val bundleCandidate = producerCandidates(producer, bundleCandidates.values.toList()).singleOrNull() ?: error(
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
                val release = descriptor.path("producer")
                listOf(release.path("group").asText(), release.path("artifact").asText(), release.path("version").asText()) == producerIdentity
            }
        val (bundleFile, descriptor) = matchingBundles.singleOrNull() ?: error(
            "Resolved Android bundle for $componentLabel must map to exactly one plugin.conf by release identity; found ${matchingBundles.size}",
        )
        val release = descriptor.path("producer")
        require(release.path("variant").asText() == producer.path("variant").asText()) {
            "Resolved Android bundle $componentLabel plugin.conf.release.variant disagrees with its JVM producer"
        }
        require(producer.path("identity") == descriptor.path("identity")) { "Selected compile and runtime plugin identities differ: $componentLabel" }
        val modules = descriptor.path("modules")
        require(modules.isArray && modules.size() > 0) {
            "Resolved Android bundle $componentLabel plugin.conf has no module table"
        }
        val compileDigest = sha256(compileArtifact)
        require(descriptor.path("sourceArtifactSha256").asText() == producer.path("sourceArtifactSha256").asText()) {
            "Resolved Android bundle $componentLabel was not produced from the exact selected compile artifact " +
                "${compileArtifact.name} ($compileDigest)"
        }
        val bundledApi = ZipFile(bundleFile).use { zip ->
            val entry = requireNotNull(zip.getEntry(OperationReferenceArtifacts.API_PATH)) { "Missing canonical API in $bundleFile" }
            zip.getInputStream(entry).use { MessageDigest.getInstance("SHA-256").digest(it.readBytes()) }
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        require(bundledApi == producer.path("operationApiSha256").asText()) {
            "Compiled Operation contract differs from the selected runtime bundle: $componentLabel"
        }
        mapOf(
            "id" to componentId,
            "identity" to mapper.convertValue(descriptor.get("identity"), Map::class.java),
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

fun resolvedHostApi(inputJson: String, pluginApiFiles: Set<File>, uiApiFiles: Set<File>): String {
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


private fun componentKey(node: com.fasterxml.jackson.databind.JsonNode): String =
    node.path("projectPath").asText().takeIf(String::isNotEmpty)?.let { "project:${node.path("buildPath").asText()}:$it" }
        ?: listOf("group", "artifact", "version").joinToString(":") { node.path(it).asText() }


private fun producerCandidates(
    producer: com.fasterxml.jackson.databind.JsonNode,
    candidates: List<com.fasterxml.jackson.databind.JsonNode>,
): List<com.fasterxml.jackson.databind.JsonNode> {
    val producerCoordinates = listOf("group", "artifact", "version").map { producer.path(it).asText() }
    val sameCoordinates = candidates.filter { candidate ->
        listOf("group", "artifact", "version").map { candidate.path(it).asText() } == producerCoordinates
    }
    val projectCandidates = sameCoordinates.filter { it.path("projectPath").asText().isNotEmpty() }
    if (projectCandidates.isEmpty() || producer.path("projectPath").asText().isEmpty()) return sameCoordinates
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
