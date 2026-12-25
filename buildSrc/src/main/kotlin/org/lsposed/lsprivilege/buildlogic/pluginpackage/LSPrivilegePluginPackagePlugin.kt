package org.lsposed.lsprivilege.buildlogic.pluginpackage

import com.fasterxml.jackson.databind.json.JsonMapper
import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.Named
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.TaskProvider
import java.io.File
import java.util.Properties
import javax.inject.Inject

abstract class LSPrivilegePluginPackageExtension @Inject constructor(
    private val project: Project,
) {
    abstract val sourceManifest: RegularFileProperty
    abstract val schemaFile: RegularFileProperty
    abstract val operationModuleId: Property<String>
    val targets: NamedDomainObjectContainer<PluginTargetSpec> = project.container(PluginTargetSpec::class.java) { name ->
        project.objects.newInstance(PluginTargetSpec::class.java, name, project)
    }

    fun targets(action: NamedDomainObjectContainer<PluginTargetSpec>.() -> Unit) = targets.action()
}

abstract class PluginTargetSpec @Inject constructor(
    private val targetName: String,
    private val project: Project,
) : Named {
    override fun getName(): String = targetName
    abstract val platform: Property<String>
    abstract val architecture: Property<String>
    abstract val minPlatform: Property<Int>
    val operationOutputs: ConfigurableFileCollection = project.objects.fileCollection()
    val artifacts: NamedDomainObjectContainer<PluginArtifactBinding> = project.container(PluginArtifactBinding::class.java) { name ->
        project.objects.newInstance(PluginArtifactBinding::class.java, name, project)
    }

    fun artifacts(action: NamedDomainObjectContainer<PluginArtifactBinding>.() -> Unit) = artifacts.action()
}

abstract class PluginArtifactBinding @Inject constructor(
    private val bindingName: String,
    private val project: Project,
) : Named {
    override fun getName(): String = bindingName
    abstract val moduleId: Property<String>
    abstract val role: Property<String>
    abstract val logicalName: Property<String>
    abstract val resourceId: Property<String>
    abstract val i18nNamespace: Property<String>
    abstract val i18nLocale: Property<String>
    val files: ConfigurableFileCollection = project.objects.fileCollection()

    fun from(vararg sources: Any) = files.from(*sources)
}

class LSPrivilegePluginPackagePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        with(project) {
        val extension = extensions.create("lsprivilegePluginPackage", LSPrivilegePluginPackageExtension::class.java, project)
        extension.schemaFile.convention(rootProject.layout.projectDirectory.file(
            "tools/engineering/openspec/changes/plugin-sdk-exact-design/schemas/plugin-package.schema.json",
        ))
        val sourcePluginCoordinate = providers.fileContents(extension.sourceManifest).asText.map { text ->
            val plugin = HoconManifestCodec.parseObject(text, "source manifest").path("plugin")
            val groupId = plugin.path("groupId").textValue()
                ?: throw org.gradle.api.GradleException("source manifest must declare plugin.groupId")
            val pluginId = plugin.path("pluginId").textValue()
                ?: throw org.gradle.api.GradleException("source manifest must declare plugin.pluginId")
            groupId to pluginId
        }
        val operationModuleId = providers.fileContents(extension.sourceManifest).asText.map { text ->
            val root = HoconManifestCodec.parseObject(text, "source manifest")
            val modules = buildList {
                root.path("main").takeIf { it.isObject }?.let(::add)
                root.path("content").takeIf { it.isArray }?.forEach(::add)
            }
            val declared = modules.mapNotNull { it.path("id").textValue() }
            val configured = extension.operationModuleId.orNull
            if (configured != null) {
                require(declared.contains(configured)) {
                    "operationModuleId '$configured' must name a module declared by the source manifest"
                }
                configured
            } else {
                if (declared.size != 1) {
                    throw org.gradle.api.GradleException(
                        "source manifest declares ${declared.size} modules; set lsprivilegePluginPackage.operationModuleId for this producer project",
                    )
                }
                declared.single()
            }
        }

        val operationProcessor = configurations.create("lsprivilegeOperationProcessor") {
            isCanBeConsumed = false
            isCanBeResolved = true
            defaultDependencies {
                rootProject.findProject(":plugin-devel:operation-ksp")?.let { processorProject ->
                    add(project.dependencies.project(mapOf("path" to processorProject.path)))
                }
            }
        }
        var kspApplied = false
        fun activateKsp() {
            if (kspApplied) return
            kspApplied = true
            pluginManager.apply("com.google.devtools.ksp")
        }
        listOf(
            "org.jetbrains.kotlin.jvm",
            "org.jetbrains.kotlin.multiplatform",
            "com.android.application",
            "com.android.library",
            "com.android.kotlin.multiplatform.library",
        ).forEach { pluginId -> pluginManager.withPlugin(pluginId) { activateKsp() } }

