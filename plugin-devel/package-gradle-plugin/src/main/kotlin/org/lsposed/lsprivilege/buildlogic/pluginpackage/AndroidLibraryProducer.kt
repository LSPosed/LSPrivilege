package org.lsposed.lsprivilege.buildlogic.pluginpackage

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.tasks.TaskProvider

/** Input adapter only: AGP owns variant compilation/packaging; the existing standard release chain owns output. */
internal fun configureAndroidLibraryProducer(
    project: Project,
    extension: AndroidPluginExtension,
    publication: MavenPublication,
    defaults: Provider<Map<String, String>>,
    content: TaskProvider<AndroidContentTask>,
    dependencies: ConfigurableFileCollection,
    libraries: ConfigurableFileCollection,
): Provider<RegularFile> = with(project) {
    val components = extensions.getByType(LibraryAndroidComponentsExtension::class.java)
    val android = extensions.getByType(LibraryExtension::class.java)
    val output = objects.fileProperty()
    extension.sdkDirectory.convention(components.sdkComponents.sdkDirectory)
    components.finalizeDsl { dsl ->
        dsl.publishing.singleVariant(extension.variant.get())
        extension.buildToolsVersion.convention(dsl.buildToolsVersion)
    }
    components.onVariants(components.selector().all()) { variant ->
        if (variant.name == extension.variant.get()) {
            extension.minSdk.convention(variant.minSdk.apiLevel)
            variant.sources.resources?.addGeneratedSourceDirectory(content, AndroidContentTask::outputDirectory)
            dependencies.from(variant.compileClasspath)
            libraries.from(components.sdkComponents.bootClasspath)
            val task = tasks.register("androidPluginJvmBundle", AndroidAarBundleTask::class.java) {
                aar.set(variant.artifacts.get(SingleArtifact.AAR))
                bndProperties.set(defaults)
                minimumVariantSdk.set(variant.minSdk.apiLevel)
                classpath.from(variant.compileClasspath, components.sdkComponents.bootClasspath)
                val authorBnd = layout.projectDirectory.file("bnd.bnd")
                if (authorBnd.asFile.isFile) bndFile.set(authorBnd)
                jvmBundle.set(layout.buildDirectory.file("android-plugin/agp/${variant.name}/bundle.jar"))
                // Author bnd includes can read further files. Do not cache an unqualified input closure.
                outputs.upToDateWhen { false }
            }
            output.set(task.flatMap { it.jvmBundle })
            publication.artifact(output) { classifier = "jvm"; this.extension = "jar" }
        }
    }
    // AGP creates its normal publication component after variant configuration.
    afterEvaluate {
        val selected = extension.variant.get()
        publication.from(this.components.findByName(selected)
            ?: error("Android variant '$selected' is unavailable; select its complete variant name in androidPlugin.variant"))
        check(output.isPresent) { "No AAR selected for androidPlugin.variant '$selected'" }
    }
    output
}
