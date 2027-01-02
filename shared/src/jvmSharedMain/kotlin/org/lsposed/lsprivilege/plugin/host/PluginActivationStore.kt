package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One exact Attack activation. Global enablement remains owned by PluginSelectionStore. */
internal data class PluginActivationRecord(
    val hostDomainId: String,
    val executionDomain: ExecutionDomain,
    val domainEnabledInstallations: Set<InstalledFeatureIdentity>,
    val attack: ExactExtensionRef,
    val operationSelections: List<OperationBindingSelection>,
    val extensionSelections: List<ExtensionBindingSelection>,
) {
    init {
        require(hostDomainId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid Host domain ID" }
        require(domainEnabledInstallations.isNotEmpty()) { "activation domain must enable at least one installation" }
        require(attack.module.plugin.toFeatureInstallation() in domainEnabledInstallations) {
            "selected Attack is not enabled in its activation domain"
        }
    }

    fun bindingPlan(): OperationBindingPlan = OperationBindingPlan(
        selections = operationSelections,
        domainEnabledInstallations = domainEnabledInstallations,
        extensionSelections = extensionSelections,
    ).also(OperationBindingPlan::requireDomainEnabledSelections)
}

internal fun PluginActivationRecord.requireAvailableAttack(available: Collection<ExactExtensionRef>) {
    require(attack in available) { "activation references a missing exact Attack contribution" }
}

internal data class StoredPluginActivation(
    val record: PluginActivationRecord,
    val revision: Long,
)

/** Persists one exact activation record per Host domain. */
internal class PluginActivationStore(private val root: Path) {
    private val directory = root.resolve("plugin-activations")
    private val standardDirectory = directory.resolve("standard")
    private val json = Json { prettyPrint = false }

    @Synchronized
    fun read(hostDomainId: String): PluginActivationRecord? = readVersioned(hostDomainId)?.record

    @Synchronized
    fun readVersioned(hostDomainId: String): StoredPluginActivation? = PluginStoreTransactionLock.withLock(root) {
        require(hostDomainId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid Host domain ID" }
        val file = pathFor(hostDomainId)
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return@withLock null
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            "activation record is not a regular file: $file"
        }
        try {
            decode(file.readUtf8Text()).also { stored ->
                require(stored.record.hostDomainId == hostDomainId) {
                    "activation filename differs from its Host domain ID"
                }
            }
        } catch (error: Exception) {
            throw IllegalStateException("invalid activation record for $hostDomainId: ${error.message}", error)
        }
    }

    @Synchronized
    fun write(record: PluginActivationRecord, expectedRevision: Long? = null): StoredPluginActivation =
        PluginStoreTransactionLock.withLock(root) {
            record.bindingPlan()
            val current = readVersioned(record.hostDomainId)
            if (expectedRevision != null) {
                require(expectedRevision >= 0) { "expected activation revision must not be negative" }
                check((current?.revision ?: 0L) == expectedRevision) {
                    "activation revision conflict: expected=$expectedRevision actual=${current?.revision ?: 0L}"
                }
            }
            val stored = StoredPluginActivation(record, (current?.revision ?: 0L) + 1L)
            val target = pathFor(record.hostDomainId)
            atomicWrite(target, encode(stored).toString().toByteArray(StandardCharsets.UTF_8))
            stored
        }

    @Synchronized
    fun delete(hostDomainId: String, expectedRevision: Long? = null): StoredPluginActivation? =
        PluginStoreTransactionLock.withLock(root) {
            val current = readVersioned(hostDomainId) ?: return@withLock null
            if (expectedRevision != null) {
                require(expectedRevision >= 0) { "expected activation revision must not be negative" }
                check(current.revision == expectedRevision) {
                    "activation revision conflict: expected=$expectedRevision actual=${current.revision}"
                }
            }
            Files.delete(pathFor(hostDomainId))
            current
        }

    @Synchronized
    fun deleteStorageKey(storageKey: String): Boolean = PluginStoreTransactionLock.withLock(root) {
        require(storageKey.matches(Regex("[A-Za-z0-9._-]+\\.json"))) { "invalid activation storage key" }
        val target = directory.resolve(storageKey).normalize()
        require(target.parent == directory) { "activation storage key escapes activation root" }
        Files.deleteIfExists(target)
    }

    @Synchronized
    fun readDiagnostics(): List<ActivationStoreDiagnostic> = PluginStoreTransactionLock.withLock(root) {
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return@withLock emptyList()
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(directory)) {
            return@withLock listOf(
                ActivationStoreDiagnostic.Corrupt(".", "activation root is not a regular directory"),
            )
        }
        try {
            Files.list(directory).use { paths ->
                paths.filter { it != standardDirectory }.sorted().map { file ->
                val storageKey = file.fileName.toString()
                try {
                    require(storageKey.endsWith(".json")) { "activation record has an unsupported filename" }
                    require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        "activation record is not a regular file"
                    }
                    val stored = decode(file.readUtf8Text())
                    require("${stored.record.hostDomainId}.json" == storageKey) {
                        "activation filename differs from its Host domain ID"
                    }
                    ActivationStoreDiagnostic.Valid(storageKey, stored.record, stored.revision)
                } catch (error: Exception) {
                    ActivationStoreDiagnostic.Corrupt(
                        storageKey,
                        error.message ?: error::class.java.simpleName,
                    )
                }
                }.iterator().asSequence().toList()
            }
        } catch (error: Exception) {
            listOf(
                ActivationStoreDiagnostic.Corrupt(
                    ".",
                    error.message ?: "activation root cannot be listed",
                ),
            )
        }
    }

    private fun pathFor(hostDomainId: String): Path = directory.resolve("$hostDomainId.json")

    internal fun standardDomains(): Map<String, StandardDomainDiagnostic> = PluginStoreTransactionLock.withLock(root) {
        try {
            for (parent in listOf(directory, standardDirectory)) {
                if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) require(
                    Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(parent)) {
                    "standard domain root is not a regular directory"
                }
            }
            if (Files.notExists(standardDirectory, LinkOption.NOFOLLOW_LINKS)) return@withLock emptyMap()
            Files.list(standardDirectory).use { paths ->
                paths.sorted().iterator().asSequence().associate { file ->
                    val key = file.fileName.toString()
                    if (key.matches(Regex("[A-Za-z0-9._-]+\\.json"))) {
                        key to readStandard(key.removeSuffix(".json"))
                    } else key to StandardDomainDiagnostic.Corrupt("standard domain has an unsupported filename")
                }
            }
        } catch (failure: Exception) {
            mapOf("." to StandardDomainDiagnostic.Corrupt(failure.message ?: failure::class.java.simpleName))
        }
    }

    internal fun readStandard(hostDomainId: String): StandardDomainDiagnostic = PluginStoreTransactionLock.withLock(root) {
        require(hostDomainId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid Host domain ID" }
        try {
            for (parent in listOf(directory, standardDirectory)) {
                if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
                    require(Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(parent)) { "standard domain root is not a regular directory" }
                }
            }
            val path = standardDirectory.resolve("$hostDomainId.json")
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock StandardDomainDiagnostic.Missing
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) { "standard domain is not a regular file" }
            val value = json.parseToJsonElement(path.readUtf8Text()).jsonObject
            val version = value.getValue("schemaVersion").jsonPrimitive
            require(!version.isString && version.int in setOf(3, 4, 5, 6)) { "unsupported standard domain version" }
            val legacy = version.int == 3
            require(value.keys == setOf("schemaVersion", "revision", "hostDomainId", "executionDomain", "visibleFeatures", "caller", "selections") +
                (if (legacy) setOf("configurations") else emptySet()) +
                (if (version.int == 6) setOf("unavailableEntries") else emptySet())) { "unexpected standard domain fields" }
            require(!value.getValue("revision").jsonPrimitive.isString) { "standard domain revision must be a number" }
            val revision = value.getValue("revision").jsonPrimitive.long
            require(revision > 0 && value.requiredStandardString("hostDomainId") == hostDomainId) { "standard domain revision or filename differs" }
            val unavailable = value["unavailableEntries"]?.jsonArray.orEmpty().map(::decodeUnavailablePluginEntry).toMutableList()
            if (legacy) unavailable += StoredPluginEntryDiagnostic("configurations", value.getValue("configurations"),
                "Legacy domain configurations are retained; explicitly configure the rebuilt plugin environment")
            val visible = value.getValue("visibleFeatures").jsonArray.mapNotNull { raw ->
                retainLegacyPluginEntry("visibleFeatures", raw, unavailable) { decodeStandardIdentity(raw.jsonObject) }
            }
            if (version.int >= 5) require(visible.distinct().size == visible.size) { "duplicate visible Feature installation" }
            val caller = value.getValue("caller").takeUnless { it is JsonNull }?.let { raw ->
                retainLegacyPluginEntry("caller", raw, unavailable) { decodeStandardPublication(raw.jsonObject) }
            }
            val selections = value.getValue("selections").jsonArray.mapNotNull { element ->
                retainLegacyPluginEntry("selections", element, unavailable) {
                val item = element.jsonObject
                require(item.keys == setOf("caller", "contractKind", "contractId", "implementation")) { "unexpected selection fields" }
                val requester = if (legacy) decodeStandardPublication(item.getValue("caller").jsonObject).installation
                    else decodeStandardIdentity(item.getValue("caller").jsonObject)
                StandardCallerSelection(requester,
                    item.requiredStandardString("contractKind"), item.requiredStandardString("contractId"),
                    decodeStandardPublication(item.getValue("implementation").jsonObject))
                }
            }
            StandardDomainDiagnostic.Valid(StoredStandardDomain(StandardDomainRecord(hostDomainId,
                ExecutionDomain.valueOf(value.requiredStandardString("executionDomain")), visible.toSet(), caller,
                selections, unavailable.distinct()), revision))
        } catch (error: Exception) {
            StandardDomainDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
    }

    internal fun writeStandard(record: StandardDomainRecord, expectedRevision: Long): StoredStandardDomain = PluginStoreTransactionLock.withLock(root) {
        require(expectedRevision >= 0) { "expected standard domain revision must not be negative" }
        val previousDiagnostic = readStandard(record.hostDomainId)
        val previous = when (val diagnostic = previousDiagnostic) {
            StandardDomainDiagnostic.Missing -> 0L
            is StandardDomainDiagnostic.Valid -> diagnostic.stored.revision
            is StandardDomainDiagnostic.Corrupt -> throw StandardPreparationException(StandardPreparationFailureCode.CORRUPT_DOMAIN, diagnostic.reason)
        }
        if (previous != expectedRevision || previous == Long.MAX_VALUE) throw StandardPreparationException(
            StandardPreparationFailureCode.REVISION_CONFLICT, "expected standard domain revision $expectedRevision but found $previous")
        val retained = (previousDiagnostic as? StandardDomainDiagnostic.Valid)?.stored?.record?.unavailableEntries.orEmpty()
        val stored = StoredStandardDomain(StandardDomainRecord(record.hostDomainId, record.executionDomain, record.visibleFeatures,
            record.caller, record.selections, (retained + record.unavailableEntries).distinct()), previous + 1)
        val encodedCaller = stored.record.caller?.let(::encodeStandardPublication) ?: JsonNull
        val value = JsonObject(mapOf(
            "schemaVersion" to JsonPrimitive(6), "revision" to JsonPrimitive(stored.revision),
            "hostDomainId" to JsonPrimitive(stored.record.hostDomainId), "executionDomain" to JsonPrimitive(stored.record.executionDomain.name),
            "visibleFeatures" to JsonArray(stored.record.visibleFeatures.sortedWith(compareBy<InstalledFeatureIdentity> { it.release.toString() }
                .thenBy { it.featureId.toString() }).map(::encodeStandardIdentity)),
            "caller" to encodedCaller,
            "unavailableEntries" to JsonArray(stored.record.unavailableEntries.map(::encodeUnavailablePluginEntry)),
            "selections" to JsonArray(stored.record.selections.map { selection -> JsonObject(mapOf(
                "caller" to encodeStandardIdentity(selection.caller),
                "contractKind" to JsonPrimitive(selection.contractKind), "contractId" to JsonPrimitive(selection.contractId),
                "implementation" to encodeStandardPublication(selection.implementation),
            )) }),
        ))
        atomicWrite(standardDirectory.resolve("${record.hostDomainId}.json"), value.toString().toByteArray(StandardCharsets.UTF_8))
        stored
    }

    private fun encodeStandardPublication(ref: StandardPublicationRef) = JsonObject(mapOf(
        "installation" to encodeStandardIdentity(ref.installation),
        "bundleId" to JsonPrimitive(projectModuleIdentity(projectIdentity(ref.installation.release),
            ref.bundleId).storedModuleKey()),
        "kind" to JsonPrimitive(ref.kind),
        "declarationId" to JsonPrimitive(ref.declarationId), "publicationId" to JsonPrimitive(ref.publicationId),
    ))

    private fun decodeStandardPublication(item: JsonObject): StandardPublicationRef {
        require(item.keys == setOf("installation", "bundleId", "kind", "declarationId", "publicationId") ||
            item.keys == setOf("installation", "bundleId", "bundleSha256", "kind", "declarationId", "publicationId")) {
            "unexpected publication fields"
        }
        val installation = decodeStandardIdentity(item.getValue("installation").jsonObject)
        val module = moduleIdentityFromStored(projectIdentity(installation.release),
            item.requiredStandardString("bundleId"))
        return StandardPublicationRef(installation,
            module.moduleId,
            item.requiredStandardString("kind"), item.requiredStandardString("declarationId"), item.requiredStandardString("publicationId"))
    }

    private fun encodeStandardIdentity(identity: InstalledFeatureIdentity) = JsonObject(mapOf(
        "featureId" to JsonPrimitive(identity.release.storedReleaseKey()),
    ))

    private fun decodeStandardIdentity(value: JsonObject): InstalledFeatureIdentity {
        require(value.keys == setOf("featureId") || value.keys == setOf("archiveSha256", "featureId")) { "unexpected plugin identity fields" }
        return InstalledFeatureIdentity(projectReleaseFromStored(value.requiredStandardString("featureId")))
    }

    private fun JsonObject.requiredStandardString(name: String): String = getValue(name).jsonPrimitive.let {
        require(it.isString) { "standard domain $name must be a string" }
        it.content
    }

    private fun encode(stored: StoredPluginActivation): JsonObject = JsonObject(
        linkedMapOf(
            "revision" to JsonPrimitive(stored.revision),
            "hostDomainId" to JsonPrimitive(stored.record.hostDomainId),
            "executionDomain" to JsonPrimitive(stored.record.executionDomain.name),
            "domainEnabledInstallations" to JsonArray(stored.record.domainEnabledInstallations
                .sortedWith(compareBy<InstalledFeatureIdentity> { it.featureId.toString() }.thenBy { it.release.toString() }).map(::encodeStandardIdentity)),
            "attack" to encodeRef(stored.record.attack),
            "operationSelections" to JsonArray(stored.record.operationSelections
                .map { selection -> JsonObject(mapOf(
                    "caller" to encodeRef(selection.caller),
                    "contractId" to JsonPrimitive(selection.contractId),
                    "implementation" to encodeRef(selection.implementation),
                )) }),
            "extensionSelections" to JsonArray(stored.record.extensionSelections
                .map { selection -> JsonObject(mapOf(
                    "caller" to encodeRef(selection.caller),
                    "extensionPointId" to JsonPrimitive(selection.extensionPointId),
                    "contributions" to JsonArray(selection.contributions.map(::encodeRef)),
                )) }),
        ),
    )

    private fun decode(source: String): StoredPluginActivation {
        val root = json.parseToJsonElement(source).jsonObject
        val recordKeys = setOf(
            "hostDomainId", "executionDomain", "domainEnabledInstallations", "attack",
            "operationSelections", "extensionSelections",
        )
        require(root.keys == recordKeys || root.keys == recordKeys + "revision") {
            "activation record has missing or unknown fields"
        }
        val revision = root["revision"]?.jsonPrimitive?.long ?: 1L
        require(revision > 0) { "activation revision must be positive" }
        val record = PluginActivationRecord(
            hostDomainId = root.requiredString("hostDomainId"),
            executionDomain = ExecutionDomain.valueOf(root.requiredString("executionDomain")),
            domainEnabledInstallations = root.getValue("domainEnabledInstallations").jsonArray
                .map { decodeStandardIdentity(it.jsonObject) }.toSet().also { values ->
                    require(values.size == root.getValue("domainEnabledInstallations").jsonArray.size) {
                        "duplicate domain-enabled installation"
                    }
                },
            attack = decodeRef(root.getValue("attack")),
            operationSelections = root.getValue("operationSelections").jsonArray.map { value ->
                val item = value.jsonObject
                require(item.keys == setOf("caller", "contractId", "implementation"))
                OperationBindingSelection(
                    decodeRef(item.getValue("caller")),
                    item.requiredString("contractId"),
                    decodeRef(item.getValue("implementation")),
                )
            },
            extensionSelections = root.getValue("extensionSelections").jsonArray.map { value ->
                val item = value.jsonObject
                require(item.keys == setOf("caller", "extensionPointId", "contributions"))
                ExtensionBindingSelection(
                    decodeRef(item.getValue("caller")),
                    item.requiredString("extensionPointId"),
                    item.getValue("contributions").jsonArray.map(::decodeRef),
                )
            },
        ).also { value -> value.bindingPlan() }
        return StoredPluginActivation(record, revision)
    }

    private fun encodeRef(ref: ExactExtensionRef): JsonObject = JsonObject(mapOf(
        "feature" to JsonPrimitive(ref.module.plugin.storedReleaseKey()),
        "artifact" to JsonPrimitive(ref.module.storedModuleKey()),
        "extensionPointId" to JsonPrimitive(ref.extensionPointId),
        "extensionId" to JsonPrimitive(ref.extensionId),
    ))

    private fun decodeRef(value: JsonElement): ExactExtensionRef {
        val item = value.jsonObject
        require(item.keys in setOf(
            setOf("feature", "archiveSha256", "artifact", "contentSha256", "extensionPointId", "extensionId"),
            setOf("feature", "artifact", "extensionPointId", "extensionId")))
        val plugin = pluginIdentityFromStored(item.requiredStandardString("feature"))
        val module = moduleIdentityFromStored(plugin, item.requiredStandardString("artifact"))
        return ExactExtensionRef(module, item.requiredStandardString("extensionPointId"), item.requiredStandardString("extensionId"))
    }

    private fun JsonObject.requiredString(name: String): String = getValue(name).jsonPrimitive.content
    private fun JsonElement.nullableInt(): Int? = if (this is JsonNull) null else jsonPrimitive.int

}
