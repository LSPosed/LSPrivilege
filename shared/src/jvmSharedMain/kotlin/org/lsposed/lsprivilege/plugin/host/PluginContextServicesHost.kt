package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginFileMetadata
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginFiles
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginLocaleFallback
import org.lsposed.lsprivilege.plugin.api.PluginLocalization
import org.lsposed.lsprivilege.plugin.api.PluginReadableSource
import org.lsposed.lsprivilege.plugin.api.PluginStorage
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.core.I18nBundleModel
import org.lsposed.lsprivilege.plugin.core.FileKindModel

internal object PluginDataDomainPaths {
    private val digest = Regex("[0-9a-f]{64}")

    fun domainHash(hostDomainId: String): String {
        require(hostDomainId.isNotBlank()) { "Host domain id must not be blank" }
        return dataSha256(hostDomainId.encodeToByteArray())
    }

    fun scopeId(hostDomainId: String, module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity): String =
        "${domainHash(hostDomainId)}.${PluginSettingsOwner.standardScope(module)}"

    fun parseScopeId(scopeId: String): Triple<String, String, String> {
        val parts = scopeId.split('.')
        require(parts.size == 3 && parts.all(digest::matches)) { "Invalid domain-bound data scope" }
        return Triple(parts[0], parts[1], parts[2])
    }

    fun domainRootForHash(contextRoot: Path, domainHash: String): Path {
        require(digest.matches(domainHash)) { "Invalid Host domain digest" }
        return contextRoot.toAbsolutePath().normalize().resolve("domains").resolve(domainHash)
    }

    fun domainRoot(contextRoot: Path, hostDomainId: String): Path = domainRootForHash(contextRoot, domainHash(hostDomainId))

    fun settingsDirectory(contextRoot: Path, scopeId: String): Path {
        val (domainHash, featureFamily, bundleFamily) = parseScopeId(scopeId)
        return domainRootForHash(contextRoot, domainHash).resolve(Paths.get("standard", featureFamily, bundleFamily))
    }

    fun domainRootForScope(contextRoot: Path, scopeId: String): Path {
        val (domainHash, _, _) = parseScopeId(scopeId)
        return domainRootForHash(contextRoot, domainHash)
    }

    fun storageRoot(contextRoot: Path, scopeId: String): Path {
        val (domainHash, _, _) = parseScopeId(scopeId)
        return domainRootForHash(contextRoot, domainHash).resolve("storage")
    }

    fun storageModuleScope(scopeId: String): String {
        val (_, featureFamily, bundleFamily) = parseScopeId(scopeId)
        return "$featureFamily.$bundleFamily"
    }
}

internal class PluginContextScope(private val closeWithOwner: Boolean = true) : AutoCloseable {
    private val accepting = AtomicBoolean(true)
    private val handles = ConcurrentHashMap.newKeySet<AutoCloseable>()

    fun requireOpen() {
        check(!closeWithOwner || accepting.get()) { "plugin context scope is closed" }
    }

    @Synchronized
    fun <T : AutoCloseable> own(handle: T): T {
        if (!closeWithOwner) return handle
        requireOpen()
        handles += handle
        if (!accepting.get()) {
            if (handles.remove(handle)) {
                try {
                    handle.close()
                } catch (error: Throwable) {
                    throw IllegalStateException("plugin context scope closed while registering a handle", error)
                }
            }
            error("plugin context scope closed while registering a handle")
        }
        return handle
    }

    fun release(handle: AutoCloseable) {
        handles.remove(handle)
    }

    fun stopAccepting() {
        if (!closeWithOwner) return
        accepting.set(false)
    }

    @Synchronized
    override fun close() {
        if (!closeWithOwner) return
        stopAccepting()
        val failures = ArrayList<Throwable>()
        handles.toList().asReversed().forEach { handle ->
            if (handles.remove(handle)) {
                try {
                    handle.close()
                } catch (error: Throwable) {
                    failures += error
                }
            }
        }
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more plugin context handles failed to close", failures)
        }
    }
}

