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
import java.nio.file.StandardCopyOption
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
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
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
import org.lsposed.lsprivilege.plugin.api.PluginMigrationDescriptor
import org.lsposed.lsprivilege.plugin.api.PluginMigrationInput
import org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.core.I18nBundleModel
import org.lsposed.lsprivilege.plugin.core.FileKindModel
import org.lsposed.lsprivilege.plugin.core.SettingsDefaultPolicyModel
import org.lsposed.lsprivilege.plugin.core.SettingsMigrationModel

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
    private val migrationFactory: (LoadedPluginModule, SettingsMigrationModel) -> PluginSettingsMigration = { _, migration ->
        error("settings migration implementation is unavailable: ${migration.implementationPoint}/${migration.implementationId}")
    },
    private val migrationTimeoutMillis: Long = 60_000,
) : AutoCloseable {
    private val stores = LinkedHashMap<SettingsScopeKey, StoreEntry>()
    private var closed = false

    init {
        require(migrationTimeoutMillis > 0) { "settings migration timeout must be positive" }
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
            val authorityPath = directory.resolve(SETTINGS_AUTHORITY)
            val dataFile = if (Files.exists(authorityPath, LinkOption.NOFOLLOW_LINKS)) {
                requireNoFollowFile(directory, authorityPath)
                decodeSettingsAuthority(Files.readAllBytes(authorityPath)).dataFile
            } else LEGACY_SETTINGS_FILE
            val path = directory.resolve(dataFile).toAbsolutePath().normalize().also { path ->
                if (dataFile != LEGACY_SETTINGS_FILE || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                    requireNoFollowFile(directory, path)
                }
            }.let { selected -> selected.parent.toRealPath().resolve(selected.fileName) }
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
        requireDirectoryChain(directory)
        require(path.fileName.toString() == LEGACY_SETTINGS_FILE || SETTINGS_DATA_FILE.matches(path.fileName.toString())) {
            "captured settings file is not an admitted data generation"
        }
        require(!Files.isSymbolicLink(path)) { "captured settings file is a symbolic link" }
        if (path.fileName.toString() != LEGACY_SETTINGS_FILE) requireNoFollowFile(directory, path)
        val store = standardStores.computeIfAbsent(path) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try { StoreEntry(storeFactory(path, scope), scope) }
            catch (error: Throwable) { scope.cancel(); throw error }
        }.store
        return PluginSettingsBinding(store, path)
    }

    companion object {
        private val standardStores = ConcurrentHashMap<Path, StoreEntry>()

        internal fun standardScope(module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity): String {
            val feature = module.plugin.feature
            val featureFamily = listOf(feature.groupId, feature.artifactId, feature.type, feature.classifier).joinToString("|")
            return dataSha256(featureFamily.encodeToByteArray()) + "." + standardModuleScope(module)
        }

    }

    @Synchronized
    fun scoped(module: LoadedPluginModule, scope: PluginContextScope): DataStore<Preferences> {
        check(!closed) { "plugin settings owner is closed" }
        return ScopedPreferencesDataStore({ store(module) }, scope)
    }

    @Synchronized
    private fun store(module: LoadedPluginModule): DataStore<Preferences> {
        check(!closed) { "plugin settings owner is closed" }
        val key = SettingsScopeKey(
            module.plugin.identity.coordinate.groupId,
            module.plugin.identity.coordinate.pluginId,
            module.module.id,
        )
        val entry = stores[key]
        if (entry != null) return entry.store
        val opened = open(module)
        stores[key] = opened
        return opened.store
    }

    private fun open(module: LoadedPluginModule): StoreEntry {
        val declaration = module.module.settings ?: throw PluginSettingsFailure(
            PluginSettingsFailureCode.UNDECLARED,
            module.settingsScopeLabel(),
            "module does not declare a settings schema",
        )
        val coordinate = module.plugin.identity.coordinate
        val relative = Paths.get(coordinate.groupId, coordinate.pluginId, module.module.id)
        createNoFollowDirectories(root, relative)
        val directory = root.resolve(relative)
        val dataPath = SettingsAuthorityCoordinator(
            directory = directory,
            storeFactory = storeFactory,
            migrationFactory = migrationFactory,
            migrationTimeoutMillis = migrationTimeoutMillis,
        ).prepare(module, declaration)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        return try {
            StoreEntry(storeFactory(dataPath, scope), scope)
        } catch (error: Throwable) {
            scope.cancel()
            throw error
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        stores.values.forEach { it.scope.cancel() }
        stores.clear()
    }

    private data class StoreEntry(
        val store: DataStore<Preferences>,
        val scope: CoroutineScope,
    )

    private data class SettingsScopeKey(val groupId: String, val pluginId: String, val moduleId: String)
}

internal data class PluginSettingsBinding(val store: DataStore<Preferences>, val dataFile: Path)

private class ScopedPreferencesDataStore(
    private val delegate: () -> DataStore<Preferences>,
    private val scope: PluginContextScope,
) : DataStore<Preferences> {
    override val data: Flow<Preferences>
        get() {
            scope.requireOpen()
            return delegate().data
                .onStart { scope.requireOpen() }
                .onEach { scope.requireOpen() }
        }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        scope.requireOpen()
        return delegate().updateData { current ->
            scope.requireOpen()
            transform(current).also { scope.requireOpen() }
        }
    }
}

