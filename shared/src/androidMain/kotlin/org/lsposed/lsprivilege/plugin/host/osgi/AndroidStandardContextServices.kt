package org.lsposed.lsprivilege.plugin.host.osgi

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.*
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.ThreadContext
import org.apache.logging.log4j.spi.ExtendedLogger
import org.apache.logging.log4j.spi.ExtendedLoggerWrapper
import org.lsposed.lsprivilege.data.plugin.AndroidPluginLocaleSource
import org.lsposed.lsprivilege.data.plugin.androidPluginPreferencesStore
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.sha256

/** Application services own only persistent stores, never caller Contexts or ordinary products. */
internal class AndroidStandardContextServices(context: Context, private val root: Path, private val scope: CoroutineScope) {
    private val locale = AndroidPluginLocaleSource(context)
    private val stores = hashMapOf<Path, DataStore<Preferences>>()
    @Synchronized private fun settings(path: Path): DataStore<Preferences> = stores.getOrPut(path) { androidPluginPreferencesStore(path, scope) }

    fun context(input: StandardPreparationInput, publication: StandardPublicationRef, source: Path,
        lifetime: AndroidMaterialLifetime, operations: Operations, extensions: ExtensionArea): PluginContext {
        val plugin = PluginIdentity(publication.installation.featureId, publication.installation.archiveSha256)
        val module = ModuleIdentity(plugin, publication.bundleId, publication.bundleSha256)
        val id = plugin.feature
        // Data/settings follow the standard artifact family; cache and temporary files are exact-content owned.
        fun familyParts(value: org.osgi.service.feature.ID) = listOf(value.groupId, value.artifactId, value.type.orElse("jar"), value.classifier.orElse(""))
        val family = sha256((familyParts(id) + familyParts(module.artifact)).joinToString(":").toByteArray())
        val storage = StandardPluginStorage(root, family, "${plugin.archiveSha256}-${module.contentSha256}",
            source.parent.resolve("context-temporary").resolve(family), lifetime)
        val content = StandardBundleContent(input, publication, source, lifetime, locale.locale)
        val configuration = input.domain.record.configuration(publication)
        return OsgiPluginContext(plugin, module, configuration, operations, extensions, content,
            FileResourceLibrary(root.resolve("resources").resolve(family)), storage, content,
            settings(root.resolve("settings").resolve("$family.preferences_pb"))) { name ->
            StandardPluginLogger(LogManager.getLogger(name), mapOf("plugin.feature" to plugin.feature.toString(),
                "plugin.archiveSha256" to plugin.archiveSha256, "plugin.module" to module.artifact.toString(),
                "plugin.contentSha256" to module.contentSha256, "plugin.domain" to input.domain.record.hostDomainId))
        }
    }
}

private class StandardPluginStorage(root: Path, family: String, content: String, temporary: Path, private val retained: AndroidMaterialLifetime) : PluginStorage {
    override val dataRoot = root.resolve("data").resolve(family).also { Files.createDirectories(it) }
    override val cacheRoot = root.resolve("cache").resolve(family).resolve(content).also { Files.createDirectories(it) }
    override val temporaryRoot = temporary.also { Files.createDirectories(it) }
    private fun resolve(root: Path, value: String): Path = root.resolve(requireArchivePath(value)).normalize().also { require(it.startsWith(root)) }
    override fun resolveData(relative: String) = resolve(dataRoot, relative)
    override fun resolveCache(relative: String) = resolve(cacheRoot, relative)
    override fun resolveTemporary(relative: String) = resolve(temporaryRoot, relative)
}

private class StandardPluginLogger(delegate: org.apache.logging.log4j.Logger, private val facts: Map<String,String>) :
    ExtendedLoggerWrapper(delegate as ExtendedLogger, delegate.name, org.apache.logging.log4j.message.ParameterizedMessageFactory.INSTANCE) {
    override fun logMessage(fqcn: String, level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?,
        message: org.apache.logging.log4j.message.Message, throwable: Throwable?) {
        val previous = ThreadContext.getImmutableContext()
        try { ThreadContext.putAll(facts); super.logMessage(fqcn, level, marker, message, throwable) }
        finally { ThreadContext.clearMap(); ThreadContext.putAll(previous) }
    }
}

