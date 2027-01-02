package org.lsposed.lsprivilege.plugin.host.distribution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The installed runtime description embedded in each published Android JAR. */
internal data class PluginDescription(
    val raw: JsonObject,
    val release: PluginReleaseDescription,
    val target: PluginTargetDescription,
    val modules: List<PluginModuleDescription>,
    val dependencies: List<JsonObject>,
    val declarations: JsonElement?,
    val data: JsonElement?,
    val content: JsonObject,
    val nativeLibraries: JsonArray,
    val presentation: PluginPresentationDescription,
)

internal typealias PluginReleaseDescription = org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

internal data class PluginTargetDescription(val platform: String, val minimumApi: Int = 0, val minimumJava: Int = 0)

internal data class PluginCodeRoot(val path: String, val order: Int)

internal data class PluginModuleDescription(
    val id: String,
    val codeRoots: List<PluginCodeRoot>,
    val apiTypes: Set<String>,
    val contentIds: Set<String>,
    val dataIds: Set<String>,
    val nativePaths: Set<String>,
    val dependencyIds: Set<String>,
)

internal data class PluginInfoDeclarationDescription(
    val moduleId: String,
    val implementation: String,
    val definitionProvider: String,
    val declaredProductType: String,
)

internal data class PluginManifestIconDescription(val resourceId: String, val moduleId: String)

internal data class PluginPresentationDescription(
    val versionCode: Long,
    val author: String,
    val description: String,
    val displayName: String? = null,
    val versionName: String? = null,
    val updateUrl: String? = null,
    val icon: PluginManifestIconDescription? = null,
    val info: PluginInfoDeclarationDescription? = null,
)

internal object PluginDescriptionCodec {
    private val json = Json { ignoreUnknownKeys = false }
    private val digest = Regex("[0-9a-f]{64}")

    /** Display-only recovery does not relax decode() or produce an installable identity. */
    fun preview(bytes: ByteArray): RejectedPluginDistribution.Release {
        val root = json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val presentation = root["presentation"] as? JsonObject
        val release = root["identity"] as? JsonObject ?: root["release"] as? JsonObject
        fun text(node: JsonObject?, key: String): String? =
            (node?.get(key) as? kotlinx.serialization.json.JsonPrimitive)
                ?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
        return RejectedPluginDistribution.Release(
            text(presentation, "displayName") ?: text(release, "id") ?: text(release, "artifact"),
            text(presentation, "versionName") ?: text(release, "version"),
            (presentation?.get("versionCode") as? kotlinx.serialization.json.JsonPrimitive)
                ?.takeUnless { it.isString }?.longOrNull,
            text(presentation, "author"), text(presentation, "description"),
        )
    }

    fun requireHostApi(description: PluginDescription, supportedContract: String) {
        val api = description.raw.getValue("hostApi").jsonObject
        require(api.keys == setOf("contract", "artifacts") &&
            api.getValue("contract").jsonPrimitive.content == supportedContract) {
            "IncompatibleHostApi: ${description.release} requires ${api["contract"]}; Host provides $supportedContract"
        }
        val coordinates = supportedContract.split(':')
        require(coordinates.size == 3)
        val artifacts = api.getValue("artifacts").jsonArray.map { it.jsonObject }
        val names = artifacts.map { it.getValue("artifact").jsonPrimitive.content }
        require(names.count { it == "lsprivilege-plugin-api" } == 1 &&
            names.count { it == "lsprivilege-plugin-ui-api" } <= 1 &&
            names.all { it in setOf("lsprivilege-plugin-api", "lsprivilege-plugin-ui-api") }) {
            "IncompatibleHostApi: missing or duplicate Host API artifact"
        }
        artifacts.forEach { artifact ->
            val version = artifact.getValue("version")
            require(artifact.getValue("group").jsonPrimitive.content == coordinates[0] &&
                (version == kotlinx.serialization.json.JsonNull || version.jsonPrimitive.content == coordinates[2]) &&
                artifact.getValue("artifactSha256").jsonPrimitive.content.matches(digest) &&
                artifact.getValue("componentId").jsonPrimitive.content.isNotBlank()) {
                "IncompatibleHostApi: invalid Host API artifact identity"
            }
            val variant = artifact.getValue("selectedVariant").jsonObject
            require(variant.getValue("name").jsonPrimitive.content.isNotBlank()) { "IncompatibleHostApi: missing selected variant" }
            variant.getValue("attributes").jsonObject
        }
    }

