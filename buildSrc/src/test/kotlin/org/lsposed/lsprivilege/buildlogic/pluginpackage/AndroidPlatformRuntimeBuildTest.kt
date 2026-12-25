package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.header.Parameters
import aQute.bnd.osgi.repository.XMLResourceParser
import com.fasterxml.jackson.databind.json.JsonMapper
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.jar.Manifest
import java.util.zip.ZipFile
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AndroidPlatformRuntimeBuildTest {
    @TempDir lateinit var directory: Path

    @Test fun `fixed official runtime libraries derive to independently indexed Android content`() {
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            dependencyResolutionManagement { repositories { mavenCentral() } }
            rootProject.name = "platform-runtime-author"
        """)
        val root = Path.of(requireNotNull(System.getProperty("lsprivilege.repository.root")))
        val local = root.resolve("local.properties").takeIf(Files::isRegularFile)?.let {
            Properties().apply { Files.newInputStream(it).use(::load) }.getProperty("sdk.dir")
        }
        val sdk = requireNotNull(System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: local)
            .replace("\\", "\\\\").replace("\"", "\\\"")
        write("build.gradle.kts", """
            plugins { id("org.lsposed.lsprivilege.android-platform-runtime") }
            androidPlatformRuntime {
                sdkDirectory.set(file("$sdk"))
                compileSdk.set("37.0")
                buildToolsVersion.set("37.0.0")
                minSdk.set(31)
            }
            tasks.register("verifyOriginalBytes") {
                dependsOn("assemble")
                doLast {
                    listOf("Scr" to "org.apache.felix.scr", "ConfigAdmin" to "org.apache.felix.configadmin").forEach { (label, artifact) ->
                        val source = configurations.getByName("androidPlatform" + label + "Source").singleFile
                        java.util.zip.ZipFile(source).use { original ->
                            java.util.zip.ZipFile(layout.buildDirectory.file("android-platform/prepared/" + artifact + ".jar").get().asFile).use { prepared ->
                                val originalManifest = original.getInputStream(original.getEntry("META-INF/MANIFEST.MF")).use { java.util.jar.Manifest(it) }
                                val preparedManifest = prepared.getInputStream(prepared.getEntry("META-INF/MANIFEST.MF")).use { java.util.jar.Manifest(it) }
                                check(originalManifest.mainAttributes.filterKeys { it.toString() != "Require-Capability" } ==
                                    preparedManifest.mainAttributes.filterKeys { it.toString() != "Require-Capability" })
                                original.entries().asSequence().filterNot { it.isDirectory || it.name == "META-INF/MANIFEST.MF" }.forEach { entry ->
                                    check(original.getInputStream(entry).use { it.readBytes() }.contentEquals(
                                        prepared.getInputStream(prepared.getEntry(entry.name)).use { it.readBytes() }))
                                }
                            }
                        }
                    }
                }
            }
        """)
        GradleRunner.create().withProjectDir(directory.toFile()).withPluginClasspath()
            .withArguments("verifyOriginalBytes", "--stacktrace", "--max-workers=1").build()
        val expectedPaths = fixedPlatformLibraries.associateBy {
            "org/apache/felix/${it.artifact}/${it.version}/${it.artifact}-${it.version}-android-runtime.jar"
        }
        ZipFile(directory.resolve("build/outputs/android-platform/platform-runtime-android.zip").toFile()).use { zip ->
            expectedPaths.forEach { (path, library) ->
                val output = directory.resolve("build/outputs/android-platform/${library.artifact}-${library.version}-android-runtime.jar").toFile()
                ZipFile(output).use { bundle ->
                    assertNotNull(bundle.getEntry("classes.dex"))
                    assertFalse(bundle.entries().asSequence().any { it.name.endsWith(".class") })
                    val manifest = bundle.getInputStream(bundle.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
                    val requirements = Parameters(manifest.mainAttributes.getValue("Require-Capability"))
                    assertFalse(requirements.keys.any { it.trimEnd('~') == "osgi.ee" })
                    assertEquals("(sdk>=31)", requirements.getValue("org.lsposed.lsprivilege.android")["filter:"])
                    if (library.artifact.endsWith("configadmin")) {
                        assertEquals("optional", requirements.getValue("osgi.service")["resolution:"])
                        assertEquals("(objectClass=org.osgi.service.log.LogService)", requirements.getValue("osgi.service")["filter:"])
                    }
                    val provenance = bundle.getInputStream(bundle.getEntry("META-INF/lsprivilege/platform-derivation.json"))
                        .use { JsonMapper.builder().build().readTree(it) }
                    assertEquals(library.coordinate, provenance.path("sourceCoordinate").asText())
                    assertEquals(library.sha256, provenance.path("sourceSha256").asText())
                    assertEquals("android-runtime", provenance.path("classifier").asText())
                    listOf("d8Sha256", "androidApiSha256", "adapterSha256").forEach {
                        assertEquals(32, HexFormat.of().parseHex(provenance.path(it).asText()).size)
                    }
                }
                assertArrayEquals(output.readBytes(), zip.getInputStream(zip.getEntry(path)).use { it.readBytes() })
            }
            val base = URI("https://fixture.invalid/platform/")
            XMLResourceParser(zip.getInputStream(zip.getEntry("repository.xml")), "repository.xml", base.resolve("repository.xml")).use { parser ->
                val resources = requireNotNull(parser.parse())
                assertTrue(parser.isOk, parser.errors.joinToString())
                assertEquals(2, resources.size)
                resources.forEach { resource ->
                    val content = resource.getCapabilities("osgi.content").single().attributes
                    val path = base.relativize(URI(content.getValue("url").toString())).toString()
                    assertTrue(path in expectedPaths, path)
                    val bytes = zip.getInputStream(zip.getEntry(path)).use { it.readBytes() }
                    assertEquals(bytes.size.toLong(), content.getValue("size"))
                    assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), HexFormat.of().parseHex(content.getValue("osgi.content").toString()))
                }
            }
        }
    }

    private fun write(path: String, source: String) {
        Files.writeString(directory.resolve(path), source.trimIndent() + "\n")
    }
}
