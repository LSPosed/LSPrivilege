package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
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
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
import org.lsposed.lsprivilege.plugin.core.I18nBundleModel
import org.lsposed.lsprivilege.plugin.core.FileKindModel
import org.lsposed.lsprivilege.plugin.core.SettingsDefaultPolicyModel
import org.lsposed.lsprivilege.plugin.core.SettingsMigrationModel

internal class PluginContextScope : AutoCloseable {
    private val accepting = AtomicBoolean(true)
    private val handles = ConcurrentHashMap.newKeySet<AutoCloseable>()

    fun requireOpen() {
        check(accepting.get()) { "plugin context scope is closed" }
    }

    @Synchronized
    fun <T : AutoCloseable> own(handle: T): T {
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
        accepting.set(false)
    }

    @Synchronized
    override fun close() {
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
        val data = directory.resolve(name)
        requireNoFollowFile(directory, data)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            runBlocking { withTimeout(migrationTimeoutMillis) { storeFactory(data, scope).data.first() } }
        } finally {
            scope.cancel()
        }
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
)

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
    ),
).toString().encodeToByteArray()

private fun decodeSettingsAuthority(bytes: ByteArray): SettingsAuthority {
    val value = kotlinx.serialization.json.Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    require(value.keys == setOf("schemaVersion", "generation", "dataFile", "packageIdentity", "lastMigrationKey")) {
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
    )
}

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
    private val authorityRoot = root.toAbsolutePath().normalize().let { requested ->
        createNoFollowDirectories(requireNotNull(requested.parent), Paths.get(requested.fileName.toString()))
        requested.toRealPath()
    }

    init {
        createNoFollowDirectories(authorityRoot, relativeData)
        createNoFollowDirectories(authorityRoot, relativeCache)
        createNoFollowDirectories(authorityRoot, relativeTemporary)
    }

    override val dataRoot: Path
        get() = root(relativeData)
    override val cacheRoot: Path
        get() = root(relativeCache)
    override val temporaryRoot: Path
        get() = root(relativeTemporary)

    override fun resolveData(relative: String): Path = resolve(relativeData, relative)

    override fun resolveCache(relative: String): Path = resolve(relativeCache, relative)

    override fun resolveTemporary(relative: String): Path = resolve(relativeTemporary, relative)

    override fun close() {
        val temporary = authorityRoot.resolve(relativeTemporary).normalize()
        require(temporary.startsWith(authorityRoot.resolve("temporary"))) {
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
        requireDirectoryChain(authorityRoot)
        return authorityRoot.resolve(relative).also(::requireDirectoryChain)
    }

    private fun resolve(rootRelative: Path, relative: String): Path {
        scope.requireOpen()
        val child = Paths.get(relative)
        require(relative.isNotBlank() && !child.isAbsolute && child.normalize() == child) {
            "plugin storage path must be a normalized relative path"
        }
        require(child.none { it.toString() == ".." }) { "plugin storage path escapes its root" }
        val root = root(rootRelative)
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
private val SETTINGS_DATA_FILE = Regex("preferences-[1-9][0-9]*\\.preferences_pb")
private val SETTINGS_PREPARED_FILE = Regex("\\.preparing-[0-9a-f-]+\\.preferences_pb")
