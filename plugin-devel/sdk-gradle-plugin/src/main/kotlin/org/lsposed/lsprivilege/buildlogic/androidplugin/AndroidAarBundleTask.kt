package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class AndroidAarBundleTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val aar: RegularFileProperty
    @get:Input abstract val configuredMinSdk: Property<Int>
    @get:Input abstract val minimumVariantSdk: Property<Int>
    @get:OutputFile abstract val jvmBundle: RegularFileProperty

    @TaskAction fun buildBundle() {
        require(configuredMinSdk.get() >= minimumVariantSdk.get()) {
            "androidPlugin.minSdk is below the selected AGP variant"
        }
        val entries = linkedMapOf<String, ByteArray>()
        ZipFile(aar.get().asFile).use { archive ->
            archive.getEntry("classes.jar")?.let { classesJar ->
                readAndroidArchive(archive.getInputStream(classesJar).use { it.readBytes() })
                    .filterKeys { it != "META-INF/MANIFEST.MF" }
                    .forEach { (path, bytes) ->
                        check(entries.put(path, bytes) == null) { "AAR classes.jar repeats entry $path" }
                    }
            }
            archive.entries().asSequence().filter { !it.isDirectory && it.name != "classes.jar" }.forEach { entry ->
                val path = entry.name
                require(!path.startsWith('/') && path.split('/').none { it.isEmpty() || it == ".." }) {
                    "Invalid AAR entry $path"
                }
                val bytes = archive.getInputStream(entry).use { it.readBytes() }
                check(entries.put(path, bytes) == null) { "AAR entry conflicts with classes.jar content: $path" }
            }
        }
        val output = jvmBundle.get().asFile
        output.parentFile.mkdirs()
        output.writeBytes(writeAndroidArchive(entries))
    }
}
