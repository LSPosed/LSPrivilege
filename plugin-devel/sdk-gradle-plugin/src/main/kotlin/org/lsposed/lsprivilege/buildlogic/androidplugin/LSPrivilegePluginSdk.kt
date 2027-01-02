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
import org.jetbrains.kotlin.gradle.plugin.mpp.SharedLibrary
import org.jetbrains.kotlin.konan.target.KonanTarget
import javax.inject.Inject

abstract class LSPrivilegePluginExtension @Inject constructor(private val project: Project) {
    var authorPackage: String = ""
    var groupPackage: String = ""
    var id: String = project.name
    var versionCode: Long? = null

    val data = AndroidDataDeclaration()
    fun data(action: org.gradle.api.Action<AndroidDataDeclaration>) { action.execute(data) }
    val presentation = PluginPresentationDeclaration()
    fun presentation(action: org.gradle.api.Action<PluginPresentationDeclaration>) { action.execute(presentation) }
    val content = AndroidContentDeclaration()
    fun content(action: org.gradle.api.Action<AndroidContentDeclaration>) { action.execute(content) }
    internal abstract val sdkDirectory: DirectoryProperty
    internal abstract val compileSdk: Property<String>
    internal abstract val buildToolsVersion: Property<String>
    internal abstract val compileConfigurationName: Property<String>
    internal abstract val variant: Property<String>
    abstract val codeRoots: ListProperty<String>
    internal val nativeInputs = arrayListOf<NativeLibraryInput>()

    fun nativeLibrary(files: Any, target: KonanTarget, module: String = "main") {
        nativeInputs += project.objects.newInstance(NativeLibraryInput::class.java).also {
            it.target(target)
            it.module.set(module)
            it.files.from(files)
        }
    }