/** Bundle bytes are authoritative; the Feature copy is checked, never a second registration table. */
private class StandardBundleContent(input: StandardPreparationInput, publication: StandardPublicationRef, private val source: Path,
    private val lifetime: AndroidMaterialLifetime, override val locale: kotlinx.coroutines.flow.StateFlow<String>) : PluginFiles, PluginLocalization {
    private val projection: Result<JsonObject> = runCatching {
        val actual = JarFile(source.toFile()).use { jar ->
            val entry = requireNotNull(jar.getJarEntry("META-INF/lsprivilege/content.json")) { "Missing content projection" }
            jar.getInputStream(entry).use { Json.parseToJsonElement(it.readBytes().decodeToString()).jsonObject }
        }
        require(actual["schemaVersion"]?.jsonPrimitive?.int == 1) { "Unsupported content schema" }
        require(actual.keys == setOf("schemaVersion", "files", "localization")) { "Malformed content projection fields" }
        val files = actual.getValue("files").jsonArray.map { it.jsonObject }
        require(files.map { it.getValue("id").jsonPrimitive.content }.distinct().size == files.size) { "Repeated content resource ID" }
        val locales = actual.getValue("localization").jsonArray.map { it.jsonObject }
        require(locales.map { it.getValue("namespace").jsonPrimitive.content to canonicalPluginLocale(it.getValue("locale").jsonPrimitive.content) }.distinct().size == locales.size) { "Repeated localization identity" }
        require(locales.groupBy { it.getValue("namespace").jsonPrimitive.content }.values.all { group -> group.count { it.getValue("default").jsonPrimitive.boolean } <= 1 }) { "Repeated default locale" }
        val feature = input.features.single { it.installation == publication.installation }
        val service = java.util.ServiceLoader.load(org.osgi.service.feature.FeatureService::class.java,
            org.osgi.service.feature.FeatureService::class.java.classLoader).single()
        val featureModel = feature.featureJson.inputStream().reader(Charsets.UTF_8).use(service::readFeature)
        val extension = requireNotNull(featureModel.extensions["lsprivilege.content"]) { "Missing Feature content projection" }
        require(extension.type == org.osgi.service.feature.FeatureExtension.Type.JSON && extension.kind == org.osgi.service.feature.FeatureExtension.Kind.OPTIONAL)
        val envelope = Json.parseToJsonElement(extension.json).jsonObject
        require(envelope["schemaVersion"]?.jsonPrimitive?.int == 1)
        val reported = envelope.getValue("bundles").jsonArray.single { it.jsonObject["id"]?.jsonPrimitive?.content == publication.bundleId.toString() }.jsonObject.getValue("projection")
        require(reported == actual) { "Feature content projection differs from actual bundle" }
        actual.getValue("files").jsonArray.forEach { value ->
            val record = value.jsonObject
            requireArchivePath(record.getValue("path").jsonPrimitive.content)
            require(record.getValue("kind").jsonPrimitive.content in setOf("file", "directory"))
        }
        actual.getValue("localization").jsonArray.forEach { requireArchivePath(it.jsonObject.getValue("path").jsonPrimitive.content) }
        actual
    }
    private fun source(path: String): Pair<PluginReadableSource, ByteArray> {
        val bytes = JarFile(source.toFile()).use { jar -> jar.getInputStream(requireNotNull(jar.getJarEntry(path))).use { it.readBytes() } }
        return ContentReadableSource(bytes, lifetime) to bytes
    }

    override fun open(resourceId: String, child: String?): PluginFileOpenResult {
        val tree = projection.getOrElse { return PluginFileOpenResult.LoadFailure(resourceId, it.message ?: it.toString()) }
        val declarations = tree.getValue("files").jsonArray.map { it.jsonObject }
        val declaration = declarations.singleOrNull { it.getValue("id").jsonPrimitive.content == resourceId }
            ?: return PluginFileOpenResult.MissingResource(resourceId)
        val kind = declaration.getValue("kind").jsonPrimitive.content
        if (kind == "directory" && child == null) return PluginFileOpenResult.ChildRequired(resourceId)
        if (kind == "file" && child != null) return PluginFileOpenResult.ChildNotAllowed(resourceId, child)
        return try {
            val path = declaration.getValue("path").jsonPrimitive.content.trimEnd('/') + (child?.let { "/${requireArchivePath(it).toString().replace('\\','/')}" } ?: "")
            JarFile(source.toFile()).use { if (it.getJarEntry(path) == null) return PluginFileOpenResult.MissingChild(resourceId, child ?: "") }
            val (opened, bytes) = source(path)
            PluginFileOpenResult.Found(PluginFileMetadata(resourceId, declaration["mediaType"]?.jsonPrimitive?.content, bytes.size.toLong(), sha256(bytes)), opened)
        } catch (error: Exception) { PluginFileOpenResult.LoadFailure(resourceId, error.message ?: error.toString()) }
    }
    override fun openBundle(namespace: String, requestedLocale: String): PluginBundleOpenResult {
        val tree = projection.getOrElse { return PluginBundleOpenResult.LoadFailure(namespace, requestedLocale, it.message ?: it.toString()) }
        val choices = tree.getValue("localization").jsonArray.map { it.jsonObject }.filter { it.getValue("namespace").jsonPrimitive.content == namespace }
        if (choices.isEmpty()) return PluginBundleOpenResult.MissingNamespace(namespace)
        return try {
            val candidates = localeCandidates(canonicalPluginLocale(requestedLocale))
            val match = candidates.firstNotNullOfOrNull { (tag, fallback) -> choices.singleOrNull { canonicalPluginLocale(it.getValue("locale").jsonPrimitive.content) == tag }?.let { it to fallback } }
                ?: choices.singleOrNull { it["default"]?.jsonPrimitive?.boolean == true }?.let { it to PluginLocaleFallback.DEFAULT }
                ?: return PluginBundleOpenResult.MissingLocale(namespace, requestedLocale)
            PluginBundleOpenResult.Found(canonicalPluginLocale(match.first.getValue("locale").jsonPrimitive.content), match.second, source(match.first.getValue("path").jsonPrimitive.content).first)
        } catch (error: Exception) { PluginBundleOpenResult.LoadFailure(namespace, requestedLocale, error.message ?: error.toString()) }
    }
}

/** Closing a byte source releases just this source's share; failure leaves it retryable. */
private class ContentReadableSource(bytes: ByteArray, owner: AndroidMaterialLifetime) : PluginReadableSource {
    private val stream = bytes.inputStream()
    @Volatile private var retained: AndroidMaterialLifetime? = owner
    override val size = bytes.size.toLong()
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val owner = retained
        return try { stream.read(buffer, offset, length) } finally { java.lang.ref.Reference.reachabilityFence(owner) }
    }
    override fun close() {
        val owner = retained ?: return
        stream.close()
        retained = null
        java.lang.ref.Reference.reachabilityFence(owner)
    }
}
