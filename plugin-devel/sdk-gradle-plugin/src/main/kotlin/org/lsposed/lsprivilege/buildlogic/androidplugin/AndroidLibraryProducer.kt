package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider

/** Reads the standard KMP Android variant and feeds its AAR into the existing Android bundle chain. */
internal fun configureAndroidLibraryProducer(
    project: Project,
    extension: LSPrivilegePluginExtension,
    content: TaskProvider<AndroidContentTask>,
    dependencies: ConfigurableFileCollection,
    libraries: ConfigurableFileCollection,
    minimumSdk: org.gradle.api.provider.Property<Int>,
): Provider<RegularFile> = with(project) {
    val components = extensions.getByType(KotlinMultiplatformAndroidComponentsExtension::class.java)
    val output = objects.fileProperty()
    extension.sdkDirectory.convention(components.sdkComponents.sdkDirectory)
    components.finalizeDsl { dsl ->
        if (dsl.namespace.isNullOrBlank()) {
            dsl.namespace = "${extension.authorPackage}.plugins.${extension.groupPackage}.${extension.id}".split('.').joinToString(".") { segment ->
                segment.replace(Regex("[^A-Za-z0-9_]"), "_")
                    .let { if (it.firstOrNull()?.isDigit() == true) "_$it" else it }
            }
        }
        extension.compileSdk.convention(components.sdkComponents.bootClasspath.map { files ->
            files.single { it.asFile.name == "android.jar" }.asFile.parentFile.name.removePrefix("android-")
        })
        extension.buildToolsVersion.convention(dsl.buildToolsVersion
            .takeIf(String::isNotBlank) ?: error("The selected Android KMP target has no build tools version"))
    }
    components.onVariants(components.selector().all()) { variant ->
        if (variant.name == "androidMain") {
            extension.compileConfigurationName.set(variant.compileConfiguration.name)
            extension.variant.set(variant.name)
            extension.variant.disallowChanges()
            minimumSdk.set(variant.minSdk.apiLevel)
            minimumSdk.disallowChanges()
            variant.sources.resources?.addGeneratedSourceDirectory(content, AndroidContentTask::outputDirectory)
            afterEvaluate {
                // KSP wires Kotlin sources for KMP, but its AGP resource adapter only handles ordinary libraries.
                val ksp = tasks.named("ksp" + variant.name.replaceFirstChar(Char::uppercaseChar),
                    com.google.devtools.ksp.gradle.KspAATask::class.java)
                variant.sources.resources?.addGeneratedSourceDirectory(ksp) { it.kspConfig.resourceOutputDir }
            }
            dependencies.from(variant.compileClasspath)
            libraries.from(components.sdkComponents.bootClasspath)
            val task = tasks.register("androidPluginJvmBundle", AndroidAarBundleTask::class.java) {
                aar.set(variant.artifacts.get(SingleArtifact.AAR))
                jvmBundle.set(layout.buildDirectory.file("android-plugin/kmp/${variant.name}/bundle.jar"))
            }
            output.set(task.flatMap { it.jvmBundle })
        }
    }
    afterEvaluate {
        check(output.isPresent) {
            "The standard KMP Android variant 'androidMain' is unavailable; configure kotlin.android and its main source set"
        }
    }
    output
}