internal enum class PluginSettingsFailureCode {
    UNDECLARED,
    CORRUPT_AUTHORITY,
    CORRUPT_DATA,
    MISSING_MIGRATION,
    DOWNGRADE,
    MIGRATION_FAILED,
    STALE_AUTHORITY,
}

internal class PluginSettingsFailure(
    val code: PluginSettingsFailureCode,
    val settingsScope: String,
    detail: String,
    cause: Throwable? = null,
) : IllegalStateException("plugin settings $settingsScope failed [$code]: $detail", cause)

private class SettingsAuthorityCoordinator(
    private val directory: Path,
    private val storeFactory: (Path, CoroutineScope) -> DataStore<Preferences>,
    private val migrationFactory: (LoadedPluginModule, SettingsMigrationModel) -> PluginSettingsMigration,
    private val migrationTimeoutMillis: Long,
) {
    fun prepare(
        module: LoadedPluginModule,
        declaration: org.lsposed.lsprivilege.plugin.core.SettingsModel,
    ): Path {
        val frozen = PluginStoreTransactionLock.withLock(directory) {
            recoverInterruptedPrepare()
            freeze(module, declaration)
        }
        if (frozen is FrozenSettings.Ready) return directory.resolve(frozen.dataFile)
        frozen as FrozenSettings.Prepare
        var commitPlan = frozen
        var recoveredFailure: Throwable? = null
        try {
            prepareBytes(module, frozen)
        } catch (error: Throwable) {
            if (frozen.defaultPolicy == SettingsDefaultPolicyModel.USE_DEFAULTS) {
                Files.deleteIfExists(directory.resolve(frozen.preparedDataFile))
                commitPlan = frozen.copy(sourceDataFile = null, chain = emptyList())
                try {
                    prepareBytes(module, commitPlan)
                    recoveredFailure = error
                } catch (fallbackError: Throwable) {
                    fallbackError.addSuppressed(error)
                    failPrepare(module, frozen, fallbackError)
                }
            } else {
                failPrepare(module, frozen, error)
            }
        }
        return try {
            PluginStoreTransactionLock.withLock(directory) { commit(module, commitPlan, recoveredFailure) }
        } catch (error: Throwable) {
            failPrepare(module, commitPlan, error)
        }
    }

    private fun freeze(
        module: LoadedPluginModule,
        declaration: org.lsposed.lsprivilege.plugin.core.SettingsModel,
    ): FrozenSettings {
        val authorityPath = directory.resolve(SETTINGS_AUTHORITY)
        val authorityBytes = if (Files.exists(authorityPath, LinkOption.NOFOLLOW_LINKS)) {
            requireNoFollowFile(directory, authorityPath)
            Files.readAllBytes(authorityPath)
        } else {
            null
        }
        val decoded = authorityBytes?.let { bytes ->
            runCatching { decodeSettingsAuthority(bytes) }.getOrElse { error ->
                if (declaration.defaultPolicy == SettingsDefaultPolicyModel.FAIL_CLOSED) {
                    val failure = PluginSettingsFailure(
                        PluginSettingsFailureCode.CORRUPT_AUTHORITY,
                        module.settingsScopeLabel(),
                        error.message ?: "settings authority is corrupt",
                        error,
                    )
                    recordFailure(module, null, declaration.schemaVersion, failure)
                    throw failure
                }
                null
            }
        }
        if (authorityBytes != null && decoded == null) {
            return preparePlan(
                expectedAuthority = authorityBytes,
                sourceDataFile = null,
                generation = freshGeneration(),
                fromVersion = null,
                toVersion = declaration.schemaVersion,
                chain = emptyList(),
                defaultPolicy = declaration.defaultPolicy,
            )
        }
        val legacy = directory.resolve(LEGACY_SETTINGS_FILE)
        val legacyExists = authorityBytes == null && Files.exists(legacy, LinkOption.NOFOLLOW_LINKS)
        val currentVersion = decoded?.schemaVersion ?: if (legacyExists) 0L else null
        val currentDataFile = decoded?.dataFile ?: if (currentVersion == 0L) LEGACY_SETTINGS_FILE else null
        if (currentVersion == null) {
            return preparePlan(
                expectedAuthority = authorityBytes,
                sourceDataFile = null,
                generation = freshGeneration(),
                fromVersion = null,
                toVersion = declaration.schemaVersion,
                chain = emptyList(),
                defaultPolicy = declaration.defaultPolicy,
            )
        }
        val activeDataError = runCatching {
            validateDataFile(requireNotNull(currentDataFile))
        }.exceptionOrNull()
        if (activeDataError != null) {
            val failure = PluginSettingsFailure(
                PluginSettingsFailureCode.CORRUPT_DATA,
                module.settingsScopeLabel(),
                activeDataError.message ?: "active settings data is missing or corrupt",
                activeDataError,
            )
            if (declaration.defaultPolicy == SettingsDefaultPolicyModel.FAIL_CLOSED) {
                recordFailure(module, currentVersion, declaration.schemaVersion, failure)
                throw failure
            }
            return preparePlan(
                expectedAuthority = authorityBytes,
                sourceDataFile = null,
                generation = freshGeneration(decoded?.generation),
                fromVersion = currentVersion,
                toVersion = declaration.schemaVersion,
                chain = emptyList(),
                defaultPolicy = declaration.defaultPolicy,
            )
        }
        if (currentVersion == declaration.schemaVersion) {
            val active = requireNotNull(currentDataFile)
            if (decoded?.packageIdentity != module.plugin.identity.directoryName) {
                val next = requireNotNull(decoded).copy(
                    generation = decoded.generation + 1,
                    packageIdentity = module.plugin.identity.directoryName,
                )
                atomicWrite(authorityPath, encodeSettingsAuthority(next))
            }
            Files.deleteIfExists(directory.resolve(SETTINGS_FAILURE))
            return FrozenSettings.Ready(active)
        }
        if (currentVersion > declaration.schemaVersion) {
            val failure = PluginSettingsFailure(
                PluginSettingsFailureCode.DOWNGRADE,
                module.settingsScopeLabel(),
                "authority schema $currentVersion is newer than requested ${declaration.schemaVersion}",
            )
            recordFailure(module, currentVersion, declaration.schemaVersion, failure)
            throw failure
        }
        val chain = migrationChain(currentVersion, declaration.schemaVersion, declaration.migrations)
        if (chain == null && declaration.defaultPolicy == SettingsDefaultPolicyModel.FAIL_CLOSED) {
            val failure = PluginSettingsFailure(
                PluginSettingsFailureCode.MISSING_MIGRATION,
                module.settingsScopeLabel(),
                "no contiguous migration from $currentVersion to ${declaration.schemaVersion}",
            )
            recordFailure(module, currentVersion, declaration.schemaVersion, failure)
            throw failure
        }
        return preparePlan(
            expectedAuthority = authorityBytes,
            sourceDataFile = currentDataFile.takeIf { chain != null },
            generation = freshGeneration(decoded?.generation),
            fromVersion = currentVersion,
            toVersion = declaration.schemaVersion,
            chain = chain.orEmpty(),
            defaultPolicy = declaration.defaultPolicy,
        )
    }

    private fun preparePlan(
        expectedAuthority: ByteArray?,
        sourceDataFile: String?,
        generation: Long,
        fromVersion: Long?,
        toVersion: Long,
        chain: List<SettingsMigrationModel>,
        defaultPolicy: SettingsDefaultPolicyModel,
    ): FrozenSettings.Prepare {
        val prepared = ".preparing-${UUID.randomUUID()}.preferences_pb"
        atomicWrite(
            directory.resolve(SETTINGS_PREPARE_LEDGER),
            JsonObject(
                mapOf(
                    "preparedDataFile" to JsonPrimitive(prepared),
                    "publishedDataFile" to JsonPrimitive(dataFile(generation)),
                ),
            ).toString().encodeToByteArray(),
        )
        return FrozenSettings.Prepare(
            expectedAuthority = expectedAuthority,
            sourceDataFile = sourceDataFile,
            preparedDataFile = prepared,
            publishedDataFile = dataFile(generation),
            generation = generation,
            fromVersion = fromVersion,
            toVersion = toVersion,
            chain = chain,
            defaultPolicy = defaultPolicy,
        )
    }

    private fun prepareBytes(module: LoadedPluginModule, frozen: FrozenSettings.Prepare) {
        val prepared = directory.resolve(frozen.preparedDataFile)
        frozen.sourceDataFile?.let { name ->
            val source = directory.resolve(name)
            requireNoFollowFile(directory, source)
            Files.copy(source, prepared, StandardCopyOption.COPY_ATTRIBUTES)
        }
        if (frozen.sourceDataFile == null) {
            Files.createFile(prepared)
        }
        if (frozen.sourceDataFile == null && frozen.chain.isEmpty()) {
            requireNoFollowFile(directory, prepared)
            return
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = storeFactory(prepared, scope)
            if (frozen.chain.isNotEmpty()) {
                frozen.chain.forEach { step ->
                    val migration = migrationFactory(module, step)
                    runBlocking {
                        withTimeout(migrationTimeoutMillis) {
                            store.updateData(migration::migrate)
                        }
                    }
                }
            }
            runBlocking { withTimeout(migrationTimeoutMillis) { store.data.first() } }
        } finally {
            scope.cancel()
        }
        requireNoFollowFile(directory, prepared)
    }

    private fun validateDataFile(name: String) {
        validatePreferencesDataFile(directory, name, storeFactory, migrationTimeoutMillis)
    }

    private fun freshGeneration(minimum: Long? = null): Long {
        val existing = Files.list(directory).use { paths ->
            paths.map { it.fileName.toString() }
                .filter(SETTINGS_DATA_FILE::matches)
                .mapToLong { name -> name.removePrefix("preferences-").removeSuffix(".preferences_pb").toLong() }
                .max().orElse(0L)
        }
        return maxOf(existing, minimum ?: 0L) + 1
    }

    private fun failPrepare(
        module: LoadedPluginModule,
        frozen: FrozenSettings.Prepare,
        error: Throwable,
    ): Nothing {
        PluginStoreTransactionLock.withLock(directory) {
            Files.deleteIfExists(directory.resolve(frozen.preparedDataFile))
            val activeDataFile = runCatching {
                decodeSettingsAuthority(Files.readAllBytes(directory.resolve(SETTINGS_AUTHORITY))).dataFile
            }.getOrNull()
            if (activeDataFile != frozen.publishedDataFile) {
                Files.deleteIfExists(directory.resolve(frozen.publishedDataFile))
            }
            Files.deleteIfExists(directory.resolve(SETTINGS_PREPARE_LEDGER))
            recordFailure(module, frozen.fromVersion, frozen.toVersion, error)
        }
        if (error is PluginSettingsFailure) throw error
        throw PluginSettingsFailure(
            PluginSettingsFailureCode.MIGRATION_FAILED,
            module.settingsScopeLabel(),
            error.message ?: error::class.java.name,
            error,
        )
    }

    private fun commit(
        module: LoadedPluginModule,
        frozen: FrozenSettings.Prepare,
        recoveredFailure: Throwable?,
    ): Path {
        val authorityPath = directory.resolve(SETTINGS_AUTHORITY)
        val current = if (Files.exists(authorityPath, LinkOption.NOFOLLOW_LINKS)) Files.readAllBytes(authorityPath) else null
        if (!sameBytes(current, frozen.expectedAuthority)) {
            throw PluginSettingsFailure(
                PluginSettingsFailureCode.STALE_AUTHORITY,
                module.settingsScopeLabel(),
                "settings authority changed while migration was preparing",
            )
        }
        val prepared = directory.resolve(frozen.preparedDataFile)
        val published = directory.resolve(frozen.publishedDataFile)
        if (Files.exists(prepared, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(prepared, published, StandardCopyOption.ATOMIC_MOVE)
        }
        val authority = SettingsAuthority(
            frozen.toVersion,
            frozen.generation,
            frozen.publishedDataFile,
            module.plugin.identity.directoryName,
            frozen.chain.lastOrNull()?.idempotencyKey.takeIf { recoveredFailure == null },
        )
        atomicWrite(authorityPath, encodeSettingsAuthority(authority))
        Files.deleteIfExists(directory.resolve(SETTINGS_PREPARE_LEDGER))
        if (recoveredFailure == null) {
            Files.deleteIfExists(directory.resolve(SETTINGS_FAILURE))
        } else {
            recordFailure(module, frozen.fromVersion, frozen.toVersion, recoveredFailure)
        }
        return published
    }

    private fun recoverInterruptedPrepare() {
        val ledger = directory.resolve(SETTINGS_PREPARE_LEDGER)
        if (!Files.exists(ledger, LinkOption.NOFOLLOW_LINKS)) return
        val ledgerValue = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(Files.readAllBytes(ledger).toString(Charsets.UTF_8)).jsonObject
        }.getOrNull()
        val preparedName = ledgerValue?.get("preparedDataFile")?.jsonPrimitive?.content
        val publishedName = ledgerValue?.get("publishedDataFile")?.jsonPrimitive?.content
        val activeName = runCatching {
            decodeSettingsAuthority(Files.readAllBytes(directory.resolve(SETTINGS_AUTHORITY))).dataFile
        }.getOrNull()
        if (preparedName != null && preparedName != activeName && SETTINGS_PREPARED_FILE.matches(preparedName)) {
            Files.deleteIfExists(directory.resolve(preparedName))
        }
        if (publishedName != null && publishedName != activeName && SETTINGS_DATA_FILE.matches(publishedName)) {
            Files.deleteIfExists(directory.resolve(publishedName))
        }
        Files.deleteIfExists(ledger)
    }

    private fun recordFailure(
        module: LoadedPluginModule,
        fromVersion: Long?,
        toVersion: Long,
        error: Throwable,
    ) {
        atomicWrite(
            directory.resolve(SETTINGS_FAILURE),
            JsonObject(
                mapOf(
                    "scope" to JsonPrimitive(module.settingsScopeLabel()),
                    "fromVersion" to JsonPrimitive(fromVersion ?: -1),
                    "toVersion" to JsonPrimitive(toVersion),
                    "code" to JsonPrimitive((error as? PluginSettingsFailure)?.code?.name ?: PluginSettingsFailureCode.MIGRATION_FAILED.name),
                    "detail" to JsonPrimitive(error.message ?: error::class.java.name),
                ),
            ).toString().encodeToByteArray(),
        )
    }
}

