package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.core.DependencyModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointCardinalityModel
import org.lsposed.lsprivilege.plugin.core.ExtensionModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointModel
import org.lsposed.lsprivilege.plugin.core.ModuleModel
import org.lsposed.lsprivilege.plugin.core.OperationSurfaceBeanModel

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.IdentityHashMap
import java.util.UUID

class PluginManager(
    private val root: Path,
    private val compatibility: HostCompatibility,
    private val retention: InstalledDirectoryRetention = InstalledDirectoryRetention(root.resolve("plugins")),
) {
    private val installer = PluginPackageInstaller(root, compatibility, retention)
    private val scanner = PluginInventoryScanner(root)
    private val registry = PluginRegistry(root)
    private val selections = PluginSelectionStore(root)
    private val activations = PluginActivationStore(root)
    private val disabled = DisabledPluginsStore(root)
    private val startup = PluginStartupRecovery(root)
    private val stateLock = root.resolve("plugin-state.lock")
    private val startupAttempts = IdentityHashMap<PluginSet, String>()
    internal var afterRegistryRefreshForTest: (() -> Unit)? = null

    fun installExternal(archive: Path): InstalledPluginPackage = PluginStoreTransactionLock.withLock(root) {
        val installed = installer.install(archive)
        select(installed.identity, PluginSelectionSource.EXTERNAL)
        installed
    }

    fun installBundled(archives: Collection<Path>): List<InstalledPluginPackage> = PluginStoreTransactionLock.withLock(root) {
        val installed = archives.map(installer::install)
        mutateState {
            selections.reconcileBundled(
                inventory = scanner.scan(),
                bundledIdentities = installed.map { it.identity }.toSet(),
                compatibility = compatibility,
                disabled = disabled.read(),
            )
        }
        installed
    }

    fun setDisabled(coordinates: Set<PluginCoordinate>) = mutateState { disabled.replace(coordinates) }

    fun setGloballyEnabled(identity: PluginPackageIdentity, enabled: Boolean) = mutateState {
        if (enabled) {
            val installed = requireNotNull(scanner.scan().find(identity)) {
                "cannot enable a missing or invalid plugin package"
            }
            require(compatibility.accepts(installed.admitted)) { "cannot enable an incompatible plugin package" }
            selections.enable(identity)
        } else {
            selections.disable(identity)
        }
    }

    fun repairDisabled(coordinates: Set<PluginCoordinate>) = mutateState { disabled.repair(coordinates) }

    fun select(identity: PluginPackageIdentity, source: PluginSelectionSource) = mutateState {
        val installed = requireNotNull(scanner.scan().find(identity)) {
            "cannot select a missing or invalid plugin package"
        }
        require(compatibility.accepts(installed.admitted)) { "cannot select an incompatible plugin package" }
        val previous = selections.readAll().selections[identity.coordinate]
        selections.write(
            PluginSelection(
                coordinate = identity.coordinate,
                selected = identity,
                lastKnownGood = previous?.lastKnownGood,
                source = source,
            ),
        )
    }

    fun rollbackToLastKnownGood(coordinate: PluginCoordinate): InstalledPluginPackage = mutateState {
        val current = requireNotNull(selections.readAll().selections[coordinate]) {
            "plugin has no selection state"
        }
        val identity = requireNotNull(current.lastKnownGood) { "plugin has no last-known-good identity" }
        val installed = requireNotNull(scanner.scan().find(identity)) {
            "last-known-good payload is missing or invalid"
        }
        require(compatibility.accepts(installed.admitted)) { "last-known-good payload is incompatible" }
        selections.write(current.copy(selected = identity))
        installed
    }

    fun unselect(coordinate: PluginCoordinate) = mutateState {
        val previous = selections.readAll().selections[coordinate]
        if (previous != null) selections.write(previous.copy(selected = null))
        selections.disablePlugin(coordinate)
    }

    fun requestUninstall(identity: PluginPackageIdentity): Boolean = mutateState {
        val current = selections.readAll().selections[identity.coordinate]
        if (current?.selected == identity) selections.write(current.copy(selected = null))
        selections.disable(identity)
        val directory = root.resolve("plugins").resolve(identity.coordinate.groupId).resolve(identity.coordinate.pluginId).resolve(identity.directoryName)
        val validOccupant = scanner.scan().packages.singleOrNull { it.directory == directory }
        require(validOccupant == null || validOccupant.identity == identity) {
            "installed directory is occupied by a different exact package identity"
        }
        retention.requestDeletion(directory, identity)
    }

    fun buildPluginSet(): PluginSetBuildResult = mutateState {
        val attempt = startup.beginStartup()
        try {
            val cleanupFailures = installer.recoverTransactions()
            val result = PluginSetResolver(compatibility, retention).build(
                inventory = scanner.scan(),
                selections = selections.readAll(),
                disabled = disabled.read(),
                forceMinimalHostReason = listOfNotNull(
                    if (attempt.previousCrashed) "previous Host startup did not reach ready" else null,
                    cleanupFailures.takeIf { it.isNotEmpty() }?.joinToString("; "),
                ).takeIf { it.isNotEmpty() }?.joinToString("; "),
            )
            synchronized(startupAttempts) { startupAttempts[result.pluginSet] = attempt.id }
            if (attempt.previousCrashed || result.minimalHostReason != null) {
                // A completed fail-safe/minimal build consumes this attempt. A crash during it
                // still leaves its marker behind for the next process to observe.
                synchronized(startupAttempts) { startupAttempts.remove(result.pluginSet) }
                startup.finishAttempt(attempt.id)
            }
            result
        } catch (failure: Throwable) {
            startup.finishAttempt(attempt.id)
            throw failure
        }
    }

    fun buildRuntime(
        classLoaders: ModuleClassLoaderFactory,
        environment: PluginRuntimeEnvironment,
    ): PluginRuntimeBuildResult {
        val built = buildPluginSet()
        if (built.minimalHostReason != null) {
            built.pluginSet.close()
            finishStartupAttempt(built.pluginSet)
            return PluginRuntimeBuildResult(
                runtime = null,
                unavailable = built.unavailable,
                installedButUnselected = built.installedButUnselected,
                corruptSelections = built.corruptSelections,
                minimalHostReason = built.minimalHostReason,
            )
        }
        val runtime = try {
            PluginRuntimeSet.open(
                pluginSet = built.pluginSet,
                stateRoot = root.resolve("plugin-state"),
                classLoaders = classLoaders,
                environment = environment,
                compatibility = compatibility,
            )
        } catch (failure: Throwable) {
            finishStartupAttempt(built.pluginSet)
            throw failure
        }
        return PluginRuntimeBuildResult(
            runtime = runtime,
            unavailable = built.unavailable,
            installedButUnselected = built.installedButUnselected,
            corruptSelections = built.corruptSelections,
            minimalHostReason = null,
        )
    }

    fun markReady(pluginSet: PluginSet) = mutateState {
        val snapshot = selections.readAll()
        pluginSet.plugins.forEach { loaded ->
            val current = snapshot.selections[loaded.installed.identity.coordinate] ?: return@forEach
            if (current.selected == loaded.installed.identity) {
                selections.write(current.copy(lastKnownGood = current.selected))
            }
        }
        synchronized(startupAttempts) { startupAttempts.remove(pluginSet) }
        startup.markReady()
    }

    /** Call after the failed startup's owned runtime resources have been closed. */
    internal fun markStartupFailed(pluginSet: PluginSet) = finishStartupAttempt(pluginSet)

    fun inventory(): InstalledInventory = scanner.scan()

    fun selectionSnapshot(): SelectionSnapshot = selections.readAll()

    fun disabledSnapshot(): DisabledPluginsSnapshot = disabled.read()

    internal fun managementSnapshot(): PluginManagementSnapshot = PluginStoreTransactionLock.withLock(root) {
        val catalog = registry.refresh()
        afterRegistryRefreshForTest?.invoke()
        val selection = selections.readDiagnostic()
        val knownValid = catalog.valid.associateBy(PluginCatalogRecord.Valid::identity)
        val invalidDirectories = catalog.invalid.mapTo(hashSetOf(), PluginCatalogRecord.Invalid::relativeDirectory)
        val enabled = when (val state = selection.globalEnable) {
            is GlobalEnableDiagnostic.Valid -> state.installations
            GlobalEnableDiagnostic.Missing -> if (selection.hasSelectionEntries) null else emptySet()
            is GlobalEnableDiagnostic.Corrupt -> null
        }
        val installations = catalog.valid.map { installed ->
            PluginInstallationManagementRecord(
                identity = installed.identity,
                relativeDirectory = installed.relativeDirectory,
                hostCompatible = compatibility.accepts(installed.manifest),
                globallyEnabled = enabled?.let { installed.identity in it },
                selected = selection.selections.values.any { it.selected == installed.identity },
                lastKnownGood = selection.selections.values.any { it.lastKnownGood == installed.identity },
            )
        }
        val selectionStates = selection.selections.values.map { selected ->
            PluginSelectionManagementRecord(
                coordinate = selected.coordinate,
                selected = selected.selected,
                selectedAvailability = selected.selected?.let { identity ->
                    referenceAvailability(identity, knownValid, invalidDirectories)
                },
                lastKnownGood = selected.lastKnownGood,
                lastKnownGoodAvailability = selected.lastKnownGood?.let { identity ->
                    referenceAvailability(identity, knownValid, invalidDirectories)
                },
                source = selected.source,
            )
        }
        val activationRecords = activations.readDiagnostics().map { diagnostic ->
            reconcileActivation(diagnostic, catalog, selection.globalEnable)
        }
        PluginManagementSnapshot(catalog, selection, installations, selectionStates, activationRecords)
    }

    private fun referenceAvailability(
        identity: PluginPackageIdentity,
        valid: Map<PluginPackageIdentity, PluginCatalogRecord.Valid>,
        invalidDirectories: Set<String>,
    ): ExactReferenceAvailability = when {
        identity in valid -> ExactReferenceAvailability.PRESENT
        listOf(identity.coordinate.groupId, identity.coordinate.pluginId, identity.directoryName)
            .joinToString("/") in invalidDirectories -> ExactReferenceAvailability.INVALID_MANIFEST
        else -> ExactReferenceAvailability.MISSING
    }

    private fun reconcileActivation(
        diagnostic: ActivationStoreDiagnostic,
        catalog: PluginRegistrySnapshot,
        globalEnable: GlobalEnableDiagnostic,
    ): PluginActivationManagementRecord {
        if (diagnostic is ActivationStoreDiagnostic.Corrupt) {
            return PluginActivationManagementRecord(
                storageKey = diagnostic.storageKey,
                hostDomainId = null,
                health = ActivationHealth.CORRUPT_RECORD,
                diagnostic = diagnostic.diagnostic,
            )
        }
        diagnostic as ActivationStoreDiagnostic.Valid
        val record = diagnostic.record
        val byIdentity = catalog.valid.associateBy(PluginCatalogRecord.Valid::identity)
        val global = when (globalEnable) {
            is GlobalEnableDiagnostic.Valid -> globalEnable.installations
            GlobalEnableDiagnostic.Missing -> return activationResult(
                diagnostic,
                ActivationHealth.GLOBAL_ENABLE_STATE_UNAVAILABLE,
                "global installation enable state is missing",
            )
            is GlobalEnableDiagnostic.Corrupt -> return activationResult(
                diagnostic,
                ActivationHealth.GLOBAL_ENABLE_STATE_UNAVAILABLE,
                globalEnable.reason,
            )
        }
        val missing = record.domainEnabledInstallations.firstOrNull { it !in byIdentity }
        if (missing != null) {
            return activationResult(diagnostic, ActivationHealth.MISSING_INSTALLATION, missing.toString())
        }
        val incompatible = record.domainEnabledInstallations.firstOrNull { identity ->
            !compatibility.accepts(byIdentity.getValue(identity).manifest)
        }
        if (incompatible != null) {
            return activationResult(diagnostic, ActivationHealth.INCOMPATIBLE_INSTALLATION, incompatible.toString())
        }
        val disabledIdentity = record.domainEnabledInstallations.firstOrNull { it !in global }
        if (disabledIdentity != null) {
            return activationResult(diagnostic, ActivationHealth.GLOBALLY_DISABLED, disabledIdentity.toString())
        }

        val available = buildSet {
            record.domainEnabledInstallations.forEach { identity ->
                val manifest = byIdentity.getValue(identity).manifest
                manifest.modules.forEach { module ->
                    module.extensions.forEach { extension ->
                        add(ExactExtensionRef(identity.toApiIdentity(), module.id, extension.point, extension.id))
                    }
                }
            }
        }
        val referenced = buildList {
            add(record.attack)
            record.operationSelections.forEach { selection ->
                add(selection.caller)
                add(selection.implementation)
            }
            record.extensionSelections.forEach { selection ->
                add(selection.caller)
                addAll(selection.contributions)
            }
        }
        val missingContribution = referenced.firstOrNull { it !in available }
        if (missingContribution != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.MISSING_CONTRIBUTION,
                missingContribution.toString(),
            )
        }

        val bindingIndex = CatalogBindingIndex(
            record.domainEnabledInstallations.map(byIdentity::getValue),
        )
        val extensionConflict = record.extensionSelections.firstOrNull { !bindingIndex.accepts(it) }
        if (extensionConflict != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.BINDING_CONFLICT,
                extensionConflict.extensionPointId,
            )
        }
        val operationConflict = record.operationSelections.firstOrNull { !bindingIndex.accepts(it) }
        if (operationConflict != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.BINDING_CONFLICT,
                operationConflict.contractId,
            )
        }
        return activationResult(diagnostic, ActivationHealth.VALID, null)
    }

    private fun activationResult(
        diagnostic: ActivationStoreDiagnostic.Valid,
        health: ActivationHealth,
        reason: String?,
    ) = PluginActivationManagementRecord(
        storageKey = diagnostic.storageKey,
        hostDomainId = diagnostic.record.hostDomainId,
        health = health,
        diagnostic = reason,
    )

    private fun finishStartupAttempt(pluginSet: PluginSet) {
        val attempt = synchronized(startupAttempts) { startupAttempts.remove(pluginSet) } ?: return
        mutateState { startup.finishAttempt(attempt) }
    }

    private fun <T> mutateState(block: () -> T): T = PluginStoreTransactionLock.withLock(root) {
        Files.createDirectories(root)
        FileChannel.open(stateLock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { block() }
        }
    }
}

