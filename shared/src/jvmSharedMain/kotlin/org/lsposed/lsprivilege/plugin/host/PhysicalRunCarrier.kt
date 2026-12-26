package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginTypeId
import org.lsposed.lsprivilege.plugin.api.PluginRuntimeTarget
import org.lsposed.lsprivilege.plugin.api.PluginPlatform
import org.lsposed.lsprivilege.plugin.api.PluginArchitecture
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.core.PluginMetadataCodec
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Physical-only carrier descriptor. Operation invocation Q is deliberately absent. */
@Serializable
internal data class PhysicalRunDescriptor(
    val format: Int = 3,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
    val kind: String,
    val executionDomain: String,
    val activationRoot: PhysicalExtensionRefDescriptor,
    val hostDomainId: String,
    val locale: String,
    val modules: List<PhysicalModuleDescriptor>,
    val files: List<PhysicalFileDescriptor>,
    val artifacts: List<PhysicalArtifactDescriptor> = emptyList(),
    val resources: List<PhysicalResourceDescriptor> = emptyList(),
    val operationBindings: List<PhysicalOperationBindingDescriptor> = emptyList(),
    val domainEnabledInstallations: List<PhysicalFeatureIdentityDescriptor> = emptyList(),
    val extensionBindings: List<PhysicalExtensionBindingDescriptor> = emptyList(),
)

@Serializable internal data class PhysicalFeatureIdentityDescriptor(val feature: String, val archiveSha256: String)
@Serializable internal data class PhysicalModuleIdentityDescriptor(
    val feature: String, val archiveSha256: String, val artifact: String, val contentSha256: String,
)
@Serializable internal data class PhysicalModuleDescriptor(
    val identity: PhysicalModuleIdentityDescriptor,
    val plugin: PhysicalPackageIdentityDescriptor,
    val moduleId: String,
    val dependencies: List<PhysicalModuleRefDescriptor>,
)
@Serializable internal data class PhysicalFileDescriptor(
    val id: String,
    val plugin: PhysicalPackageIdentityDescriptor,
    val relativePath: String,
    val role: String,
    val size: Long,
    val sha256: String,
)
@Serializable internal data class PhysicalModuleRefDescriptor(
    val plugin: PhysicalPackageIdentityDescriptor,
    val moduleId: String,
)
@Serializable internal data class PhysicalPackageIdentityDescriptor(
    val groupId: String,
    val pluginId: String,
    val versionCode: Long,
    val platform: String,
    val architecture: String,
    val minimumPlatformVersion: Int? = null,
)
@Serializable internal data class PhysicalArtifactDescriptor(
    val fileId: String,
    val id: String,
    val kind: String,
    val digest: String,
    val mediaType: String,
    val size: Long,
)
@Serializable internal data class PhysicalResourceDescriptor(
    val id: String,
    val revision: Long,
    val typeId: String,
    val contract: String,
    val valueGroupId: String,
    val valuePluginId: String,
    val valueModuleId: String,
    val valueClassName: String,
    val bytes: ByteArray,
)
@Serializable internal data class PhysicalOperationBindingDescriptor(
    val caller: PhysicalExtensionRefDescriptor,
    val contractId: String,
    val implementation: PhysicalExtensionRefDescriptor,
)
@Serializable internal data class PhysicalExtensionBindingDescriptor(
    val caller: PhysicalExtensionRefDescriptor,
    val extensionPointId: String,
    val contributions: List<PhysicalExtensionRefDescriptor>,
)
@Serializable internal data class PhysicalExtensionRefDescriptor(
    val feature: String,
    val archiveSha256: String,
    val artifact: String,
    val contentSha256: String,
    val extensionPointId: String,
    val extensionId: String,
)

internal object PhysicalRunCarrierCodec {
    private val json = Json { ignoreUnknownKeys = false; explicitNulls = false }

    fun encode(preparation: FrozenPhysicalRunPreparation): ByteArray =
        json.encodeToString(preparation.toDescriptor()).encodeToByteArray()

    fun decode(bytes: ByteArray): PhysicalRunDescriptor =
        json.decodeFromString<PhysicalRunDescriptor>(bytes.decodeToString()).also {
            require(it.format == 3)
            requireCanonicalFrozenLocale(it.locale)
        }
}

internal fun PhysicalRunDescriptor.inputFacts(): Map<String, Pair<Long, String>> = buildMap {
    files.forEach { require(put(it.id, it.size to it.sha256) == null) { "duplicate physical input id" } }
    artifacts.forEach {
        require(put(it.fileId, it.size to it.digest) == null) { "duplicate physical input id" }
    }
}