private sealed interface FrozenSettings {
    data class Ready(val dataFile: String) : FrozenSettings
    data class Prepare(
        val expectedAuthority: ByteArray?,
        val sourceDataFile: String?,
        val preparedDataFile: String,
        val publishedDataFile: String,
        val generation: Long,
        val fromVersion: Long?,
        val toVersion: Long,
        val chain: List<SettingsMigrationModel>,
        val defaultPolicy: SettingsDefaultPolicyModel,
    ) : FrozenSettings
}

private data class SettingsAuthority(
    val schemaVersion: Long,
    val generation: Long,
    val dataFile: String,
    val packageIdentity: String,
    val lastMigrationKey: String?,
    val dataMigrationKey: String? = null,
    val dataMigrationOutputs: List<SettingsMigrationOutputFact> = emptyList(),
)

private data class SettingsMigrationOutputFact(
    val id: String,
    val mediaType: String,
    val key: String,
    val length: Long,
    val digest: String,
) {
    fun prepared() = MigrationPreparedObject(id, mediaType, HostObjectRef(key, length, digest))
}

private fun migrationChain(
    fromVersion: Long,
    toVersion: Long,
    declarations: List<SettingsMigrationModel>,
): List<SettingsMigrationModel>? {
    val byFrom = declarations.associateBy(SettingsMigrationModel::fromVersion)
    val result = ArrayList<SettingsMigrationModel>()
    var current = fromVersion
    while (current < toVersion) {
        val step = byFrom[current] ?: return null
        if (step.toVersion > toVersion) return null
        result += step
        current = step.toVersion
    }
    return result.takeIf { current == toVersion }
}

