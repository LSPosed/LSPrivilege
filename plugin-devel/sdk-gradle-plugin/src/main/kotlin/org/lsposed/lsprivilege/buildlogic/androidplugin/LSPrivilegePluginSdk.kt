package org.lsposed.lsprivilege.buildlogic.androidplugin

import aQute.bnd.gradle.BundleTaskExtension
import aQute.bnd.gradle.Index
import java.io.File
import java.util.Properties
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.bundling.Zip
import org.gradle.api.tasks.Sync
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import javax.inject.Inject

abstract class AndroidPluginExtension @Inject constructor() {
    val data = AndroidDataDeclaration()
    fun data(action: org.gradle.api.Action<AndroidDataDeclaration>) { action.execute(data) }
    val content = AndroidContentDeclaration()
    fun content(action: org.gradle.api.Action<AndroidContentDeclaration>) { action.execute(content) }
    abstract val sdkDirectory: DirectoryProperty
    abstract val compileSdk: Property<String>
    abstract val buildToolsVersion: Property<String>
    abstract val ndkVersion: Property<String>
    abstract val variant: Property<String>
    abstract val minSdk: Property<Int>
    abstract val exportedPackages: ListProperty<String>
    abstract val symbolicName: Property<String>
}

/** The single SDK producer accepts JVM and AGP library inputs and emits standard Android bundles. */
class LSPrivilegePluginSdk : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        // Keep the JVM and AGP adapters on one producer so declarations and publication share the same contract.
        val androidLibrary = pluginManager.hasPlugin("com.android.library")
        if (!androidLibrary) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")
            pluginManager.apply("biz.aQute.bnd.builder")
        }
        pluginManager.apply("com.google.devtools.ksp")
        pluginManager.apply("maven-publish")
        val factoryCompilerPluginSources = factoryCompilerPluginSources()
        val factoryCompilerPluginPath = layout.buildDirectory.file(
            "generated/lsprivilege/compiler-plugin/lsprivilege-default-factory-compiler-plugin.jar",
        )
        val factoryCompilerPlugin = tasks.register("packageLSPrivilegeFactoryCompilerPlugin", Jar::class.java) {
            archiveBaseName.set("lsprivilege-default-factory-compiler-plugin")
            archiveVersion.set("")
            destinationDirectory.set(layout.buildDirectory.dir("generated/lsprivilege/compiler-plugin"))
            from(factoryCompilerPluginSources)
            include("org/lsposed/lsprivilege/buildlogic/factory/**")
            include("META-INF/services/org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar")
        }
        tasks.withType(KotlinJvmCompile::class.java).configureEach {
            compilerOptions.freeCompilerArgs.addAll("-Xcontext-parameters", "-Xexplicit-context-arguments")
            dependsOn(factoryCompilerPlugin)
            inputs.file(factoryCompilerPluginPath).withPropertyName("lsprivilegeFactoryCompilerPlugin")
                .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.NONE)
            compilerOptions.freeCompilerArgs.add(factoryCompilerPluginPath.map { "-Xplugin=${it.asFile.absolutePath}" })
        }
        providers.gradleProperty("pluginSdkPublishRepository").orNull?.let { destination ->
            extensions.getByType(PublishingExtension::class.java).repositories.maven {
                name = "pluginSdkRepository"
                url = uri(destination)
            }
        }
        val publication = extensions.getByType(PublishingExtension::class.java).publications.create("androidPlugin", MavenPublication::class.java) {
            if (!androidLibrary) from(components.getByName("java"))
        }
        val coordinates = providers.provider {
            require(publication.groupId.isNotBlank() && publication.groupId != "unspecified" && publication.version != "unspecified") {
                "Android publication needs groupId/version"
            }
            Triple(publication.groupId, publication.artifactId, publication.version)
        }
        val members = configurations.create("androidPluginBundles") {
            isCanBeConsumed = false
            isCanBeResolved = true
            isTransitive = false
            description = "Explicit additional Android bundles owned by this Feature; separate from compile dependencies."
        }
        val extension = extensions.create("androidPlugin", AndroidPluginExtension::class.java)
        extension.variant.convention("release")
        extension.ndkVersion.convention("30.0.16248370")
        if (!androidLibrary) {
            extension.minSdk.convention(31)
            extension.compileSdk.convention("37.2")
            extension.buildToolsVersion.convention("37.0.0")
        }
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
        val sdkCoordinates = Properties().apply {
            requireNotNull(LSPrivilegePluginSdk::class.java.getResourceAsStream("/META-INF/lsprivilege-sdk.properties")) {
                "SDK publication coordinates are missing"
            }.use(::load)
        }
        fun sdkDependency(projectPath: String, artifact: String): Any =
            rootProject.findProject(projectPath)?.let { dependencies.project(mapOf("path" to it.path)) }
                ?: "${sdkCoordinates.getProperty("group")}:$artifact:${sdkCoordinates.getProperty("version")}".also {
                    require(sdkCoordinates.getProperty("version") != "unspecified") { "External SDK must have a published version" }
                }
        dependencies.add(processor.name, sdkDependency(":plugin-devel:operation-ksp", "lsprivilege-operation-ksp"))
        dependencies.add("compileOnly", sdkDependency(":plugin-devel:api", "lsprivilege-plugin-api"))
        configurations.named("ksp") { extendsFrom(processor) }
        // D8 consumes dependency artifacts, not Java's compile-time classes-directory
        // secondary variant (whose Java output may legitimately be NO-SOURCE).
        val dependencyJars = objects.fileCollection()
        val platformLibraries = objects.fileCollection()
        if (!androidLibrary) dependencyJars.from(configurations.named("compileClasspath").map { configuration ->
            configuration.incoming.artifactView {
                attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                    objects.named(LibraryElements::class.java, LibraryElements.JAR))
            }.files
        })
        val content = tasks.register("generateAndroidPluginContent", AndroidContentTask::class.java) {
            filesJson.set(providers.provider { extension.content.files.map { com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(it) } })
            localizationJson.set(providers.provider { extension.content.localization.map { com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(it) } })
            outputDirectory.set(layout.buildDirectory.dir("generated/android-plugin-content"))
        }
        val defaults = providers.provider {
            mapOf(
                "Bundle-SymbolicName" to extension.symbolicName.get(),
                "Bundle-Version" to coordinates.get().third,
                "Export-Package" to extension.exportedPackages.get().joinToString(","),
                "-sdk-android-min" to extension.minSdk.get().toString(),
            )
        }
        val bundleFile = if (androidLibrary) {
            configureAndroidLibraryProducer(project, extension, publication, defaults, content, dependencyJars, platformLibraries)
        } else tasks.named("jar", Jar::class.java) {
            from(content.flatMap { it.outputDirectory })
            extensions.getByType(BundleTaskExtension::class.java).properties.putAll(defaults.map { properties ->
                val toolPath = File(AndroidBundleRequirements::class.java.protectionDomain.codeSource.location.toURI()).absolutePath
                properties + ("-plugin.sdk" to "${AndroidBundleRequirements::class.java.name};path:=\"$toolPath\"")
            })
        }.flatMap { it.archiveFile }
        val android = tasks.register("androidPluginBundle", AndroidDexBundleTask::class.java) {
            group = "build"
            description = "Convert this standard bnd bundle to an Android DEX bundle."
            jvmBundle.set(bundleFile)
            dataJson.set(providers.provider { extension.data.json() })
            d8Jar.set(extension.sdkDirectory.file(extension.buildToolsVersion.map { "build-tools/$it/lib/d8.jar" }).filter { it.asFile.isFile })
            if (!androidLibrary) androidJar.set(extension.sdkDirectory.file(extension.compileSdk.map { "platforms/android-$it/android.jar" }).filter { it.asFile.isFile })
            libraries.from(platformLibraries)
            classpath.from(dependencyJars)
            minSdk.set(extension.minSdk)
            javaExecutable.set(File(System.getProperty("java.home"), "bin/java"))
            androidBundle.set(layout.buildDirectory.file(coordinates.map { (_, artifact, version) -> "outputs/android-plugin/$artifact-$version-android.jar" }))
        }
        val nativeNdk = if (androidLibrary) {
            extensions.getByType(com.android.build.api.variant.LibraryAndroidComponentsExtension::class.java).sdkComponents.ndkDirectory
        } else extension.sdkDirectory.dir(extension.ndkVersion.map { "ndk/$it" })
        tasks.withType(AndroidDexBundleTask::class.java).configureEach {
            // Discover installed tools independently of bundle contents: task graph and
            // configuration-cache calculation precede the producing archive task.
            val prebuilt = nativeNdk.map { ndk ->
                val roots = ndk.asFile.resolve("toolchains/llvm/prebuilt").listFiles().orEmpty().filter {
                    it.resolve("bin/llvm-readobj").isFile || it.resolve("bin/llvm-readobj.exe").isFile
                }
                check(roots.size <= 1) { "Expected one LLVM toolchain in selected NDK: ${ndk.asFile}" }
                roots.map { ndk.dir(it.relativeTo(ndk.asFile).path) }
            }
            nativeInspector.set(prebuilt.map<org.gradle.api.file.RegularFile> { roots ->
                roots.singleOrNull()?.let { root ->
                    root.file(if (root.file("bin/llvm-readobj").asFile.isFile) "bin/llvm-readobj" else "bin/llvm-readobj.exe")
                }
            })
            nativePlatformLibraries.set(prebuilt.zip(minSdk) { roots, api ->
                val root = roots.singleOrNull() ?: return@zip emptyMap<String, List<String>>()
                mapOf("arm64-v8a" to "aarch64-linux-android", "armeabi-v7a" to "arm-linux-androideabi",
                    "x86" to "i686-linux-android", "x86_64" to "x86_64-linux-android").mapValues { (_, triple) ->
                    root.dir("sysroot/usr/lib/$triple/$api").asFile.listFiles().orEmpty()
                        .filter { it.isFile && it.name.endsWith(".so") }.map { it.name }.sorted()
                }
            }.orElse(emptyMap()))
        }
        val publishedAndroid = publication.artifact(android.flatMap { it.androidBundle }) { classifier = "android"; this.extension = "jar" }
        configurations.create("androidPluginBundleElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            attributes.attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                objects.named(org.gradle.api.attributes.Usage::class.java, "lsprivilege-android-bundle"))
            outgoing.capability(coordinates.map { (group, artifact, version) -> "$group:$artifact:$version" })
            outgoing.artifact(android.flatMap { it.androidBundle }) {
                classifier = publishedAndroid.classifier
                this.extension = publishedAndroid.extension
                type = publishedAndroid.extension
            }
        }
        // Classifier/extension are only exposed by Gradle's legacy artifact API. Snapshot
        // these facts when resolution completes, keeping Configuration out of task providers.
        val memberMetadata = objects.mapProperty(String::class.java, AndroidArtifactMetadata::class.java)
        members.incoming.afterResolve {
            memberMetadata.set(members.resolvedConfiguration.resolvedArtifacts.associate { artifact ->
                artifact.id.displayName to AndroidArtifactMetadata(artifact.classifier, artifact.extension)
            })
        }
        val memberArtifacts = members.incoming.artifacts.resolvedArtifacts.map { artifacts ->
            resolvedAndroidBundles(artifacts, memberMetadata.get())
        }
        val ownArtifact = android.flatMap { it.androidBundle }.zip(coordinates) { ownFile, coordinate ->
            val (group, artifact, version) = coordinate
            AndroidBundleArtifact(group, artifact, version, ownFile.asFile)
        }
        val bundleArtifacts = ownArtifact.zip(memberArtifacts) { own, additional ->
            val all = listOf(own) + additional
            val grouped = all.groupBy { it.featureId }
            require(grouped.values.all { values -> values.map { it.file.canonicalFile }.distinct().size == 1 }) {
                "Different files claim the same Android bundle coordinate"
            }
            grouped.values.map { it.first() }.sortedBy { it.featureId }
        }
        val releaseDirectory = layout.buildDirectory.dir("android-plugin/repository")
        val mavenPath = coordinates.map { (group, artifact, version) -> "${group.replace('.', '/')}/$artifact/$version" }
        val feature = tasks.register("androidPluginFeature", AndroidPluginFeatureTask::class.java) {
            dependsOn(android, members)
            groupId.set(coordinates.map { it.first })
            artifactId.set(coordinates.map { it.second })
            artifactVersion.set(coordinates.map { it.third })
            bundles.set(bundleArtifacts.map { artifacts -> artifacts.map { AndroidFeatureBundleInput(it.featureId, it.file) } })
            featureFile.set(layout.buildDirectory.file(coordinates.map { (_, artifact, version) -> "android-plugin/feature/$artifact-$version-android.osgifeature" }))
        }
        val publish = tasks.register("stageAndroidPluginRepository", Sync::class.java) {
            dependsOn(members)
            into(releaseDirectory)
            from(bundleArtifacts.map { artifacts -> artifacts.map { it.file } }) {
                eachFile {
                    path = bundleArtifacts.get().single { it.file.canonicalFile == file.canonicalFile }.path
                }
            }
            from(feature.flatMap { it.featureFile }) { into(mavenPath) }
        }
        val index = tasks.register("androidPluginRepository", Index::class.java) {
            dependsOn(publish)
            bundles.from(fileTree(releaseDirectory).matching { include("**/*.jar") })
            destinationDirectory.set(layout.buildDirectory.dir("android-plugin/index"))
            indexName.set("repository.xml")
            repositoryName.set(coordinates.map { "${it.first}.${it.second}-android" })
            base.set(releaseDirectory.map { it.asFile.toURI() })
        }
        val distribution = tasks.register("androidPluginDistribution", Zip::class.java) {
            dependsOn(index)
            from(publish)
            from(index.flatMap { it.indexUncompressed })
            destinationDirectory.set(layout.buildDirectory.dir("outputs/android-plugin"))
            archiveFileName.set(coordinates.map { (_, artifact, version) -> "$artifact-$version-android.zip" })
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
        val remote = tasks.register("androidPluginRemoteRepository", AndroidPluginRemoteRepositoryTask::class.java) {
            dependsOn(publish)
            stagedRepository.set(releaseDirectory)
            distributionFile.set(distribution.flatMap { it.archiveFile })
            distributionPath.set(coordinates.map { (group, artifact, version) ->
                "${group.replace('.', '/')}/$artifact/$version/$artifact-$version-android.zip"
            })
            repositoryName.set(coordinates.map { "${it.first}.${it.second}-android" })
            outputDirectory.set(layout.buildDirectory.dir("outputs/android-plugin/remote-repository"))
        }
        tasks.register("signAndroidPluginRepository", AndroidPluginRepositoryFreshnessTask::class.java) {
            repositoryDirectory.set(remote.flatMap { it.outputDirectory })
            signedRepository.set(layout.buildDirectory.dir("outputs/android-plugin/signed-repository"))
        }
        configurations.create("androidPluginRemoteRepositoryElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            attributes {
                attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                    objects.named(org.gradle.api.attributes.Usage::class.java, "lsprivilege-repository"))
                attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements::class.java, "lsprivilege-repository"))
            }
            outgoing.capability(coordinates.map { (group, artifact, version) -> "$group:$artifact:$version" })
            outgoing.artifact(remote.flatMap { it.outputDirectory })
        }
        configurations.create("androidPluginFeatureElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            attributes.attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                objects.named(org.gradle.api.attributes.Usage::class.java, "lsprivilege-feature"))
            outgoing.artifact(feature.flatMap { it.featureFile })
        }
        configurations.create("androidPluginDistributionElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            attributes {
                attribute(org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE, objects.named(org.gradle.api.attributes.Category::class.java, org.gradle.api.attributes.Category.LIBRARY))
                attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE, objects.named(org.gradle.api.attributes.Usage::class.java, "lsprivilege-distribution"))
                attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements::class.java, "zip"))
                attribute(org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                    objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment::class.java, org.gradle.api.attributes.java.TargetJvmEnvironment.ANDROID))
            }
            outgoing.capability(coordinates.map { (group, artifact, version) -> "$group:$artifact:$version" })
            outgoing.artifact(distribution.flatMap { it.archiveFile })
        }
        publication.artifact(feature.flatMap { it.featureFile }) { classifier = "android"; this.extension = "osgifeature" }
        publication.artifact(distribution.flatMap { it.archiveFile }) { classifier = "android"; this.extension = "zip" }
        tasks.named("assemble") { dependsOn(distribution) }
    }

    private fun findSdk(root: File): File {
        val local = root.resolve("local.properties").takeIf(File::isFile)?.let {
            Properties().apply { it.inputStream().use(::load) }.getProperty("sdk.dir")
        }
        return sequenceOf(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT"), local)
            .filterNotNull().map(::File).firstOrNull(File::isDirectory)
            ?: error("Set androidPlugin.sdkDirectory, ANDROID_HOME, ANDROID_SDK_ROOT or sdk.dir")
    }

    private fun Project.factoryCompilerPluginSources(): Any {
        val marker = org.lsposed.lsprivilege.buildlogic.factory.FactoryPluginMarker::class.java
        val codeSource = File(marker.protectionDomain.codeSource.location.toURI())
        if (codeSource.isFile) return zipTree(codeSource)
        val servicePath = "META-INF/services/org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar"
        val service = requireNotNull(marker.classLoader.getResource(servicePath)) {
            "Default-factory compiler plugin service descriptor is missing"
        }
        val resource = File(service.toURI())
        val resourceRoot = requireNotNull(resource.parentFile?.parentFile?.parentFile) {
            "Default-factory compiler plugin resources root is unavailable"
        }
        return files(codeSource, resourceRoot)
    }
}
