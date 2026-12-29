package org.lsposed.lsprivilege.buildlogic.androidplugin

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
    abstract val codeRoots: ListProperty<String>
    internal val modules = linkedMapOf<String, AndroidPluginModule>()

    fun codeRoot(path: String) { codeRoots.add(canonicalAndroidCodeRoot(path)) }
    fun codeRoots(vararg paths: String) { codeRoots.addAll(paths.map(::canonicalAndroidCodeRoot)) }
    fun module(id: String, action: org.gradle.api.Action<AndroidPluginModule>) {
        require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*"))) { "Invalid Android plugin module id: $id" }
        require(id !in modules) { "Repeated Android plugin module id: $id" }
        modules[id] = AndroidPluginModule(id).also(action::execute)
    }
}

open class AndroidPluginModule internal constructor(val id: String) {
    internal val roots = arrayListOf<String>()
    internal val contentIds = linkedSetOf<String>()
    internal val nativePaths = linkedSetOf<String>()

    fun codeRoot(path: String) { roots += canonicalAndroidCodeRoot(path) }
    fun codeRoots(vararg paths: String) { roots += paths.map(::canonicalAndroidCodeRoot) }
    fun content(id: String) {
        require(id.isNotBlank()) { "Module content id must not be blank" }
        require(contentIds.add(id)) { "Repeated content id in module $id" }
    }
    fun nativeLibrary(path: String) {
        require(path.isNotBlank()) { "Module native path must not be blank" }
        require(nativePaths.add(path)) { "Repeated native path in module $id" }
    }
}