private fun encodeSettingsAuthority(value: SettingsAuthority): ByteArray = JsonObject(
    mapOf(
        "schemaVersion" to JsonPrimitive(value.schemaVersion),
        "generation" to JsonPrimitive(value.generation),
        "dataFile" to JsonPrimitive(value.dataFile),
        "packageIdentity" to JsonPrimitive(value.packageIdentity),
        "lastMigrationKey" to (value.lastMigrationKey?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull),
        "dataMigrationKey" to (value.dataMigrationKey?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull),
        "dataMigrationOutputs" to kotlinx.serialization.json.JsonArray(value.dataMigrationOutputs.map { output ->
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(output.id),
                    "mediaType" to JsonPrimitive(output.mediaType),
                    "key" to JsonPrimitive(output.key),
                    "length" to JsonPrimitive(output.length),
                    "digest" to JsonPrimitive(output.digest),
                ),
            )
        }),
    ),
).toString().encodeToByteArray()

private fun decodeSettingsAuthority(bytes: ByteArray): SettingsAuthority {
    val value = kotlinx.serialization.json.Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    val legacyKeys = setOf("schemaVersion", "generation", "dataFile", "packageIdentity", "lastMigrationKey")
    val currentKeys = legacyKeys + setOf("dataMigrationKey", "dataMigrationOutputs")
    require(value.keys == legacyKeys || value.keys == currentKeys) {
        "settings authority has missing or unknown fields"
    }
    val dataFile = value.getValue("dataFile").jsonPrimitive.content
    require(SETTINGS_DATA_FILE.matches(dataFile)) { "settings authority data file is invalid" }
    return SettingsAuthority(
        schemaVersion = value.getValue("schemaVersion").jsonPrimitive.content.toLong().also { require(it >= 1) },
        generation = value.getValue("generation").jsonPrimitive.content.toLong().also { require(it >= 1) },
        dataFile = dataFile,
        packageIdentity = value.getValue("packageIdentity").jsonPrimitive.content.also { require(it.isNotBlank()) },
        lastMigrationKey = value.getValue("lastMigrationKey").let {
            if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content.also { key ->
                require(key.isNotBlank()) { "settings authority migration key is blank" }
            }
        },
        dataMigrationKey = value["dataMigrationKey"]?.let {
            if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content.also { key ->
                require(key.isNotBlank()) { "settings data migration key is blank" }
            }
        },
        dataMigrationOutputs = value["dataMigrationOutputs"]?.let { element ->
            element as kotlinx.serialization.json.JsonArray
            element.map { item ->
                val output = item.jsonObject
                require(output.keys == setOf("id", "mediaType", "key", "length", "digest"))
                SettingsMigrationOutputFact(
                    output.getValue("id").jsonPrimitive.content,
                    output.getValue("mediaType").jsonPrimitive.content,
                    output.getValue("key").jsonPrimitive.content,
                    output.getValue("length").jsonPrimitive.content.toLong(),
                    output.getValue("digest").jsonPrimitive.content,
                ).also { it.prepared() }
            }
        }.orEmpty(),
    )
}