internal class PluginSettingsOwner(
    private val root: Path,
    private val storeFactory: (Path, CoroutineScope) -> DataStore<Preferences>,
) {

    internal fun lazyStandardBinding(module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        hostDomainId: String): PluginSettingsBinding {
        val directory = PluginDataDomainPaths.settingsDirectory(root, PluginDataDomainPaths.scopeId(hostDomainId, module))
            .toAbsolutePath().normalize()
        createNoFollowDirectories(root, root.toAbsolutePath().normalize().relativize(directory))
        val path = directory.resolve(SETTINGS_FILE)
        val store = object : DataStore<Preferences> {
            private val delegate by lazy { standardBinding(module, hostDomainId).store }
            override val data = kotlinx.coroutines.flow.flow { delegate.data.collect { emit(it) } }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                delegate.updateData(transform)
        }
        return PluginSettingsBinding(store, path)
    }

    /** Process infrastructure only: cached stores retain paths and scopes, never a caller graph. */
    fun standard(module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity, hostDomainId: String): DataStore<Preferences> =
        standardBinding(module, hostDomainId).store

    internal fun standardBinding(
        module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        hostDomainId: String,
    ): PluginSettingsBinding {
        val scopeId = PluginDataDomainPaths.scopeId(hostDomainId, module)
        val directory = PluginDataDomainPaths.settingsDirectory(root, scopeId)
        createNoFollowDirectories(root, root.relativize(directory))
        return PluginStoreTransactionLock.withLock(directory) {
            val path = directory.toRealPath().resolve(SETTINGS_FILE)
            require(!Files.isSymbolicLink(path)) { "settings file is a symbolic link" }
            val store = standardStores.computeIfAbsent(path) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                try { StoreEntry(storeFactory(path, scope), scope) }
                catch (error: Throwable) { scope.cancel(); throw error }
            }.store
            PluginSettingsBinding(store, path)
        }
    }

    internal fun standardBindingAtCapturedPath(
        module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        hostDomainId: String,
        capturedPath: Path,
    ): PluginSettingsBinding {
        val scopeId = PluginDataDomainPaths.scopeId(hostDomainId, module)
        val path = capturedPath.toAbsolutePath().normalize()
        val directory = requireNotNull(path.parent) { "captured settings file has no parent" }
        val (domainHash, featureFamily, bundleFamily) = PluginDataDomainPaths.parseScopeId(scopeId)
        require(directory.fileName.toString() == bundleFamily && directory.parent.fileName.toString() == featureFamily &&
            directory.parent.parent.fileName.toString() == "standard" && directory.parent.parent.parent.fileName.toString() == domainHash) {
            "captured settings file belongs to a different module scope"
        }
        require(path.fileName.toString() == SETTINGS_FILE) {
            "captured settings file is not the shared domain settings file"
        }
        // Restoring a Context must not open unrelated services (for example, a logger in a shell worker).
        // Keep the original path and perform filesystem checks when DataStore is actually used.
        val store = object : DataStore<Preferences> {
            private val delegate by lazy {
                requireDirectoryChain(directory)
                require(!Files.isSymbolicLink(path)) { "captured settings file is a symbolic link" }
                standardStores.computeIfAbsent(path) {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    try { StoreEntry(storeFactory(path, scope), scope) }
                    catch (error: Throwable) { scope.cancel(); throw error }
                }.store
            }
            override val data: kotlinx.coroutines.flow.Flow<Preferences> = kotlinx.coroutines.flow.flow {
                delegate.data.collect { emit(it) }
            }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                delegate.updateData(transform)
        }
        return PluginSettingsBinding(store, path)
    }

    companion object {
        private val standardStores = ConcurrentHashMap<Path, StoreEntry>()

        internal fun standardScope(module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity): String {
            return module.plugin.stableFamily + "." + standardModuleScope(module)
        }

    }

    private data class StoreEntry(
        val store: DataStore<Preferences>,
        val scope: CoroutineScope,
    )
}

internal data class PluginSettingsBinding(val store: DataStore<Preferences>, val dataFile: Path)