        gradle.projectsEvaluated {
            if (kspApplied) {
                val (groupId, pluginId) = sourcePluginCoordinate.get()
                val moduleId = operationModuleId.get()
                project.extensions.configure(KspExtension::class.java) {
                    arg("lsprivilege.groupId", groupId)
                    arg("lsprivilege.pluginId", pluginId)
                    arg("lsprivilege.moduleId", moduleId)
                }
            }
        extension.targets.forEach { target ->
            val targetName = target.name
            val capitalized = targetName.replaceFirstChar(Char::uppercase)
            val merge = tasks.register("merge${capitalized}LSPrivilegeOperationFragments", MergeOperationFragmentsTask::class.java) {
                group = "build"
                description = "Validate generated Operation facts for target $targetName."
                sourceManifestFile.set(extension.sourceManifest)
                operationFragments.from(target.operationOutputs.asFileTree.matching {
                    include("**/META-INF/lsprivilege/operations/*.json")
                })
                operationDescriptors.from(target.operationOutputs.asFileTree.matching {
                    include("**/META-INF/lsprivilege/operation-descriptors/*.json")
                })
                generatedOperationsFile.set(layout.buildDirectory.file("generated/lsprivilege/$targetName/operations.json"))
            }
            target.operationOutputs.buildDependencies.getDependencies(merge.get())
                .filterIsInstance<KspAATask>()
                .forEach { it.kspConfig.processorClasspath.from(operationProcessor) }
            val packageTask = tasks.register("package${capitalized}GlPlugin", PackageGlPluginTask::class.java) {
                group = "build"
                description = "Derive and atomically publish the $targetName .glplugin.zip from current target outputs."
                sourceManifestFile.set(extension.sourceManifest)
                schemaFile.set(extension.schemaFile)
                targetPlatform.set(target.platform)
                targetArchitecture.set(target.architecture)
                targetMinPlatform.set(target.minPlatform)
                bindingsJson.set(providers.provider {
                    val writer = JsonMapper.builder().build()
                    writer.writeValueAsString(target.artifacts.map { binding ->
                        mapOf(
                            "moduleId" to binding.moduleId.get(),
                            "role" to binding.role.get(),
                            "logicalName" to binding.logicalName.orNull,
                            "resourceId" to binding.resourceId.orNull,
                            "i18nNamespace" to binding.i18nNamespace.orNull,
                            "i18nLocale" to binding.i18nLocale.orNull,
                            "files" to binding.files.files.map { it.absolutePath },
                        )
                    })
                })
                target.artifacts.all { binding -> bindingFiles.from(binding.files); true }
                operationsFile.set(merge.flatMap(MergeOperationFragmentsTask::generatedOperationsFile))
                operationFiles.from(target.operationOutputs)
                stagingDirectory.set(layout.buildDirectory.dir("intermediates/glplugin/$targetName/staging"))
                archiveFile.set(layout.buildDirectory.file("outputs/glplugin/$targetName/${project.name}.glplugin.zip"))
            }
            if (target.platform.orNull == "ANDROID") {
                findAndroidD8Jar(rootProject.projectDir)?.let { d8Jar ->
                    packageTask.configure {
                        d8JarFile.set(d8Jar)
                        val executable = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                            "java.exe"
                        } else {
                            "java"
                        }
                        javaExecutable.set(File(System.getProperty("java.home"), "bin/$executable"))
                    }
                }
            }
            val elements = configurations.create("glPluginElements$capitalized") {
                isCanBeConsumed = true
                isCanBeResolved = false
                attributes {
                    attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, "lsprivilege-glplugin"))
                    attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, Category.DOCUMENTATION))
                    attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements::class.java, "glplugin-zip"))
                    attribute(Attribute.of("org.lsposed.lsprivilege.plugin.platform", String::class.java), target.platform.get())
                    attribute(Attribute.of("org.lsposed.lsprivilege.plugin.architecture", String::class.java), target.architecture.get())
                }
            }
            project.artifacts.add(elements.name, packageTask.flatMap(PackageGlPluginTask::archiveFile)) {
                builtBy(packageTask)
                type = "glplugin.zip"
            }
            tasks.register("verify${capitalized}GlPluginPackage") {
                group = "verification"
                dependsOn(packageTask)
            }
            packageTask.configure { dependsOn(merge) }
        }
        }
        }
    }
}

private fun findAndroidD8Jar(projectRoot: File): File? {
    val sdkFromLocalProperties = projectRoot.resolve("local.properties").takeIf(File::isFile)?.let { file ->
        runCatching { Properties().apply { file.inputStream().use(::load) }.getProperty("sdk.dir") }
            .getOrNull()?.takeIf(String::isNotBlank)?.let(::File)
    }
    val sdkRoots = sequenceOf(
        System.getenv("ANDROID_HOME"),
        System.getenv("ANDROID_SDK_ROOT"),
        sdkFromLocalProperties?.path,
    ).filterNotNull().map(::File).filter(File::isDirectory).distinctBy(File::getAbsolutePath)
    val buildTools = sdkRoots.flatMap { sdkRoot ->
        sdkRoot.resolve("build-tools").listFiles().orEmpty().asSequence().filter(File::isDirectory)
    }.sortedWith { left, right ->
        val versionOrder = compareVersions(right.name, left.name)
        if (versionOrder == 0) right.name.compareTo(left.name) else versionOrder
    }
    return buildTools.map { it.resolve("lib/d8.jar") }.firstOrNull(File::isFile)
}

private fun compareVersions(left: String, right: String): Int {
    val leftParts = left.split('.', '-', '_').map { it.toIntOrNull() ?: 0 }
    val rightParts = right.split('.', '-', '_').map { it.toIntOrNull() ?: 0 }
    repeat(maxOf(leftParts.size, rightParts.size)) { index ->
        val order = (leftParts.getOrElse(index) { 0 }).compareTo(rightParts.getOrElse(index) { 0 })
        if (order != 0) return order
    }
    return 0
}