    fun decode(bytes: ByteArray, where: String): PluginDescription {
        val root = json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
        val requiredRootKeys = setOf("schemaVersion", "identity", "contracts", "producer", "sourceArtifactSha256", "target", "hostApi", "dependencies",
            "modules", "declarations", "data", "content", "nativeLibraries", "presentation")
        require(root.keys == requiredRootKeys) {
            "Unexpected plugin.conf fields in $where: missing=${requiredRootKeys - root.keys}, unknown=${root.keys - requiredRootKeys}"
        }
        require(root.getValue("schemaVersion").jsonPrimitive.intOrNull == 3) { "Unsupported plugin.conf schema in $where; rebuild the plugin with the current SDK" }
        require(root.getValue("sourceArtifactSha256").jsonPrimitive.content.matches(digest)) {
            "Invalid source artifact identity in $where"
        }
        val releaseNode = root.getValue("identity").jsonObject
        require(releaseNode.keys == setOf("authorPackage", "groupPackage", "id", "versionCode", "contractHash")) { "Invalid plugin identity in $where" }
        fun requiredString(obj: JsonObject, key: String): String = obj.getValue(key).jsonPrimitive.also {
            require(it.isString && it.content.isNotBlank()) { "plugin.conf $key must be a nonempty string in $where" }
        }.content
        val release = pluginIdentityFromConf(releaseNode, where)
        val contractFacts = root.getValue("contracts").jsonObject
        require(contractFacts.keys == setOf("format", "contracts") && contractFacts.getValue("format").jsonPrimitive.intOrNull == 1) {
            "Unsupported contract projection in $where"
        }
        fun plain(value: JsonElement): Any? = when (value) {
            kotlinx.serialization.json.JsonNull -> null
            is JsonObject -> value.mapValues { plain(it.value) }
            is JsonArray -> value.map(::plain)
            is kotlinx.serialization.json.JsonPrimitive -> when {
                value.isString -> value.content
                value.content == "true" -> true
                value.content == "false" -> false
                else -> value.content.toBigDecimalOrNull() ?: error("Invalid canonical contract number in $where")
            }
        }
        val leaves = contractFacts.getValue("contracts").jsonArray.map { value ->
            val record = value.jsonObject
            org.lsposed.lsprivilege.plugin.format.ContractMerkle.Leaf(
                org.lsposed.lsprivilege.plugin.format.ContractMerkle.canonical(plain(record.getValue("key"))), plain(record))
        }
        require(org.lsposed.lsprivilege.plugin.format.ContractMerkle.root(leaves) == release.contractHash) { "Contract Merkle root differs in $where" }
        val targetNode = root.getValue("target").jsonObject
        val platform = requiredString(targetNode, "platform")
        val target = when (platform) {
            "android" -> {
                require(targetNode.keys == setOf("platform", "minimumApi", "compileSdk")) { "Invalid Android target in $where" }
                PluginTargetDescription(platform, minimumApi = targetNode.getValue("minimumApi").jsonPrimitive.intOrNull
                    ?.takeIf { it > 0 } ?: error("Invalid minimumApi in $where"))
            }
            "jvm" -> {
                require(targetNode.keys == setOf("platform", "minimumJava")) { "Invalid JVM target in $where" }
                PluginTargetDescription(platform, minimumJava = targetNode.getValue("minimumJava").jsonPrimitive.intOrNull
                    ?.takeIf { it > 0 } ?: error("Invalid minimumJava in $where"))
            }
            else -> error("Unsupported platform in $where: $platform")
        }
        root.getValue("hostApi").jsonObject
        val dependencyNodes = root.getValue("dependencies").jsonArray.map { it.jsonObject }
        val modules = root.getValue("modules").jsonArray.map { value ->
            val item = value.jsonObject
            require(item.keys == setOf("id", "artifact", "order", "codeRoots", "apiTypes", "contentIds", "dataIds", "nativePaths", "dependencyIds")) {
                "Invalid module fields in $where"
            }
            val id = requiredString(item, "id")
            require(item.getValue("artifact").jsonPrimitive.content == id) { "Module artifact identity differs from its id in $where" }
            val order = item.getValue("order").jsonPrimitive.intOrNull?.takeIf { it >= 0 } ?: error("Invalid module order in $where")
            fun strings(key: String): List<String> = item.getValue(key).jsonArray.map { element ->
                element.jsonPrimitive.also { require(it.isString && it.content.isNotBlank()) }.content
            }
            val roots = item.getValue("codeRoots").jsonArray.map { rootValue ->
                val rootItem = rootValue.jsonObject
                require(rootItem.keys == setOf("path", "order")) { "Invalid module code root in $where" }
                PluginCodeRoot(requiredString(rootItem, "path"), rootItem.getValue("order").jsonPrimitive.intOrNull
                    ?: error("Invalid code root order in $where"))
            }
            require(roots.map(PluginCodeRoot::order) == roots.indices.toList()) { "Module code roots are not ordered in $where" }
            PluginModuleDescription(id, roots, strings("apiTypes").toSet(), strings("contentIds").toSet(),
                strings("dataIds").toSet(), strings("nativePaths").toSet(), strings("dependencyIds").toSet())
        }
        require(modules.isNotEmpty() && modules.map(PluginModuleDescription::id).distinct().size == modules.size) {
            "Plugin release must have uniquely identified modules in $where"
        }
        require(modules.map(PluginModuleDescription::id).first() == "main") { "Plugin release main module is missing in $where" }
        val moduleIds = modules.mapTo(hashSetOf(), PluginModuleDescription::id)
        val dependencyIds = dependencyNodes.map { requiredString(it, "id") }
        require(dependencyIds.distinct().size == dependencyIds.size) { "Duplicate dependency identity in $where" }
        modules.forEach { module ->
            require(module.dependencyIds.all { it in dependencyIds }) { "Module ${module.id} references an absent dependency in $where" }
        }
        val content = root.getValue("content").jsonObject
        require(content.keys == setOf("schemaVersion", "files", "localization")) { "Invalid content description in $where" }
        require(content.getValue("schemaVersion").jsonPrimitive.intOrNull == 1) { "Unsupported content description in $where" }
        (content.getValue("files").jsonArray + content.getValue("localization").jsonArray).forEach { value ->
            val item = value.jsonObject
            val moduleId = item["moduleId"]?.jsonPrimitive?.content ?: "main"
            require(moduleId in moduleIds) { "Content references missing module $moduleId in $where" }
        }
        val native = root.getValue("nativeLibraries").jsonArray
        native.forEach { value ->
            val item = value.jsonObject
            val moduleId = requiredString(item, "moduleId")
            require(moduleId in moduleIds) { "Native library references missing module $moduleId in $where" }
            val path = requiredString(item, "path")
            require(path.startsWith(if (platform == "android") "jni/" else "native/") && path.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
                "Invalid native path in $where: $path"
            }
            require(item["sha256"]?.jsonPrimitive?.content?.matches(digest) == true) { "Invalid native digest in $where" }
        }
        modules.forEach { module ->
            require(module.nativePaths.all { path -> native.any { it.jsonObject["moduleId"]?.jsonPrimitive?.content == module.id &&
                it.jsonObject["path"]?.jsonPrimitive?.content == path } }) { "Module ${module.id} native ownership differs in $where" }
            require(module.contentIds.all { id -> (content.getValue("files").jsonArray + content.getValue("localization").jsonArray).any { item ->
                val node = item.jsonObject
                (node["moduleId"]?.jsonPrimitive?.content ?: "main") == module.id &&
                    (node["id"]?.jsonPrimitive?.content == id || node["path"]?.jsonPrimitive?.content == id)
            } }) { "Module ${module.id} content ownership differs in $where" }
        }
        val presentation = decodePresentation(root.getValue("presentation"), where)
        require(presentation.versionCode == release.versionCode) { "Presentation versionCode differs from identity in $where" }
        presentation.icon?.let { icon ->
            require(icon.moduleId in moduleIds) { "Plugin icon references missing module ${icon.moduleId} in $where" }
            val resource = content.getValue("files").jsonArray.singleOrNull { file ->
                file.jsonObject["id"]?.jsonPrimitive?.content == icon.resourceId &&
                    (file.jsonObject["moduleId"]?.jsonPrimitive?.content ?: "main") == icon.moduleId
            }
            require(resource != null && resource.jsonObject["kind"]?.jsonPrimitive?.content == "file") {
                "Plugin icon must reference one package file in its exact owner module in $where"
            }
        }
        presentation.info?.let { require(it.moduleId in moduleIds) { "PluginInfo references missing module ${it.moduleId} in $where" } }
        return PluginDescription(root, release, target, modules, dependencyNodes, root["declarations"], root["data"], content, native, presentation)
    }

