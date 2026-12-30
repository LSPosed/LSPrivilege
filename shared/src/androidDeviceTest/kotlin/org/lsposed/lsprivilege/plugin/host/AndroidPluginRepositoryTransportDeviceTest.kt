package org.lsposed.lsprivilege.plugin.host

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfig
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryInstallRequest
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryPinnedKey
import org.lsposed.lsprivilege.plugin.host.distribution.UrlConnectionPluginRepositoryTransport
import org.lsposed.lsprivilege.plugin.host.distribution.RepositorySignatureProvider

@RunWith(AndroidJUnit4::class)
class AndroidPluginRepositoryTransportDeviceTest {
    @Test
    fun realUrlConnectionVerifiesCatalogAndInstallsExactArchive() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "plugin-repository-http-")
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newSingleThreadExecutor()
        try {
            val loader = javaClass.classLoader!!
            val generated = requireNotNull(loader.getResourceAsStream("diagnose-distributions/remote/repository-catalog.json")).use { it.readBytes() }
            val key = KeyPairGenerator.getInstance("Ed25519", RepositorySignatureProvider.instance).generateKeyPair()
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            val now = System.currentTimeMillis()
            val catalog = org.json.JSONObject(generated.decodeToString()).apply {
                put("repositoryId", "device")
                put("generation", 1)
                put("issuedAtEpochMillis", now - 1_000)
                put("expiresAtEpochMillis", now + 60_000)
            }.toString().encodeToByteArray()
            val signature = Signature.getInstance("Ed25519", RepositorySignatureProvider.instance).run {
                initSign(key.private)
                update(catalog)
                sign()
            }
            val signatureDocument = """
                {"keyId":"device-key","signature":"${Base64.getEncoder().encodeToString(signature)}"}
            """.trimIndent().encodeToByteArray()
            val responses = mapOf(
                "/repository-catalog.json" to catalog,
                "/repository-catalog.json.sig" to signatureDocument,
            )
            val served = executor.submit {
                repeat(3) {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        val path = reader.readLine().split(' ')[1]
                        while (!reader.readLine().isNullOrEmpty()) {
                            // Consume request headers before serving the fixed test response.
                        }
                        val body = responses[path] ?: requireNotNull(loader.getResourceAsStream("diagnose-distributions/remote$path")) {
                            "unexpected device test path $path"
                        }.use { it.readBytes() }
                        socket.getOutputStream().buffered().use { output ->
                            output.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
                            output.write(body)
                        }
                    }
                }
            }
            val manager = PluginManager(root)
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

            val catalogView = manager.refreshRepository("device", UrlConnectionPluginRepositoryTransport)
            val entry = catalogView.entries.single()
            val identity = entry.identity
            val location = entry.locations.single()
            val ticket = manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("device", 1, identity, explicit = true, allowDowngrade = false, archiveUrl = location),
            )
            val installed = manager.installRepository(ticket, UrlConnectionPluginRepositoryTransport)

            assertEquals(identity.installation, InstalledFeatureIdentity(installed.archiveSha256, installed.releases.single().identity))
            assertTrue(manager.refreshManagement().activations.isEmpty())
            val snapshot = PluginManager(root).refreshManagement()
            val provenance = requireNotNull(snapshot.standardDistributions.single().source)
            assertEquals(PluginArchiveSourceKind.REPOSITORY, provenance.kind)
            assertEquals("device-key", provenance.verifiedKeyId)
            assertEquals(1, snapshot.standardDistributions.size)
            assertEquals(entry.presentation.versionCode,
                installed.bundleFor(identity.release, "main").description.presentation.versionCode)
            assertTrue(entry.presentation.versionCode > Int.MAX_VALUE.toLong())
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

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

}