internal class SettingsDataMigrationRecoveryAuthority(root: Path) : PluginMigrationRecoveryAuthority {
    internal val directory = root.toAbsolutePath().normalize().also(::createNoFollowDirectory)
    internal val objects = HostObjectStore(directory.resolve("data-migration-objects"))

    init {
        PluginStoreTransactionLock.withLock(directory) { recoverInterruptedCommit() }
    }

    override fun committed(idempotencyKey: String): MigrationCommitFact? =
        PluginStoreTransactionLock.withLock(directory) {
            val authority = readAuthority() ?: return@withLock null
            if (authority.dataMigrationKey != idempotencyKey) return@withLock null
            MigrationCommitFact(
                idempotencyKey,
                authority.packageIdentity,
                authority.generation,
                authority.dataMigrationOutputs.map(SettingsMigrationOutputFact::prepared),
            )
        }

    override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
        PluginStoreTransactionLock.withLock(directory) {
            recoverInterruptedCommit()
            val committedRefs = readAuthority()?.dataMigrationOutputs.orEmpty()
                .mapTo(linkedSetOf()) { it.prepared().ref }
            objects.recover(
                mapOf(
                    SETTINGS_MIGRATION_INPUT_OWNER to emptySet(),
                    SETTINGS_MIGRATION_OUTPUT_OWNER to (committedRefs + referenced),
                ),
            )
        }

