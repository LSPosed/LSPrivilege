package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.gradle.BundleTaskExtension
import com.google.devtools.ksp.gradle.KspExtension
import java.io.File
import java.util.Properties
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.bundling.Jar
import javax.inject.Inject

abstract class AndroidPluginExtension @Inject constructor() {
    abstract val sdkDirectory: DirectoryProperty
    abstract val compileSdk: Property<String>
    abstract val buildToolsVersion: Property<String>
    abstract val minSdk: Property<Int>
    abstract val exportedPackages: ListProperty<String>
    abstract val symbolicName: Property<String>
}

/** Independent standard-bundle producer. No legacy manifest or package task participates. */
class LSPrivilegeAndroidPlugin : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        pluginManager.apply("com.google.devtools.ksp")
        pluginManager.apply("biz.aQute.bnd.builder")
        val extension = extensions.create("androidPlugin", AndroidPluginExtension::class.java)
        extension.minSdk.convention(31)
        extension.exportedPackages.convention(emptyList())
        extension.symbolicName.convention(providers.provider {
            require(group.toString().isNotBlank() && group.toString() != "unspecified") { "Android bundle requires a project group" }
            "$group.$name"
        })
        extension.sdkDirectory.convention(layout.dir(providers.provider { findSdk(rootProject.projectDir) }))
        val processor = configurations.create("androidPluginProcessor") {
            isCanBeConsumed = false
            isCanBeResolved = true
            description = "SDK declaration processor used by the standard Android plugin producer."
        }
        rootProject.findProject(":plugin-devel:operation-ksp")?.let {
            dependencies.add(processor.name, dependencies.project(mapOf("path" to it.path)))
        }
        configurations.named("ksp") { extendsFrom(processor) }
        extensions.configure(KspExtension::class.java) { arg("lsprivilege.generation", "ds") }
        // D8 consumes dependency artifacts, not Java's compile-time classes-directory
        // secondary variant (whose Java output may legitimately be NO-SOURCE).
        val dependencyJars = configurations.named("compileClasspath").map { configuration ->
            configuration.incoming.artifactView {
                attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                    objects.named(LibraryElements::class.java, LibraryElements.JAR))
            }.files
        }
        val bundle = tasks.named("jar", Jar::class.java) {
            extensions.getByType(BundleTaskExtension::class.java).bnd(providers.provider {
                require(version.toString() != "unspecified") { "Android bundle requires a standard project version" }
                buildString {
                    appendLine("Bundle-SymbolicName: ${extension.symbolicName.get()}")
                    appendLine("Bundle-Version: $version")
                    appendLine("Export-Package: ${extension.exportedPackages.get().joinToString(",")}")
                    appendLine("Service-Component: ${'$'}{findpath;OSGI-INF/lsprivilege/[^/]+[.]xml}")
                    appendLine("-sdk-ds-requirement: osgi.extender;filter:=\"(&(osgi.extender=osgi.component)(version>=1.4.0)(!(version>=2.0.0)))\"")
                    appendLine("Require-Capability: ${'$'}{if;${'$'}{findpath;OSGI-INF/lsprivilege/[^/]+[.]xml};${'$'}{-sdk-ds-requirement}}")
                }
            })
        }
        val android = tasks.register("androidPluginBundle", AndroidDexBundleTask::class.java) {
            group = "build"
            description = "Convert this standard bnd bundle to an Android DEX bundle."
            jvmBundle.set(bundle.flatMap { it.archiveFile })
            d8Jar.set(extension.sdkDirectory.file(extension.buildToolsVersion.map { "build-tools/$it/lib/d8.jar" }))
            androidJar.set(extension.sdkDirectory.file(extension.compileSdk.map { "platforms/android-$it/android.jar" }))
            classpath.from(dependencyJars)
            minSdk.set(extension.minSdk)
            javaExecutable.set(File(System.getProperty("java.home"), "bin/java"))
            androidBundle.set(layout.buildDirectory.file(providers.provider { "outputs/android-plugin/${project.name}-${project.version}-android.jar" }))
        }
        configurations.create("androidPluginBundleElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            outgoing.artifact(android.flatMap { it.androidBundle })
        }
        tasks.named("assemble") { dependsOn(android) }
    }

    private fun findSdk(root: File): File {
        val local = root.resolve("local.properties").takeIf(File::isFile)?.let {
            Properties().apply { it.inputStream().use(::load) }.getProperty("sdk.dir")
        }
        return sequenceOf(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT"), local)
            .filterNotNull().map(::File).firstOrNull(File::isDirectory)
            ?: error("Set androidPlugin.sdkDirectory, ANDROID_HOME, ANDROID_SDK_ROOT or sdk.dir")
    }
}
