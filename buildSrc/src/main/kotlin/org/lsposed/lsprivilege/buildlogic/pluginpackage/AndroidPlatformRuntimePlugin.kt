package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.gradle.Index
import java.io.File
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.bundling.Zip

abstract class AndroidPlatformRuntimeExtension {
    abstract val sdkDirectory: DirectoryProperty
    abstract val compileSdk: Property<String>
    abstract val buildToolsVersion: Property<String>
    abstract val minSdk: Property<Int>
}

class AndroidPlatformRuntimePlugin : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        pluginManager.apply("base")
        val extension = extensions.create("androidPlatformRuntime", AndroidPlatformRuntimeExtension::class.java)
        extension.minSdk.convention(31)
        val support = configurations.create("androidPlatformCompileClasspath") { isCanBeConsumed = false }
        listOf(
            "org.osgi:osgi.core:8.0.0", "org.osgi:osgi.annotation:6.0.1",
            "org.osgi:org.osgi.service.component:1.5.0", "org.osgi:org.osgi.service.cm:1.6.0",
            "org.osgi:org.osgi.service.log:1.4.0", "org.osgi:org.osgi.service.metatype:1.3.0",
            "org.osgi:org.osgi.namespace.extender:1.0.1", "org.osgi:org.osgi.util.promise:1.1.0",
            "org.osgi:org.osgi.util.function:1.1.0", "org.osgi:org.osgi.service.coordinator:1.0.2",
            "org.apache.felix:org.apache.felix.gogo.runtime:1.0.0",
            "org.ops4j.base:ops4j-base-lang:1.2.3", "org.ops4j.base:ops4j-base-net:1.2.3",
            "org.codehaus.mojo:animal-sniffer-annotations:1.9",
        ).forEach { dependencies.add(support.name, it) }
        val root = layout.buildDirectory.dir("android-platform/repository")
        val stage = tasks.register("stageAndroidPlatformRuntime", Sync::class.java) { into(root) }
        fixedPlatformLibraries.forEach { library ->
            val label = if (library.artifact.endsWith(".scr")) "Scr" else "ConfigAdmin"
            val original = configurations.create("androidPlatform${label}Source") {
                isCanBeConsumed = false
                isTransitive = false
            }
            dependencies.add(original.name, library.coordinate)
            val prepared = tasks.register("prepareAndroid${label}Manifest", PlatformRuntimeManifestTask::class.java) {
                sourceCoordinate.set(library.coordinate)
                sourceJar.set(layout.file(providers.provider { original.singleFile }))
                minSdk.set(extension.minSdk)
                d8Jar.set(extension.sdkDirectory.file(extension.buildToolsVersion.map { "build-tools/$it/lib/d8.jar" }))
                androidJar.set(extension.sdkDirectory.file(extension.compileSdk.map { "platforms/android-$it/android.jar" }))
                preparedJar.set(layout.buildDirectory.file("android-platform/prepared/${library.artifact}.jar"))
            }
            val dex = tasks.register("android${label}Bundle", AndroidDexBundleTask::class.java) {
                jvmBundle.set(prepared.flatMap { it.preparedJar })
                d8Jar.set(prepared.flatMap { it.d8Jar })
                androidJar.set(prepared.flatMap { it.androidJar })
                minSdk.set(extension.minSdk)
                classpath.from(support)
                javaExecutable.set(File(System.getProperty("java.home"), "bin/java"))
                androidBundle.set(layout.buildDirectory.file("outputs/android-platform/${library.artifact}-${library.version}-android-runtime.jar"))
            }
            stage.configure {
                from(dex.flatMap { it.androidBundle }) { into("org/apache/felix/${library.artifact}/${library.version}") }
            }
            configurations.create("android${label}BundleElements") {
                isCanBeResolved = false
                isCanBeConsumed = true
                outgoing.capability("org.apache.felix:${library.artifact}:${library.version}")
                outgoing.artifact(dex.flatMap { it.androidBundle }) { classifier = "android-runtime"; this.extension = "jar" }
            }
        }
        val index = tasks.register("androidPlatformRepository", Index::class.java) {
            dependsOn(stage)
            bundles.from(fileTree(root).matching { include("**/*.jar") })
            base.set(root.map { it.asFile.toURI() })
            destinationDirectory.set(layout.buildDirectory.dir("android-platform/index"))
            indexName.set("repository.xml")
            repositoryName.set("lsprivilege-android-platform-runtime")
        }
        val distribution = tasks.register("androidPlatformDistribution", Zip::class.java) {
            dependsOn(index)
            from(stage)
            from(index.flatMap { it.indexUncompressed })
            destinationDirectory.set(layout.buildDirectory.dir("outputs/android-platform"))
            archiveFileName.set("platform-runtime-android.zip")
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
        configurations.create("androidPlatformDistributionElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            outgoing.artifact(distribution.flatMap { it.archiveFile }) { this.extension = "zip" }
        }
        tasks.named("assemble") { dependsOn(distribution) }
    }
}