/** The single SDK producer accepts JVM and AGP library inputs and emits standard Android bundles. */
class LSPrivilegePluginSdk : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        // Keep the JVM and AGP adapters on one producer so declarations and publication share the same contract.
        val androidLibrary = pluginManager.hasPlugin("com.android.library")
        if (!androidLibrary) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")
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
            description = "Explicit Android bundle artifacts included in this release distribution."
        }
        val memberMetadata = objects.mapProperty(String::class.java, AndroidArtifactMetadata::class.java)
        members.incoming.afterResolve {
            memberMetadata.set(members.resolvedConfiguration.resolvedArtifacts.associate { artifact ->
                artifact.id.displayName to AndroidArtifactMetadata(artifact.classifier, artifact.extension)
            })
        }
        val memberArtifacts = members.incoming.artifacts.resolvedArtifacts.map { artifacts ->
            resolvedAndroidBundles(artifacts, memberMetadata.get())
        }
        val extension = extensions.create("androidPlugin", AndroidPluginExtension::class.java)
        extension.variant.convention("release")
        extension.ndkVersion.convention("30.0.16248370")
        if (!androidLibrary) {
            extension.minSdk.convention(31)
            extension.compileSdk.convention("37.2")
            extension.buildToolsVersion.convention("37.0.0")
        }
        extension.codeRoots.convention(emptyList())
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
        val resolvedCompileArtifacts = objects.fileCollection()
        val hostPluginApiArtifacts = objects.fileCollection()
        val hostPluginUiApiArtifacts = objects.fileCollection()
        val androidBundleInputs = members.incoming.artifactView {
            attributes.attribute(org.gradle.api.artifacts.type.ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE,
                org.gradle.api.artifacts.type.ArtifactTypeDefinition.JAR_TYPE)
        }.files
        val platformLibraries = objects.fileCollection()
        val compileConfigurationName = if (androidLibrary) {
            extension.variant.map { "${it}CompileClasspath" }
        } else providers.provider { "compileClasspath" }
        resolvedCompileArtifacts.from(compileConfigurationName.map { name ->
            compileArtifactFiles(configurations.getByName(name))
        })
        hostPluginApiArtifacts.from(compileConfigurationName.map { name ->
            hostApiArtifactFiles(configurations.getByName(name), "plugin-api",
                sdkCoordinates.getProperty("group"), sdkCoordinates.getProperty("version"), project.gradle.buildPath)
        })
        hostPluginUiApiArtifacts.from(compileConfigurationName.map { name ->
            hostApiArtifactFiles(configurations.getByName(name), "plugin-ui-api",
                sdkCoordinates.getProperty("group"), sdkCoordinates.getProperty("version"), project.gradle.buildPath)
        })
        if (!androidLibrary) dependencyJars.from(configurations.named("compileClasspath").map { configuration ->
            configuration.incoming.artifactView {
                attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                    objects.named(LibraryElements::class.java, LibraryElements.JAR))
            }.files
        })
        val content = tasks.register("generateAndroidPluginContent", AndroidContentTask::class.java) {
            filesJson.set(providers.provider { extension.content.files.map { com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(it) } })
            localizationJson.set(providers.provider { extension.content.localization.map { com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(it) } })
            producerMetadataJson.set(providers.provider {
                val (group, artifact, version) = coordinates.get()
                com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(mapOf(
                    "group" to group,
                    "artifact" to artifact,
                    "version" to version,
                    "buildPath" to project.gradle.buildPath,
                    "projectPath" to project.path,
                    "variant" to extension.variant.get(),
                ))
            })
            outputDirectory.set(layout.buildDirectory.dir("generated/android-plugin-content"))
        }
        val releaseModelJson = providers.provider {
            val (group, artifact, version) = coordinates.get()
            com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(mapOf(
                "group" to group,
                "artifact" to artifact,
                "version" to version,
                "variant" to extension.variant.get(),
            ))
        }
        val moduleModelJson = providers.provider {
            val modules = linkedMapOf<String, Map<String, Any>>()
            modules["main"] = mapOf(
                "id" to "main",
                "codeRoots" to extension.codeRoots.get().map(::canonicalAndroidCodeRoot),
                "codeRootsExplicit" to extension.codeRoots.get().isNotEmpty(),
                "contentIds" to emptyList<String>(),
                "nativePaths" to emptyList<String>(),
            )
            extension.modules.forEach { (id, module) ->
                val old = modules[id]
                if (old == null) {
                    modules[id] = mapOf(
                        "id" to id,
                        "codeRoots" to module.roots.map(::canonicalAndroidCodeRoot),
                        "codeRootsExplicit" to module.roots.isNotEmpty(),
                        "contentIds" to module.contentIds,
                        "nativePaths" to module.nativePaths,
                    )
                } else {
                    modules[id] = old + mapOf(
                        "codeRoots" to (old["codeRoots"] as List<String> + module.roots).map(::canonicalAndroidCodeRoot),
                        "codeRootsExplicit" to ((old["codeRootsExplicit"] as Boolean) || module.roots.isNotEmpty()),
                        "contentIds" to module.contentIds.toList(),
                        "nativePaths" to module.nativePaths.toList(),
                    )
                }
            }
            com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(modules.values.toList())
        }
        val dependencyModelJson = providers.provider {
            pluginDependencyCandidates(
                configurations.getByName(compileConfigurationName.get()),
                members,
            )
        }
        val hostApiModelJson = providers.provider {
            hostApiInput(
                configurations.getByName(compileConfigurationName.get()),
                sdkCoordinates.getProperty("group"),
                sdkCoordinates.getProperty("version"),
                project.gradle.buildPath,
            )
        }
        val bundleFile = if (androidLibrary) {
            configureAndroidLibraryProducer(project, extension, publication, content, dependencyJars, platformLibraries)
        } else tasks.named("jar", Jar::class.java) {
            from(content.flatMap { it.outputDirectory })
        }.flatMap { it.archiveFile }
        val android = tasks.register("androidPluginBundle", AndroidDexBundleTask::class.java) {
            group = "build"
            description = "Build the Android plugin bundle and its unified plugin.conf description."
            jvmBundle.set(bundleFile)
            dataJson.set(providers.provider { extension.data.json() })
            this.modulesJson.set(moduleModelJson)
            releaseJson.set(releaseModelJson)
            pluginDependencyCandidatesJson.set(dependencyModelJson)
            hostApiJson.set(hostApiModelJson)
            this.resolvedCompileArtifacts.from(resolvedCompileArtifacts)
            androidPluginArtifacts.from(androidBundleInputs)
            this.hostPluginApiArtifacts.from(hostPluginApiArtifacts)
            this.hostPluginUiApiArtifacts.from(hostPluginUiApiArtifacts)
            compileSdk.set(extension.compileSdk)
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
        val ownArtifact = android.flatMap { it.androidBundle }.zip(coordinates) { ownFile, coordinate ->
            val (group, artifact, version) = coordinate
            AndroidBundleArtifact(group, artifact, version, "$group:$artifact:$version", extension.variant.get(), emptyMap(), ownFile.asFile)
        }
        val bundleArtifacts = ownArtifact.zip(memberArtifacts) { own, additional ->
            val all = listOf(own) + additional
            val grouped = all.groupBy { it.releaseId }
            require(grouped.values.all { values -> values.map { it.file.canonicalFile }.distinct().size == 1 }) {
                "Different files claim the same Android bundle coordinate"
            }
            grouped.values.map { it.first() }.sortedBy { it.releaseId }
        }
        val distribution = tasks.register("androidPluginDistribution", Zip::class.java) {
            dependsOn(android, members)
            from(bundleArtifacts.map { artifacts -> artifacts.map { it.file } }) {
                eachFile {
                    path = bundleArtifacts.get().single { it.file.canonicalFile == file.canonicalFile }.path
                }
            }
            destinationDirectory.set(layout.buildDirectory.dir("outputs/android-plugin"))
            archiveFileName.set(coordinates.map { (_, artifact, version) -> "$artifact-$version-android.zip" })
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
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
        val remote = tasks.register("androidPluginRemoteRepository", AndroidPluginRemoteRepositoryTask::class.java) {
            distributionFile.set(distribution.flatMap { it.archiveFile })
            distributionPath.set(distribution.flatMap { it.archiveFileName }.map { "packages/$it" })
            repositoryName.set(coordinates.map { it.second })
            generation.set(providers.gradleProperty("pluginRepositoryGeneration").map(String::toLong))
            issuedAtEpochMillis.set(providers.gradleProperty("pluginRepositoryIssuedAt").map(String::toLong)
                .orElse(providers.provider { System.currentTimeMillis() }))
            expiresAtEpochMillis.set(providers.gradleProperty("pluginRepositoryExpiresAt").map(String::toLong)
                .orElse(issuedAtEpochMillis.map { it + 24L * 60 * 60 * 1000 }))
            outputDirectory.set(layout.buildDirectory.dir("outputs/android-plugin-repository"))
        }
        tasks.register("signAndroidPluginRepository", AndroidPluginRepositorySigningTask::class.java) {
            repositoryDirectory.set(remote.flatMap { it.outputDirectory })
            signedRepository.set(layout.buildDirectory.dir("outputs/android-plugin/signed-repository"))
            keyId.set(providers.gradleProperty("pluginRepositoryKeyId"))
            privateKeyFile.set(layout.projectDirectory.file(providers.gradleProperty("pluginRepositoryPrivateKey")))
        }
        configurations.create("androidPluginRemoteRepositoryElements") {
            isCanBeResolved = false
            isCanBeConsumed = true
            outgoing.artifact(remote.flatMap { it.outputDirectory })
        }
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
