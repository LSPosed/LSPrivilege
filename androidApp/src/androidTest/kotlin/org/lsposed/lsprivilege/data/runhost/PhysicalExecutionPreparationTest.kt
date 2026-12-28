package org.lsposed.lsprivilege.data.runhost

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.lsposed.lsprivilege.core.runhost.RunHostCode
import org.lsposed.lsprivilege.run.IRunHost
import org.lsposed.lsprivilege.run.RunExecutionInputParcel
import org.lsposed.lsprivilege.run.RunExecutionPreparation
import org.lsposed.lsprivilege.runhost.appuid.AppUidRunHostService
import org.lsposed.lsprivilege.plugin.core.PluginMetadataCodec
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhysicalExecutionPreparationTest {
    @Test
    fun appUidBinderCommitsPhysicalWorkspaceAndCloseDestroysItWithoutExecutingPlugin() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runId = "7".repeat(32)
        val generation = 5L
        val manifest = """
            {"format":{"major":2,"minor":0},"plugin":{"id":"dev.lsprivilege.preparefixture","versionCode":1,"versionName":"1"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[],
             "main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        val manifestBytes = manifest.encodeToByteArray()
        val digest = sha256(manifestBytes)
        val manifestFileId = "dev.lsprivilege.preparefixture:1:plugin.conf"
        val descriptor = """
            {"format":2,"hostApiMajor":2,"hostApiMinor":0,"kind":"ATTACK_ROOT","executionDomain":"HOST","locale":"en",
             "modules":[{"pluginId":"dev.lsprivilege.preparefixture","moduleId":"main"}],
             "files":[{"id":"$manifestFileId","pluginId":"dev.lsprivilege.preparefixture","relativePath":"plugin.conf","role":"MANIFEST","size":${manifestBytes.size},"sha256":"$digest"}],
             "artifacts":[]}
        """.trimIndent().encodeToByteArray()
        val source = Files.write(context.cacheDir.toPath().resolve("physical-$runId.json"), manifestBytes)
        val descriptorSource = Files.write(context.cacheDir.toPath().resolve("physical-$runId-descriptor.bin"), descriptor)
        val descriptorFd = ParcelFileDescriptor.open(descriptorSource.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
        val workspace = context.noBackupFilesDir.toPath().resolve("plugin-run/sessions/$runId")
        workspace.toFile().deleteRecursively()

        val connected = CompletableDeferred<IRunHost>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(IRunHost.Stub.asInterface(service))
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent(context, AppUidRunHostService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            val host = withTimeout(10_000L) { connected.await() }
            ParcelFileDescriptor.open(source.toFile(), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val request = RunExecutionPreparation().also { preparation ->
                    preparation.runId = runId
                    preparation.generation = generation
                    preparation.descriptor = RunExecutionInputParcel().also { input ->
                        input.fileId = "descriptor"
                        input.byteCount = descriptor.size.toLong()
                        input.sha256 = sha256(descriptor)
                        input.fd = descriptorFd
                    }
                    preparation.inputs = listOf(RunExecutionInputParcel().also { input ->
                        input.fileId = manifestFileId
                        input.byteCount = manifestBytes.size.toLong()
                        input.sha256 = digest
                        input.fd = fd
                    })
                }
                assertEquals(RunHostCode.OK.wireValue, host.prepareExecution(request))
            }
            assertTrue(Files.isRegularFile(workspace.resolve("plugins/dev.lsprivilege.preparefixture/1-android-arm64-31/plugin.conf")))
            assertEquals(RunHostCode.OK.wireValue, host.requestClose(runId, generation))
            assertFalse(Files.exists(workspace))
            host.destroy()
        } finally {
            runCatching { context.unbindService(connection) }
            descriptorFd.close()
            Files.deleteIfExists(descriptorSource)
            Files.deleteIfExists(source)
            workspace.toFile().deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