private class CatalogBindingIndex(records: Collection<PluginCatalogRecord.Valid>) {
    private val plugins = records.associateBy(PluginCatalogRecord.Valid::identity)
    private val modules = records.flatMap { record ->
        record.manifest.modules.map { module -> RuntimeModuleId(record.identity, module.id) to module }
    }.toMap()
    private val extensions = records.flatMap { record ->
        record.manifest.modules.flatMap { module ->
            module.extensions.map { extension ->
                CatalogExtension(record.identity, module, extension).let { it.ref to it }
            }
        }
    }.toMap()
    private val points = records.flatMap { record ->
        record.manifest.modules.flatMap { module ->
            module.extensionPoints.map { point -> CatalogPoint(record.identity, module, point) }
        }
    }.groupBy { it.model.id }

    fun accepts(selection: ExtensionBindingSelection): Boolean {
        val caller = extensions[selection.caller] ?: return false
        val visiblePoints = points[selection.extensionPointId].orEmpty().filter { point ->
            isVisible(caller.moduleId, point.moduleId)
        }
        if (visiblePoints.size != 1) return false
        if (selection.contributions.any { ref ->
                val contribution = extensions[ref] ?: return@any true
                contribution.model.point != selection.extensionPointId
            }) {
            return false
        }
        return when (visiblePoints.single().model.cardinality) {
            ExtensionPointCardinalityModel.ONE -> selection.contributions.size == 1
            ExtensionPointCardinalityModel.ZERO_OR_ONE -> selection.contributions.size <= 1
            ExtensionPointCardinalityModel.MANY -> true
        }
    }

