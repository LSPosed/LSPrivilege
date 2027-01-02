package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.ByteArrayOutputStream
import javax.inject.Inject
import org.gradle.process.ExecOperations
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.provider.ListProperty

abstract class AndroidDexBundleTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val jvmBundle: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val d8Jar: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val androidJar: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val javaExecutable: RegularFileProperty
    @get:Classpath abstract val libraries: ConfigurableFileCollection
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    @get:Input abstract val dataJson: Property<String>
    @get:Input abstract val presentationJson: Property<String>
    @get:Input abstract val modulesJson: Property<String>
    @get:Input abstract val identityJson: Property<String>
    @get:Input abstract val pluginDependencyCandidatesJson: Property<String>
    @get:Input abstract val hostApiJson: Property<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val resolvedCompileArtifacts: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val androidPluginArtifacts: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val hostPluginApiArtifacts: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val hostPluginUiApiArtifacts: ConfigurableFileCollection
    @get:Nested abstract val nativeInputs: ListProperty<NativeLibraryInput>
    @get:Input abstract val targetPlatform: Property<String>
    @get:Input abstract val minimumJava: Property<Int>
    @get:Input abstract val compileSdk: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val nativeInspector: RegularFileProperty
    @get:Input abstract val nativePlatformLibraries: MapProperty<String, List<String>>
    @get:OutputFile abstract val androidBundle: RegularFileProperty

    init {
        nativeInputs.convention(emptyList())
        presentationJson.convention("{}")
        targetPlatform.convention("android")
        minimumJava.convention(21)
        compileSdk.convention("")
        minSdk.convention(1)
        nativePlatformLibraries.convention(emptyMap())
    }

    @TaskAction fun convert() = PluginBundleBuilder(
        inputFile = jvmBundle.get().asFile,
        outputFile = androidBundle.get().asFile,
        temporaryDir = temporaryDir,
        javaExecutable = javaExecutable.get().asFile,
        dataJson = dataJson.get(), presentationJson = presentationJson.get(), modulesJson = modulesJson.get(), identityJson = identityJson.get(),
        pluginDependencyCandidatesJson = pluginDependencyCandidatesJson.get(), hostApiJson = hostApiJson.get(),
        resolvedCompileArtifacts = resolvedCompileArtifacts.files, pluginArtifacts = androidPluginArtifacts.files,
        hostPluginApiArtifacts = hostPluginApiArtifacts.files, hostPluginUiApiArtifacts = hostPluginUiApiArtifacts.files,
        targetPlatform = targetPlatform.get(), libraries = libraries.files, classpath = classpath.files,
        nativeInputs = nativeInputs.get().map { PluginNativeInput(it.directory.get(), it.module.get(), it.files.files) },
        d8Jar = d8Jar.orNull?.asFile, androidJar = androidJar.orNull?.asFile,
        nativeInspector = nativeInspector.orNull?.asFile, nativePlatformLibraries = nativePlatformLibraries.get(),
        minimumJava = minimumJava.get(), minSdk = minSdk.get(), compileSdk = compileSdk.get(),
        runTool = { command ->
            val output = ByteArrayOutputStream()
            val errors = ByteArrayOutputStream()
            val result = exec.exec {
                commandLine(command)
                standardOutput = output
                errorOutput = errors
                isIgnoreExitValue = true
            }
            check(result.exitValue == 0) { "SDK tool failed: ${command.first()}\n$output\n$errors" }
            output.toByteArray()
        },
    ).build()
}