    fun decodePresentation(
        element: JsonElement,
        where: String,
    ): PluginPresentationDescription {
        val item = element.jsonObject
        val requiredFields = setOf("description", "versionCode", "author")
        val allowedFields = requiredFields + setOf("displayName", "versionName", "updateUrl", "icon", "info")
        require(item.keys.containsAll(requiredFields) && item.keys.all { it in allowedFields }) {
            "Invalid plugin.conf presentation fields in $where"
        }
        fun optionalString(key: String): String? = item[key]?.let { value ->
            value.jsonPrimitive.also { require(it.isString && it.content.isNotBlank()) { "Invalid presentation.$key in $where" } }.content
        }
        fun requiredPresentationString(obj: JsonObject, key: String): String = obj.getValue(key).jsonPrimitive.also {
            require(it.isString && it.content.isNotBlank()) { "Invalid presentation.$key in $where" }
        }.content
        val versionCode = item.getValue("versionCode").jsonPrimitive
        require(!versionCode.isString && versionCode.longOrNull != null) {
            "Invalid presentation.versionCode in $where"
        }
        val icon = item["icon"]?.let { value ->
            val iconNode = value.jsonObject
            require(iconNode.keys == setOf("resourceId", "moduleId")) { "Invalid presentation.icon in $where" }
            val resourceId = requiredPresentationString(iconNode, "resourceId")
            val moduleId = requiredPresentationString(iconNode, "moduleId")
            PluginManifestIconDescription(resourceId, moduleId)
        }
        val info = item["info"]?.let { value ->
            val infoNode = value.jsonObject
            require(infoNode.keys == setOf("moduleId", "implementation", "definitionProvider", "declaredProductType")) {
                "Invalid presentation.info in $where"
            }
            val moduleId = requiredPresentationString(infoNode, "moduleId")
            val implementation = requiredPresentationString(infoNode, "implementation")
            val definitionProvider = requiredPresentationString(infoNode, "definitionProvider")
            val productType = requiredPresentationString(infoNode, "declaredProductType")
            PluginInfoDeclarationDescription(moduleId, implementation, definitionProvider, productType)
        }
        return PluginPresentationDescription(versionCode = requireNotNull(versionCode.longOrNull),
            author = requiredPresentationString(item, "author"), description = requiredPresentationString(item, "description"),
            displayName = optionalString("displayName"), versionName = optionalString("versionName"),
            updateUrl = optionalString("updateUrl"), icon = icon, info = info)
    }
}

internal fun pluginIdentityFromConf(value: JsonObject, where: String): org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity {
    require(value.keys == setOf("authorPackage", "groupPackage", "id", "versionCode", "contractHash")) { "Incomplete five-part plugin identity in $where" }
    fun text(key: String) = value.getValue(key).jsonPrimitive.also { require(it.isString) }.content
    val version = value.getValue("versionCode").jsonPrimitive.also { require(!it.isString) }.longOrNull
        ?: error("Invalid Long versionCode in $where")
    return org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity(text("authorPackage"), text("groupPackage"), text("id"), version, text("contractHash"))
}
