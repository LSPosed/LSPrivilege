package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.lang.reflect.InvocationTargetException
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginFileMetadata
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginManifest
import org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef
import org.lsposed.lsprivilege.plugin.api.PluginManifestPresentation
import org.lsposed.lsprivilege.plugin.api.PluginManifestView
import org.lsposed.lsprivilege.plugin.api.PluginReadableSource
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution
import org.lsposed.lsprivilege.plugin.host.distribution.PluginPresentationDescription
import org.lsposed.lsprivilege.plugin.host.distribution.sha256

/** A page can retain this value after its exact installation has been withdrawn. */
internal fun staticPluginManifestIcon(
    distribution: InstalledPluginDistribution,
    release: PluginReleaseIdentity,
): PluginManifestIconRef? {
    val description = distribution.bundleFor(release, "main").description
    val icon = description.presentation.icon ?: return null
    return manifestField {
        val bundle = distribution.bundleFor(release, icon.moduleId)
        val file = description.content.getValue("files").jsonArray.single { element ->
            val item = element.jsonObject
            item["id"]?.jsonPrimitive?.content == icon.resourceId &&
                (item["moduleId"]?.jsonPrimitive?.content ?: "main") == icon.moduleId
        }.jsonObject
        require(file.getValue("kind").jsonPrimitive.content == "file")
        val path = file.getValue("path").jsonPrimitive.content
        requireArchivePath(path)
        val archivePath = distribution.bundleFile(bundle)
        requireNoFollowFile(distribution.directory, archivePath)
        require(sha256File(archivePath) == bundle.sha256) { "Plugin icon owner content differs from its exact identity" }
        val bytes = ZipFile(archivePath.toFile()).use { archive ->
            val entry = requireNotNull(archive.getEntry(path)) { "Missing plugin icon: $path" }
            require(!entry.isDirectory)
            archive.getInputStream(entry).use { it.readBytes() }
        }
        val owner = ModuleIdentity(PluginIdentity(release, distribution.archiveSha256), icon.moduleId, bundle.sha256)
        val metadata = PluginFileMetadata(icon.resourceId, file["mediaType"]?.jsonPrimitive?.content,
            bytes.size.toLong(), sha256(bytes))
        PluginManifestIconRef(owner, icon.resourceId) {
            val input = ByteArrayInputStream(bytes)
            PluginFileOpenResult.Found(metadata, object : PluginReadableSource {
                override val size = metadata.size
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
                override fun close() = input.close()
            })
        }
    }
}

internal class ContextPluginManifestView(
    override val plugin: PluginIdentity,
    private val locale: StateFlow<String>,
    private val metadata: PluginPresentationDescription,
    private val staticIcon: PluginManifestIconRef?,
    implementation: () -> PluginManifest?,
    private val context: org.lsposed.lsprivilege.plugin.api.PluginContext,
    private val dynamicIcon: (String) -> PluginManifestIconRef?,
) : PluginManifestView {
    override val versionName: String = metadata.versionName ?: plugin.release.version
    override val versionCode: Int? = metadata.versionCode
    override val author: String? = metadata.author
    override val updateUrl: String? = metadata.updateUrl
    private fun fallback(language: String) = PluginManifestPresentation(language,
        metadata.displayName ?: plugin.release.artifactId, metadata.description, staticIcon)
    private val latest = MutableStateFlow(fallback(locale.value))
    private val evaluation = Mutex()
    private var evaluatedGeneration = -1L
    private val localeLock = Any()
    private var observedLocale = locale.value
    private var localeGeneration = 0L
    private val authored by lazy(implementation)

    // Subscription owns the work. No global coroutine or registry retains an otherwise dead Context.
    @OptIn(InternalCoroutinesApi::class)
    override val presentation: StateFlow<PluginManifestPresentation> = object : StateFlow<PluginManifestPresentation> {
        override val value: PluginManifestPresentation get() = latest.value.takeIf { it.locale == locale.value }
            ?: fallback(locale.value)
        override val replayCache: List<PluginManifestPresentation> get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<PluginManifestPresentation>): Nothing = coroutineScope {
            val subscription = this
            val observer = launch {
                var request: Job? = null
                locale.collect { language ->
                    val generation = synchronized(localeLock) {
                        if (observedLocale != language) {
                            observedLocale = language
                            localeGeneration++
                            latest.value = fallback(language)
                        }
                        localeGeneration
                    }
                    request?.cancel()
                    request = launch(Dispatchers.Default) {
                        try {
                            evaluate(language, generation)
                        } catch (cancelled: CancellationException) {
                            // A callback cancellation belongs to this subscription; replacing an old locale does not.
                            if (isActive) subscription.cancel(cancelled)
                            throw cancelled
                        }
                    }
                }
            }
            try {
                combine(locale, latest) { language, values ->
                    values.takeIf { it.locale == language } ?: fallback(language)
                }.distinctUntilChanged().collect(collector)
                error("Manifest StateFlow collection completed")
            } finally {
                observer.cancel()
            }
        }
    }

    private suspend fun evaluate(language: String, generation: Long) = evaluation.withLock {
        if (synchronized(localeLock) { generation != localeGeneration }) return@withLock
        if (evaluatedGeneration == generation && latest.value.locale == language) return@withLock
        if (locale.value != language) return@withLock
        latest.value = fallback(language)
        val manifest = manifestField { authored }
        val values = if (manifest == null) fallback(language) else PluginManifestPresentation(language,
            manifestField { manifest.displayName(context)?.takeIf(String::isNotBlank) }
                ?: metadata.displayName ?: plugin.release.artifactId,
            manifestField { manifest.description(context) } ?: metadata.description,
            manifestField { manifest.icon(context)?.takeIf(String::isNotBlank)?.let(dynamicIcon) } ?: staticIcon,
        )
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        synchronized(localeLock) {
            if (locale.value == language && localeGeneration == generation) {
                latest.value = values
                evaluatedGeneration = generation
            }
        }
    }
}

private inline fun <T> manifestField(read: () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: InvocationTargetException) {
    val cause = failure.targetException
    if (cause is CancellationException) throw cause
    if (cause is Error) throw cause
    null
} catch (_: Exception) {
    null
}
