package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.header.Attrs
import aQute.bnd.header.Parameters
import aQute.bnd.osgi.Builder
import aQute.bnd.osgi.EmbeddedResource
import aQute.bnd.osgi.Jar
import aQute.bnd.osgi.Processor
import java.util.Properties
import java.util.jar.Manifest
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.work.DisableCachingByDefault

/** Qualifies AAR packaging, not Android resource linking, manifest activation or native execution. */
@DisableCachingByDefault(because = "Author bnd files may include additional resources; this bounded adapter rebuilds its bnd step")
abstract class AndroidAarBundleTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val aar: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val bndFile: RegularFileProperty
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    @get:Input abstract val bndProperties: MapProperty<String, String>
    @get:Input abstract val minimumVariantSdk: Property<Int>
    @get:OutputFile abstract val jvmBundle: RegularFileProperty

    @TaskAction fun buildBundle() {
        val properties = bndProperties.get()
        require(properties.getValue("-sdk-android-min").toInt() >= minimumVariantSdk.get()) { "androidPlugin.minSdk is below the selected AGP variant" }
        val defaults = Properties().apply { putAll(properties) }
        Processor(defaults, false).use { parent ->
            Builder(parent).use { builder ->
                bndFile.orNull?.asFile?.let { builder.setProperties(it) }
                // This private tool input must match D8 even when the author supplies a bnd file.
                builder.setProperty("-sdk-android-min", properties.getValue("-sdk-android-min"))
                builder.addBasicPlugin(AndroidBundleRequirements())
                builder.setClasspath(classpath.files.toTypedArray())
                ZipFile(aar.get().asFile).use { archive ->
                    val classes = archive.getEntry("classes.jar")
                    val jar = if (classes == null) Jar("aar-project") else archive.getInputStream(classes).use { Jar("aar-project", it) }
                    jar.use {
                        jar.manifest = Manifest()
                        logger.lifecycle("AAR entry classes.jar: ${if (classes == null) "absent" else "classes and Java resources analyzed by bnd"}")
                        val seen = hashSetOf<String>()
                        archive.entries().asSequence().filter { !it.isDirectory && it.name != "classes.jar" }.forEach { entry ->
                            val path = entry.name
                            require(!path.startsWith('/') && path.split('/').none { it == ".." || it.isEmpty() } && seen.add(path)) { "Invalid or repeated AAR entry $path" }
                            check(path != "META-INF/MANIFEST.MF" && jar.getResource(path) == null) { "AAR entry conflicts with classes.jar resource: $path" }
                            jar.putResource(path, EmbeddedResource(archive.getInputStream(entry).use { input -> input.readBytes() }, 0))
                            val role = when {
                                path.startsWith("libs/") && path.endsWith(".jar") -> "Bundle-ClassPath candidate; selected roots receive Android DEX"
                                path.startsWith("jni/") -> "preserved only; native execution UNQUALIFIED"
                                path.startsWith("res/") || path.startsWith("assets/") || path in setOf("AndroidManifest.xml", "R.txt", "public.txt", "proguard.txt") -> "preserved only; Android resource/manifest/rule runtime semantics UNQUALIFIED"
                                else -> "preserved; purpose UNKNOWN to this adapter"
                            }
                            logger.lifecycle("AAR entry $path: $role")
                        }
                        if (builder.getProperty("Bundle-ClassPath") == null) {
                            val roots = Parameters().apply {
                                add(".", Attrs())
                                jar.resources.keys.filter { it.startsWith("libs/") && it.endsWith(".jar") }.sorted().forEach { add(it, Attrs()) }
                            }
                            builder.setProperty("Bundle-ClassPath", roots.toString())
                        }
                        builder.setJar(jar)
                        builder.setProperty("-reproducible", "true")
                        val built = builder.build()
                        check(builder.isOk) { "bnd could not build selected AAR: ${builder.errors.joinToString("; ")}" }
                        jvmBundle.get().asFile.let { output -> output.parentFile.mkdirs(); built.write(output) }
                    }
                }
            }
        }
    }
}