internal class PluginLocalizationImpl(
    locale: StateFlow<String>,
    private val contentRoot: Path,
    files: List<org.lsposed.lsprivilege.plugin.core.FileModel>,
    bundles: List<I18nBundleModel>,
    private val compatibility: HostCompatibility,
    private val scope: PluginContextScope,
    @field:androidx.annotation.Keep private val retainedContent: Any? = null,
) : PluginLocalization {
    private val files = files.toList()
    private val bundles = bundles.toList()
    override val locale: StateFlow<String> = CanonicalLocaleStateFlow(locale, scope)

    override fun openBundle(namespace: String, requestedLocale: String): PluginBundleOpenResult {
        scope.requireOpen()
        val declaredBundles = this.bundles.filter { it.namespace == namespace }
        if (declaredBundles.isEmpty()) return PluginBundleOpenResult.MissingNamespace(namespace)
        val requested = canonicalPluginLocale(requestedLocale)
        val bundles = declaredBundles.filter { bundle ->
            val file = files.single { it.path == bundle.path }
            file.target?.let(compatibility::accepts) ?: true
        }
        if (bundles.isEmpty()) return PluginBundleOpenResult.IncompatibleTarget(namespace, requested)
        val candidates = localeCandidates(requested)
        val match = candidates.firstNotNullOfOrNull { (tag, fallback) ->
            bundles.singleOrNull { it.locale == tag }?.let { Triple(it, tag, fallback) }
        } ?: bundles.singleOrNull(I18nBundleModel::isDefault)?.let {
            Triple(it, it.locale, PluginLocaleFallback.DEFAULT)
        } ?: return PluginBundleOpenResult.MissingLocale(namespace, requested)
        return try {
            PluginBundleOpenResult.Found(
                actualLocale = match.second,
                fallback = match.third,
                source = openPackageSource(contentRoot, match.first.path, scope, retainedContent),
            )
        } catch (error: Throwable) {
            PluginBundleOpenResult.LoadFailure(
                namespace,
                match.second,
                error.message ?: error::class.java.name,
            )
        }
    }
}

internal class PluginFilesImpl(
    private val contentRoot: Path,
    files: List<org.lsposed.lsprivilege.plugin.core.FileModel>,
    resources: List<org.lsposed.lsprivilege.plugin.core.ResourceModel>,
    private val compatibility: HostCompatibility,
    private val scope: PluginContextScope,
    @field:androidx.annotation.Keep private val retainedContent: Any? = null,
) : PluginFiles {
    private val files = files.toList()
    private val resources = resources.toList()
    override fun open(resourceId: String, child: String?): PluginFileOpenResult {
        scope.requireOpen()
        val resource = resources.singleOrNull { it.id == resourceId }
            ?: return PluginFileOpenResult.MissingResource(resourceId)
        return try {
            val file = files.single { it.path == resource.path }
            if (file.target?.let(compatibility::accepts) == false) {
                return PluginFileOpenResult.IncompatibleTarget(resourceId)
            }
            val relative = when (file.kind) {
                FileKindModel.FILE -> {
                    if (child != null) return PluginFileOpenResult.ChildNotAllowed(resourceId, child)
                    resource.path
                }
                FileKindModel.DIRECTORY -> {
                    if (child == null) return PluginFileOpenResult.ChildRequired(resourceId)
                    val childPath = Paths.get(child)
                    require(child.isNotBlank() && !childPath.isAbsolute && childPath.normalize() == childPath) {
                        "plugin package child must be a normalized relative path"
                    }
                    require(childPath.none { it.toString() == ".." }) {
                        "plugin package child escapes its declared directory"
                    }
                    "${resource.path}/${childPath.joinToString("/")}"
                }
            }
            val path = contentRoot.resolve(relative).normalize()
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                return PluginFileOpenResult.MissingChild(resourceId, child.orEmpty())
            }
            val authorityRoot = if (file.kind == FileKindModel.DIRECTORY) {
                contentRoot.resolve(resource.path)
            } else {
                contentRoot
            }
            requireNoFollowFile(authorityRoot, path)
            val size = Files.size(path)
            PluginFileOpenResult.Found(
                PluginFileMetadata(
                    resource.id,
                    resource.mediaType,
                    size,
                    file.sha256 ?: sha256File(path),
                ),
                openPackageSource(contentRoot, relative, scope, retainedContent),
            )
        } catch (error: Throwable) {
            PluginFileOpenResult.LoadFailure(resourceId, error.message ?: error::class.java.name)
        }
    }
}

