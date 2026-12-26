package org.lsposed.lsprivilege.plugin.core

import kotlinx.serialization.json.JsonObject

const val PLUGIN_MANIFEST_PATH: String = "plugin.conf"

data class PluginPackageManifest(
    val apiVersion: Int,
    val format: Int,
    val plugin: PluginInfoModel,
    val target: TargetModel,
    val hostApi: HostApiRangeModel,
    val files: List<FileModel>,
    val main: ModuleModel,
    val content: List<ModuleModel>,
    internal val source: JsonObject,
) {
    val modules: List<ModuleModel> = listOf(main) + content
}

data class PluginInfoModel(
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    val versionCode: Long,
    val versionName: String,
    val name: String?,
    val vendor: String?,
)

enum class PlatformModel { ANDROID, DESKTOP_LINUX, DESKTOP_MACOS, DESKTOP_WINDOWS, UNIVERSAL }

enum class ArchitectureModel { ARM64, ARMV7, X86, X86_64, UNIVERSAL }

data class TargetModel(
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val minimumPlatformVersion: Int?,
)

data class HostApiRangeModel(
    val major: Int,
    val minMinor: Int,
    val maxMinor: Int?,
)

enum class FileKindModel { FILE, DIRECTORY }

data class FileModel(
    val path: String,
    val usage: String,
    val kind: FileKindModel,
    val target: TargetModel?,
    val sha256: String?,
)

data class PluginVersionRangeModel(
    val minVersionCode: Long,
    val maxVersionCode: Long?,
)

data class DependencyModel(
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    val moduleId: String?,
    val version: PluginVersionRangeModel,
)

enum class ModuleLoadingModel { REQUIRED, OPTIONAL }

data class ModuleModel(
    val id: String,
    val loading: ModuleLoadingModel,
    val target: TargetModel?,
    val dependencies: List<DependencyModel>,
    val codeRoots: List<String>,
    val extensionPoints: List<ExtensionPointModel>,
    val extensions: List<ExtensionModel>,
    val nativeLibraries: List<NativeLibraryModel>,
    val resources: List<ResourceModel>,
    val i18n: List<I18nBundleModel>,
    val settings: SettingsModel?,
    val migrations: List<DataMigrationModel> = emptyList(),
)

enum class DataMigrationScopeModel { RESOURCE, SETTINGS, STORAGE }

data class DataMigrationModel(
    val scope: DataMigrationScopeModel,
    val scopeId: String,
    val fromVersion: Long,
    val toVersion: Long,
    val idempotencyKey: String,
    val implementationPoint: String,
    val implementationId: String,
    val sourceContract: String?,
    val targetContract: String?,
    val targetCodecGroupId: String?,
    val targetCodecPluginId: String?,
    val targetCodecModuleId: String?,
    val targetCodecPoint: String?,
    val targetCodecId: String?,
)

enum class SettingsDefaultPolicyModel { FAIL_CLOSED, USE_DEFAULTS }

data class SettingsMigrationModel(
    val fromVersion: Long,
    val toVersion: Long,
    val idempotencyKey: String,
    val implementationPoint: String,
    val implementationId: String,
)

data class SettingsModel(
    val schemaVersion: Long,
    val defaultPolicy: SettingsDefaultPolicyModel,
    val migrations: List<SettingsMigrationModel>,
)

enum class ExtensionPointCardinalityModel { ONE, ZERO_OR_ONE, MANY }

data class ExtensionPointModel(
    val id: String,
    val interfaceClass: String?,
    val beanClass: String?,
    val cardinality: ExtensionPointCardinalityModel,
)

data class ExtensionModel(
    val point: String,
    val id: String,
    val implementationClass: String?,
    val properties: JsonObject,
    val order: Int?,
    val coreProperties: CoreExtensionPropertiesModel?,
)

data class NativeLibraryModel(
    val logicalName: String,
    val path: String,
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val elfClass: Int?,
    val elfMachine: Int?,
)

data class ResourceModel(
    val id: String,
    val path: String,
    val mediaType: String?,
    val typeId: String? = null,
    val contractId: String? = null,
)

data class I18nBundleModel(
    val namespace: String,
    val locale: String,
    val path: String,
    val isDefault: Boolean,
)

data class AdmittedPluginPackage(
    val manifest: PluginPackageManifest,
    val operationSurfaces: List<OperationSurfaceDeclarationModel>,
)

data class OperationRefModel(
    val contractId: String,
    val dispatchKey: String,
)

data class PluginTypeIdModel(
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    val moduleId: String,
    val className: String,
)

enum class OperationDomainModel { APP_UID, SHIZUKU_SHELL }

enum class BuiltinOperationTypeModel {
    UNIT,
    BOOLEAN,
    INT8,
    INT16,
    INT32,
    INT64,
    UINT8,
    UINT16,
    UINT32,
    UINT64,
    FLOAT32,
    FLOAT64,
    DECIMAL,
    STRING,
    BYTES,
}

sealed interface OperationTypeModel {
    val nullable: Boolean

    data class Builtin(
        val kind: BuiltinOperationTypeModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class ListType(
        val element: OperationTypeModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class StringMapType(
        val value: OperationTypeModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class PluginDto(
        val id: PluginTypeIdModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class ResourceRefType(
        val valueType: PluginTypeIdModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class ArtifactRefType(
        override val nullable: Boolean,
    ) : OperationTypeModel
}

data class OperationDeclarationModel(
    val dispatchKey: String,
    val displayNameKey: String,
    val domains: Set<OperationDomainModel>,
    val requestType: OperationTypeModel,
    val successValueType: OperationTypeModel,
)

data class OperationSurfaceDeclarationModel(
    val contractId: String,
    val shape: String,
    val displayNameKey: String,
    val contributionClass: String,
    val operations: List<OperationDeclarationModel>,
)

sealed interface CoreExtensionPropertiesModel

data object ExtractionCatalogBeanModel : CoreExtensionPropertiesModel

data class ArtifactResourceBeanModel(
    val kind: String,
    val resourceId: String,
    val mediaType: String,
    val displayNameKey: String,
) : CoreExtensionPropertiesModel

data class OperationSurfaceBeanModel(
    val contractId: String,
    val contributionClass: String,
    val dispatcherClass: String,
    val requestEncoderClass: String,
    val descriptorResource: String,
) : CoreExtensionPropertiesModel