    fun accepts(selection: OperationBindingSelection): Boolean {
        val caller = extensions[selection.caller] ?: return false
        val implementation = extensions[selection.implementation] ?: return false
        val operation = implementation.model.coreProperties as? OperationSurfaceBeanModel ?: return false
        return implementation.model.point == OPERATION_SURFACE_POINT &&
            operation.contractId == selection.contractId &&
            isVisible(caller.moduleId, implementation.moduleId)
    }

    private fun isVisible(caller: RuntimeModuleId, owner: RuntimeModuleId): Boolean {
        if (caller == owner) return true
        val visited = linkedSetOf<RuntimeModuleId>()
        val pending = ArrayDeque<RuntimeModuleId>()
        pending += caller
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (!visited.add(current)) continue
            val module = modules[current] ?: return false
            module.dependencies.mapNotNull { dependency -> resolve(current.plugin, dependency) }.forEach { dependency ->
                if (dependency == owner) return true
                pending += dependency
            }
        }
        return false
    }

    private fun resolve(requester: PluginPackageIdentity, dependency: DependencyModel): RuntimeModuleId? {
        val maximum = dependency.version.maxVersionCode
        val candidates = plugins.values.asSequence()
            .filter { it.identity.coordinate == dependency.coordinate }
            .filter { it.identity.versionCode >= dependency.version.minVersionCode }
            .filter { maximum == null || it.identity.versionCode <= maximum }
            .mapNotNull { record ->
                val moduleId = dependency.moduleId ?: record.manifest.main.id
                RuntimeModuleId(record.identity, moduleId).takeIf(modules::containsKey)
            }
            .toList()
        return candidates.singleOrNull { it.plugin == requester } ?: candidates.singleOrNull()
    }

    private data class CatalogExtension(
        val identity: PluginPackageIdentity,
        val module: ModuleModel,
        val model: ExtensionModel,
    ) {
        val moduleId = RuntimeModuleId(identity, module.id)
        val ref = ExactExtensionRef(identity.toApiIdentity(), module.id, model.point, model.id)
    }

    private data class CatalogPoint(
        val identity: PluginPackageIdentity,
        val module: ModuleModel,
        val model: ExtensionPointModel,
    ) {
        val moduleId = RuntimeModuleId(identity, module.id)
    }

    private companion object {
        const val OPERATION_SURFACE_POINT = "lsprivilege.operationSurface"
    }
}

private class PluginStartupRecovery(private val root: Path) {
    private val marker = root.resolve("startup-in-progress")

    data class Attempt(val id: String, val previousCrashed: Boolean)

    fun beginStartup(): Attempt {
        val previousCrashed = Files.exists(marker)
        val id = UUID.randomUUID().toString()
        atomicWrite(marker, id.toByteArray(Charsets.UTF_8))
        return Attempt(id, previousCrashed)
    }

    fun finishAttempt(id: String) {
        if (!Files.exists(marker)) return
        if (marker.readUtf8Text() != id) return
        if (!Files.deleteIfExists(marker)) return
        FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
    }

    fun markReady() {
        if (!Files.deleteIfExists(marker)) return
        FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
    }
}