    internal fun recoverInterruptedCommit() {
        Files.list(directory).use { entries ->
            entries.filter {
                SETTINGS_DATA_MIGRATION_STAGING.matches(it.fileName.toString()) &&
                    it.toAbsolutePath().normalize() !in activeSettingsMigrationStaging
            }
                .sorted()
                .forEach { path ->
                    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
                        "settings migration staging is not a regular file"
                    }
                    Files.delete(path)
                }
        }
        val ledger = directory.resolve(SETTINGS_DATA_MIGRATION_PREPARE_LEDGER)
        if (Files.notExists(ledger, LinkOption.NOFOLLOW_LINKS)) return
        requireNoFollowFile(directory, ledger)
        val target = Files.readAllBytes(ledger).toString(Charsets.UTF_8)
        require(SETTINGS_DATA_FILE.matches(target)) { "settings data migration ledger target is invalid" }
        val active = readAuthority()?.dataFile
        if (active != target) Files.deleteIfExists(directory.resolve(target))
        Files.deleteIfExists(ledger)
    }

    internal fun authorityBytes(): ByteArray? {
        val path = directory.resolve(SETTINGS_AUTHORITY)
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null
        requireNoFollowFile(directory, path)
        return Files.readAllBytes(path)
    }

    internal fun publishedMigrationKey(): String? = readAuthority()?.dataMigrationKey

    private fun readAuthority(): SettingsAuthority? = authorityBytes()?.let(::decodeSettingsAuthority)
}

