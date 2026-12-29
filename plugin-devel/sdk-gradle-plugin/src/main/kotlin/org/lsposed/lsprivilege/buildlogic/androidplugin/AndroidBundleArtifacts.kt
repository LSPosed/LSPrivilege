package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.File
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
        "compileEdges" to directEdges(configuration).map { edge ->
            dependencyMetadata(edge) + mapOf("artifactFiles" to resolvedCompileArtifacts(configuration)
                .filter { it.id.componentIdentifier == edge.selected.id }.map { it.file.absolutePath })
        },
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
) : org.gradle.api.file.FileCollection {
    val components = allEdges(configuration).filter { dependency ->
        when (val component = dependency.selected.id) {
            is ModuleComponentIdentifier -> component.group == group && component.version == version &&
                component.module == when (role) {
                    "plugin-api" -> "lsprivilege-plugin-api"
                    "plugin-ui-api" -> "lsprivilege-plugin-ui-api"
                    else -> ""
                }
            is ProjectComponentIdentifier -> component.build.buildPath == expectedBuildPath &&
                component.projectPath == when (role) {
                    "plugin-api" -> ":plugin-devel:api"
                    "plugin-ui-api" -> ":plugin-devel:ui-api"
                    else -> ""
                }
            else -> false
        }
    }.map { dependency ->
        // KMP available-at redirects to a target publication; use its resolved owner.
        var variant = dependency.resolvedVariant
        while (variant.externalVariant.isPresent) variant = variant.externalVariant.get()
        variant.owner
    }.toSet()
    return configuration.incoming.artifactView {
        componentFilter { it in components }
        attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE) }
    }.files
}

private fun resolvedCompileArtifacts(configuration: Configuration): Set<ResolvedArtifactResult> =
    configuration.incoming.artifactView {
        attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE) }
    }.artifacts.artifacts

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

private fun componentKey(component: ComponentIdentifier): String = when (component) {
    is ProjectComponentIdentifier -> "project:${component.build.buildPath}:${component.projectPath}"
    is ModuleComponentIdentifier -> "${component.group}:${component.module}:${component.version}"
    else -> "component:${component.displayName}"
}
