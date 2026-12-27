package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.os.Build
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginApi
import org.lsposed.lsprivilege.plugin.host.AndroidModuleClassLoaderFactory
import org.lsposed.lsprivilege.plugin.host.ActivationMutationResult
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeHost
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeEntry
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginActivationRecord
import org.lsposed.lsprivilege.plugin.host.PluginActivationStore
import org.lsposed.lsprivilege.plugin.host.PluginDataRuntime
import org.lsposed.lsprivilege.plugin.host.materializeContent
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.InstalledInventory
import org.lsposed.lsprivilege.plugin.host.SelectionSnapshot
import org.lsposed.lsprivilege.plugin.host.PluginRunCoordinator
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeEnvironment
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeSet
import org.lsposed.lsprivilege.plugin.host.BundledPluginArchiveIndex
import org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.requireAvailableAttack
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import java.nio.file.Files
import java.nio.file.Path
import org.apache.logging.log4j.LogManager

internal sealed interface PluginHostBootstrapState {
    data object Loading : PluginHostBootstrapState
    data class NoAttackSelected(val runtime: PluginHostRuntime) : PluginHostBootstrapState
    data class Ready(val runtime: PluginHostRuntime) : PluginHostBootstrapState
    data class Unavailable(val reason: String) : PluginHostBootstrapState
}

internal data class PluginHostRuntime(
    val runtime: PluginRuntimeSet,
    val dataRuntime: PluginDataRuntime,
    val coordinator: PluginRunCoordinator,
    val attacks: AttackRuntimeHost,
    val activation: PluginActivationRecord?,
    val documentRequests: AndroidPluginDocumentRequests,
    val inventory: List<org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution>,
) : AutoCloseable {
    override fun close() {
        // Data services remain usable by ordinary objects from this captured graph.
        // Physical Attack owners still cancel/join their work before management closes.
        closePluginHostRuntimeOwners(attacks, runtime)
    }
}

internal fun closePluginHostRuntimeOwners(vararg owners: AutoCloseable) {
    val failures = ArrayList<Throwable>()
    owners.forEach { owner ->
        try {
            owner.close()
        } catch (error: Throwable) {
            failures += error
        }
    }
    if (failures.isNotEmpty()) {
        throw org.lsposed.lsprivilege.plugin.host.PluginRuntimeCloseException(
            "one or more Android plugin Host owners failed to close",
            failures,
        )
    }
}

