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
import org.lsposed.lsprivilege.plugin.host.PluginDataExportRequest
import org.lsposed.lsprivilege.plugin.host.PluginDataImportRequest
import org.lsposed.lsprivilege.plugin.host.PluginDataIo
import org.lsposed.lsprivilege.plugin.host.PluginDataRuntime
import org.lsposed.lsprivilege.plugin.host.materializeContent
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.PluginRunCoordinator
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeEnvironment
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeSet
import org.lsposed.lsprivilege.plugin.host.OperationBindingPlan
import org.lsposed.lsprivilege.plugin.host.BundledPluginArchiveIndex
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
) : AutoCloseable {
    override fun close() {
        closePluginHostRuntimeOwners(attacks, dataRuntime, runtime)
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
    private val activationStore = PluginActivationStore(runtimeRoot())
    private val localeSource = AndroidPluginLocaleSource(context)

    fun selectAttack(runtime: PluginHostRuntime, exactRef: ExactExtensionRef) {
        val hostDomainId = "default-app-uid"
        val executionDomain = ExecutionDomain.APP_UID
        val activation = runtime.attacks.defaultActivationRecord(exactRef, hostDomainId, executionDomain)
        persistActivation(PluginManager(runtimeRoot(), compatibility()), activation)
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
                val destination = Files.createTempFile(archiveDirectory, "bundle-$index-", ".glplugin.zip")
                try {
                    context.assets.open(assetPath).use { input ->
                        Files.newOutputStream(destination).use(input::copyTo)
                    }
                    archives.add(destination)
                } catch (failure: Throwable) {
                    Files.deleteIfExists(destination)
                    throw failure
                }
            }
            manager.installBundled(archives)
            val environment = PluginRuntimeEnvironment(
                localeSource.locale,
                { name -> LogManager.getLogger(name) },
                contextRoot = runtimeRoot().resolve("plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore,
            )
            val build = manager.buildRuntime(
                AndroidModuleClassLoaderFactory(context.codeCacheDir.toPath().resolve("plugin-dex")),
                environment,
            )
            val runtime = requireNotNull(build.runtime) {
                build.minimalHostReason ?: "No compatible enabled plugin runtime is available"
            }
            var dataRuntime: PluginDataRuntime? = null
            var attacks: AttackRuntimeHost? = null
            try {
                dataRuntime = runtime.openDataRuntime(object : PluginDataIo {
                    override suspend fun openImport(request: PluginDataImportRequest) = null
                    override suspend fun openExport(request: PluginDataExportRequest) = null
                })
                val runWorkspace = context.cacheDir.toPath().resolve("plugin-runs")
                val coordinator = runtime.runCoordinator(
                    dataRuntime,
                    runWorkspace,
                    runLauncher,
                )
                val hostDomainId = "default-app-uid"
                val executionDomain = ExecutionDomain.APP_UID
                val enabled = runtime.pluginSet.plugins.mapTo(linkedSetOf()) { it.installed.identity }
                val discoveryPlan = OperationBindingPlan(domainEnabledInstallations = enabled)
                attacks = runtime.openAttackHost(
                    dataRuntime,
                    coordinator,
                    hostDomainId,
                    executionDomain,
                    discoveryPlan,
                )
                var activation = activationStore.read(hostDomainId)
                if (activation == null) {
                    val candidates = attacks.entries()
                    val soleCandidate = singleAttackForFirstActivation(candidates)
                    if (soleCandidate != null) {
                        activation = attacks.defaultActivationRecord(
                            soleCandidate.exactRef,
                            hostDomainId,
                            executionDomain,
                        )
                        persistActivation(manager, requireNotNull(activation), expectedRevision = 0)
                    } else {
                        manager.markReady(runtime.pluginSet)
                        val opened = PluginHostRuntime(runtime, dataRuntime, coordinator, attacks, null)
                        dataRuntime = null
                        attacks = null
                        return PluginHostBootstrapState.NoAttackSelected(opened)
                    }
                }
                val selectedActivation = requireNotNull(activation)
                require(selectedActivation.hostDomainId == hostDomainId && selectedActivation.executionDomain == executionDomain) {
                    "saved activation belongs to another Host execution domain"
                }
                require(selectedActivation.domainEnabledInstallations.all { identity -> enabled.contains(identity) }) {
                    "saved activation references a missing or inactive exact plugin installation"
                }
                selectedActivation.requireAvailableAttack(attacks.entries().map { it.exactRef })
                attacks.close()
                attacks = runtime.openAttackHost(
                    dataRuntime,
                    coordinator,
                    hostDomainId,
                    executionDomain,
                    selectedActivation.bindingPlan(),
                )
                attacks.open(selectedActivation.attack).close()
                manager.markReady(runtime.pluginSet)
                val opened = PluginHostRuntime(runtime, dataRuntime, coordinator, attacks, selectedActivation)
                dataRuntime = null
                attacks = null
                return PluginHostBootstrapState.Ready(opened)
            } catch (failure: Throwable) {
                runCatching { attacks?.close() }.onFailure(failure::addSuppressed)
                runCatching { dataRuntime?.close() }.onFailure(failure::addSuppressed)
                runCatching { runtime.close() }.onFailure(failure::addSuppressed)
                manager.markStartupFailed(runtime.pluginSet)
                throw failure
            }
        } finally {
            archives.forEach(Files::deleteIfExists)
        }
    }

    /** Capture and loading use the same installed Host store as management and bundled import. */
    internal fun prepareCaller(
        hostDomainId: String,
        contextFactory: (org.lsposed.lsprivilege.plugin.host.StandardProviderRoutes,
            org.lsposed.lsprivilege.plugin.api.Operations, org.lsposed.lsprivilege.plugin.api.ExtensionArea) ->
            org.lsposed.lsprivilege.plugin.api.PluginContext,
    ): PluginRuntimeSet.Companion.PreparedCaller {
        val manager = PluginManager(runtimeRoot(), compatibility())
        val input = manager.captureStandardPreparation(hostDomainId)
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
            return PluginRuntimeSet.prepareCaller(input, modules, contextFactory, content)
        } catch (failure: Throwable) {
            modules?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
            runCatching(retention::close).onFailure(failure::addSuppressed)
            throw failure
        }
    }

    private fun compatibility(): HostCompatibility = androidPluginHostCompatibility()

    private fun persistActivation(
        manager: PluginManager,
        activation: PluginActivationRecord,
        expectedRevision: Long? = null,
    ) {
        when (val result = manager.putActivation(activation, expectedRevision)) {
            is ActivationMutationResult.Applied -> Unit
            is ActivationMutationResult.Rejected -> error(
                "activation mutation rejected (${result.code}): ${result.diagnostic}",
            )
        }
    }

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
