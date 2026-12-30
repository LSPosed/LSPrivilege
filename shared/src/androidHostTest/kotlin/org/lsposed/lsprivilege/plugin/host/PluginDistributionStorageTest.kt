package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayOutputStream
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
        val feature = first.releases.single()
        val otherId = feature.identity.copy(artifactId = "diagnose-other")
        val originalJar = Files.readAllBytes(first.bundleFile(first.bundleFor(feature.identity, "main")))
        val otherJar = rewriteJar(originalJar) { description ->
            JsonObject(description + mapOf(
                "release" to JsonObject(description.getValue("release").jsonObject + ("artifact" to JsonPrimitive(otherId.artifactId))),
                "declarations" to JsonNull,
            ))
        }
        val combinedArchive = temporary.newFile("combined.zip").toPath()
        rewrite(archive, combinedArchive, mapOf("${otherId.groupId.replace('.', '/')}/${otherId.artifactId}/${otherId.version}/${otherId.artifactId}-${otherId.version}-android.jar" to otherJar)) { _, bytes -> bytes }
        val combined = manager.installDistribution(PathPluginArchiveSource(combinedArchive, sourceFact))
        assertNotEquals(first.archiveSha256, combined.archiveSha256)
        assertTrue(combined.releases.any { it.identity == feature.identity })
        assertEquals(2, combined.releases.size)
        val firstKey = InstalledFeatureIdentity(first.archiveSha256, feature.identity)
        val combinedOwner = InstalledFeatureIdentity(combined.archiveSha256, feature.identity)
        val combinedOther = InstalledFeatureIdentity(combined.archiveSha256, otherId)
        assertTrue(manager.refreshManagement().standardFeatureManagement is FeatureManagementDiagnostic.Missing)
        manager.setFeatureGloballyEnabled(firstKey, true)
        manager.setFeatureGloballyEnabled(combinedOther, true)
        val callerDeclaration = (first.declarationCatalog.single().modules.single { it.moduleId == "main" }.state as DeclarationCatalogState.Available)
            .declarations.single { it.kind == "operation" && it.publication?.sourceKind == "class" }
        val caller = StandardPublicationRef(firstKey, "main", first.bundleFor(feature.identity, "main").sha256,
            callerDeclaration.kind, callerDeclaration.id, callerDeclaration.publication!!.publicationId)
        val visibleInput = linkedSetOf(firstKey, combinedOwner, combinedOther)
        val nestedValues = mutableListOf<JsonElement>(JsonPrimitive("original"))
        val nestedInput = linkedMapOf<String, JsonElement>("values" to JsonArray(nestedValues))
        val domain = StandardDomainRecord("scan", org.lsposed.lsprivilege.plugin.api.ExecutionDomain.APP_UID,
            visibleInput, caller, mapOf(caller to JsonObject(mapOf("nested" to JsonObject(nestedInput)))))
        assertEquals(1L, manager.putStandardDomain(domain, 0).revision)
        visibleInput.clear()
        nestedValues[0] = JsonPrimitive("mutated")
        nestedInput["extra"] = JsonPrimitive(true)
        val captureA = manager.captureStandardPreparation("scan", 1)
        assertEquals(setOf(firstKey, combinedOwner, combinedOther), captureA.requestedFeatures)
        assertEquals(setOf(firstKey, combinedOther), captureA.eligibleFeatures)
        assertEquals("original", captureA.domain.record.configuration(caller).getValue("nested").jsonObject
            .getValue("values").jsonArray.single().jsonPrimitive.content)
        assertFalse(captureA.domain.record.configuration(caller).getValue("nested").jsonObject.containsKey("extra"))
        assertEquals(callerDeclaration.type, captureA.callerDeclaration.type)
        assertTrue(captureA.features.single { it.installation == combinedOther }.bundles.single { it.id == "main" }.declarationState is DeclarationCatalogState.MissingProjection)
        val capturedFeature = captureA.features.single { it.installation == firstKey }
        val originalFeatureBytes = capturedFeature.featureJson
        val exposedBytes = capturedFeature.featureJson
        exposedBytes.fill(0)
        assertArrayEquals(originalFeatureBytes, capturedFeature.featureJson)
        assertEquals(sha256(originalFeatureBytes), capturedFeature.featureSha256)
        assertThrows(UnsupportedOperationException::class.java) {
            (captureA.requestedFeatures as MutableSet<InstalledFeatureIdentity>).clear()
        }
        manager.setFeatureGloballyEnabled(combinedOther, false)
        val changedDomain = StandardDomainRecord("scan", domain.executionDomain, setOf(firstKey, combinedOther), caller,
            mapOf(caller to JsonObject(mapOf("mode" to JsonPrimitive("second")))))
        assertEquals(2L, manager.putStandardDomain(changedDomain, 1).revision)
        val captureB = manager.captureStandardPreparation("scan", 2)
        assertEquals(setOf(firstKey), captureB.eligibleFeatures)
        assertEquals(StandardFeatureExclusionReason.NOT_GLOBALLY_ENABLED, captureB.excluded.single().reason)
        assertEquals(2L, captureB.domain.revision)
        assertEquals("second", captureB.domain.record.configuration(caller).getValue("mode").jsonPrimitive.content)
        assertEquals(1L, captureA.domain.revision)
        assertEquals(setOf(firstKey, combinedOther), captureA.eligibleFeatures)
        assertArrayEquals(originalFeatureBytes, capturedFeature.featureJson)
        val domainPath = root.resolve("plugin-activations/standard/scan.json")
        val domainBytes = Files.readAllBytes(domainPath)
        val conflict = assertThrows(StandardPreparationException::class.java) { manager.putStandardDomain(domain, 1) }
        assertEquals(StandardPreparationFailureCode.REVISION_CONFLICT, conflict.code)
        assertArrayEquals(domainBytes, Files.readAllBytes(domainPath))
        assertEquals(2L, (manager(root).standardDomain("scan") as StandardDomainDiagnostic.Valid).stored.revision)
        val noCaller = StandardDomainRecord("unselected", domain.executionDomain, emptySet())
        manager.putStandardDomain(noCaller, 0)
        assertEquals(StandardPreparationFailureCode.CALLER_NOT_SELECTED,
            assertThrows(StandardPreparationException::class.java) { manager.captureStandardPreparation("unselected") }.code)
        assertTrue(manager.standardDomain("absent") is StandardDomainDiagnostic.Missing)
        assertEquals(StandardPreparationFailureCode.DOMAIN_MISSING,
            assertThrows(StandardPreparationException::class.java) { manager.captureStandardPreparation("absent") }.code)
        assertEquals(StandardPreparationFailureCode.CALLER_DECLARATION_UNAVAILABLE,
            assertThrows(StandardPreparationException::class.java) { manager.putStandardDomain(StandardDomainRecord("bad-caller",
                domain.executionDomain, setOf(firstKey), caller.copy(publicationId = "absent")), 0) }.code)
        assertTrue(manager.refreshManagement().activations.isEmpty())
        manager.setFeatureGloballyEnabled(combinedOther, true)
        val reopened = manager(root)
        assertEquals(setOf(firstKey, combinedOther),
            (reopened.refreshManagement().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)
        val statePath = root.resolve("selections/feature-state.json")
        val persisted = Files.readAllBytes(statePath)
        reopened.setFeatureGloballyEnabled(firstKey, true)
        assertArrayEquals(persisted, Files.readAllBytes(statePath))
        assertThrows(IllegalArgumentException::class.java) {
            reopened.setFeatureGloballyEnabled(InstalledFeatureIdentity("0".repeat(64), feature.identity), true)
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
            reopened.replaceFeatureInstallation(combinedOwner, InstalledFeatureIdentity("0".repeat(64), feature.identity), source(archive))
        }
        assertThrows(IllegalArgumentException::class.java) {
            reopened.replaceFeatureInstallation(combinedOwner, combinedOther, source(combinedArchive))
        }
        val absentVersion = feature.identity.copy(version = "2.0.0")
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
        assertTrue(Files.isRegularFile(first.bundleFile(first.bundleFor(feature.identity, "main"))))
        assertTrue(Files.isRegularFile(combined.bundleFile(combined.bundleFor(feature.identity, "main"))))
        assertArrayEquals(Files.readAllBytes(archive), Files.readAllBytes(first.directory.resolve("archive.zip")))
        reopened.installDistribution(source(combinedArchive))
        assertEquals(FeatureManagementState(emptySet(), setOf(firstKey)), state())

        val corrupt = "{not-json".toByteArray()
        Files.write(statePath, corrupt)
        assertEquals(StandardPreparationFailureCode.CORRUPT_FEATURE_STATE,
            assertThrows(StandardPreparationException::class.java) { manager.captureStandardPreparation("scan") }.code)
        assertArrayEquals(domainBytes, Files.readAllBytes(domainPath))
        assertTrue(manager(root).refreshManagement().standardFeatureManagement is FeatureManagementDiagnostic.Corrupt)
        assertThrows(IllegalStateException::class.java) { reopened.setFeatureGloballyEnabled(firstKey, true) }
        assertThrows(IllegalStateException::class.java) { reopened.setFeatureGloballyEnabled(firstKey, false) }
        assertThrows(IllegalStateException::class.java) { reopened.requestFeatureUninstall(firstKey) }
        assertThrows(IllegalStateException::class.java) { reopened.replaceFeatureInstallation(combinedOwner, firstKey, source(archive)) }
        assertThrows(IllegalStateException::class.java) { reopened.installDistribution(source(archive)) }
        assertArrayEquals(corrupt, Files.readAllBytes(statePath))
        Files.write(domainPath, corrupt)
        assertTrue(reopened.standardDomain("scan") is StandardDomainDiagnostic.Corrupt)
        assertEquals(StandardPreparationFailureCode.CORRUPT_DOMAIN,
            assertThrows(StandardPreparationException::class.java) { reopened.putStandardDomain(changedDomain, 2) }.code)
        assertEquals(StandardPreparationFailureCode.CORRUPT_DOMAIN,
            assertThrows(StandardPreparationException::class.java) { reopened.captureStandardPreparation("scan") }.code)
        assertArrayEquals(corrupt, Files.readAllBytes(domainPath))
    }

    @Test fun normalDistributionIsAtomicIdempotentAndKeepsItsOriginalSource() {
        val root = temporary.newFolder("store").toPath()
        val manager = manager(root)
        val archive = normalArchive()
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val release = installed.releases.single().identity
        assertEquals("diagnose", release.artifactId)
        val bundle = installed.bundleFor(release, "main")
        assertTrue(Files.isRegularFile(installed.bundleFile(bundle)))
        assertFalse(java.nio.file.Paths.get(bundle.path).isAbsolute)
        val source = Files.readAllBytes(installed.directory.resolve("origin.json"))
        val second = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        assertEquals(installed.directory, second.directory)
        assertEquals(installed.source, second.source)
        assertEquals(installed.installedAtEpochMillis, second.installedAtEpochMillis)
        assertArrayEquals(source, Files.readAllBytes(second.directory.resolve("origin.json")))
        val reopened = manager(root).refreshManagement().standardDistributions.single()
        assertEquals(release, reopened.releases.single().identity)
        assertEquals(installed.archiveSha256, reopened.archiveSha256)
        assertEquals(installed.source, reopened.source)
        assertEquals(bundle.path, reopened.bundleFor(release, "main").path)
        assertTrue(reopened.declarationCatalog.single().modules.single { it.moduleId == "main" }.state is DeclarationCatalogState.Available)
        val before = manager.refreshManagement().standardFeatureManagement
        for (variant in listOf("unknown", "missing", "malformed")) {
            val file = temporary.newFile("$variant.zip").toPath()
            rewrite(archive, file) { name, bytes -> if (!name.endsWith(".jar")) bytes else rewriteJar(bytes) { description ->
                when (variant) {
                    "missing" -> JsonObject(description + ("declarations" to JsonNull))
                    "unknown" -> JsonObject(description + ("data" to JsonObject(description.getValue("data").jsonObject + ("schemaVersion" to JsonPrimitive(99)))))
                    else -> JsonObject(description + ("declarations" to JsonObject(emptyMap())))
                }
            } }
            val changed = manager.installDistribution(PathPluginArchiveSource(file, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val state = changed.declarationCatalog.single().modules.single { it.moduleId == "main" }.state
            when (variant) {
                "unknown" -> assertTrue(state is DeclarationCatalogState.UnsupportedVersion)
                "missing" -> assertTrue(state is DeclarationCatalogState.MissingProjection)
                "malformed" -> assertTrue(state is DeclarationCatalogState.MalformedProjection)
            }
            assertEquals(before, manager.refreshManagement().standardFeatureManagement)
            assertArrayEquals(source, Files.readAllBytes(installed.directory.resolve("origin.json")))
        }
        Files.write(installed.bundleFile(bundle), byteArrayOf(0))
        assertThrows(IllegalArgumentException::class.java) { manager(root).distributionInventory() }
        assertArrayEquals(source, Files.readAllBytes(installed.directory.resolve("origin.json")))
        assertArrayEquals(Files.readAllBytes(archive), Files.readAllBytes(installed.directory.resolve("archive.zip")))
    }

    @Test fun invalidDistributionNeverPublishesOrChangesExistingSelectionAndSource() {
        val root = temporary.newFolder("store").toPath()
        val manager = manager(root)
        val archive = normalArchive()
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        val identity = InstalledFeatureIdentity(installed.archiveSha256, installed.releases.single().identity)
        manager.setFeatureGloballyEnabled(identity, true)
        val before = manager.refreshManagement().standardFeatureManagement
        val source = Files.readAllBytes(installed.directory.resolve("origin.json"))
        for (failure in listOf("schema", "reference", "missing-description", "missing-presentation", "missing-versionCode",
            "missing-author", "missing-static-description", "versionCode-overflow", "versionCode-string", "author-number", "description-blank")) {
            val broken = temporary.newFile("$failure.zip").toPath()
            rewrite(archive, broken) { name, bytes -> if (!name.endsWith(".jar")) bytes else {
                if (failure == "missing-description") byteArrayOf(0) else rewriteJar(bytes) { description ->
                    when (failure) {
                        "schema" -> JsonObject(description + ("schemaVersion" to JsonPrimitive(99)))
                        "missing-presentation" -> JsonObject(description - "presentation")
                        "reference" -> {
                            val modules = description.getValue("modules").jsonArray.toMutableList()
                            modules[0] = JsonObject(modules[0].jsonObject + ("dependencyIds" to JsonArray(listOf(JsonPrimitive("absent")))))
                            JsonObject(description + ("modules" to JsonArray(modules)))
                        }
                        else -> {
                            val presentation = description.getValue("presentation").jsonObject
                            val changed = when (failure) {
                                "missing-versionCode" -> presentation - "versionCode"
                                "missing-author" -> presentation - "author"
                                "missing-static-description" -> presentation - "description"
                                "versionCode-overflow" -> presentation + ("versionCode" to Json.parseToJsonElement("9223372036854775808"))
                                "versionCode-string" -> presentation + ("versionCode" to JsonPrimitive("3000000001"))
                                "author-number" -> presentation + ("author" to JsonPrimitive(1))
                                "description-blank" -> presentation + ("description" to JsonPrimitive(" \t"))
                                else -> error("Unknown corruption: $failure")
                            }
                            JsonObject(description + ("presentation" to JsonObject(changed)))
                        }
                    }
                }
            } }
            assertThrows(Exception::class.java) {
                manager.installDistribution(PathPluginArchiveSource(broken, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            assertEquals(before, manager.refreshManagement().standardFeatureManagement)
            assertEquals(listOf(installed.archiveSha256), manager.distributionInventory().map { it.archiveSha256 })
            assertArrayEquals(source, Files.readAllBytes(installed.directory.resolve("origin.json")))
            Files.list(root.resolve("distribution-staging")).use { assertFalse(it.findAny().isPresent) }
        }
    }

    private fun rewriteJar(bytes: ByteArray, change: (JsonObject) -> JsonObject): ByteArray = ByteArrayOutputStream().also { result ->
        ZipOutputStream(result).use { output ->
            ZipInputStream(bytes.inputStream()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    var content = input.readBytes()
                    if (entry.name == "META-INF/lsprivilege/plugin.conf") {
                        content = change(Json.parseToJsonElement(content.decodeToString()).jsonObject).toString().encodeToByteArray()
                    }
                    output.putNextEntry(ZipEntry(entry.name)); output.write(content); output.closeEntry()
                }
            }
        }
    }.toByteArray()

    private fun manager(root: Path) = PluginManager(root)

    private fun normalArchive(): Path = temporary.newFile("normal-${System.nanoTime()}.zip").toPath().also { path ->
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip")) {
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