internal class PluginStorageImpl(
    coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    moduleId: String,
    contentIdentity: String,
    root: Path,
    private val scope: PluginContextScope,
    private val capturedTemporaryRoot: Path? = null,
    @field:androidx.annotation.Keep private val retainedContent: Any? = null,
    private val frozenRoots: PluginStorageRoots? = null,
) : PluginStorage, AutoCloseable {
    private val relativeData = Paths.get("data", coordinate.authorPackage, coordinate.groupPackage, coordinate.id, moduleId)
    private val relativeCache = Paths.get(
        "cache",
        coordinate.authorPackage,
        coordinate.groupPackage,
        coordinate.id,
        contentIdentity,
        moduleId,
    )
    private val relativeTemporary = Paths.get(
        "temporary",
        coordinate.authorPackage,
        coordinate.groupPackage,
        coordinate.id,
        contentIdentity,
        moduleId,
        UUID.randomUUID().toString(),
    )
    private val authorityRoot = if (frozenRoots == null) root.toAbsolutePath().normalize().let { requested ->
        createNoFollowDirectories(requireNotNull(requested.parent), Paths.get(requested.fileName.toString()))
        requested.toRealPath()
    } else null
    private val capturedDataRoot = frozenRoots?.dataRoot?.toAbsolutePath()?.normalize()
        ?: requireNotNull(authorityRoot).resolve(relativeData).normalize()

    internal fun containerRoots(): PluginStorageRoots = PluginStorageRoots(
        capturedDataRoot,
        frozenRoots?.cacheRoot?.toAbsolutePath()?.normalize()
            ?: requireNotNull(authorityRoot).resolve(relativeCache).normalize(),
        temporaryRoot,
    )

    init {
        if (frozenRoots == null) {
            val authority = requireNotNull(authorityRoot)
            createNoFollowDirectories(authority, relativeData)
            createNoFollowDirectories(authority, relativeCache)
            if (capturedTemporaryRoot == null) createNoFollowDirectories(authority, relativeTemporary)
            else requireDirectoryChain(capturedTemporaryRoot)
        }
        // Frozen roots are checked by each accessor; restoring an unused service requires no file access.
    }

    override val dataRoot: Path
        get() {
            scope.requireOpen()
            requireDirectoryChain(capturedDataRoot)
            return capturedDataRoot
        }
    override val cacheRoot: Path
        get() = frozenRoots?.cacheRoot?.toAbsolutePath()?.normalize()?.also {
            scope.requireOpen()
            requireDirectoryChain(it)
        } ?: root(relativeCache)
    override val temporaryRoot: Path
        get() {
            scope.requireOpen()
            return (frozenRoots?.temporaryRoot ?: capturedTemporaryRoot)?.also(::requireDirectoryChain) ?: root(relativeTemporary)
        }

    override fun resolveData(relative: String): Path = resolveFromRoot(dataRoot, relative)

    override fun resolveCache(relative: String): Path = resolveFromRoot(cacheRoot, relative)

    override fun resolveTemporary(relative: String): Path = resolveFromRoot(temporaryRoot, relative)

    override fun close() {
        if (frozenRoots != null) return
        val authority = requireNotNull(authorityRoot) { "captured storage has no live authority root" }
        val temporary = capturedTemporaryRoot ?: authority.resolve(relativeTemporary).normalize()
        require(capturedTemporaryRoot != null || temporary.startsWith(authority.resolve("temporary"))) {
            "plugin temporary root escapes its authority"
        }
        requireDirectoryChain(temporary.parent)
        if (!Files.exists(temporary, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(temporary)) {
            Files.deleteIfExists(temporary)
            return
        }
        requireDirectoryChain(temporary)
        Files.walk(temporary).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun root(relative: Path): Path {
        scope.requireOpen()
        val authority = requireNotNull(authorityRoot) { "captured storage has no live authority root" }
        requireDirectoryChain(authority)
        return authority.resolve(relative).also(::requireDirectoryChain)
    }

    private fun resolve(rootRelative: Path, relative: String): Path {
        scope.requireOpen()
        return resolveFromRoot(root(rootRelative), relative)
    }

    private fun resolveFromRoot(root: Path, relative: String): Path {
        scope.requireOpen()
        val child = Paths.get(relative)
        require(relative.isNotBlank() && !child.isAbsolute && child.normalize() == child) {
            "plugin storage path must be a normalized relative path"
        }
        require(child.none { it.toString() == ".." }) { "plugin storage path escapes its root" }
        val resolved = root.resolve(child).normalize()
        require(resolved.startsWith(root)) { "plugin storage path escapes its root" }
        var current = root
        child.forEachIndexed { index, segment ->
            current = current.resolve(segment.toString())
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                require(!Files.isSymbolicLink(current)) { "plugin storage path contains a symbolic link" }
                if (index < child.nameCount - 1) {
                    require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                        "plugin storage parent is not a directory"
                    }
                }
            }
        }
        return resolved
    }
}