internal fun physicalPreparationFromCarrier(
    runId: String,
    descriptor: PhysicalRunDescriptor,
    sources: Map<String, Path>,
    owner: AutoCloseable,
): FrozenPhysicalRunPreparation {
    require(descriptor.files.map { it.id }.toSet().size == descriptor.files.size) { "duplicate run file id" }
    val expectedIds = descriptor.files.mapTo(linkedSetOf()) { it.id } + descriptor.artifacts.map { it.fileId }
    require(expectedIds.size == descriptor.files.size + descriptor.artifacts.size) {
        "duplicate physical input id"
    }
    require(sources.keys == expectedIds) { "physical input set differs from descriptor" }
    val manifestFiles = descriptor.files.filter { it.role == FrozenRunFileRole.MANIFEST.name }
    require(manifestFiles.map { it.plugin }.toSet().size == manifestFiles.size) { "duplicate plugin identity" }
    val manifestByPlugin = manifestFiles
        .associate { it.plugin.toIdentity() to PluginMetadataCodec.decodeManifest(sources.getValue(it.id).readUtf8Text()) }
    val identities = manifestByPlugin.mapValues { (identity, manifest) ->
        require(manifest.toPackageIdentity() == identity) { "manifest package identity differs from descriptor" }
        require(descriptor.modules.any { it.plugin.toIdentity() == identity }) { "manifest has no included module" }
        identity
    }
    val files = descriptor.files.map { file ->
        FrozenRunFile(file.id, identities.getValue(file.plugin.toIdentity()), file.relativePath,
            FrozenRunFileRole.valueOf(file.role), file.size, file.sha256, sources.getValue(file.id))
    }
    val modules = descriptor.modules.map { module ->
        val identity = requireNotNull(identities[module.plugin.toIdentity()]) { "module plugin manifest is missing" }
        val model = requireNotNull(manifestByPlugin[identity]).modules.singleOrNull { it.id == module.moduleId }
            ?: throw IllegalArgumentException("included module declaration is missing")
        val paths = model.codeRoots + model.nativeLibraries.map { it.path } +
            model.resources.map { it.path } + model.i18n.map { it.path }
        FrozenRunModule(RuntimeModuleId(identity, module.moduleId), identity, model,
            paths.map { path ->
                files.singleOrNull { it.plugin == identity && it.relativePath == path }?.id
                    ?: throw IllegalArgumentException("included module file is missing")
            },
            module.dependencies.map { RuntimeModuleId(it.plugin.toIdentity(), it.moduleId) }, module.identity.toApiIdentity())
    }
    val artifacts = descriptor.artifacts.map { value -> CarrierArtifactSnapshot(value, sources.getValue(value.fileId)) }
    val resources = descriptor.resources.map { value ->
        FrozenRunResource(
            ResourceRef<Any>(value.id, value.revision, value.typeId, ResourceContractId(value.contract)),
            PluginTypeId(org.lsposed.lsprivilege.plugin.api.PluginCoordinate(value.valueGroupId, value.valuePluginId), value.valueModuleId, value.valueClassName),
            value.bytes,
        )
    }
    val activationRoot = descriptor.activationRoot.toApiRef()
    require(modules.any { it.identity == activationRoot.module }) { "Activation root is outside the frozen modules" }
    require(modules.map { it.identity }.distinct().size == modules.size) { "Duplicate exact module identity" }
    modules.forEach { module ->
        require(files.any { it.id in module.fileIds && it.sha256 == module.identity.contentSha256 }) {
            "Exact module content digest is absent from the physical inputs"
        }
    }
    val activationDomain = OperationActivationDomain(activationRoot, descriptor.hostDomainId)
    val operationBindings = OperationBindingPlan(
        selections = descriptor.operationBindings.map { value ->
            OperationBindingSelection(
                value.caller.toApiRef(),
                value.contractId,
                value.implementation.toApiRef(),
            )
        },
        domainEnabledInstallations = descriptor.domainEnabledInstallations.map { InstalledFeatureIdentity(it.archiveSha256, standardId(it.feature)) },
        extensionSelections = descriptor.extensionBindings.map { value ->
            ExtensionBindingSelection(
                caller = value.caller.toApiRef(),
                extensionPointId = value.extensionPointId,
                contributions = value.contributions.map { it.toApiRef() },
            )
        },
    )
    operationBindings.requireDomainEnabledSelections()
    require(activationRoot.module.plugin.toFeatureInstallation() in operationBindings.domainEnabledInstallations) {
        "activation root is not enabled in the frozen domain"
    }
    operationBindings.selections.forEach { selection ->
        require(modules.any { module ->
            module.identity == selection.caller.module &&
                module.model.extensions.any {
                    it.point == selection.caller.extensionPointId && it.id == selection.caller.extensionId
                }
        }) { "operation binding caller is outside the frozen plugin set" }
        require(modules.any { module ->
            module.identity == selection.implementation.module &&
                module.model.extensions.any {
                    it.point == selection.implementation.extensionPointId && it.id == selection.implementation.extensionId
                }
        }) { "operation binding implementation is outside the frozen plugin set" }
    }
    operationBindings.domainEnabledInstallations.forEach { identity ->
        require(modules.any { it.identity.plugin.toFeatureInstallation() == identity }) {
            "domain-enabled installation is outside the frozen plugin set"
        }
    }
    return FrozenPhysicalRunPreparation(runId, descriptor.hostApiMajor, descriptor.hostApiMinor,
        PluginRunKind.valueOf(descriptor.kind), ExecutionDomain.valueOf(descriptor.executionDomain), activationDomain, descriptor.locale,
        modules, files, artifacts, owner, operationBindings, resources)
}

