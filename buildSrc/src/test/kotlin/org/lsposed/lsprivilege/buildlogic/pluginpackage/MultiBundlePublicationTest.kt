package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.osgi.repository.XMLResourceParser
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import com.fasterxml.jackson.databind.ObjectMapper
import java.util.HexFormat
import java.util.ServiceLoader
import java.util.zip.ZipFile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.osgi.service.feature.FeatureService

class MultiBundlePublicationTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `explicit project bundles follow publication identity without merging Features or compile libraries`() {
        val author = fixture(directory)
        val signingKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        Files.write(directory.resolve("release.key"), signingKey.private.encoded)
        val issued = System.currentTimeMillis()
        append("trailing", """
            publishing.publications.named<org.gradle.api.publish.maven.MavenPublication>("androidPlugin") { artifactId = "renamed-helper" }
        """)
        append("owner", """
            version = "unspecified"
            publishing.publications.named<org.gradle.api.publish.maven.MavenPublication>("androidPlugin") {
                artifactId = "renamed-owner"
                version = "1.0.0"
            }
            dependencies {
                implementation(project(":trailing"))
                compileOnly("org.osgi:org.osgi.service.component.annotations:1.5.1")
                add("androidPluginBundles", project(mapOf("path" to ":trailing", "configuration" to "androidPluginBundleElements")))
            }
            tasks.named<org.lsposed.lsprivilege.buildlogic.pluginpackage.AndroidPluginRepositoryFreshnessTask>("signAndroidPluginRepository") {
                repositoryId.set("publication-fixture")
                generation.set(17L)
                issuedAtEpochMillis.set(${issued}L)
                expiresAtEpochMillis.set(${issued + 86_400_000L}L)
                keyId.set("release-fixture")
                privateKeyFile.set(rootProject.layout.projectDirectory.file("release.key"))
            }
        """)
        author.run(":owner:signAndroidPluginRepository", ":trailing:androidPluginDistribution")
        verify(directory, "owner", "renamed-owner", setOf("renamed-owner", "renamed-helper"))
        ZipFile(directory.resolve("owner/build/outputs/android-plugin/renamed-owner-1.0.0-android.jar").toFile()).use { jar ->
            val manifest = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use { java.util.jar.Manifest(it) }
            assertEquals("1.0.0", manifest.mainAttributes.getValue("Bundle-Version"))
        }
        verify(directory, "trailing", "renamed-helper", setOf("renamed-helper"))
        val remote = directory.resolve("owner/build/outputs/android-plugin/remote-repository")
        XMLResourceParser(remote.resolve("repository.xml").toFile()).use { parser ->
            val resources = requireNotNull(parser.parse())
            assertTrue(parser.isOk, parser.errors.joinToString())
            val feature = resources.single { it.getCapabilities("osgi.identity").single().attributes.containsKey("lsprivilege.feature.id") }
            val identity = feature.getCapabilities("osgi.identity").single().attributes
            assertEquals("example.scan:renamed-owner:osgifeature:android:1.0.0", identity["lsprivilege.feature.id"])
            assertEquals("unknown", identity["type"])
            val featureHash = feature.getCapabilities("osgi.content").single().attributes["osgi.content"] as String
            assertEquals("lsprivilege.content.${featureHash.lowercase()}", identity["osgi.identity"])
            val distribution = resources.single { it.getRequirements("osgi.content").any { r -> r.directives["classifier"] == "feature" } }
            val link = distribution.getRequirements("osgi.content").single()
            assertEquals("meta", link.directives["effective"])
            assertEquals("optional", link.directives["resolution"])
            assertEquals("(osgi.content=${featureHash.lowercase()})", link.directives["filter"])
            for (resource in listOf(feature, distribution)) {
                val content = resource.getCapabilities("osgi.content").single().attributes
                val file = Path.of(URI(content["url"] as String))
                assertTrue(file.startsWith(remote))
                val bytes = Files.readAllBytes(file)
                assertEquals(bytes.size.toLong(), (content["size"] as Number).toLong())
                assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), HexFormat.of().parseHex(content["osgi.content"] as String))
            }
        }
        val signed = directory.resolve("owner/build/outputs/android-plugin/signed-repository")
        val index = Files.readAllBytes(signed.resolve("repository.xml"))
        assertArrayEquals(Files.readAllBytes(remote.resolve("repository.xml")), index)
        val raw = Files.readAllBytes(signed.resolve("repository-freshness.json"))
        val freshness = ObjectMapper().readTree(raw)
        assertEquals(1, freshness.get("schemaVersion").asInt())
        assertEquals("publication-fixture", freshness.get("repositoryId").asText())
        assertEquals(17L, freshness.get("generation").asLong())
        assertEquals(issued, freshness.get("issuedAtEpochMillis").asLong())
        assertEquals(issued + 86_400_000L, freshness.get("expiresAtEpochMillis").asLong())
        assertEquals(index.size.toLong(), freshness.get("indexLength").asLong())
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(index),
            HexFormat.of().parseHex(freshness.get("indexSha256").asText()))
        val signature = ObjectMapper().readTree(Files.readAllBytes(signed.resolve("repository-freshness.json.sig")))
        assertEquals("release-fixture", signature.get("keyId").asText())
        assertTrue(Signature.getInstance("Ed25519").run {
            initVerify(signingKey.public)
            update(raw)
            verify(Base64.getDecoder().decode(signature.get("signature").asText()))
        })
        assertFalse(Files.exists(signed.resolve("release.key")))
        assertFalse(Files.exists(remote.resolve("repository-freshness.json")))
    }

    @Test
    fun `published classifier artifacts and JVM compile jars resolve from a file Maven repository in an independent build`() {
        val author = fixture(directory)
        val repository = directory.resolve("maven").toUri().toString()
        listOf("scan-api", "trailing").forEach { module ->
            val script = directory.resolve("$module/build.gradle.kts")
            // The consumer supplies the SDK; do not publish test-only source-composite coordinates.
            Files.writeString(script, Files.readString(script).replace(
                "implementation(\"org.lsposed.lsprivilege.test:sdk-api:1.0\")",
                "compileOnly(\"org.lsposed.lsprivilege.test:sdk-api:1.0\")"))
            append(module, """
                publishing.repositories.maven { name = "fixture"; url = uri("$repository") }
            """)
        }
        append("trailing", """
            publishing.publications.named<org.gradle.api.publish.maven.MavenPublication>("androidPlugin") { artifactId = "renamed-helper" }
        """)
        author.run(":scan-api:publishAndroidPluginPublicationToFixtureRepository", ":trailing:publishAndroidPluginPublicationToFixtureRepository")
        assertTrue(Files.isRegularFile(directory.resolve("maven/example/scan/renamed-helper/1.0.0/renamed-helper-1.0.0.jar")))
        assertTrue(Files.isRegularFile(directory.resolve("maven/example/scan/renamed-helper/1.0.0/renamed-helper-1.0.0-android.jar")))
        val consumerDirectory = directory.resolve("independent-consumer")
        val consumer = fixture(consumerDirectory)
        val settings = consumerDirectory.resolve("settings.gradle.kts")
        Files.writeString(settings, Files.readString(settings).replace(
            "dependencyResolutionManagement { repositories { mavenCentral(); google() } }",
            "dependencyResolutionManagement { repositories { maven { url = uri(\"$repository\") }; mavenCentral(); google() } }"))
        val script = consumerDirectory.resolve("owner/build.gradle.kts")
        Files.writeString(script, Files.readString(script).replace(
            "implementation(project(\":scan-api\"))",
            "implementation(\"example.scan:scan-api:1.0.0\")\n    implementation(\"example.scan:renamed-helper:1.0.0\")") + """
            dependencies { add("androidPluginBundles", "example.scan:renamed-helper:1.0.0:android@jar") }
        """.trimIndent())
        consumer.run(":owner:androidPluginDistribution")
        verify(consumerDirectory, "owner", "owner", setOf("owner", "renamed-helper"))
    }

    private fun fixture(root: Path) = AndroidPluginBuildTest().apply {
        directory = root
        fixture()
    }

    private fun append(module: String, content: String) {
        Files.writeString(directory.resolve("$module/build.gradle.kts"), "\n" + content.trimIndent() + "\n", java.nio.file.StandardOpenOption.APPEND)
    }

    private fun verify(root: Path, module: String, artifact: String, expected: Set<String>) {
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        ZipFile(root.resolve("$module/build/outputs/android-plugin/$artifact-1.0.0-android.zip").toFile()).use { zip ->
            val prefix = "example/scan/$artifact/1.0.0/$artifact-1.0.0-android"
            val feature = zip.getInputStream(requireNotNull(zip.getEntry("$prefix.osgifeature"))).bufferedReader().use { service.readFeature(it) }
            assertEquals(artifact, feature.id.artifactId)
            assertEquals(expected, feature.bundles.map { it.id.artifactId }.toSet())
            assertEquals(1, zip.entries().asSequence().count { it.name.endsWith(".osgifeature") })
            val base = URI("https://fixture.invalid/release/")
            XMLResourceParser(zip.getInputStream(zip.getEntry("repository.xml")), "repository.xml", base.resolve("repository.xml")).use { parser ->
                val resources = requireNotNull(parser.parse())
                assertTrue(parser.isOk, parser.errors.joinToString())
                assertEquals(expected.size, resources.size)
                resources.forEach { resource ->
                    val content = resource.getCapabilities("osgi.content").single().attributes
                    val path = base.relativize(URI(content.getValue("url").toString())).toString()
                    assertFalse(path.startsWith("../"))
                    val bytes = zip.getInputStream(requireNotNull(zip.getEntry(path))).use { it.readBytes() }
                    assertEquals(bytes.size.toLong(), content.getValue("size"))
                    assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), HexFormat.of().parseHex(content.getValue("osgi.content").toString()))
                }
            }
        }
    }
}
