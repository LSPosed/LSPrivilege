package org.lsposed.lsprivilege.plugin.host

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfig
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryInstallRequest
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryPinnedKey
import org.lsposed.lsprivilege.plugin.host.distribution.UrlConnectionPluginRepositoryTransport

@RunWith(AndroidJUnit4::class)
class AndroidPluginRepositoryTransportDeviceTest {
    @Test
    fun realUrlConnectionVerifiesCatalogAndInstallsExactArchive() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "plugin-repository-http-")
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newSingleThreadExecutor()
        try {
            val archive = archiveBytes()
            val identity = PluginPackageIdentity(
                PluginCoordinate("dev.fixture", PLUGIN_ID),
                1,
                TargetModel(PlatformModel.ANDROID, ArchitectureModel.ARM64, 31),
            )
            val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            val now = System.currentTimeMillis()
            val catalog = """
                {"schemaVersion":1,"repositoryId":"device","generation":1,"issuedAtEpochMillis":${now - 1_000},"expiresAtEpochMillis":${now + 60_000},"entries":[{"identity":{"groupId":"dev.fixture","pluginId":"$PLUGIN_ID","versionCode":1,"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"archiveUrl":"$baseUrl/package.zip","archiveLength":${archive.size},"archiveSha256":"${sha256(archive)}","changelog":null}]}
            """.trimIndent().encodeToByteArray()
            val signature = Signature.getInstance("Ed25519").run {
                initSign(key.private)
                update(catalog)
                sign()
            }
            val signatureDocument = """
                {"keyId":"device-key","signature":"${Base64.getEncoder().encodeToString(signature)}"}
            """.trimIndent().encodeToByteArray()
            val responses = mapOf(
                "/catalog.json" to catalog,
                "/catalog.json.sig" to signatureDocument,
                "/package.zip" to archive,
            )
            val served = executor.submit {
                repeat(3) {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        val path = reader.readLine().split(' ')[1]
                        while (!reader.readLine().isNullOrEmpty()) {
                            // Consume request headers before serving the fixed test response.
                        }
                        val body = requireNotNull(responses[path]) { "unexpected device test path $path" }
                        socket.getOutputStream().buffered().use { output ->
                            output.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
                            output.write(body)
                        }
                    }
                }
            }
            val manager = PluginManager(root, compatibility())
            manager.putRepositoryConfig(
                PluginRepositoryConfig(
                    repositoryId = "device",
                    baseUrl = baseUrl,
                    pinnedKeys = listOf(
                        PluginRepositoryPinnedKey(
                            "device-key",
                            Base64.getEncoder().encodeToString(key.public.encoded),
                        ),
                    ),
                ),
            )

            manager.refreshRepository("device", UrlConnectionPluginRepositoryTransport)
            val ticket = manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("device", 1, identity, explicit = true, allowDowngrade = false),
            )
            val installed = manager.installRepository(ticket, UrlConnectionPluginRepositoryTransport)

            assertEquals(identity, installed.identity)
            assertTrue(manager.selectionSnapshot().selections.isEmpty())
            val provenance = manager.refreshManagement().installations.single().provenance
                as PluginProvenanceDiagnostic.Valid
            assertEquals(PluginArchiveSourceKind.REPOSITORY, provenance.record.source.kind)
            assertEquals("device-key", provenance.record.source.verifiedKeyId)
            served.get(5, TimeUnit.SECONDS)
        } finally {
            server.close()
            executor.shutdownNow()
            root.toFile().deleteRecursively()
        }
    }

    private fun compatibility() = HostCompatibility(
        platform = PlatformModel.ANDROID,
        architecture = ArchitectureModel.ARM64,
        platformVersion = Build.VERSION.SDK_INT,
        hostApiMajor = 2,
        hostApiMinor = 0,
    )

    private fun archiveBytes(): ByteArray {
        val manifest = """
            {"format":2,"apiVersion":2,"plugin":{"groupId":"dev.fixture","pluginId":"$PLUGIN_ID","versionCode":1,"versionName":"1"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("plugin.conf"))
                zip.write(manifest.encodeToByteArray())
                zip.closeEntry()
            }
            output.toByteArray()
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private companion object {
        val PLUGIN_ID = "device.repository.${UUID.randomUUID().toString().replace("-", "")}"
    }
}