internal class SettingsDataMigrationAuthority(
    root: Path,
    private val descriptor: PluginMigrationDescriptor,
    private val storeFactory: (Path, CoroutineScope) -> DataStore<Preferences>,
    private val validationTimeoutMillis: Long,
) : PluginMigrationAuthority, StagedPluginMigrationAuthority {
    private val recovery = SettingsDataMigrationRecoveryAuthority(root)
    private val directory = recovery.directory
    private val objects = recovery.objects

    init {
        require(descriptor.scopeKind == PluginMigrationScopeKind.SETTINGS)
        require(validationTimeoutMillis > 0) { "settings migration validation timeout must be positive" }
    }

    override fun committed(idempotencyKey: String): MigrationCommitFact? = recovery.committed(idempotencyKey)

    override fun freeze(descriptor: PluginMigrationDescriptor): FrozenMigrationAuthority =
        PluginStoreTransactionLock.withLock(directory) {
            require(descriptor == this.descriptor)
            recovery.recoverInterruptedCommit()
            val authorityBytes = recovery.authorityBytes()
            val authority = authorityBytes?.let(::decodeSettingsAuthority)
            val version = authority?.schemaVersion ?: 0L
            require(version == descriptor.fromVersion) {
                "settings migration source schema does not match the active authority"
            }
            val generation = authority?.generation ?: 0L
            val active = authority?.dataFile?.let(directory::resolve)
                ?: directory.resolve(LEGACY_SETTINGS_FILE).takeIf { Files.exists(it, LinkOption.NOFOLLOW_LINKS) }
            val beforeIdentity = active?.let { path ->
                requireNoFollowFile(directory, path)
                MigrationFileIdentity(Files.size(path), sha256File(path))
            }
            val prepared = if (active == null) {
                objects.ingest(SETTINGS_MIGRATION_INPUT_OWNER, ByteArrayInputStream(ByteArray(0)), MAX_SETTINGS_MIGRATION_BYTES)
            } else {
                requireNoFollowFile(directory, active)
                Files.newInputStream(active, LinkOption.NOFOLLOW_LINKS).use { input ->
                    objects.ingest(SETTINGS_MIGRATION_INPUT_OWNER, input, MAX_SETTINGS_MIGRATION_BYTES)
                }
            }
            var lease: HostObjectLease? = null
            try {
                val afterActive = authority?.dataFile?.let(directory::resolve)
                    ?: directory.resolve(LEGACY_SETTINGS_FILE).takeIf { Files.exists(it, LinkOption.NOFOLLOW_LINKS) }
                val afterIdentity = afterActive?.let { path ->
                    requireNoFollowFile(directory, path)
                    MigrationFileIdentity(Files.size(path), sha256File(path))
                }
                require(afterActive?.fileName == active?.fileName && beforeIdentity == afterIdentity &&
                    (beforeIdentity == null || beforeIdentity == MigrationFileIdentity(prepared.ref.length, prepared.ref.sha256))) {
                    "settings changed while freezing migration inputs"
                }
                val retained = objects.lease(prepared.ref)
                lease = retained
                FrozenSettingsDataMigrationAuthority(
                    listOf(descriptor.implementation.module.plugin.feature.toString(), descriptor.implementation.module.plugin.archiveSha256, descriptor.implementation.module.artifact.toString(), descriptor.implementation.module.contentSha256).joinToString("|"),
                    generation,
                    listOf(
                        PluginMigrationInput(
                            "settings",
                            generation,
                            "application/x-protobuf",
                            LeasedHostObjectPayload(retained),
                        ),
                    ),
                    listOf(MigrationInputRevision("settings", generation)),
                    authorityBytes,
                    prepared,
                    retained,
                )
            } catch (failure: Throwable) {
                runCatching { lease?.close() }.exceptionOrNull()?.let(failure::addSuppressed)
                runCatching { prepared.close() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }

    override fun prepareOutput(
        id: String,
        mediaType: String,
        payload: ReadablePayload,
        maximumLength: Long,
    ): Pair<MigrationPreparedObject, PreparedHostObject> {
        return objects.prepareMigrationOutput(
            SETTINGS_MIGRATION_OUTPUT_OWNER,
            id,
            mediaType,
            payload,
            null,
            minOf(maximumLength, MAX_SETTINGS_MIGRATION_BYTES),
        )
    }

    override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
        recovery.recoverOutputs(referenced)

    override fun commit(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
    ): MigrationAuthorityCommitResult = runBlocking {
        prepareAuthorityCommit(descriptor, expected, outputs).use { prepared ->
            commitPrepared(descriptor, expected, outputs, prepared)
        }
    }

    override suspend fun prepareAuthorityCommit(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
    ): PreparedMigrationAuthorityCommit {
        require(descriptor == this.descriptor)
        require(expected is FrozenSettingsDataMigrationAuthority) { "settings freeze owner is missing" }
        val output = outputs.singleOrNull { it.id == "settings" }
            ?: error("settings migration must publish one settings output")
        require(output.mediaType == SETTINGS_MIGRATION_MEDIA_TYPE) {
            "settings migration output media type is invalid"
        }
        val staged = directory.resolve(".migration-${java.util.UUID.randomUUID()}.preferences_pb")
            .toAbsolutePath().normalize()
        check(activeSettingsMigrationStaging.add(staged)) { "settings migration staging identity collided" }
        try {
            objects.open(output.ref).use { input ->
                Files.newOutputStream(staged, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val count = input.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                }
            }
            validatePreferencesDataFileSuspend(
                directory,
                staged.fileName.toString(),
                storeFactory,
                validationTimeoutMillis,
            )
            return PreparedSettingsMigrationCommit(staged, outputs)
        } catch (error: Throwable) {
            Files.deleteIfExists(staged)
            activeSettingsMigrationStaging.remove(staged)
            throw error
        }
    }

    override fun commitPrepared(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
        prepared: PreparedMigrationAuthorityCommit,
    ): MigrationAuthorityCommitResult = PluginStoreTransactionLock.withLock(directory) {
        require(descriptor == this.descriptor)
        val frozen = expected as? FrozenSettingsDataMigrationAuthority
            ?: return@withLock MigrationAuthorityCommitResult.Stale("settings freeze owner is missing")
        val staged = prepared as? PreparedSettingsMigrationCommit
            ?: error("settings migration prepared authority has the wrong owner")
        require(staged.outputs == outputs) { "settings migration prepared outputs changed" }
        if (!sameBytes(recovery.authorityBytes(), frozen.expectedAuthority)) {
            return@withLock MigrationAuthorityCommitResult.Stale("settings authority changed")
        }
        val nextGeneration = frozen.generation + 1
        val publishedFile = dataFile(nextGeneration)
        val fact = MigrationCommitFact(
            descriptor.idempotencyKey,
            frozen.selectionIdentity,
            nextGeneration,
            outputs,
        )
        val nextAuthority = SettingsAuthority(
            descriptor.toVersion,
            nextGeneration,
            publishedFile,
            frozen.selectionIdentity,
            lastMigrationKey = null,
            dataMigrationKey = descriptor.idempotencyKey,
            dataMigrationOutputs = outputs.map {
                SettingsMigrationOutputFact(it.id, it.mediaType, it.ref.key, it.ref.length, it.ref.sha256)
            },
        )
        try {
            atomicWrite(
                directory.resolve(SETTINGS_DATA_MIGRATION_PREPARE_LEDGER),
                publishedFile.encodeToByteArray(),
            )
            require(Files.notExists(directory.resolve(publishedFile), LinkOption.NOFOLLOW_LINKS)) {
                "settings migration target exists without recovery completing"
            }
            Files.move(
                staged.path,
                directory.resolve(publishedFile),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
            atomicWrite(directory.resolve(SETTINGS_AUTHORITY), encodeSettingsAuthority(nextAuthority))
            Files.deleteIfExists(directory.resolve(SETTINGS_DATA_MIGRATION_PREPARE_LEDGER))
            MigrationAuthorityCommitResult.Committed(fact)
        } catch (error: Throwable) {
            val published = recovery.publishedMigrationKey() == descriptor.idempotencyKey
            if (published) MigrationAuthorityCommitResult.Committed(fact) else throw error
        }
    }
}

private class PreparedSettingsMigrationCommit(
    val path: Path,
    val outputs: List<MigrationPreparedObject>,
) : PreparedMigrationAuthorityCommit {
    override fun close() {
        try {
            Files.deleteIfExists(path)
        } finally {
            activeSettingsMigrationStaging.remove(path)
        }
    }
}

private const val SETTINGS_MIGRATION_INPUT_OWNER = "settings-migration-inputs"
private const val SETTINGS_MIGRATION_OUTPUT_OWNER = "settings-migration-outputs"
private const val SETTINGS_MIGRATION_MEDIA_TYPE = "application/x-protobuf"
private const val MAX_SETTINGS_MIGRATION_BYTES = 64L * 1024L * 1024L
private val SETTINGS_DATA_MIGRATION_STAGING = Regex("\\.migration-[0-9a-f-]+\\.preferences_pb")
private val activeSettingsMigrationStaging = ConcurrentHashMap.newKeySet<Path>()

private fun validatePreferencesDataFile(
    directory: Path,
    name: String,
    storeFactory: (Path, CoroutineScope) -> DataStore<Preferences>,
    timeoutMillis: Long,
) {
    val data = directory.resolve(name)
    requireNoFollowFile(directory, data)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
        runBlocking { withTimeout(timeoutMillis) { storeFactory(data, scope).data.first() } }
    } finally {
        scope.cancel()
    }
}

private suspend fun validatePreferencesDataFileSuspend(
    directory: Path,
    name: String,
    storeFactory: (Path, CoroutineScope) -> DataStore<Preferences>,
    timeoutMillis: Long,
) {
    val data = directory.resolve(name)
    requireNoFollowFile(directory, data)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
        withTimeout(timeoutMillis) { storeFactory(data, scope).data.first() }
    } finally {
        scope.cancel()
    }
}

private class FrozenSettingsDataMigrationAuthority(
    override val selectionIdentity: String,
    override val generation: Long,
    override val inputs: List<PluginMigrationInput>,
    override val revisions: List<MigrationInputRevision>,
    val expectedAuthority: ByteArray?,
    private val preparedInput: PreparedHostObject,
    private val lease: HostObjectLease,
) : FrozenMigrationAuthority {
    override fun close() {
        try {
            lease.close()
        } finally {
            preparedInput.close()
        }
    }
}

private data class MigrationFileIdentity(val length: Long, val sha256: String)

private fun LoadedPluginModule.settingsScopeLabel(): String =
    "${plugin.identity.coordinate.groupId}:${plugin.identity.coordinate.pluginId}/${module.id}"

private fun dataFile(generation: Long) = "preferences-$generation.preferences_pb"

private fun sameBytes(first: ByteArray?, second: ByteArray?): Boolean = when {
    first == null || second == null -> first == null && second == null
    else -> first.contentEquals(second)
}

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
    private val relativeData = Paths.get("data", coordinate.groupId, coordinate.pluginId, moduleId)
    private val relativeCache = Paths.get(
        "cache",
        coordinate.groupId,
        coordinate.pluginId,
        contentIdentity,
        moduleId,
    )
    private val relativeTemporary = Paths.get(
        "temporary",
        coordinate.groupId,
        coordinate.pluginId,
        contentIdentity,
        moduleId,
        UUID.randomUUID().toString(),
    )
    private val authorityRoot = if (frozenRoots == null) root.toAbsolutePath().normalize().let { requested ->
        createNoFollowDirectories(requireNotNull(requested.parent), Paths.get(requested.fileName.toString()))
        requested.toRealPath()
    } else null
    private val dataLayout = authorityRoot?.let { PluginStorageAuthorityLayout(it, coordinate, moduleId, contentIdentity) }
    private val capturedDataRoot = frozenRoots?.dataRoot?.toAbsolutePath()?.normalize()
        ?: requireNotNull(dataLayout).activeRoot()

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
        } else {
            val roots = listOf(capturedDataRoot, frozenRoots.cacheRoot, frozenRoots.temporaryRoot)
                .map { it.toAbsolutePath().normalize() }
            roots.forEach(::requireDirectoryChain)
        }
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

private fun sha256File(path: Path): String {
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

private const val LEGACY_SETTINGS_FILE = "preferences.preferences_pb"
private const val SETTINGS_AUTHORITY = "settings-authority.json"
private const val SETTINGS_FAILURE = "settings-failure.json"
private const val SETTINGS_PREPARE_LEDGER = "settings-migration-preparing.json"
private const val SETTINGS_DATA_MIGRATION_PREPARE_LEDGER = "settings-data-migration-preparing"
private val SETTINGS_DATA_FILE = Regex("preferences-[1-9][0-9]*\\.preferences_pb")
private val SETTINGS_PREPARED_FILE = Regex("\\.preparing-[0-9a-f-]+\\.preferences_pb")
