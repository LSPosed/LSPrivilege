package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.io.File
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier

/** Coordinate projection from Gradle's resolved artifacts, never from artifact filenames. */
internal data class AndroidBundleArtifact(
    val group: String, val artifact: String, val version: String, val file: File,
) {
    val featureId: String get() = "$group:$artifact:jar:android:$version"
    val fileName: String get() = "$artifact-$version-android.jar"
    val path: String get() = "${group.replace('.', '/')}/$artifact/$version/$fileName"
}

internal data class AndroidArtifactMetadata(val classifier: String?, val extension: String?)

internal fun resolvedAndroidBundles(
    artifacts: Set<ResolvedArtifactResult>,
    metadata: Map<String, AndroidArtifactMetadata>,
): List<AndroidBundleArtifact> = artifacts.map { result ->
    val artifact = requireNotNull(metadata[result.id.displayName]) { "No resolved artifact metadata for ${result.id}" }
    require(artifact.classifier == "android" && artifact.extension == "jar") {
        "androidPluginBundles requires an Android-classified JAR: ${result.id}"
    }
    when (val component = result.id.componentIdentifier) {
        is ModuleComponentIdentifier -> AndroidBundleArtifact(component.group, component.module, component.version, result.file)
        is ProjectComponentIdentifier -> {
            val capability = result.variant.capabilities.singleOrNull()
                ?: error("Android project bundle needs one publication-coordinate outgoing capability: $component")
            AndroidBundleArtifact(capability.group, capability.name, requireNotNull(capability.version), result.file)
        }
        else -> error("Android bundle needs published module/project coordinates: $component")
    }
}
