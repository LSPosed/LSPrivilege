package org.lsposed.lsprivilege.plugin.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal object ManifestSemanticValidator {
    private val corePoints = setOf(
        "lsprivilege.extractionCatalog",
        "lsprivilege.artifactResource",
        "lsprivilege.operationSurface",
        "lsprivilege.settingsMigration",
        "lsprivilege.dataMigration",
    )

    fun validate(manifest: PluginPackageManifest) {
        require(manifest.apiVersion == 2 && manifest.format == 2) { "manifest API/package version must be 2" }
        require(manifest.hostApi.major == 2) { "host API major must be 2" }
        manifest.hostApi.maxMinor?.let { maximum ->
            require(manifest.hostApi.minMinor <= maximum) {
                "hostApi minMinor must not exceed maxMinor"
            }
        }
        validateTarget(manifest.target, "target")
        require(manifest.main.loading == ModuleLoadingModel.REQUIRED) {
            "main module must use REQUIRED loading"
        }

        val files = manifest.files.associateUnique(FileModel::path, "file path")
        require(PLUGIN_MANIFEST_PATH !in files) { "$PLUGIN_MANIFEST_PATH must not be declared in files" }
        require(LEGACY_MANIFEST_PATH !in files) { "$LEGACY_MANIFEST_PATH is not a plugin payload path" }
        manifest.files.forEach { file ->
            file.target?.let { target ->
                validateTarget(target, "file ${file.path} target")
            }
            if (file.kind == FileKindModel.DIRECTORY) {
                require(manifest.files.none { other ->
                    other !== file && (other.path == file.path || other.path.startsWith("${file.path}/"))
                }) { "directory ${file.path} overlaps another files entry" }
            }
        }
        val modules = manifest.modules.associateUnique(ModuleModel::id, "module id")
        val extensionPoints = manifest.modules.flatMap { module ->
            module.extensionPoints.map { point -> point.id to (module to point) }
        }.associateUnique(Pair<String, Pair<ModuleModel, ExtensionPointModel>>::first, "extension point id")
            .mapValues { it.value.second }
        val extensions = manifest.modules.flatMap { module ->
            module.extensions.map { extension -> (extension.point to extension.id) to (module to extension) }
        }.associateUnique(
            Pair<Pair<String, String>, Pair<ModuleModel, ExtensionModel>>::first,
            "extension identity",
        ).mapValues { it.value.second }
        manifest.modules.flatMap(ModuleModel::resources)
            .associateUnique(ResourceModel::id, "resource id")
        manifest.modules.flatMap(ModuleModel::nativeLibraries)
            .associateUnique(NativeLibraryModel::logicalName, "native logical name")
        manifest.modules.forEach { module ->
            module.i18n.associateUnique({ it.namespace to it.locale }, "i18n namespace/locale")
            module.i18n.groupBy(I18nBundleModel::namespace).forEach { (namespace, bundles) ->
                require(bundles.count(I18nBundleModel::isDefault) <= 1) {
                    "i18n namespace $namespace must not declare multiple default locales"
                }
            }
        }

        manifest.modules.forEach { module ->
            validateModule(
                manifest = manifest,
                module = module,
                files = files,
                modules = modules,
            )
        }
        validateLocalDependencyGraph(manifest, modules)
        validateExtensionPointReferences(manifest, modules, extensionPoints)
        validateCoreExtensions(manifest, modules, extensions, files)
        validateFileOwnership(manifest, files)
    }

    private fun validateModule(
        manifest: PluginPackageManifest,
        module: ModuleModel,
        files: Map<String, FileModel>,
        modules: Map<String, ModuleModel>,
    ) {
        module.target?.let { target ->
            validateTarget(target, "module ${module.id} target")
            require(targetCompatible(manifest.target, target)) {
                "module ${module.id} target is incompatible with package target"
            }
        }
        module.dependencies.associateUnique({ it.coordinate to it.moduleId }, "module dependency")
        module.dependencies.forEach { dependency ->
            dependency.version.maxVersionCode?.let { maximum ->
                require(dependency.version.minVersionCode <= maximum) {
                    "dependency minVersionCode must not exceed maxVersionCode"
                }
            }
            if (dependency.coordinate == manifest.plugin.coordinate) {
                val dependencyModule = requireNotNull(dependency.moduleId) {
                    "same-plugin dependency must name a module"
                }
                require(dependencyModule in modules) {
                    "same-plugin dependency references missing module $dependencyModule"
                }
                require(dependencyModule != module.id) { "module cannot depend on itself" }
                require(manifest.plugin.versionCode in dependency.version) {
                    "same-plugin dependency version does not include this package"
                }
            }
        }

        module.codeRoots.unique("code root").forEach { path ->
            require(files[path]?.kind == FileKindModel.FILE) {
                "module ${module.id} code root references missing or non-file payload $path"
            }
        }
        module.extensionPoints.forEach { point ->
            require((point.interfaceClass == null) != (point.beanClass == null)) {
                "extension point ${point.id} must declare exactly one interfaceClass or beanClass"
            }
        }
        module.nativeLibraries.forEach { library ->
            require(files[library.path]?.kind == FileKindModel.FILE) {
                "native library ${library.logicalName} references missing or non-file payload ${library.path}"
            }
            require(library.platform == PlatformModel.ANDROID || library.platform == PlatformModel.DESKTOP_LINUX) {
                "native library ${library.logicalName} uses an unsupported platform ${library.platform}"
            }
            require(library.platform == manifest.target.platform) {
                "native library ${library.logicalName} platform differs from package target"
            }
            require(library.architecture == manifest.target.architecture) {
                "native library ${library.logicalName} architecture differs from package target"
            }
            val expectedClass = when (library.architecture) {
                ArchitectureModel.ARM64, ArchitectureModel.X86_64 -> 64
                ArchitectureModel.ARMV7, ArchitectureModel.X86 -> 32
                ArchitectureModel.UNIVERSAL -> fail("native library cannot target UNIVERSAL")
            }
            library.elfClass?.let {
                require(it == expectedClass) {
                    "native library ${library.logicalName} ELF class differs from architecture"
                }
            }
            val expectedMachine = when (library.architecture) {
                ArchitectureModel.ARM64 -> 183
                ArchitectureModel.ARMV7 -> 40
                ArchitectureModel.X86 -> 3
                ArchitectureModel.X86_64 -> 62
                ArchitectureModel.UNIVERSAL -> fail("native library cannot target UNIVERSAL")
            }
            library.elfMachine?.let {
                require(it == expectedMachine) {
                    "native library ${library.logicalName} ELF machine differs from architecture"
                }
            }
        }
        module.resources.forEach { resource ->
            val file = files[resource.path]
            require(file != null) {
                "resource ${resource.id} references missing file ${resource.path}"
            }
            resource.typeId?.let(::requireStableCode)
            resource.contractId?.let(::requireStableCode)
            require((resource.typeId == null) == (resource.contractId == null)) {
                "resource ${resource.id} must declare typeId and contractId together"
            }
            if (resource.contractId != null) {
                require(file.usage == "resource" && file.kind == FileKindModel.FILE) {
                    "typed resource ${resource.id} must reference a regular files entry with usage=resource"
                }
            }
        }
        module.i18n.forEach { bundle ->
            require(java.util.Locale.forLanguageTag(bundle.locale).let { locale ->
                locale.language.isNotBlank() && locale.toLanguageTag() == bundle.locale
            }) { "i18n ${bundle.namespace} locale is not a canonical BCP-47 tag" }
            require(files[bundle.path]?.kind == FileKindModel.FILE) {
                "i18n ${bundle.namespace}/${bundle.locale} references missing or non-file payload ${bundle.path}"
            }
        }
        module.settings?.let { settings ->
            require(module.codeRoots.isNotEmpty() || settings.migrations.isEmpty()) {
                "module ${module.id} cannot declare settings migration code without a code root"
            }
            settings.migrations.associateUnique(SettingsMigrationModel::fromVersion, "settings migration fromVersion")
            settings.migrations.associateUnique(SettingsMigrationModel::idempotencyKey, "settings migration idempotencyKey")
            settings.migrations.forEach { migration ->
                require(migration.fromVersion >= 0 && migration.fromVersion < migration.toVersion) {
                    "settings migration must increase its schema version"
                }
                require(migration.toVersion <= settings.schemaVersion) {
                    "settings migration exceeds the declared schema version"
                }
                val implementation = module.extensions.singleOrNull {
                    it.point == migration.implementationPoint && it.id == migration.implementationId
                }
                requireNotNull(implementation) {
                    "settings migration references a missing exact same-module extension"
                }
                require(implementation.point == "lsprivilege.settingsMigration" && implementation.implementationClass != null) {
                    "settings migration implementation must be a class contribution at lsprivilege.settingsMigration"
                }
            }
            var version = settings.migrations.minOfOrNull(SettingsMigrationModel::fromVersion)
            val byFrom = settings.migrations.associateBy(SettingsMigrationModel::fromVersion)
            while (version != null && version < settings.schemaVersion) {
                val next = byFrom[version] ?: break
                version = next.toVersion
            }
            require(version == null || version == settings.schemaVersion) {
                "settings migrations must form one contiguous chain to schema ${settings.schemaVersion}"
            }
        }
        module.migrations.associateUnique(DataMigrationModel::idempotencyKey, "data migration idempotencyKey")
        module.migrations.forEach { migration ->
            require(module.codeRoots.isNotEmpty()) { "data migration requires a code root" }
            require(migration.fromVersion >= 0 && migration.toVersion > migration.fromVersion) {
                "data migration must increase its schema version"
            }
            when (migration.scope) {
                DataMigrationScopeModel.SETTINGS -> {
                    require(migration.scopeId == module.id) {
                        "settings data migration scopeId must identify its declaring module"
                    }
                    val settings = requireNotNull(module.settings) {
                        "settings data migration requires a settings declaration"
                    }
                    require(settings.migrations.isEmpty()) {
                        "settings data migration cannot duplicate legacy settings migrations"
                    }
                    require(migration.toVersion == settings.schemaVersion) {
                        "settings data migration must publish the declared settings schema version"
                    }
                }
                DataMigrationScopeModel.STORAGE -> require(migration.scopeId == module.id) {
                    "storage migration scopeId must identify its declaring module"
                }
                DataMigrationScopeModel.RESOURCE -> {
                    require(
                        migration.sourceContract != null && migration.targetContract != null &&
                            migration.targetCodecGroupId != null && migration.targetCodecPluginId != null &&
                            migration.targetCodecModuleId != null && migration.targetCodecPoint != null &&
                            migration.targetCodecId != null,
                    ) { "resource migration must declare source/target contract and exact target codec" }
                }
            }
            if (migration.scope != DataMigrationScopeModel.RESOURCE) {
                require(
                    migration.sourceContract == null && migration.targetContract == null &&
                        migration.targetCodecGroupId == null && migration.targetCodecPluginId == null &&
                        migration.targetCodecModuleId == null && migration.targetCodecPoint == null &&
                        migration.targetCodecId == null,
                ) { "settings/storage migration cannot declare resource contract fields" }
            }
            val implementation = module.extensions.singleOrNull {
                it.point == migration.implementationPoint && it.id == migration.implementationId
            }
            requireNotNull(implementation) { "data migration references a missing exact same-module extension" }
            require(implementation.point == "lsprivilege.dataMigration" && implementation.implementationClass != null) {
                "data migration implementation must be a class contribution at lsprivilege.dataMigration"
            }
        }
    }

    private fun validateExtensionPointReferences(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
        extensionPoints: Map<String, Pair<ModuleModel, ExtensionPointModel>>,
    ) {
        manifest.modules.forEach { module ->
            module.extensions.filter { it.point !in corePoints }.forEach { extension ->
                val localPoint = extensionPoints[extension.point]
                val localOwner = localPoint?.first
                if (localOwner != null) {
                    requireModuleVisible(manifest, modules, module, localOwner, "extension point ${extension.point}")
                    validateResourceContractFacts(extension, requireNotNull(localPoint).second)
                } else {
                    require(!extension.point.startsWith("${manifest.plugin.coordinate.pluginId}.")) {
                        "extension ${extension.id} references an undeclared same-plugin point ${extension.point}"
                    }
                    val externalOwner = visibleExternalPluginOwner(manifest, modules, module, extension.point)
                    requireNotNull(externalOwner) {
                        "extension ${extension.id} references external point ${extension.point} without a visible dependency"
                    }
                }
            }
        }
    }

    private fun validateResourceContractFacts(extension: ExtensionModel, point: ExtensionPointModel) {
        when (point.interfaceClass) {
            "org.lsposed.lsprivilege.plugin.api.ResourceCodec" -> {
                val values = extension.properties["supportedContracts"] as? JsonArray
                    ?: fail("ResourceCodec contribution must declare supportedContracts as an array")
                val contracts = values.map { value ->
                    val primitive = value as? JsonPrimitive
                        ?: fail("ResourceCodec supportedContracts entries must be strings")
                    require(primitive.isString) { "ResourceCodec supportedContracts entries must be strings" }
                    primitive.content.also(::requireStableCode)
                }
                require(contracts.isNotEmpty() && contracts.distinct().size == contracts.size) {
                    "ResourceCodec supportedContracts must be non-empty and unique"
                }
            }
            "org.lsposed.lsprivilege.plugin.api.ResourceContractConverter" -> {
                listOf("sourceContract", "targetContract").forEach { name ->
                    val value = extension.properties[name] as? JsonPrimitive
                        ?: fail("ResourceContractConverter contribution must declare $name")
                    require(value.isString) { "ResourceContractConverter $name must be a string" }
                    requireStableCode(value.content)
                }
            }
        }
    }

    private fun validateCoreExtensions(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
        extensions: Map<Pair<String, String>, Pair<ModuleModel, ExtensionModel>>,
        files: Map<String, FileModel>,
    ) {
        val surfaces = linkedMapOf<String, Pair<ModuleModel, OperationSurfaceBeanModel>>()
        manifest.modules.forEach { module ->
            module.extensions.forEach { extension ->
                when (val properties = extension.coreProperties) {
                    is OperationSurfaceBeanModel -> {
                        require(extension.implementationClass == null) {
                            "operation surface must not declare implementationClass"
                        }
                        require(properties.contributionClass.isNotBlank()) {
                            "operation contract must declare its @Contribution implementation/factory"
                        }
                        require(extension.id == properties.contractId) {
                            "operation contribution id must equal its contractId"
                        }
                        require(surfaces.put(properties.contractId, module to properties) == null) {
                            "duplicate operation contract ${properties.contractId}"
                        }
                        require(properties.descriptorResource.startsWith(OPERATION_DESCRIPTOR_PREFIX)) {
                            "operation descriptor resource must use $OPERATION_DESCRIPTOR_PREFIX"
                        }
                    }
                    ExtractionCatalogBeanModel -> require(extension.implementationClass != null) {
                        "${extension.point} must declare implementationClass"
                    }
                    is ArtifactResourceBeanModel,
                    -> require(extension.implementationClass == null) {
                        "${extension.point} must not declare implementationClass"
                    }
                    null -> Unit
                    else -> fail("legacy core extension point ${extension.point} is not supported")
                }
            }
        }

        manifest.modules.forEach { module -> module.extensions.forEach { extension ->
            when (val properties = extension.coreProperties) {
                ExtractionCatalogBeanModel -> Unit
                is ArtifactResourceBeanModel -> {
                    val resource = module.resources.singleOrNull { it.id == properties.resourceId }
                    require(resource != null) {
                        "artifact resource references missing same-module resource ${properties.resourceId}"
                    }
                    require(files.getValue(resource.path).kind == FileKindModel.FILE) {
                        "artifact resource ${properties.resourceId} must reference a regular file"
                    }
                    require(STABLE_CODE.matches(properties.mediaType)) {
                        "artifact resource mediaType is not a stable code"
                    }
                }
                else -> Unit
            }
        } }
    }

    private fun validateFileOwnership(
        manifest: PluginPackageManifest,
        files: Map<String, FileModel>,
    ) {
        val owners = linkedMapOf<String, MutableList<String>>()
        fun own(path: String, owner: String) {
            owners.getOrPut(path, ::mutableListOf).add(owner)
        }
        manifest.modules.forEach { module ->
            module.codeRoots.forEach { own(it, "${module.id}:codeRoot") }
            module.nativeLibraries.forEach { own(it.path, "${module.id}:native:${it.logicalName}") }
            module.resources.forEach { own(it.path, "${module.id}:resource:${it.id}") }
            module.i18n.forEach { own(it.path, "${module.id}:i18n:${it.namespace}:${it.locale}") }
            module.extensions.forEach { extension ->
                (extension.coreProperties as? OperationSurfaceBeanModel)?.let { registration ->
                    own(registration.descriptorResource, "${module.id}:operation:${registration.contractId}")
                }
            }
        }
        files.keys.forEach { path ->
            val pathOwners = owners[path].orEmpty()
            require(pathOwners.size == 1) {
                "file $path must have exactly one module owner; owners=$pathOwners"
            }
        }
        require(owners.keys.all(files::containsKey)) {
            "module declaration references a path absent from files"
        }
    }

    private fun validateLocalDependencyGraph(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
    ) {
        val localEdges = modules.mapValues { (_, module) ->
            module.dependencies.filter { it.coordinate == manifest.plugin.coordinate }
                .map { requireNotNull(it.moduleId) }
        }
        localEdges.forEach { (moduleId, dependencies) ->
            if (modules.getValue(moduleId).loading == ModuleLoadingModel.REQUIRED) {
                dependencies.forEach { dependencyId ->
                    require(modules.getValue(dependencyId).loading == ModuleLoadingModel.REQUIRED) {
                        "required module $moduleId cannot depend on optional module $dependencyId"
                    }
                }
            }
        }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(moduleId: String) {
            if (moduleId in visited) return
            require(visiting.add(moduleId)) { "local module dependency cycle includes $moduleId" }
            localEdges.getValue(moduleId).forEach(::visit)
            visiting.remove(moduleId)
            visited += moduleId
        }
        modules.keys.forEach(::visit)
    }

    private fun validateTarget(target: TargetModel, label: String) {
        if (target.platform == PlatformModel.UNIVERSAL) {
            require(target.architecture == ArchitectureModel.UNIVERSAL) {
                "$label UNIVERSAL platform requires UNIVERSAL architecture"
            }
        } else {
            require(target.architecture != ArchitectureModel.UNIVERSAL) {
                "$label executable platform requires a concrete architecture"
            }
        }
    }

    private fun targetCompatible(packageTarget: TargetModel, moduleTarget: TargetModel): Boolean =
        (moduleTarget.platform == PlatformModel.UNIVERSAL || moduleTarget.platform == packageTarget.platform) &&
            (
                moduleTarget.architecture == ArchitectureModel.UNIVERSAL ||
                    moduleTarget.architecture == packageTarget.architecture
                )

    private fun requireModuleVisible(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
        ownerModule: ModuleModel,
        label: String,
    ) {
        require(ownerModule.id in visibleLocalModules(manifest, modules, declaringModule)) {
            "module ${declaringModule.id} references $label in invisible module ${ownerModule.id}"
        }
    }

    private fun requireExternalDependencyVisible(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
        coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
        label: String,
    ) {
        val visible = visibleLocalModules(manifest, modules, declaringModule)
        require(visible.any { moduleId ->
            modules.getValue(moduleId).dependencies.any { it.coordinate == coordinate }
        }) { "module ${declaringModule.id} $label references plugin $coordinate without a visible dependency" }
    }

    private fun visibleExternalPluginOwner(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
        pointId: String,
    ): String? {
        val owners = visibleLocalModules(manifest, modules, declaringModule)
            .flatMap { moduleId -> modules.getValue(moduleId).dependencies }
            .map { it.coordinate.pluginId }
            .distinct()
            .filter { pointId.startsWith("$it.") }
        return owners.singleOrNull()
    }

    private fun visibleLocalModules(
        manifest: PluginPackageManifest,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
    ): Set<String> {
        val visible = linkedSetOf<String>()
        val pending = ArrayDeque<String>()
        pending += declaringModule.id
        while (pending.isNotEmpty()) {
            val moduleId = pending.removeFirst()
            if (!visible.add(moduleId)) continue
            modules.getValue(moduleId).dependencies
                .filter { it.coordinate == manifest.plugin.coordinate }
                .mapNotNull(DependencyModel::moduleId)
                .forEach(pending::addLast)
        }
        return visible
    }

    private fun <T, K> Iterable<T>.associateUnique(
        key: (T) -> K,
        label: String,
    ): Map<K, T> {
        val result = linkedMapOf<K, T>()
        forEach { value ->
            val identity = key(value)
            require(result.put(identity, value) == null) { "duplicate $label: $identity" }
        }
        return result
    }

    private fun <T> List<T>.unique(label: String): List<T> = also {
        require(size == toSet().size) { "duplicate $label" }
    }

    private operator fun PluginVersionRangeModel.contains(versionCode: Long): Boolean =
        versionCode >= minVersionCode && (maxVersionCode == null || versionCode <= maxVersionCode)

    private const val OPERATION_DESCRIPTOR_PREFIX = "META-INF/lsprivilege/operation-descriptors/"
}

private const val LEGACY_MANIFEST_PATH = "manifest.json"

private val STABLE_CODE = Regex("[A-Za-z0-9][A-Za-z0-9._:/-]*")
