package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

abstract class AndroidDexBundleTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val jvmBundle: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val d8Jar: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val androidJar: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val javaExecutable: RegularFileProperty
    @get:Classpath abstract val libraries: ConfigurableFileCollection
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    @get:Input abstract val minSdk: Property<Int>
    @get:OutputFile abstract val androidBundle: RegularFileProperty

    @TaskAction fun convert() {
        val output = androidBundle.get().asFile
        Files.deleteIfExists(output.toPath())
        val dexDirectory = temporaryDir.resolve("dex")
        dexDirectory.deleteRecursively()
        dexDirectory.mkdirs()
        val diagnostics = ByteArrayOutputStream()
        val args = mutableListOf(javaExecutable.get().asFile.absolutePath, "-cp", d8Jar.get().asFile.absolutePath,
            "com.android.tools.r8.D8", "--release", "--min-api", minSdk.get().toString(), "--output", dexDirectory.absolutePath)
        val libraryFiles = libraries.files + listOfNotNull(androidJar.orNull?.asFile)
        check(libraryFiles.isNotEmpty()) { "D8 requires the selected platform library inputs" }
        libraryFiles.forEach { args += listOf("--lib", it.absolutePath) }
        classpath.files.forEach { args += listOf("--classpath", it.absolutePath) }
        args += jvmBundle.get().asFile.absolutePath
        val result = exec.exec {
            commandLine(args)
            standardOutput = diagnostics
            errorOutput = diagnostics
            isIgnoreExitValue = true
        }
        check(result.exitValue == 0) { "D8 failed for ${jvmBundle.get().asFile.name}:\n$diagnostics" }
        val dex = dexDirectory.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("classes([2-9]|[1-9][0-9]+)?\\.dex")) }
        val hasClasses = ZipFile(jvmBundle.get().asFile).use { source ->
            source.entries().asSequence().any { !it.isDirectory && it.name.endsWith(".class") }
        }
        check(!hasClasses || dex.any { it.name == "classes.dex" }) { "D8 produced no classes.dex for ${jvmBundle.get().asFile.name}" }
        val temporary = temporaryDir.resolve("android-bundle.jar")
        try {
            ZipOutputStream(temporary.outputStream()).use { target ->
                ZipFile(jvmBundle.get().asFile).use { source ->
                    source.entries().asSequence().filterNot { it.isDirectory || it.name.endsWith(".class") }.forEach { entry ->
                        check(!entry.name.matches(Regex("classes([0-9]+)?\\.dex"))) { "bnd input unexpectedly contains DEX: ${entry.name}" }
                        target.putNextEntry(ZipEntry(entry.name).apply { time = 0 })
                        source.getInputStream(entry).use { it.copyTo(target) }
                        target.closeEntry()
                    }
                }
                dex.sortedBy { it.name }.forEach { file ->
                    target.putNextEntry(ZipEntry(file.name).apply { time = 0 })
                    file.inputStream().use { it.copyTo(target) }
                    target.closeEntry()
                }
            }
            output.parentFile.mkdirs()
            Files.move(temporary.toPath(), output.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }
}