internal data class PluginStorageRoots(val dataRoot: Path, val cacheRoot: Path, val temporaryRoot: Path)

private fun requireDirectoryChain(path: Path) {
    val absolute = path.toAbsolutePath().normalize()
    var current = requireNotNull(absolute.root) { "directory path has no filesystem root" }
    absolute.forEach { segment ->
        current = current.resolve(segment.toString())
        require(!Files.isSymbolicLink(current)) { "Host-owned directory chain contains a symbolic link: $current" }
        require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
            "Host-owned directory chain is missing or not a directory: $current"
        }
    }
}

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class CanonicalLocaleStateFlow(
    private val delegate: StateFlow<String>,
    private val scope: PluginContextScope,
) : StateFlow<String> {
    override val replayCache: List<String>
        get() = listOf(value)
    override val value: String
        get() {
            scope.requireOpen()
            return canonicalPluginLocale(delegate.value)
        }

    override suspend fun collect(collector: FlowCollector<String>): Nothing {
        scope.requireOpen()
        delegate.map(::canonicalPluginLocale).distinctUntilChanged().collect { value ->
            scope.requireOpen()
            collector.emit(value)
        }
        error("StateFlow collection completed")
    }
}

private class ScopedInputSource(
    override val size: Long,
    private val input: InputStream,
    private val scope: PluginContextScope,
    @field:androidx.annotation.Keep private val retainedContent: Any?,
) : PluginReadableSource {
    private val closed = AtomicBoolean(false)

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        scope.requireOpen()
        check(!closed.get()) { "plugin reader is closed" }
        require(offset >= 0 && length >= 0 && offset <= buffer.size - length) { "invalid read range" }
        return input.read(buffer, offset, length)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            scope.release(this)
            input.close()
        }
    }
}

private fun openPackageSource(
    contentRoot: Path,
    relative: String,
    scope: PluginContextScope,
    retainedContent: Any?,
): PluginReadableSource {
    scope.requireOpen()
    val path = contentRoot.resolve(relative).normalize()
    requireNoFollowFile(contentRoot, path)
    val input = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)
    return scope.own(ScopedInputSource(Files.size(path), input, scope, retainedContent))
}

internal fun sha256File(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun localeCandidates(localeTag: String): List<Pair<String, PluginLocaleFallback>> {
    val locale = Locale.forLanguageTag(localeTag)
    return buildList {
        add(localeTag to PluginLocaleFallback.EXACT)
        if (locale.script.isNotBlank()) {
            add(
                Locale.Builder().setLanguage(locale.language).setScript(locale.script).build().toLanguageTag() to
                    PluginLocaleFallback.LANGUAGE_SCRIPT,
            )
        }
        add(locale.language to PluginLocaleFallback.LANGUAGE)
    }.distinctBy(Pair<String, PluginLocaleFallback>::first)
}

internal fun canonicalPluginLocale(value: String): String {
    require(value.isNotBlank()) { "plugin locale is blank" }
    val locale = Locale.forLanguageTag(value)
    require(locale.language.isNotBlank() && locale.language != "und") { "plugin locale has no language" }
    return locale.toLanguageTag()
}

private const val SETTINGS_FILE = "preferences.preferences_pb"
