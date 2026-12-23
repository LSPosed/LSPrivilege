package org.lsposed.lsprivilege.plugin.host.osgi

import android.content.Context
import android.net.Uri
import org.lsposed.lsprivilege.data.plugin.AndroidContentUriPluginArchiveSource
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.host.*

internal sealed interface StandardHostManagement {
    data object Loading : StandardHostManagement
    data class Available(val snapshot: PluginManagementSnapshot) : StandardHostManagement
    data class Failed(val detail: String) : StandardHostManagement
}

/** Composition root: management and application services never retain a caller definition graph. */
internal class AndroidStandardPluginHost(context: Context, val manager: PluginManager) {
    private val application = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val services = AndroidStandardContextServices(application, application.noBackupFilesDir.toPath().resolve("standard-plugin-services"), scope)
    private val state = MutableStateFlow<StandardHostManagement>(StandardHostManagement.Loading)
    val management = state.asStateFlow()
    fun refreshManagement() {
        state.value = try { StandardHostManagement.Available(manager.refreshManagement()) }
        catch (error: Exception) { StandardHostManagement.Failed(error.message ?: error.toString()) }
    }
    /** Imports standard bytes without enabling a Feature or constructing a caller. Installation errors propagate unchanged. */
    fun installDistribution(uri: Uri, expectedLength: Long? = null, expectedSha256: String? = null) {
        manager.installDistribution(AndroidContentUriPluginArchiveSource(application.contentResolver, uri, expectedLength, expectedSha256))
        refreshManagement()
    }
    fun prepareCaller(domainId: String, expectedRevision: Long? = null,
        workRoot: Path = application.cacheDir.toPath(),
        platform: PackagedAndroidPlatformRuntime = packagedPlatform()): AndroidStandardCallerPreparation {
        val captured = manager.captureStandardPreparation(domainId, expectedRevision)
        return AndroidStandardCallerPreparation(manager, captured,
            AndroidProviderPreparation(captured, workRoot, platform, android.os.Build.SUPPORTED_ABIS.first()), services)
    }
    private fun packagedPlatform(): PackagedAndroidPlatformRuntime {
        val resource = checkNotNull(javaClass.classLoader!!.getResource("osgi-runtime/platform-runtime-android.zip")) { "APK platform runtime is missing" }
        return PackagedAndroidPlatformRuntime(resource.toString(), resource.openStream().use { it.readBytes() })
    }
}

/** Caller owns this attempt before its first filesystem or framework side effect. */
class AndroidStandardCallerPreparation internal constructor(
    private val manager: PluginManager,
    internal val input: StandardPreparationInput,
    internal val preparation: AndroidProviderPreparation,
    private val services: AndroidStandardContextServices,
) : AutoCloseable {
    private var definitions: org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph? = null
    private var plan: StandardBindingPlan? = null
    private var acquired = false
    private var metadataStarted = false
    private var consumed = false
    @Synchronized internal fun acquireInputs() { preparation.acquireInputs(manager); acquired = true }
    @Synchronized internal fun startMetadata() {
        if (!acquired) acquireInputs()
        preparation.startMetadata()
        metadataStarted = true
    }
    @Synchronized internal fun prepareDefinitions(): StandardBindingPlan {
        check(!consumed && definitions == null)
        if (!metadataStarted) startMetadata()
        val frozen = preparation.bindingPlan()
        val lifetime = preparation.materialLifetime
        val graph = OsgiCallerDefinitionGraph.create(preparation.registry, frozen.providers.map { provider ->
            val publication = provider.publication
            val source = preparation.copiedSource(publication.bundleId, publication.bundleSha256)
            OsgiDefinitionBinding(provider.exactKey, preparation.providerReference(provider), { operations, extensions ->
                services.context(input, publication, source, lifetime, operations, extensions)
            }, provider.dependencyKeys, provider.collectionKeys, provider.operations, provider.extensions,
                provider.operationDiagnostics, provider.extensionDiagnostics, provider.constructionDiagnostics)
        })
        definitions = graph
        plan = frozen
        return frozen
    }
    /** Metadata retirement never closes or gates the returned ordinary object. */
    @Synchronized fun createCaller(): Any {
        check(!consumed) { "Caller preparation has already been consumed or closed" }
        val graph = definitions ?: run { prepareDefinitions(); checkNotNull(definitions) }
        val key = checkNotNull(plan).callerKey
        // Each definition already holds its own Context and token; no input owner gap is possible.
        preparation.transferMaterials()
        consumed = true
        try { return graph.get(key) }
        finally { definitions = null; plan = null }
    }
    @Synchronized override fun close() {
        preparation.close()
        consumed = true
        definitions = null
        plan = null
    }
}
