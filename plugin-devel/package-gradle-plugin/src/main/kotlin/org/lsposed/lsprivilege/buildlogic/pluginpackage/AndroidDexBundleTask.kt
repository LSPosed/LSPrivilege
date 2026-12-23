package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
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
        val work = temporaryDir.resolve("roots")
        check(!work.exists() || work.deleteRecursively()) { "Cannot clear previous D8 roots: $work" }
        check(work.mkdirs()) { "Cannot create D8 roots: $work" }
        val entries = readAndroidArchive(jvmBundle.get().asFile.readBytes())
        val roots = androidCodeRoots(entries)
        val programJars = roots.mapIndexed { index, root ->
            work.resolve("program-$index.jar").apply { writeBytes(writeAndroidArchive(root.classes)) }
        }
        val libraryFiles = libraries.files + listOfNotNull(androidJar.orNull?.asFile)
        check(libraryFiles.isNotEmpty()) { "D8 requires the selected platform library inputs" }
        roots.forEachIndexed { index, root ->
            if (root.classes.isEmpty()) return@forEachIndexed
            val dexDirectory = work.resolve("dex-$index").apply { mkdirs() }
            val diagnostics = ByteArrayOutputStream()
            val args = mutableListOf(javaExecutable.get().asFile.absolutePath, "-cp", d8Jar.get().asFile.absolutePath,
                "com.android.tools.r8.D8", "--release", "--min-api", minSdk.get().toString(), "--output", dexDirectory.absolutePath)
            libraryFiles.forEach { args += listOf("--lib", it.absolutePath) }
            // Other code roots describe types; only this root is a D8 program input.
            (programJars.filterIndexed { other, _ -> other != index } + classpath.files).forEach {
                args += listOf("--classpath", it.absolutePath)
            }
            args += programJars[index].absolutePath
            val result = exec.exec {
                commandLine(args)
                standardOutput = diagnostics
                errorOutput = diagnostics
                isIgnoreExitValue = true
            }
            check(result.exitValue == 0) { "D8 failed for ${jvmBundle.get().asFile.name} root '${root.path}':\n$diagnostics" }
            val dex = dexDirectory.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("classes([2-9]|[1-9][0-9]+)?\\.dex")) }
            check(dex.any { it.name == "classes.dex" }) { "D8 produced no classes.dex for root '${root.path}'" }
            val converted = LinkedHashMap(root.entries).apply {
                root.classes.keys.forEach(::remove)
                dex.sortedBy { it.name }.forEach { file ->
                    check(!containsKey(file.name)) { "bnd input unexpectedly contains DEX: ${root.path}/${file.name}" }
                    put(file.name, file.readBytes())
                }
            }
            if (root.prefix == null) entries[root.path] = writeAndroidArchive(converted)
            else {
                root.classes.keys.forEach { entries.remove(root.prefix + it) }
                dex.forEach { entries[root.prefix + it.name] = it.readBytes() }
            }
        }
        val temporary = temporaryDir.resolve("android-bundle.jar")
        try {
            temporary.writeBytes(writeAndroidArchive(entries))
            output.parentFile.mkdirs()
            Files.move(temporary.toPath(), output.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }
}