    fun nativeLibrary(binary: SharedLibrary, module: String = "main") {
        nativeLibrary(binary.linkTaskProvider.flatMap { it.outputFile }, binary.target.konanTarget, module)
    }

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

/** Reads standard KMP artifacts and publishes the single plugin description. */
class LSPrivilegePluginSdk @Inject constructor(
    private val componentFactory: org.gradle.api.component.SoftwareComponentFactory,
) : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        require(pluginManager.hasPlugin("org.jetbrains.kotlin.multiplatform")) {
            "Apply Kotlin Multiplatform before org.lsposed.lsprivilege.plugin-sdk"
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
            compilerOptions.freeCompilerArgs.add("-Xexplicit-context-arguments")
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
        val extension = extensions.create("lsprivilegePlugin", LSPrivilegePluginExtension::class.java, project)
        val publication = extensions.getByType(PublishingExtension::class.java).publications
            .named("kotlinMultiplatform", MavenPublication::class.java)
        val identityInput = providers.provider {
            fun packageName(value: String) = value.split('.').all { it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) }
            require(packageName(extension.authorPackage) && packageName(extension.groupPackage) &&
                extension.id.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")) && extension.versionCode != null) {
                "Set independent authorPackage, groupPackage, id and Long versionCode in lsprivilegePlugin"
            }
            mapOf("authorPackage" to extension.authorPackage, "groupPackage" to extension.groupPackage,
                "id" to extension.id, "versionCode" to requireNotNull(extension.versionCode))
        }
        // Standard Maven coordinates locate artifacts; they do not define runtime plugin identity.
        val coordinates = providers.provider {
            identityInput.get()
            Triple(project.group.toString(), extension.id, project.version.toString()).also {
                require(it.first != "unspecified" && it.third != "unspecified") { "Configure standard Gradle publication coordinates" }
            }
        }
        val referencePublications = arrayListOf<Triple<MavenPublication, String, org.gradle.api.provider.Provider<String>>>()
        afterEvaluate {
            val identity = coordinates.get()
            publication.get().apply {
                groupId = identity.first
                artifactId = identity.second
                version = identity.third
            }
            referencePublications.forEach { (reference, targetName, compileConfiguration) ->
                reference.groupId = identity.first
                reference.artifactId = "${identity.second}-$targetName-references"
                reference.version = identity.third
                reference.versionMapping {
                    usage(org.gradle.api.attributes.Usage.JAVA_API) { fromResolutionOf(compileConfiguration.get()) }
                }
            }
        }
        val processor = configurations.create("androidPluginProcessor") {
            isCanBeConsumed = false
            isCanBeResolved = true
            description = "SDK declaration processor used by standard KMP producers."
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
        extension.codeRoots.convention(emptyList())
        fun configureTarget(jvm: org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget?) {
            val targetName = jvm?.name ?: "android"
            val taskPrefix = "${targetName}Plugin"
            val platform = if (jvm == null) "android" else "jvm"
            val targetVariant = jvm?.let { providers.provider { it.name } } ?: extension.variant
            val compilation = jvm?.compilations?.getByName("main")
            dependencies.add("${targetName}MainCompileOnly", sdkDependency(":plugin-devel:api", "lsprivilege-plugin-api"))
            dependencies.add("${targetName}MainCompileOnly", sdkDependency(":plugin-devel:ui-api", "lsprivilege-plugin-ui-api"))
            configurations.named("ksp${targetName.replaceFirstChar(Char::uppercase)}") { extendsFrom(processor) }
            val members = configurations.create("${taskPrefix}Bundles") {
                isCanBeConsumed = false
                isCanBeResolved = true
                isTransitive = false
                description = "Explicit $platform bundle artifacts included in this release distribution."
            }
            val memberMetadata = objects.mapProperty(String::class.java, AndroidArtifactMetadata::class.java)
            members.incoming.afterResolve {
                memberMetadata.set(members.resolvedConfiguration.resolvedArtifacts.associate { artifact ->
                    artifact.id.displayName to AndroidArtifactMetadata(artifact.classifier, artifact.extension)
                })
            }
            val memberArtifacts = members.incoming.artifacts.resolvedArtifacts.map { artifacts ->
                resolvedAndroidBundles(artifacts, memberMetadata.get(), targetName)
            }
            extension.codeRoots.convention(emptyList())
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
            val compileConfigurationName = compilation?.let { providers.provider { it.compileDependencyConfigurationName } } ?: extension.compileConfigurationName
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
            val content = tasks.register("generate${targetName.replaceFirstChar(Char::uppercase)}PluginContent", AndroidContentTask::class.java) {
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
                        "variant" to targetVariant.get(),
                        "identity" to identityInput.get(),
                    ))
                })
                outputDirectory.set(layout.buildDirectory.dir("generated/$targetName-plugin-content"))
            }
            val identityModelJson = providers.provider {
                com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(identityInput.get())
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
                            "codeRoots" to ((old["codeRoots"] as List<*>).map { it as String } + module.roots).map(::canonicalAndroidCodeRoot),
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
            val environmentSources = tasks.register("generate${targetName.replaceFirstChar(Char::uppercase)}PluginEnvironment", PluginEnvironmentSourceTask::class.java) {
                authorPackage.set(providers.provider { extension.authorPackage })
                groupPackage.set(providers.provider { extension.groupPackage })
                plugin.set(coordinates.map { it.second })
                modulesJson.set(moduleModelJson)
                outputDirectory.set(layout.buildDirectory.dir("generated/$targetName-plugin-environment"))
            }
            extensions.getByType(org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension::class.java)
                .sourceSets.named("${targetName}Main") {
                    kotlin.srcDir(environmentSources.flatMap { it.outputDirectory })
                }
            val hostApiModelJson = providers.provider {
                hostApiInput(
                    configurations.getByName(compileConfigurationName.get()),
                    sdkCoordinates.getProperty("group"),
                    sdkCoordinates.getProperty("version"),
                    project.gradle.buildPath,
                )
            }
            val effectiveMinSdk = objects.property(Int::class.java)
            val bundleFile = if (jvm == null) configureAndroidLibraryProducer(
                project, extension, content, dependencyJars, platformLibraries, effectiveMinSdk,
            ) else {
                compilation!!.defaultSourceSet.resources.srcDir(content.flatMap { it.outputDirectory })
                tasks.named(jvm.artifactsTaskName, Jar::class.java).flatMap { it.archiveFile }
            }
            val references = tasks.register("${taskPrefix}References", OperationReferenceTask::class.java) {
                producer.set(bundleFile)
                modulesJson.set(moduleModelJson)
                identityJson.set(identityModelJson)
                api.set(layout.buildDirectory.file("outputs/$targetName-plugin/references/api.jar"))
                compileOnly.set(layout.buildDirectory.file("outputs/$targetName-plugin/references/compile-only.jar"))
            }
            val referenceElements = configurations.create("${taskPrefix}ReferenceElements") {
                isCanBeResolved = false
                isCanBeConsumed = true
                listOf("commonMainApi", "${targetName}MainApi", "commonMainCompileOnly", "${targetName}MainCompileOnly",
                    "commonMainImplementation", "${targetName}MainImplementation")
                    .mapNotNull { configurations.findByName(it) }.forEach { extendsFrom(it) }
                attributes {
                    attribute(org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                        objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment::class.java,
                            if (jvm == null) org.gradle.api.attributes.java.TargetJvmEnvironment.ANDROID
                            else org.gradle.api.attributes.java.TargetJvmEnvironment.STANDARD_JVM))
                    attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                        objects.named(org.gradle.api.attributes.Usage::class.java, org.gradle.api.attributes.Usage.JAVA_API))
                    attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements::class.java, LibraryElements.JAR))
                }
                outgoing.artifact(references.flatMap { it.compileOnly }) { this.extension = "jar" }
            }
            val referenceComponent = componentFactory.adhoc("${taskPrefix}References")
            components.add(referenceComponent)
            referenceComponent.addVariantsFromConfiguration(referenceElements) { mapToMavenScope("compile") }
            val referencePublication = extensions.getByType(PublishingExtension::class.java).publications
                .create("${targetName}PluginReferences", MavenPublication::class.java) {
                    from(referenceComponent)
                    artifact(references.flatMap { it.api }) { classifier = "api"; this.extension = "jar" }
                }
            referencePublications += Triple(referencePublication, targetName, compileConfigurationName)
            val android = tasks.register("${taskPrefix}Bundle", AndroidDexBundleTask::class.java) {
                group = "build"
                description = "Build the $platform plugin bundle and its unified plugin.conf description."
                jvmBundle.set(bundleFile)
                targetPlatform.set(platform)
                nativeInputs.set(providers.provider { extension.nativeInputs.filter { it.platform.get() == platform } })
                if (jvm != null) minimumJava.set(compilation!!.compileTaskProvider.flatMap {
                    (it as KotlinJvmCompile).compilerOptions.jvmTarget
                }.map { it.target.toInt() })
                dataJson.set(providers.provider { extension.data.json() })
                presentationJson.set(providers.provider { extension.presentation.json(requireNotNull(extension.versionCode)) })
                this.modulesJson.set(moduleModelJson)
                identityJson.set(identityModelJson)
                pluginDependencyCandidatesJson.set(dependencyModelJson)
                hostApiJson.set(hostApiModelJson)
                this.resolvedCompileArtifacts.from(resolvedCompileArtifacts)
                androidPluginArtifacts.from(androidBundleInputs)
                this.hostPluginApiArtifacts.from(hostPluginApiArtifacts)
                this.hostPluginUiApiArtifacts.from(hostPluginUiApiArtifacts)
                if (jvm == null) {
                compileSdk.set(extension.compileSdk)
                d8Jar.set(extension.sdkDirectory.file(extension.buildToolsVersion.map { "build-tools/$it/lib/d8.jar" }).filter { it.asFile.isFile })
                libraries.from(platformLibraries)
                classpath.from(dependencyJars)
                minSdk.set(effectiveMinSdk)
                }
                javaExecutable.set(File(System.getProperty("java.home"), "bin/java"))
                androidBundle.set(layout.buildDirectory.file(coordinates.map { (_, artifact, version) -> "outputs/$targetName-plugin/$artifact-$version-$targetName.jar" }))
            }
            if (jvm == null) {
            // KMP has no native compiler configuration. Locate an installed NDK only for LLVM inspection.
            val nativeNdk = extension.sdkDirectory.map { sdk ->
                val candidates = sdk.dir("ndk").asFile.listFiles().orEmpty().filter { it.isDirectory }
                candidates.mapNotNull { directory ->
                    val source = directory.resolve("source.properties")
                    if (!source.isFile) return@mapNotNull null
                    val revision = Properties().apply { source.inputStream().use(::load) }.getProperty("Pkg.Revision")
                        ?: return@mapNotNull null
                    Runtime.Version.parse(revision) to directory
                }.maxByOrNull { it.first }?.second?.let { sdk.dir("ndk/${it.name}") }
            }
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
            }
            publication.configure {
                artifact(android.flatMap { it.androidBundle }) { classifier = if (jvm == null) "android" else "$targetName-plugin"; this.extension = "jar" }
            }
            configurations.create("${taskPrefix}BundleElements") {
                isCanBeResolved = false
                isCanBeConsumed = true
                attributes.attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                    objects.named(org.gradle.api.attributes.Usage::class.java, "lsprivilege-$targetName-bundle"))
                outgoing.capability(coordinates.map { (group, artifact, version) -> "$group:$artifact:$version" })
                outgoing.artifact(android.flatMap { it.androidBundle }) {
                    classifier = if (jvm == null) "android" else "$targetName-plugin"
                    this.extension = "jar"
                    type = "jar"
                }
            }
            val ownArtifact = android.flatMap { it.androidBundle }.zip(coordinates) { ownFile, coordinate ->
                val (group, artifact, version) = coordinate
                AndroidBundleArtifact(group, artifact, version, "$group:$artifact:$version", targetVariant.get(), emptyMap(), ownFile.asFile, targetName)
            }
            val bundleArtifacts = ownArtifact.zip(memberArtifacts) { own, additional ->
                val all = listOf(own) + additional
                val grouped = all.groupBy { it.releaseId }
                require(grouped.values.all { values -> values.map { it.file.canonicalFile }.distinct().size == 1 }) {
                    "Different files claim the same Android bundle coordinate"
                }
                grouped.values.map { it.first() }.sortedBy { it.releaseId }
            }
            val distribution = tasks.register("${taskPrefix}Distribution", Zip::class.java) {
                dependsOn(android, members)
                from(bundleArtifacts.map { artifacts -> artifacts.map { it.file } }) {
                    eachFile {
                        path = bundleArtifacts.get().single { it.file.canonicalFile == file.canonicalFile }.path
                    }
                }
                destinationDirectory.set(layout.buildDirectory.dir("outputs/$targetName-plugin"))
                archiveFileName.set(coordinates.map { (_, artifact, version) -> "$artifact-$version-$targetName.zip" })
                isPreserveFileTimestamps = false
                isReproducibleFileOrder = true
            }
            configurations.create("${taskPrefix}DistributionElements") {
                isCanBeResolved = false
                isCanBeConsumed = true
                attributes {
                    attribute(org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE, objects.named(org.gradle.api.attributes.Category::class.java, org.gradle.api.attributes.Category.LIBRARY))
                    attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE, objects.named(org.gradle.api.attributes.Usage::class.java, "lsprivilege-distribution"))
                    attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements::class.java, "zip"))
                    attribute(org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                        objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment::class.java, if (jvm == null) org.gradle.api.attributes.java.TargetJvmEnvironment.ANDROID else org.gradle.api.attributes.java.TargetJvmEnvironment.STANDARD_JVM))
                }
                outgoing.capability(coordinates.map { (group, artifact, version) -> "$group:$artifact:$version" })
                outgoing.artifact(distribution.flatMap { it.archiveFile })
            }
            if (jvm == null) {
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
            }
            publication.configure {
                artifact(distribution.flatMap { it.archiveFile }) { classifier = targetName; this.extension = "zip" }
            }
            tasks.named("assemble") { dependsOn(distribution) }
        }
        if (pluginManager.hasPlugin("com.android.kotlin.multiplatform.library")) configureTarget(null)
        extensions.getByType(org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension::class.java)
            .targets.withType(org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget::class.java).configureEach {
                configureTarget(this)
            }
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