private fun FrozenPhysicalRunPreparation.toDescriptor(): PhysicalRunDescriptor = PhysicalRunDescriptor(
    hostApiMajor = hostApiMajor,
    hostApiMinor = hostApiMinor,
    kind = kind.name,
    executionDomain = executionDomain.name,
    activationRoot = activationDomain.attackRoot.toWireRef(),
    hostDomainId = activationDomain.hostDomainId,
    locale = requireCanonicalFrozenLocale(locale),
    modules = modules.map { module ->
        PhysicalModuleDescriptor(
            PhysicalModuleIdentityDescriptor(module.identity.plugin.feature.toString(), module.identity.plugin.archiveSha256,
                module.identity.artifact.toString(), module.identity.contentSha256),
            module.plugin.toDescriptor(),
            module.id.moduleId,
            module.resolvedDependencies.map { PhysicalModuleRefDescriptor(it.plugin.toDescriptor(), it.moduleId) },
        )
    },
    files = files.map { PhysicalFileDescriptor(it.id, it.plugin.toDescriptor(), it.relativePath, it.role.name, it.size, it.sha256) },
    artifacts = artifacts.mapIndexed { index, value ->
        PhysicalArtifactDescriptor("artifact:$index", value.ref.id, value.ref.kind, value.digest, value.mediaType, value.size)
    },
    resources = resources.map { value ->
        PhysicalResourceDescriptor(
            id = value.ref.id,
            revision = value.ref.revision,
            typeId = value.ref.typeId,
            contract = value.ref.contract.value,
            valueGroupId = value.valueType.coordinate.groupId,
            valuePluginId = value.valueType.coordinate.pluginId,
            valueModuleId = value.valueType.moduleId,
            valueClassName = value.valueType.className,
            bytes = value.bytes,
        )
    },
    operationBindings = operationBindings.selections.map { value ->
        PhysicalOperationBindingDescriptor(
            value.caller.toWireRef(),
            value.contractId,
            value.implementation.toWireRef(),
        )
    },
    domainEnabledInstallations = operationBindings.domainEnabledInstallations.map { PhysicalFeatureIdentityDescriptor(it.featureId.toString(), it.archiveSha256) },
    extensionBindings = operationBindings.extensionSelections.map { value ->
        PhysicalExtensionBindingDescriptor(
            caller = value.caller.toWireRef(),
            extensionPointId = value.extensionPointId,
            contributions = value.contributions.map { it.toWireRef() },
        )
    },
)

private fun ExactExtensionRef.toWireRef() = PhysicalExtensionRefDescriptor(
    module.plugin.feature.toString(), module.plugin.archiveSha256,
    module.artifact.toString(), module.contentSha256, extensionPointId, extensionId,
)

private fun PluginPackageIdentity.toDescriptor() = PhysicalPackageIdentityDescriptor(
    coordinate.groupId,
    coordinate.pluginId,
    versionCode,
    target.platform.name,
    target.architecture.name,
    target.minimumPlatformVersion,
)

private fun PhysicalPackageIdentityDescriptor.toIdentity() = PluginPackageIdentity(
    org.lsposed.lsprivilege.plugin.api.PluginCoordinate(groupId, pluginId),
    versionCode,
    org.lsposed.lsprivilege.plugin.core.TargetModel(
        org.lsposed.lsprivilege.plugin.core.PlatformModel.valueOf(platform),
        org.lsposed.lsprivilege.plugin.core.ArchitectureModel.valueOf(architecture),
        minimumPlatformVersion,
    ),
)

private fun org.lsposed.lsprivilege.plugin.core.PluginPackageManifest.toPackageIdentity() =
    PluginPackageIdentity(plugin.coordinate, plugin.versionCode, target)

private fun PhysicalExtensionRefDescriptor.toApiRef() = ExactExtensionRef(
    org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
        PluginIdentity(standardId(feature), archiveSha256), standardId(artifact), contentSha256),
    extensionPointId, extensionId,
)

internal fun requireCanonicalFrozenLocale(value: String): String {
    require(value.isNotBlank()) { "frozen locale is blank" }
    val parsed = Locale.forLanguageTag(value)
    require(parsed.language.isNotBlank() && parsed.toLanguageTag() == value) { "frozen locale is not canonical" }
    return value
}

private class CarrierArtifactSnapshot(
    descriptor: PhysicalArtifactDescriptor,
    path: Path,
) : ArtifactSnapshot {
    override val ref = ArtifactRef(descriptor.id, descriptor.kind, descriptor.digest)
    override val mediaType = descriptor.mediaType
    override val size = descriptor.size
    override val digest = descriptor.digest
    override val source = object : ReadablePayload {
        override fun open(): ArtifactReader {
            val input = Files.newInputStream(path)
            return object : ArtifactReader {
                override val size = descriptor.size
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
                override fun close() = input.close()
            }
        }
    }
    override fun close() = Unit
}

private fun PhysicalModuleIdentityDescriptor.toApiIdentity() = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
    PluginIdentity(standardId(feature), archiveSha256), standardId(artifact), contentSha256,
)
