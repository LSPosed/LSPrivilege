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

    @Test fun exactFeatureManagementPersistsReplacementsAndPendingUninstallsWithoutDeletingContent() {
        val root = temporary.newFolder("feature-enable").toPath()
        val manager = manager(root)
        val archive = normalArchive()
        val sourceFact = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)
        val first = manager.installDistribution(PathPluginArchiveSource(archive, sourceFact))
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        val feature = first.features.single()
        val otherId = service.getID(feature.id.groupId, "scan-other", feature.id.version, "osgifeature", "android")
        val otherFeature = service.builderFactory.newFeatureBuilder(otherId).addBundles(*feature.bundles.toTypedArray()).build()
        val otherJson = StringWriter().also { service.writeFeature(otherFeature, it) }.toString().toByteArray(Charsets.UTF_8)
        val combinedArchive = temporary.newFile("combined.zip").toPath()
        rewrite(archive, combinedArchive, mapOf("other.osgifeature" to otherJson)) { _, bytes -> bytes }
        val combined = manager.installDistribution(PathPluginArchiveSource(combinedArchive, sourceFact))
        assertNotEquals(first.archiveSha256, combined.archiveSha256)
        assertTrue(combined.features.any { it.id == feature.id })
        assertEquals(2, combined.features.size)
        val firstKey = InstalledFeatureIdentity(first.archiveSha256, feature.id)
        val combinedOwner = InstalledFeatureIdentity(combined.archiveSha256, feature.id)
        val combinedOther = InstalledFeatureIdentity(combined.archiveSha256, otherId)
        assertTrue(manager.refreshManagement().standardFeatureManagement is FeatureManagementDiagnostic.Missing)
        val legacyBefore = manager.selectionSnapshot()
        manager.setFeatureGloballyEnabled(firstKey, true)
        manager.setFeatureGloballyEnabled(combinedOther, true)
        val reopened = manager(root)
        assertEquals(setOf(firstKey, combinedOther),
            (reopened.refreshManagement().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)
        val statePath = root.resolve("selections/feature-state.json")
        val persisted = Files.readAllBytes(statePath)
        reopened.setFeatureGloballyEnabled(firstKey, true)
        assertArrayEquals(persisted, Files.readAllBytes(statePath))
        assertThrows(IllegalArgumentException::class.java) {
            reopened.setFeatureGloballyEnabled(InstalledFeatureIdentity("0".repeat(64), feature.id), true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            reopened.setFeatureGloballyEnabled(InstalledFeatureIdentity(first.archiveSha256, otherId), true)
        }
        assertArrayEquals(persisted, Files.readAllBytes(statePath))
        reopened.setFeatureGloballyEnabled(combinedOwner, true)
        reopened.setFeatureGloballyEnabled(firstKey, false)
        assertEquals(setOf(combinedOwner, combinedOther),
            (manager(root).refreshManagement().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)
        // A persisted key may outlive the installed content; disabling it needs no artifact.
        val stale = InstalledFeatureIdentity("0".repeat(64), otherId)
        PluginSelectionStore(root).setFeatureEnabled(stale, true)
        reopened.setFeatureGloballyEnabled(stale, false)
        val management = manager(root).refreshManagement()
        assertEquals(setOf(combinedOwner, combinedOther),
            (management.standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)
        assertEquals(setOf(first.archiveSha256, combined.archiveSha256), management.standardDistributions.map { it.archiveSha256 }.toSet())
        assertTrue(management.standardDistributions.all { it.source == sourceFact })
        assertEquals(legacyBefore, reopened.selectionSnapshot())
        assertTrue(management.selections.corruptRecords.isEmpty())

        fun state(): FeatureManagementState = (manager(root).refreshManagement().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state
        fun source(path: Path) = PathPluginArchiveSource(path, sourceFact)
        assertEquals(FeatureUninstallResult.PendingReclamation(firstKey), reopened.requestFeatureUninstall(firstKey))
        val pending = Files.readAllBytes(statePath)
        assertEquals(FeatureUninstallResult.PendingReclamation(firstKey), reopened.requestFeatureUninstall(firstKey))
        assertArrayEquals(pending, Files.readAllBytes(statePath))
        assertTrue(firstKey in state().withdrawn)
        assertThrows(IllegalArgumentException::class.java) { reopened.setFeatureGloballyEnabled(firstKey, true) }
        assertThrows(IllegalArgumentException::class.java) {
            reopened.replaceFeatureInstallation(firstKey, firstKey, source(archive))
        }
        reopened.replaceFeatureInstallation(combinedOwner, combinedOwner, object : PluginArchiveSource {
            override val fact = sourceFact
            override val expectedLength: Long? = null
            override val expectedSha256: String? = null
            override fun openStream(): java.io.InputStream = error("a validated self-replacement must not prepare content")
        })
        assertArrayEquals(pending, Files.readAllBytes(statePath))
        assertThrows(IllegalArgumentException::class.java) {
            reopened.replaceFeatureInstallation(combinedOwner, InstalledFeatureIdentity("0".repeat(64), feature.id), source(archive))
        }
        assertThrows(IllegalArgumentException::class.java) {
            reopened.replaceFeatureInstallation(combinedOwner, combinedOther, source(combinedArchive))
        }
        val absentVersion = service.getID(feature.id.groupId, feature.id.artifactId, "2.0.0", "osgifeature", "android")
        assertThrows(IllegalArgumentException::class.java) {
            reopened.replaceFeatureInstallation(combinedOwner, InstalledFeatureIdentity(first.archiveSha256, absentVersion), source(archive))
        }
        assertArrayEquals(pending, Files.readAllBytes(statePath))

        reopened.requestFeatureUninstall(combinedOther)
        reopened.replaceFeatureInstallation(combinedOwner, firstKey, source(archive))
        assertEquals(FeatureManagementState(setOf(firstKey), setOf(combinedOwner, combinedOther)), state())
        reopened.replaceFeatureInstallation(firstKey, combinedOwner, source(combinedArchive))
        assertEquals(FeatureManagementState(setOf(combinedOwner), setOf(firstKey, combinedOther)), state())
        // Explicit reinstall restores only identities contained in that distribution, still disabled.
        val restored = reopened.installDistribution(source(archive))
        assertEquals(first.source, restored.source)
        assertEquals(FeatureManagementState(setOf(combinedOwner), setOf(combinedOther)), state())
        // A disabled source must not disable an already-enabled replacement.
        reopened.replaceFeatureInstallation(firstKey, combinedOwner, source(combinedArchive))
        assertEquals(FeatureManagementState(setOf(combinedOwner), setOf(firstKey, combinedOther)), state())
        reopened.requestFeatureUninstall(combinedOwner)
        assertEquals(FeatureManagementState(emptySet(), setOf(firstKey, combinedOwner, combinedOther)), state())
        assertTrue(Files.isRegularFile(first.bundleFile(first.bundles.single())))
        assertTrue(Files.isRegularFile(combined.bundleFile(combined.bundles.single())))
        assertArrayEquals(Files.readAllBytes(archive), Files.readAllBytes(first.directory.resolve("archive.zip")))
        reopened.installDistribution(source(combinedArchive))
        assertEquals(FeatureManagementState(emptySet(), setOf(firstKey)), state())
        assertEquals(legacyBefore, reopened.selectionSnapshot())

        val corrupt = "{not-json".toByteArray()
        Files.write(statePath, corrupt)
        assertTrue(manager(root).refreshManagement().standardFeatureManagement is FeatureManagementDiagnostic.Corrupt)
        assertThrows(IllegalStateException::class.java) { reopened.setFeatureGloballyEnabled(firstKey, true) }
        assertThrows(IllegalStateException::class.java) { reopened.setFeatureGloballyEnabled(firstKey, false) }
        assertThrows(IllegalStateException::class.java) { reopened.requestFeatureUninstall(firstKey) }
        assertThrows(IllegalStateException::class.java) { reopened.replaceFeatureInstallation(combinedOwner, firstKey, source(archive)) }
        assertThrows(IllegalStateException::class.java) { reopened.installDistribution(source(archive)) }
        assertArrayEquals(corrupt, Files.readAllBytes(statePath))
        assertEquals(legacyBefore, reopened.selectionSnapshot())
    }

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

    private fun rewrite(source: Path, target: Path, additions: Map<String, ByteArray> = emptyMap(), change: (String, ByteArray) -> ByteArray) {
        ZipInputStream(Files.newInputStream(source)).use { input ->
            ZipOutputStream(Files.newOutputStream(target)).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = if (entry.isDirectory) byteArrayOf() else change(entry.name, input.readBytes())
                    output.putNextEntry(ZipEntry(entry.name))
                    output.write(bytes)
                    output.closeEntry()
                }
                for ((name, bytes) in additions) {
                    output.putNextEntry(ZipEntry(name))
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
    }
}
