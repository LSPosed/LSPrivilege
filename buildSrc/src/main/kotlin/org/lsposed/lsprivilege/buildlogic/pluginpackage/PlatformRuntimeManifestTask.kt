package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.header.Attrs
import aQute.bnd.header.Parameters
import com.fasterxml.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.security.MessageDigest
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*

internal data class FixedPlatformLibrary(val artifact: String, val version: String, val sha256: String, val ee: String) {
    val coordinate get() = "org.apache.felix:$artifact:$version"
}

internal val fixedPlatformLibraries = listOf(
    FixedPlatformLibrary("org.apache.felix.scr", "2.3.0", "c72f71ea2bd463f456aaa256145f83ebdc6b2fa58724016f66a72f4b1e1107b7",
        "(|(&(osgi.ee=JavaSE)(version=1.7))(&(osgi.ee=JavaSE/compact1)(version=1.8)))"),
    FixedPlatformLibrary("org.apache.felix.configadmin", "1.10.0", "2efe5ce9d950668ff13009240e2748653d6ed24467dee15c31cc86162beaf0a8",
        "(&(osgi.ee=JavaSE)(version=1.8))"),
)

/** Approved fixed-library platform derivation, never a general author-EE removal tool. */
abstract class PlatformRuntimeManifestTask : DefaultTask() {
    @get:Input abstract val sourceCoordinate: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val sourceJar: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val d8Jar: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val androidJar: RegularFileProperty
    @get:OutputFile abstract val preparedJar: RegularFileProperty

    @TaskAction fun prepare() {
        val library = fixedPlatformLibraries.singleOrNull { it.coordinate == sourceCoordinate.get() }
            ?: error("Only the approved fixed SCR/ConfigAdmin releases can be derived")
        val source = sourceJar.get().asFile
        check(hash(source.readBytes()) == library.sha256) { "Original platform library content differs: ${library.coordinate}" }
        val output = preparedJar.get().asFile
        Files.deleteIfExists(output.toPath())
        output.parentFile.mkdirs()
        ZipFile(source).use { jar ->
            val manifest = jar.getInputStream(requireNotNull(jar.getEntry("META-INF/MANIFEST.MF"))).use(::Manifest)
            check(manifest.mainAttributes.getValue("Bundle-SymbolicName") == library.artifact)
            check(manifest.mainAttributes.getValue("Bundle-Version") == library.version)
            val requirements = Parameters(manifest.mainAttributes.getValue("Require-Capability"))
            val ee = requirements.filterKeys { it.trimEnd('~') == "osgi.ee" }
            check(ee.size == 1 && ee.values.single()["filter:"] == library.ee) { "Unexpected original EE in ${library.coordinate}" }
            ee.keys.forEach(requirements::remove)
            requirements.add("org.lsposed.lsprivilege.android", Attrs().apply { put("filter:", "(sdk>=${minSdk.get()})") })
            manifest.mainAttributes.putValue("Require-Capability", requirements.toString())
            val provenance = JsonMapper.builder().build().writeValueAsBytes(linkedMapOf(
                "schemaVersion" to 1, "sourceCoordinate" to library.coordinate, "sourceSha256" to library.sha256,
                "classifier" to "android-runtime", "minSdk" to minSdk.get(),
                "transformation" to "fixed-platform-ee-v1", "bnd" to "7.5.0",
                "d8Sha256" to hash(d8Jar.get().asFile.readBytes()),
                "androidApiSha256" to hash(androidJar.get().asFile.readBytes()),
                "adapterSha256" to hash(requireNotNull(PlatformRuntimeManifestTask::class.java.getResourceAsStream("PlatformRuntimeManifestTask.class")).use { it.readBytes() }),
            ))
            ZipOutputStream(output.outputStream()).use { target ->
                fun entry(name: String, bytes: ByteArray) {
                    target.putNextEntry(ZipEntry(name).apply { time = 0 })
                    target.write(bytes); target.closeEntry()
                }
                val manifestBytes = java.io.ByteArrayOutputStream().also { manifest.write(it) }.toByteArray()
                entry("META-INF/MANIFEST.MF", manifestBytes)
                jar.entries().asSequence().filterNot { it.isDirectory || it.name.equals("META-INF/MANIFEST.MF", true) }
                    .forEach { original ->
                        val name = original.name.uppercase()
                        check(!(name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC")))) {
                            "Signed source requires an explicit signature derivation policy"
                        }
                        entry(original.name, jar.getInputStream(original).use { it.readBytes() })
                    }
                entry("META-INF/lsprivilege/platform-derivation.json", provenance)
            }
        }
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
