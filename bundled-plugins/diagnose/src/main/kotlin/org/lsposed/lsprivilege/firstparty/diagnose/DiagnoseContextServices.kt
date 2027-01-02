package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.lsposed.lsprivilege.plugin.api.ArtifactIngestResult
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginReadableSource
import org.lsposed.lsprivilege.plugin.api.ReadablePayload

internal object DiagnoseContextServices {
    private val appMarkerKey = stringPreferencesKey("diagnose.app.marker")
    private val artifactIdKey = stringPreferencesKey("diagnose.artifact.id")
    private val artifactKindKey = stringPreferencesKey("diagnose.artifact.kind")
    private val artifactDigestKey = stringPreferencesKey("diagnose.artifact.digest")

    private val resourceType = org.lsposed.lsprivilege.plugin.api.ResourceType.of<String>("diagnose.frozen.resource")

    suspend fun resourceCount(context: PluginContext): Int = PluginEnv.context.resourceLibrary.query(resourceType).size

    suspend fun resourceRoundTrip(context: PluginContext, value: String) {
        val library = PluginEnv.context.resourceLibrary
        val result = library.create(resourceType, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value))
            as org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.Committed
        val read = library.read(resourceType, result.record.ref, result.record.ref.revision)
            as org.lsposed.lsprivilege.plugin.api.ResourceReadResult.Value
        check(read.value == value)
    }

    suspend fun artifactRoundTrip(context: PluginContext, value: String): Boolean {
        val result = PluginEnv.context.artifacts.ingest(ARTIFACT_KIND, "Frozen caller marker", "text/plain",
            ByteArrayPayload(value.encodeToByteArray()))
        val ref = (result as? ArtifactIngestResult.Committed)?.ref
            ?: error("Diagnose artifact ingest failed: $result")
        return PluginEnv.context.artifacts.open(ref).use(::readUtf8) == value
    }

    suspend fun cancelledArtifactImport(context: PluginContext): Boolean = supervisorScope {
        val kind = "diagnose.cancelled.import"
        val before = PluginEnv.context.artifacts.observe(kind).first()
        var reads = 0
        var closed = false
        var cancellationObserved = false
        val import = launch {
            val job = currentCoroutineContext().job
            val payload = object : ReadablePayload {
                override fun open() = object : ArtifactReader {
                    override val size = 1L
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        reads++
                        if (reads > 1) return -1
                        buffer[offset] = 42
                        job.cancel()
                        return 1
                    }
                    override fun close() { closed = true }
                }
            }
            try {
                PluginEnv.context.artifacts.ingest(kind, "Cancelled import", "application/octet-stream", payload)
            } catch (_: CancellationException) {
                cancellationObserved = true
            }
        }
        import.join()
        cancellationObserved && reads == 1 && closed && PluginEnv.context.artifacts.observe(kind).first() == before
    }

    suspend fun prepareApp(context: PluginContext) {
        Files.writeString(
            PluginEnv.module.storage.resolveData("app-context.marker"),
            APP_MARKER,
            StandardCharsets.UTF_8,
        )
        val artifact = when (val result = PluginEnv.context.artifacts.ingest(
            kind = ARTIFACT_KIND,
            displayName = "Diagnose context marker",
            mediaType = "text/plain",
            payload = ByteArrayPayload(APP_MARKER.encodeToByteArray()),
        )) {
            is ArtifactIngestResult.Committed -> result.ref
            is ArtifactIngestResult.Failed -> error("Diagnose artifact ingest failed: ${result.code}")
        }
        PluginEnv.module.settings.edit { preferences ->
            preferences[appMarkerKey] = APP_MARKER
            preferences[artifactIdKey] = artifact.id
            preferences[artifactKindKey] = artifact.kind
            preferences[artifactDigestKey] = artifact.digest
        }
        PluginEnv.module.logger("diagnose.context.app").info("Diagnose App context services prepared")
    }

    suspend fun workerChecks(context: PluginContext): List<DiagnoseCheckResult> {
        val packageFile = (PluginEnv.context.files.open("diagnose.fixture") as? PluginFileOpenResult.Found)
            ?.source?.use(::readUtf8)?.trim()
        val bundle = PluginEnv.context.localization.openBundle("diagnose")
        val bundleText = (bundle as? PluginBundleOpenResult.Found)?.source?.use(::readUtf8)
        val marker = runCatching {
            Files.readString(PluginEnv.module.storage.resolveData("app-context.marker"), StandardCharsets.UTF_8)
        }.getOrNull()
        val settings = PluginEnv.module.settings.data.first()
        val settingsMarker = settings[appMarkerKey]
        val artifactRef = runCatching {
            ArtifactRef(
                requireNotNull(settings[artifactIdKey]),
                requireNotNull(settings[artifactKindKey]),
                requireNotNull(settings[artifactDigestKey]),
            )
        }.getOrNull()
        val artifactMarker = artifactRef?.let { ref ->
            runCatching { PluginEnv.context.artifacts.open(ref).use(::readUtf8) }.getOrNull()
        }
        val cache = PluginEnv.module.storage.resolveCache("worker-context.marker")
        val temporary = PluginEnv.module.storage.resolveTemporary("worker-context.marker")
        Files.writeString(cache, WORKER_MARKER, StandardCharsets.UTF_8)
        Files.writeString(temporary, WORKER_MARKER, StandardCharsets.UTF_8)
        PluginEnv.module.logger("diagnose.context.worker").info(
            "Diagnose worker context services verified for locale {}",
            PluginEnv.context.localization.locale.value,
        )
        return listOf(
            DiagnoseCheckResult(
                "plugin-file",
                packageFile == "diagnose-context-services",
                packageFile ?: "Plugin package resource was unavailable",
            ),
            DiagnoseCheckResult(
                "plugin-localization",
                bundleText?.contains("contextServices") == true,
                (bundle as? PluginBundleOpenResult.Found)?.actualLocale
                    ?: "Plugin localization bundle was unavailable",
            ),
            DiagnoseCheckResult(
                "plugin-storage",
                marker == APP_MARKER && Files.readString(cache) == WORKER_MARKER && Files.readString(temporary) == WORKER_MARKER,
                "App persistent data and worker cache/temporary roots were isolated and readable",
            ),
            DiagnoseCheckResult(
                "plugin-settings",
                settingsMarker == APP_MARKER,
                settingsMarker ?: "Plugin settings marker was unavailable",
            ),
            DiagnoseCheckResult(
                "plugin-artifact-store",
                artifactMarker == APP_MARKER,
                artifactMarker ?: "Plugin ArtifactStore marker was unavailable",
            ),
        )
    }

    private fun readUtf8(source: PluginReadableSource): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
        }
        return output.toString("UTF-8")
    }

    private fun readUtf8(source: ArtifactReader): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
        }
        return output.toString("UTF-8")
    }

    private class ByteArrayPayload(private val bytes: ByteArray) : ReadablePayload {
        override fun open(): ArtifactReader = object : ArtifactReader {
            private var offset = 0
            override val size: Long = bytes.size.toLong()

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                require(offset >= 0 && length >= 0 && offset + length <= buffer.size)
                if (this.offset == bytes.size) return -1
                val count = minOf(length, bytes.size - this.offset)
                bytes.copyInto(buffer, offset, this.offset, this.offset + count)
                this.offset += count
                return count
            }

            override fun close() = Unit
        }
    }

    private const val APP_MARKER = "app-context-ready"
    private const val WORKER_MARKER = "worker-context-ready"
    private const val ARTIFACT_KIND = "diagnose-context"
}
