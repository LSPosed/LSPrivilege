package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.io.File
import org.gradle.api.artifacts.Configuration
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

internal fun resolvedAndroidBundles(configuration: Configuration): List<AndroidBundleArtifact> {
    val variants = configuration.incoming.artifacts.artifacts.associateBy { it.id }
    return configuration.resolvedConfiguration.resolvedArtifacts.map { artifact ->
        require(artifact.classifier == "android" && artifact.extension == "jar") {
            "androidPluginBundles requires an Android-classified JAR: ${artifact.id}"
        }
        val result = requireNotNull(variants[artifact.id]) { "No resolved variant for ${artifact.id}" }
        when (val component = result.id.componentIdentifier) {
            is ModuleComponentIdentifier -> AndroidBundleArtifact(component.group, component.module, component.version, artifact.file)
            is ProjectComponentIdentifier -> {
                val capability = result.variant.capabilities.singleOrNull()
                    ?: error("Android project bundle needs one publication-coordinate outgoing capability: $component")
                AndroidBundleArtifact(capability.group, capability.name, requireNotNull(capability.version), artifact.file)
            }
            else -> error("Android bundle needs published module/project coordinates: $component")
        }
    }
}
