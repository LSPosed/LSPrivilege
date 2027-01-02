package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.nio.file.Files
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.ResourceReadResult
import org.lsposed.lsprivilege.plugin.api.read

@Operation(id = "diagnose.version", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionOperation {
    fun environmentContext(): org.lsposed.lsprivilege.plugin.api.PluginContext = PluginEnv.context
    fun environmentModule(): org.lsposed.lsprivilege.plugin.api.PluginModule = PluginEnv.module

    private val calls = AtomicInteger()
    private val defaultCalls = AtomicInteger()
    private val domainMarkerKey = stringPreferencesKey("diagnose.domain.marker")

    fun manifestView() = PluginEnv.context.manifest

    fun packagedResourceLibrary() = PluginEnv.context.resourceLibrary

    fun packagedResourceType() = org.lsposed.lsprivilege.plugin.api.ResourceType.of<DiagnosePlanDocument>(
        "diagnose.packaged-plan", DiagnosePlanFormat.currentContract)

    suspend fun privateResourceValues(): List<String> {
        val created = PluginEnv.module.storage.resolveData("reader-created.txt")
        Files.deleteIfExists(created)
        val incompatible = PluginEnv.context.resourceLibrary.read<DiagnosePlanGroupSetHeading>(key = "version")
        check(incompatible is ResourceReadResult.NotCovered) { "$incompatible" }
        check(Files.notExists(created)) { "An incompatible collection request must not construct the reader" }
        val result = PluginEnv.context.resourceLibrary.read<DiagnosePlanGroupHeading>(key = "version")
        check(result is ResourceReadResult.Value) { "$result" }
        return result.value.rows.map { it.displayName }
    }

    fun defaultSnapshot(step: Int = defaultCalls.incrementAndGet(), text: String? = "${DiagnoseLateVersion.read()}:$step"): String =
        "$step:$text"

    fun <T> defaultCopy(value: T, copy: T = value): T = copy

    suspend fun defaultWide(value: Long = 9L, fraction: Double = 2.5): String {
        delay(1)
        return "${DiagnoseLateVersion.read()}:$value:$fraction"
    }

    fun jnaSnapshot(): String = DiagnoseNativeVersion.jnaRead()

    fun nativeSnapshot(): String = DiagnoseNativeVersion.read()

    fun self(): DiagnoseVersionOperation = this

    data class PublicValue<T>(val value: T)

    fun publicValue(): PublicValue<String> = PublicValue(identity())

    fun publicIdentity(value: PublicValue<String> = publicValue()): String = value.value

    private var peer: DiagnoseVersionOperation? = null

    private class Peer(val value: DiagnoseVersionOperation)

    private fun retainPeer(other: DiagnoseVersionOperation): DiagnoseVersionOperation = extractPeer(Peer(other))

    private fun extractPeer(peer: Peer): DiagnoseVersionOperation =
        if (peer.value === this) this else peer.value

    fun peerIdentity(other: DiagnoseVersionOperation = this): String {
        peer = other
        return arrayOf(retainPeer(requireNotNull(peer))).single().identity()
    }

    fun selfDefault(value: Long = 9L, fraction: Double = 2.5): DiagnoseVersionOperation {
        check(value == 9L && fraction == 2.5)
        return this
    }

    fun identity(): String = listOf(PluginEnv.context.plugin.release.toString(), PluginEnv.context.plugin.release.toString(),
        PluginEnv.module.identity.moduleId, PluginEnv.module.identity.plugin.release.toString()).joinToString("|")

    suspend fun packagedArtifactSnapshot(): org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot {
        val record = PluginEnv.context.artifacts.observe("diagnose.packaged").first().single {
            (it.origin as? org.lsposed.lsprivilege.plugin.api.ArtifactOrigin.Package)?.resource?.module == PluginEnv.module.identity
        }
        check(record.owner == org.lsposed.lsprivilege.plugin.api.PluginCoordinate(
            PluginEnv.context.plugin.release.authorPackage, PluginEnv.context.plugin.release.groupPackage, PluginEnv.context.plugin.release.id))
        check(record.retention == org.lsposed.lsprivilege.plugin.api.ArtifactRetention.PACKAGE)
        return PluginEnv.context.artifacts.snapshot(record.ref)
    }

    suspend fun cancelledArtifactImport(): Boolean = DiagnoseContextServices.cancelledArtifactImport(PluginEnv.context)

    suspend fun resourceCount(): Int = DiagnoseContextServices.resourceCount(PluginEnv.context)

    suspend fun setDomainMarker(value: String) {
        PluginEnv.module.settings.edit { it[domainMarkerKey] = value }
        Files.write(PluginEnv.module.storage.resolveData("domain-marker.txt"), value.encodeToByteArray())
    }

    suspend fun domainSettings(): String? = PluginEnv.module.settings.data.first()[domainMarkerKey]

    suspend fun setDomainSettings(value: String) {
        PluginEnv.module.settings.edit { it[domainMarkerKey] = value }
    }

    suspend fun domainStorage(): String? {
        val path = PluginEnv.module.storage.resolveData("domain-marker.txt")
        return if (Files.exists(path)) Files.readAllBytes(path).decodeToString() else null
    }

    fun storagePath(relative: String): String = PluginEnv.module.storage.resolveData(relative).toString()

    fun storageRoot(): String = PluginEnv.module.storage.dataRoot.toString()

    suspend fun snapshot(): String {
        delay(1)
        val version = DiagnoseLateVersion.read()
        check(PluginEnv.module.identity.plugin == PluginEnv.context.plugin)
        val file = PluginEnv.context.files.open("diagnose.fixture", null) as org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult.Found
        check(read(file.source) == "diagnose-context-services")
        val bundle = PluginEnv.context.localization.openBundle("diagnose", "fr") as org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult.Found
        check(bundle.actualLocale == "en")
        val messages = kotlinx.serialization.json.Json.parseToJsonElement(read(bundle.source)) as kotlinx.serialization.json.JsonObject
        check(messages["contextServices"] == kotlinx.serialization.json.JsonPrimitive("ready"))
        val setting = stringPreferencesKey("diagnose.frozen.$version")
        PluginEnv.module.settings.edit { it[setting] = identity() }
        check(PluginEnv.module.settings.data.first()[setting] == identity())
        check(DiagnoseContextServices.artifactRoundTrip(PluginEnv.context, identity()))
        DiagnoseContextServices.resourceRoundTrip(PluginEnv.context, identity())
        PluginEnv.module.logger("diagnose.frozen").debug("Frozen caller services remain available for {}", version)
        return "$version:${calls.incrementAndGet()}"
    }
    private fun read(source: org.lsposed.lsprivilege.plugin.api.PluginReadableSource): String = source.use {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val count = it.read(buffer, 0, buffer.size)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
        output.toString("UTF-8").trim()
    }
}