internal class AndroidPluginHostBootstrap(
    private val context: Context,
    private val runLauncher: PluginRunLauncher,
) {
    private val localeSource = AndroidPluginLocaleSource(context)
    private val documentIo = AndroidPluginDocumentIo(context.contentResolver)

    fun selectAttack(runtime: PluginHostRuntime, exactRef: ExactExtensionRef) {
        val captured = runtime.runtime.input.domain
        val selected = runtime.runtime.plan.providers.single { it.exactReference == exactRef }
        require(selected.metadata.extensionPointId == "lsprivilege.attack") { "Selected publication is not an Attack" }
        val previous = captured.record
        PluginManager(runtimeRoot(), compatibility()).putStandardDomain(
            org.lsposed.lsprivilege.plugin.host.StandardDomainRecord(previous.hostDomainId, previous.executionDomain,
                previous.visibleFeatures, selected.publication, previous.configurations, previous.selections),
            captured.revision,
        )
    }

    fun reloadAfterActivationChange(runtime: PluginHostRuntime): PluginHostBootstrapState {
        runtime.close()
        return open()
    }

    fun open(): PluginHostBootstrapState {
        val root = runtimeRoot()
        val compatibility = compatibility()
        val manager = PluginManager(root, compatibility)
        val archivePaths = BundledPluginArchiveIndex.parse(
            context.assets.open("lsprivilege-plugins/index.json").bufferedReader().use { it.readText() },
        )
        val archiveDirectory = context.cacheDir.toPath().resolve("plugin-bundle-imports")
        Files.createDirectories(archiveDirectory)
        val archives = mutableListOf<Path>()
        try {
            archivePaths.forEachIndexed { index, assetPath ->
                val destination = Files.createTempFile(archiveDirectory, "bundle-$index-", ".zip")
                try {
                    context.assets.open(assetPath).use { input ->
                        Files.newOutputStream(destination).use(input::copyTo)
                    }
                    archives.add(destination)
                    manager.importBundledDistribution(
                        PathPluginArchiveSource(destination, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)),
                    )
                } catch (failure: Throwable) {
                    Files.deleteIfExists(destination)
                    throw failure
                }
            }
            return openPreparedHost()
        } finally {
            archives.forEach(Files::deleteIfExists)
        }
    }

    private fun openPreparedHost(): PluginHostBootstrapState {
        val prepared = try {
            prepareCaller("default-app-uid")
        } catch (error: org.lsposed.lsprivilege.plugin.host.StandardPreparationException) {
            return PluginHostBootstrapState.Unavailable("${error.code}: ${error.message}")
        }
        val runtime = prepared.runtime
        var data: PluginDataRuntime? = null
        var attacks: AttackRuntimeHost? = null
        try {
            val openedData = runtime.openDataRuntime(documentIo).also { data = it }
            val coordinator = runtime.runCoordinator(openedData, runtimeRoot().resolve("runs"), runLauncher)
            val domain = runtime.input.domain.record
            val openedAttacks = runtime.openAttackHost(openedData, coordinator, domain.hostDomainId, domain.executionDomain).also { attacks = it }
            val selected = prepared.plan.caller.takeIf { it.metadata.extensionPointId == "lsprivilege.attack" }
            val activation = selected?.let { openedAttacks.defaultActivationRecord(it.exactReference, domain.hostDomainId, domain.executionDomain) }
            val opened = PluginHostRuntime(runtime, openedData, coordinator, openedAttacks, activation, documentIo.requests, PluginManager(runtimeRoot(), compatibility()).distributionInventory())
            return if (activation == null) PluginHostBootstrapState.NoAttackSelected(opened) else PluginHostBootstrapState.Ready(opened)
        } catch (error: Throwable) {
            listOfNotNull(attacks, data, runtime).forEach { owner -> runCatching(owner::close).onFailure(error::addSuppressed) }
            throw error
        }
    }

    /** Capture and loading use the same installed Host store as management and bundled import. */
    internal fun prepareCaller(
        hostDomainId: String,
        environment: PluginRuntimeEnvironment = PluginRuntimeEnvironment(
            localeSource.locale, { name -> LogManager.getLogger(name) },
            contextRoot = runtimeRoot().resolve("plugin-context"),
            preferencesStoreFactory = ::androidPluginPreferencesStore,
        ),
    ): PluginRuntimeSet.Companion.PreparedCaller {
        val manager = PluginManager(runtimeRoot(), compatibility())
        return PluginRuntimeSet.Companion.PreparedCaller(manager.buildRuntime(hostDomainId) { input ->
            prepareCaptured(manager, input, environment).runtime
        })
    }

    internal suspend fun migrateResources(target: org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity,
        migrationId: String): org.lsposed.lsprivilege.plugin.host.PluginMigrationResult {
        val manager = PluginManager(runtimeRoot(), compatibility())
        var data: PluginDataRuntime? = null
        try {
            return manager.migrateResources(target, migrationId) { input ->
                val runtime = prepareCaptured(manager, input, PluginRuntimeEnvironment(localeSource.locale, { name -> LogManager.getLogger(name) },
                    contextRoot = runtimeRoot().resolve("plugin-context"), preferencesStoreFactory = ::androidPluginPreferencesStore)).runtime
                try { runtime.openDataRuntime(documentIo).also { data = it }; runtime }
                catch (error: Throwable) { runCatching(runtime::close).onFailure(error::addSuppressed); throw error }
            }
        } finally {
            // Keep Context data services alive through Prepare/Commit without invalidating retained ordinary objects.
            java.lang.ref.Reference.reachabilityFence(data)
        }
    }

    internal suspend fun migrateSettings(
        target: org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity,
        hostDomainId: String,
        migrationId: String,
    ): org.lsposed.lsprivilege.plugin.host.PluginMigrationResult = migrateContextData(target, hostDomainId, migrationId, settings = true)

    internal suspend fun migrateStorage(
        target: org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity,
        hostDomainId: String,
        migrationId: String,
    ): org.lsposed.lsprivilege.plugin.host.PluginMigrationResult = migrateContextData(target, hostDomainId, migrationId, settings = false)

    private suspend fun migrateContextData(
        target: org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity,
        hostDomainId: String,
        migrationId: String,
        settings: Boolean,
    ): org.lsposed.lsprivilege.plugin.host.PluginMigrationResult {
        val manager = PluginManager(runtimeRoot(), compatibility())
        var data: PluginDataRuntime? = null
        val environment = PluginRuntimeEnvironment(
            localeSource.locale,
            { name -> LogManager.getLogger(name) },
            contextRoot = runtimeRoot().resolve("plugin-context"),
            preferencesStoreFactory = ::androidPluginPreferencesStore,
        )
        try {
            val prepare: (org.lsposed.lsprivilege.plugin.host.StandardPreparationInput) -> PluginRuntimeSet = { input ->
                val runtime = prepareCaptured(manager, input, environment).runtime
                try {
                    runtime.openDataRuntime(documentIo).also { data = it }
                    runtime
                } catch (error: Throwable) {
                    runCatching(runtime::close).onFailure(error::addSuppressed)
                    throw error
                }
            }
            return if (settings) manager.migrateSettings(
                target, hostDomainId, migrationId, ::androidPluginPreferencesStore, environment.settingsMigrationTimeoutMillis, prepare,
            ) else manager.migrateStorage(
                target, hostDomainId, migrationId, ::androidPluginPreferencesStore, environment.settingsMigrationTimeoutMillis, prepare,
            )
        } finally {
            java.lang.ref.Reference.reachabilityFence(data)
        }
    }

    private fun prepareCaptured(
        manager: PluginManager,
        input: org.lsposed.lsprivilege.plugin.host.StandardPreparationInput,
        environment: PluginRuntimeEnvironment,
    ): PluginRuntimeSet.Companion.PreparedCaller {
        val parent = runtimeRoot().resolve("prepared")
        Files.createDirectories(parent)
        val directory = Files.createTempDirectory(parent, "caller-")
        val retention = org.lsposed.lsprivilege.plugin.host.AndroidMaterialRetention(directory.toFile())
        var modules: org.lsposed.lsprivilege.plugin.host.PluginModuleRuntime? = null
        try {
            val copies = arrayListOf<org.lsposed.lsprivilege.plugin.host.StandardBundleCopy>()
            manager.copyStandardPreparation(input, directory, copies::add)
            val factory = AndroidModuleClassLoaderFactory(context.codeCacheDir.toPath().resolve("plugin-dex"))
            val platform = requireNotNull(org.lsposed.lsprivilege.plugin.api.PluginContext::class.java.classLoader)
            val abi = Build.SUPPORTED_ABIS.first()
            modules = org.lsposed.lsprivilege.plugin.host.PluginModuleRuntime.openCaptured(copies) { copy, dependencies ->
                val native = java.util.jar.JarFile(copy.source.toFile()).use { archive ->
                    archive.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("jni/$abi/") && it.name.endsWith(".so") }
                        .map { entry -> org.lsposed.lsprivilege.plugin.host.AndroidNativeLibrary(abi, copy.source.toFile(),
                            entry.name.removePrefix("jni/$abi/"), entry.name) }.toList()
                }
                val material = org.lsposed.lsprivilege.plugin.host.AndroidBundleMaterializer.materialize(
                    copy.location, copy.source.toFile(), copy.childRoot.resolve("materialized").toFile(), abi, native,
                    retainedInputs = AutoCloseable { /* The enclosing captured directory owns every copied input. */ },
                )
                factory.open(material.revision, dependencies, platform, retention)
            }
            val content = copies.associate { it.location to it.materializeContent(retention) }
            return PluginRuntimeSet.prepareCaller(input, modules, content, factory, environment, compatibility())
        } catch (failure: Throwable) {
            modules?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
            runCatching(retention::close).onFailure(failure::addSuppressed)
            throw failure
        }
    }

    private fun compatibility(): HostCompatibility = androidPluginHostCompatibility()

    private fun runtimeRoot(): Path = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
}

internal fun androidPluginHostCompatibility(): HostCompatibility = HostCompatibility(
    PlatformModel.ANDROID,
    when {
        Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } -> ArchitectureModel.ARM64
        Build.SUPPORTED_ABIS.any { it == "x86_64" } -> ArchitectureModel.X86_64
        Build.SUPPORTED_ABIS.any { it == "armeabi-v7a" } -> ArchitectureModel.ARMV7
        Build.SUPPORTED_ABIS.any { it == "x86" } -> ArchitectureModel.X86
        else -> error("Android runtime exposes no supported plugin architecture")
    },
    Build.VERSION.SDK_INT,
    PluginApi.MAJOR,
    PluginApi.MINOR,
)
