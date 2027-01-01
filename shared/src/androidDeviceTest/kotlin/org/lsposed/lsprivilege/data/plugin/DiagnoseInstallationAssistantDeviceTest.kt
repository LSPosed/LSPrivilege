package org.lsposed.lsprivilege.data.plugin

import org.lsposed.lsprivilege.toManagementUiState
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

@RunWith(AndroidJUnit4::class)
class DiagnoseInstallationAssistantDeviceTest {
    private fun source(root: Path, name: String): PathPluginArchiveSource {
        val archive = root.resolve(name)
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/$name")).use { input ->
            Files.newOutputStream(archive).use(input::copyTo)
        }
        return PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED))
    }

    private fun check(root: Path, manager: PluginManager, prepared: PreparedPluginInstallation,
        choices: List<FeatureInstallationChoice>): CheckedPluginInstallation {
        val checks = Files.createDirectories(root.resolve("checks"))
        return manager.checkInstallation(prepared, choices,
            validateMaterials = { input -> validateAndroidInstallationMaterials(input, Files.createTempDirectory(checks, "material-"),
                root.resolve("dex"), androidPluginHostAbi()) },
            inspect = { input ->
                var facts = emptyList<InstallationEntryFact>()
                inspectAndroidInstallation(input, Files.createTempDirectory(checks, "bindings-"), root.resolve("dex"),
                    androidPluginHostAbi()) { facts = inspectInstallationEntries(it, input.domain.record.selections) }
                facts
            })
    }

    private fun identity(distribution: InstalledPluginDistribution, artifact: String = "diagnose") =
        InstalledFeatureIdentity(distribution.archiveSha256, distribution.releases.single { it.identity.artifactId == artifact }.identity)

    private fun publication(distribution: InstalledPluginDistribution, identity: InstalledFeatureIdentity, id: String): StandardPublicationRef {
        val (bundle, declaration) = distribution.declarationCatalog.single { it.release == identity.release }.modules.flatMap { bundle ->
            (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
        }.single { it.second.id == id && it.second.publication != null }
        return StandardPublicationRef(identity, bundle.moduleId, bundle.bundle.sha256, declaration.kind, declaration.id,
            requireNotNull(declaration.publication).publicationId)
    }

    @Test
    fun malformedInstalledDescriptionDoesNotBlockHealthyPluginManagement() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-invalid-package-").toRealPath()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.toFile()
            override fun getExternalFilesDir(type: String?) = root.resolve("external").toFile().apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").toFile().apply { mkdirs() }
        }
        val manager = PluginManager(root.resolve("plugin-runtime"))
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No execution process in rejected-package test") })
        var runtime: PluginRuntimeSet? = null
        try {
            val old = manager.installDistribution(source(root, "diagnose-plan-provider-1.0.0-android.zip"))
            val healthy = manager.installDistribution(source(root, "diagnose-2.0.0-android.zip"))
            val healthyId = identity(healthy)
            manager.setFeatureGloballyEnabled(healthyId, true)
            val callerId = identity(old, "diagnose-plan-provider")
            val dependencyId = identity(old)
            val visible = setOf(callerId, dependencyId, healthyId)
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val caller = publication(old, callerId, "diagnose.custom-local")
            val extractor = publication(old, dependencyId, "diagnose.extractor")
            manager.putStandardDomain(StandardDomainRecord("rejected-package", ExecutionDomain.APP_UID, visible, caller,
                selections = listOf(StandardCallerSelection(caller, "operation", "diagnose.extractor", extractor))), 0)
            val prepared = bootstrap.prepareCaller("rejected-package")
            runtime = prepared.runtime
            val retained = prepared.create(prepared.plan.caller.metadata.serviceType)
            // Reproduce an intact old-format archive, not just a digest mismatch.
            val archive = old.directory.resolve("archive.zip")
            fun rewriteZip(bytes: ByteArray, transform: (String, ByteArray) -> ByteArray): ByteArray {
                val output = java.io.ByteArrayOutputStream()
                java.util.zip.ZipOutputStream(output).use { target ->
                    java.util.zip.ZipInputStream(bytes.inputStream()).use { input ->
                        while (true) {
                            val entry = input.nextEntry ?: break
                            target.putNextEntry(java.util.zip.ZipEntry(entry.name))
                            target.write(transform(entry.name, input.readBytes()))
                            target.closeEntry()
                        }
                    }
                }
                return output.toByteArray()
            }
            var strippedPresentation = false
            val changed = rewriteZip(Files.readAllBytes(archive)) { name, bytes ->
                if (!name.endsWith(".jar")) bytes else rewriteZip(bytes) { path, content ->
                    if (!path.endsWith("plugin.conf") || strippedPresentation) content else {
                        strippedPresentation = true
                        val document = kotlinx.serialization.json.Json.parseToJsonElement(content.decodeToString())
                            as kotlinx.serialization.json.JsonObject
                        kotlinx.serialization.json.JsonObject(document - "presentation").toString().encodeToByteArray()
                    }
                }.also { Files.write(old.directory.resolve("content").resolve(name), it) }
            }
            Files.write(archive, changed)
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(changed)
                .joinToString("") { "%02x".format(it) }
            val rejectedDirectory = Files.move(old.directory, old.directory.resolveSibling(digest))
            fun ready(): org.lsposed.lsprivilege.PluginManagementUiState.Ready =
                manager.managementSnapshot().toManagementUiState() as org.lsposed.lsprivilege.PluginManagementUiState.Ready
            val snapshot = manager.managementSnapshot()
            assertEquals(listOf(healthy.archiveSha256), snapshot.standardDistributions.map { it.archiveSha256 })
            assertTrue(snapshot.invalidDistributions.getValue(digest).reason.contains("missing=[presentation]"))
            assertEquals(1, ready().invalidInstallations.size)
            val partial = ready().invalidInstallations.getValue(digest).releases
            assertEquals(2, partial.size)
            assertTrue(partial.any { it.name != null && it.versionName == "1.0.0" && it.versionCode == null })
            assertTrue(partial.any { it.author == "LSPrivilege contributors" && it.versionCode != null })
            assertTrue(ready().plugins.single { it.identity.release.artifactId == "diagnose" }.enabled)
            manager.setFeatureGloballyEnabled(healthyId, false)
            assertFalse(ready().plugins.single { it.identity.release.artifactId == "diagnose" }.enabled)
            manager.setFeatureGloballyEnabled(healthyId, true)
            assertTrue(ready().plugins.single { it.identity.release.artifactId == "diagnose" }.enabled)
            assertTrue(Files.isRegularFile(rejectedDirectory.resolve("archive.zip")))
            assertEquals(listOf(healthy.archiveSha256), manager.distributionInventory().map { it.archiveSha256 })
            // A stale rejected row cannot delete an installation that has become valid again.
            Files.write(healthy.directory.resolve("archive.zip"), byteArrayOf(0))
            assertTrue(healthy.archiveSha256 in manager.managementSnapshot().invalidDistributions)
            Files.write(healthy.directory.resolve("archive.zip"), Files.readAllBytes(root.resolve("diagnose-2.0.0-android.zip")))
            assertThrows(IllegalArgumentException::class.java) { manager.removeRejectedDistribution(healthy.archiveSha256) }
            bootstrap.uninstallPlugin("invalid:$digest")
            assertFalse(Files.exists(rejectedDirectory))
            assertTrue(manager.managementSnapshot().invalidDistributions.isEmpty())
            assertTrue(Files.exists(healthy.directory.resolve("archive.zip")))
            val pid = android.os.Process.myPid()
            assertEquals("$pid|1.0.0|$pid|probe", retained.javaClass.getMethod("run", String::class.java).invoke(retained, "  probe  "))
            // A rejected compressed member must not expand wholesale just to render the failure row.
            val largeDirectory = Files.createDirectory(healthy.directory.resolveSibling("b".repeat(64)))
            val member = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(member).use { jar ->
                jar.putNextEntry(java.util.zip.ZipEntry("large-resource.bin"))
                val block = ByteArray(8192)
                repeat(4096) { jar.write(block) }
                jar.closeEntry()
            }
            java.util.zip.ZipOutputStream(Files.newOutputStream(largeDirectory.resolve("archive.zip"))).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("rejected.jar"))
                zip.write(member.toByteArray())
                zip.closeEntry()
            }
            val largeSnapshot = manager.managementSnapshot()
            assertTrue(largeSnapshot.invalidDistributions.getValue("b".repeat(64)).releases.isEmpty())
            assertEquals(listOf(healthy.archiveSha256), largeSnapshot.standardDistributions.map { it.archiveSha256 })
            bootstrap.uninstallPlugin("invalid:${"b".repeat(64)}")
            assertFalse(Files.exists(largeDirectory))
        } finally { runtime?.close(); root.toFile().deleteRecursively() }
    }

    @Test
    fun installationPreviewIsUnpublishedRejectsStaleFactsAndRetriesExactReplacement() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-installation-")
        val store = root.resolve("store")
        val manager = PluginManager(store)
        val effects = "lsprivilege.diagnose.entry.effects"
        val previousEffects = System.getProperty(effects)
        try {
            System.setProperty(effects, "0")
            val old = manager.installDistribution(source(root, "diagnose-1.0.0-android.zip"))
            val oldId = identity(old)
            manager.setFeatureGloballyEnabled(oldId, true)
            val caller = publication(old, oldId, "diagnose.entry")
            val implementation = publication(old, oldId, "diagnose.version")
            val selection = StandardCallerSelection(caller, "operation", "diagnose.version", implementation)
            manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, setOf(oldId), caller,
                mapOf(caller to kotlinx.serialization.json.JsonObject(mapOf("test" to kotlinx.serialization.json.JsonPrimitive(true)))),
                listOf(selection)), 0)
            manager.putStandardDomain(StandardDomainRecord("independent", ExecutionDomain.APP_UID, setOf(oldId), caller,
                selections = listOf(selection)), 0)
            val originalIndependent = (manager.standardDomain("independent") as StandardDomainDiagnostic.Valid).stored
            val prepared = PreparedPluginInstallation(listOf(manager.prepareInstallation(source(root, "diagnose-2.0.0-android.zip"))))
            prepared.use {
                val target = identity(prepared.inventory.single())
                val choices = listOf(FeatureInstallationChoice(target, oldId, true))
                assertEquals(1, manager.distributionInventory().size)
                val another = manager.prepareInstallation(PathPluginArchiveSource(root.resolve("diagnose-2.0.0-android.zip"),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
                another.close()
                assertTrue(Files.isRegularFile(prepared.inventory.single().directory.resolve("archive.zip")))
                val checked = check(root, manager, prepared, choices)
                assertTrue(checked.materialFailures.toString(), checked.materialFailures.isEmpty())
                assertTrue(checked.checkedEntries > 0)
                assertTrue(checked.impacts.any { it.plugin == target && it.entry.startsWith("conditional(") && it.status == "Unknown" })
                assertTrue(checked.impacts.none { it.plugin == target && it.entry.startsWith("optionalMissing(") && it.status == "Unavailable" })
                assertEquals("0", System.getProperty(effects))
                assertFalse(Files.exists(store.resolve("plugin-context")))
                assertEquals(1, manager.distributionInventory().size)
                manager.setFeatureGloballyEnabled(oldId, false)
                assertThrows(InstallationStateChangedException::class.java) { manager.commitInstallation(checked) }
                assertEquals(1, manager.distributionInventory().size)
                manager.setFeatureGloballyEnabled(oldId, true)
                val current = check(root, manager, prepared, choices)
                val domainDirectory = store.resolve("plugin-activations/standard")
                val permissions = Files.getPosixFilePermissions(domainDirectory)
                try {
                    Files.setPosixFilePermissions(domainDirectory, PosixFilePermissions.fromString("r-x------"))
                    val partial = manager.commitInstallation(current).single()
                    assertFalse(partial.toString(), partial.completed)
                    assertTrue(partial.published)
                    assertTrue(partial.enabled)
                } finally { Files.setPosixFilePermissions(domainDirectory, permissions) }
                val state = (manager.managementSnapshot().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state
                assertTrue(oldId in state.withdrawn)
                assertTrue(target in state.enabled)
                val retry = check(root, manager, prepared, choices)
                assertTrue(retry.materialFailures.toString(), retry.materialFailures.isEmpty())
                assertTrue(manager.commitInstallation(retry).single().completed)
                val updated = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored.record
                assertEquals(setOf(target), updated.visibleFeatures)
                assertNull(updated.caller)
                assertTrue(updated.selections.isEmpty())
                assertTrue(updated.configurations.isEmpty())
                assertEquals(originalIndependent.revision,
                    (manager.standardDomain("independent") as StandardDomainDiagnostic.Valid).stored.revision)
                assertEquals("0", System.getProperty(effects))
            }
        } finally {
            if (previousEffects == null) System.clearProperty(effects) else System.setProperty(effects, previousEffects)
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun selectedFeatureKeepsExactUnselectedCodeDependenciesWithoutPublishingThem() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-subset-")
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.toFile()
            override fun getCodeCacheDir() = root.resolve("code-cache").toFile().apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").toFile().apply { mkdirs() }
        }
        val store = root.resolve("plugin-runtime")
        val manager = PluginManager(store)
        try {
            PreparedPluginInstallation(listOf(manager.prepareInstallation(source(root, "diagnose-plan-provider-1.0.0-android.zip")))).use { prepared ->
                val archive = prepared.inventory.single()
                assertEquals(2, archive.releases.size)
                val selected = identity(archive, "diagnose-plan-provider")
                val unselected = identity(archive)
                val checked = check(root, manager, prepared, listOf(FeatureInstallationChoice(selected, null, true)))
                assertTrue(checked.materialFailures.toString(), checked.materialFailures.isEmpty())
                assertTrue(manager.commitInstallation(checked).single().completed)
                val state = (manager.managementSnapshot().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state
                assertEquals(setOf(selected), state.enabled)
                assertTrue(unselected in state.withdrawn)
                val installed = manager.distributionInventory().single()
                val caller = publication(installed, selected, "diagnose.custom-local")
                val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container in installation test") })
                val runtime = bootstrap.prepareCaller("default-app-uid", caller = caller)
                runtime.runtime.use {
                    assertEquals(setOf(selected), it.input.eligibleFeatures)
                    assertEquals(setOf(selected, unselected), capturedMaterialFeatures(it.input).map { it.installation }.toSet())
                    assertTrue(runtime.plan.providers.all { route -> route.publication.installation == selected })
                    val frozen = PhysicalRunCarrierCodec.capture(it.input, 1)
                    assertEquals(2, frozen.features.size)
                    assertEquals(1, frozen.eligible.size)
                }
                val restore = check(root, manager, prepared, listOf(FeatureInstallationChoice(unselected, null, true)))
                assertTrue(manager.commitInstallation(restore).single().completed)
                val implementation = publication(installed, unselected, "diagnose.extractor")
                manager.putStandardDomain(StandardDomainRecord("saved-selection", ExecutionDomain.APP_UID,
                    setOf(selected, unselected), caller, selections = listOf(StandardCallerSelection(caller,
                        "operation", "diagnose.extractor", implementation))), 0)
                PreparedPluginInstallation(listOf(manager.prepareInstallation(source(root, "diagnose-2.0.0-android.zip")))).use { next ->
                    val target = identity(next.inventory.single())
                    val report = check(root, manager, next, listOf(FeatureInstallationChoice(target, unselected, true)))
                    assertTrue(report.materialFailures.toString(), report.materialFailures.isEmpty())
                    assertTrue(report.impacts.filter { it.domain == "saved-selection" && it.plugin == selected }.toString(), report.impacts.any { impact -> impact.plugin == selected &&
                        impact.domain == "saved-selection" && impact.entry == "<saved selection>" && impact.status == "NeedsSelection" })
                }
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test
    fun invalidStaticMaterialsCannotBeAcceptedAsCompatibilityUnknown() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-invalid-installation-")
        fun unpack(bytes: ByteArray): LinkedHashMap<String, ByteArray> = linkedMapOf<String, ByteArray>().also { files ->
            java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) files[entry.name] = zip.readBytes()
                }
            }
        }
        fun pack(files: Map<String, ByteArray>): ByteArray = java.io.ByteArrayOutputStream().also { bytes ->
            java.util.zip.ZipOutputStream(bytes).use { zip -> files.forEach { (name, content) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(content); zip.closeEntry()
            } }
        }.toByteArray()
        val original = requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
            .use { it.readBytes() }
        try {
            for (mutation in listOf("provider", "content")) {
                val distribution = unpack(original)
                val jarPath = distribution.keys.single { it.endsWith("-android.jar") }
                val jar = unpack(distribution.getValue(jarPath))
                val mapper = com.fasterxml.jackson.databind.ObjectMapper()
                val conf = mapper.readTree(jar.getValue("META-INF/lsprivilege/plugin.conf"))
                if (mutation == "provider") {
                    val publication = conf.get("declarations").first { it.hasNonNull("publication") }.get("publication") as
                        com.fasterxml.jackson.databind.node.ObjectNode
                    publication.put("definitionProvider", "org.lsposed.lsprivilege.firstparty.diagnose.MissingGeneratedProvider")
                    jar["META-INF/lsprivilege/plugin.conf"] = mapper.writeValueAsBytes(conf)
                } else {
                    val path = conf.get("content").get("files").first { it.get("kind").asText() == "file" }.get("path").asText()
                    assertNotNull(jar.remove(path))
                }
                distribution[jarPath] = pack(jar)
                val archive = root.resolve("$mutation.zip")
                Files.write(archive, pack(distribution))
                val manager = PluginManager(root.resolve(mutation))
                PreparedPluginInstallation(listOf(manager.prepareInstallation(PathPluginArchiveSource(archive,
                    PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER))))).use { prepared ->
                    val target = identity(prepared.inventory.single())
                    val report = check(root, manager, prepared, listOf(FeatureInstallationChoice(target, null, false)))
                    assertTrue(report.materialFailures.toString(), target in report.materialFailures)
                    assertThrows(IllegalArgumentException::class.java) { manager.commitInstallation(report) }
                    assertTrue(manager.distributionInventory().isEmpty())
                }
            }
        } finally { root.toFile().deleteRecursively() }
    }
}
