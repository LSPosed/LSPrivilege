package org.lsposed.lsprivilege.plugin.host

import java.io.StringWriter
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.distribution.*
import org.osgi.service.feature.FeatureService
import org.osgi.service.feature.FeatureExtension
import kotlinx.serialization.json.*

/** The same normal producer ZIP used by instrumentation, with no SCR or business object creation. */
class PluginDistributionStorageTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun normalDistributionIsAtomicIdempotentAndKeepsItsOriginalSource() {
        val root = temporary.newFolder("store").toPath()
        val manager = manager(root)
        val archive = normalArchive()
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        assertEquals(root.resolve("distributions").resolve(installed.archiveSha256), installed.directory)
        assertEquals("scan-owner", installed.features.single().id.artifactId)
        val bundle = installed.bundles.single()
        assertTrue(Files.isRegularFile(installed.bundleFile(bundle)))
        assertFalse(URI(bundle.resource.getCapabilities("osgi.content").single().attributes["url"] as String).isAbsolute)
        val source = Files.readAllBytes(installed.directory.resolve("origin.json"))
        val second = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        assertEquals(installed.directory, second.directory)
        assertEquals(installed.source, second.source)
        assertEquals(installed.installedAtEpochMillis, second.installedAtEpochMillis)
        assertArrayEquals(source, Files.readAllBytes(second.directory.resolve("origin.json")))
        val management = manager(root).refreshManagement()
        val reopened = management.standardDistributions.single()
        assertTrue(management.installations.isEmpty())
        assertTrue(management.selections.selections.isEmpty())
        assertEquals(installed.features.single().id, reopened.features.single().id)
        assertEquals(installed.archiveSha256, reopened.archiveSha256)
        assertEquals(installed.source, reopened.source)
        assertEquals(bundle.path, reopened.bundles.single().path)
        assertTrue(reopened.declarationCatalog.single().bundles.single().state is DeclarationCatalogState.Available)
        assertTrue(manager.inventory().packages.isEmpty())
        val before = manager.selectionSnapshot()
        for (variant in listOf("unknown", "missing", "mismatch")) {
            val file = temporary.newFile("$variant.zip").toPath()
            rewrite(archive, file) { name, bytes -> if (!name.endsWith(".osgifeature")) bytes else {
                val featureService = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
                val feature = featureService.readFeature(bytes.toString(Charsets.UTF_8).reader())
                val factory = featureService.builderFactory
                val builder = factory.newFeatureBuilder(feature.id).addBundles(*feature.bundles.toTypedArray())
                if (variant != "missing") {
                    val raw = Json.parseToJsonElement(feature.extensions.getValue(DECLARATION_EXTENSION).json).jsonObject
                    val altered = if (variant == "unknown") JsonObject(raw + ("schemaVersion" to JsonPrimitive(99))) else {
                        val entries = raw.getValue("bundles").jsonArray.toMutableList()
                        val entry = entries.first().jsonObject
                        val projection = entry.getValue("projection").jsonObject
                        val declarations = projection.getValue("declarations").jsonArray.toMutableList()
                        declarations[0] = JsonObject(declarations[0].jsonObject + ("id" to JsonPrimitive("fixture.changed")))
                        entries[0] = JsonObject(entry + ("projection" to JsonObject(projection + ("declarations" to JsonArray(declarations)))))
                        JsonObject(raw + ("bundles" to JsonArray(entries)))
                    }
                    builder.addExtensions(factory.newExtensionBuilder(DECLARATION_EXTENSION, FeatureExtension.Type.JSON, FeatureExtension.Kind.OPTIONAL)
                        .setJSON(altered.toString()).build())
                }
                StringWriter().also { featureService.writeFeature(builder.build(), it) }.toString().toByteArray(Charsets.UTF_8)
            } }
            val changed = manager.installDistribution(PathPluginArchiveSource(file, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            assertEquals(installed.bundles.single().sha256, changed.bundles.single().sha256)
            val state = changed.declarationCatalog.single().bundles.single().state
            when (variant) {
                "unknown" -> assertTrue(state is DeclarationCatalogState.UnsupportedVersion)
                "missing" -> assertTrue(state is DeclarationCatalogState.MissingProjection)
                "mismatch" -> assertTrue(state is DeclarationCatalogState.MalformedProjection)
            }
            assertEquals(before, manager.selectionSnapshot())
            assertArrayEquals(source, Files.readAllBytes(installed.directory.resolve("origin.json")))
        }
        val installedFeature = Files.walk(installed.directory.resolve("content")).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".osgifeature") }.findFirst().get()
        }
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        val changed = service.builderFactory.newFeatureBuilder(service.getID("example.scan", "changed-feature", "1.0.0", "osgifeature", "android"))
            .addBundles(*installed.features.single().bundles.toTypedArray()).build()
        Files.newBufferedWriter(installedFeature, Charsets.UTF_8).use { service.writeFeature(changed, it) }
        assertThrows(IllegalArgumentException::class.java) { manager(root).distributionInventory() }
        assertArrayEquals(source, Files.readAllBytes(installed.directory.resolve("origin.json")))
        assertArrayEquals(Files.readAllBytes(archive), Files.readAllBytes(installed.directory.resolve("archive.zip")))
    }

    @Test fun invalidDistributionNeverPublishesOrChangesExistingSelectionAndSource() {
        val root = temporary.newFolder("store").toPath()
        val manager = manager(root)
        PluginSelectionStore(root).write(PluginSelection(PluginCoordinate("example.scan", "scan-owner"), null, null, PluginSelectionSource.EXTERNAL))
        val before = manager.selectionSnapshot()
        val archive = normalArchive()
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        val source = Files.readAllBytes(installed.directory.resolve("origin.json"))
        for (failure in listOf("digest", "reference", "dtd")) {
            val broken = temporary.newFile("$failure.zip").toPath()
            rewrite(archive, broken) { name, bytes -> when {
                failure == "digest" && name.endsWith(".jar") -> bytes + byteArrayOf(0)
                failure == "reference" && name.endsWith(".osgifeature") -> {
                    val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
                    val feature = service.readFeature(bytes.toString(Charsets.UTF_8).reader())
                    val id = feature.bundles.single().id
                    val absent = service.getID(id.groupId, id.artifactId + "-absent", id.version, id.type.orElse("jar"), id.classifier.orElse(""))
                    val factory = service.builderFactory
                    val changed = factory.newFeatureBuilder(feature.id).addBundles(factory.newBundleBuilder(absent).build()).build()
                    StringWriter().also { service.writeFeature(changed, it) }.toString().toByteArray(Charsets.UTF_8)
                }
                failure == "dtd" && name == "repository.xml" -> {
                    val xml = bytes.toString(Charsets.UTF_8)
                    val declaration = xml.indexOf("?>")
                    check(declaration >= 0)
                    (xml.substring(0, declaration + 2) + "<!DOCTYPE repository>" + xml.substring(declaration + 2)).toByteArray(Charsets.UTF_8)
                }
                else -> bytes
            } }
            assertThrows(Exception::class.java) {
                manager.installDistribution(PathPluginArchiveSource(broken, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            assertEquals(before, manager.selectionSnapshot())
            assertEquals(listOf(installed.archiveSha256), manager.distributionInventory().map { it.archiveSha256 })
            assertArrayEquals(source, Files.readAllBytes(installed.directory.resolve("origin.json")))
            Files.list(root.resolve("distribution-staging")).use { assertFalse(it.findAny().isPresent) }
        }
    }

    private fun manager(root: Path) = PluginManager(root, HostCompatibility(PlatformModel.ANDROID, ArchitectureModel.UNIVERSAL, 31, 1, 0))

    private fun normalArchive(): Path = temporary.newFile("normal-${System.nanoTime()}.zip").toPath().also { path ->
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("scan-distributions/scan-owner-1.0.0-android.zip")) {
            "Missing normal Android producer distribution"
        }.use { Files.copy(it, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    }

    private fun rewrite(source: Path, target: Path, change: (String, ByteArray) -> ByteArray) {
        ZipInputStream(Files.newInputStream(source)).use { input ->
            ZipOutputStream(Files.newOutputStream(target)).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = if (entry.isDirectory) byteArrayOf() else change(entry.name, input.readBytes())
                    output.putNextEntry(ZipEntry(entry.name))
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
    }
}
