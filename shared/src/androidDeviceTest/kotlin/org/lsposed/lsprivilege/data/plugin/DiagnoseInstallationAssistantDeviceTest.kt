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
        InstalledFeatureIdentity( distribution.releases.single { it.identity.id == artifact }.identity)

    private fun publication(distribution: InstalledPluginDistribution, identity: InstalledFeatureIdentity, id: String): StandardPublicationRef {
        val (bundle, declaration) = distribution.declarationCatalog.single { it.release == identity.release }.modules.flatMap { bundle ->
            (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
        }.single { it.second.id == id && it.second.publication != null }
        return StandardPublicationRef(identity, bundle.moduleId, declaration.kind, declaration.id,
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
            val healthy = manager.installDistribution(source(root, "diagnose-1.0.0-android.zip"))
            val healthyId = identity(healthy)
            manager.setFeatureGloballyEnabled(healthyId, true)
            val caller = publication(healthy, healthyId, "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition")
            manager.putStandardDomain(StandardDomainRecord("rejected-package", ExecutionDomain.APP_UID, setOf(healthyId), caller), 0)
            val prepared = bootstrap.prepareCaller("rejected-package")
            runtime = prepared.runtime
            val retained = prepared.create(prepared.plan.caller.metadata.serviceType)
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
            val changed = rewriteZip(Files.readAllBytes(healthy.directory.resolve("archive.zip"))) { name, bytes ->
                if (!name.endsWith(".jar")) bytes else rewriteZip(bytes) { path, content ->
                    if (!path.endsWith("plugin.conf")) content else {
                        val document = kotlinx.serialization.json.Json.parseToJsonElement(content.decodeToString()) as kotlinx.serialization.json.JsonObject
                        kotlinx.serialization.json.JsonObject(document - "presentation").toString().encodeToByteArray()
                    }
                }
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(changed).joinToString("") { "%02x".format(it) }
            val rejectedDirectory = Files.createDirectory(healthy.directory.resolveSibling(digest))
            Files.write(rejectedDirectory.resolve("archive.zip"), changed)
            fun ready() = manager.managementSnapshot().toManagementUiState() as org.lsposed.lsprivilege.PluginManagementUiState.Ready
            assertEquals(listOf(healthy.archiveSha256), manager.managementSnapshot().standardDistributions.map { it.archiveSha256 })
            assertTrue(manager.managementSnapshot().invalidDistributions.getValue(digest).reason.contains("missing=[presentation]"))
            assertEquals(1, ready().invalidInstallations.size)
            assertEquals(1, ready().invalidInstallations.getValue(digest).releases.size)
            manager.setFeatureGloballyEnabled(healthyId, false)
            assertFalse(ready().plugins.single { it.identity == healthyId }.enabled)
            manager.setFeatureGloballyEnabled(healthyId, true)
            assertTrue(ready().plugins.single { it.identity == healthyId }.enabled)
            assertThrows(IllegalArgumentException::class.java) { manager.removeRejectedDistribution(healthy.archiveSha256) }
            bootstrap.uninstallPlugin("invalid:$digest")
            assertFalse(Files.exists(rejectedDirectory))
            assertTrue(manager.managementSnapshot().invalidDistributions.isEmpty())
            assertTrue(Files.exists(healthy.directory.resolve("archive.zip")))
            assertEquals("org.lsposed.lsprivilege.firstparty.diagnose", retained.javaClass.getMethod("getId").invoke(retained))
        } finally { runtime?.close(); root.toFile().deleteRecursively() }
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
            for (mutation in listOf("provider", "native")) {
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
                    val path = jar.keys.first { it.startsWith("jni/") && it.endsWith(".so") }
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
