package org.lsposed.lsprivilege.plugin.core

import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

object PluginMetadataCodec {
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        allowSpecialFloatingPointValues = false
        explicitNulls = true
    }

    fun decodeManifest(source: String): PluginPackageManifest {
        val manifest = parseManifest(source)
        ManifestSemanticValidator.validate(manifest)
        return manifest
    }

    fun admitManifest(
        source: String,
        operationDescriptorResource: (moduleId: String, resourcePath: String) -> ByteArray?,
    ): AdmittedPluginPackage {
        val manifest = decodeManifest(source)
        return AdmittedPluginPackage(
            manifest = manifest,
            operationSurfaces = OperationDescriptorAdmission.validate(
                manifest,
                operationDescriptorResource,
            ),
        )
    }

    fun admitManifestClosure(
        source: String,
        includedModuleIds: Set<String>,
        operationDescriptorResource: (moduleId: String, resourcePath: String) -> ByteArray?,
    ): AdmittedPluginPackage {
        val manifest = decodeManifest(source)
        require(includedModuleIds.isNotEmpty()) { "admitted module closure must not be empty" }
        require(includedModuleIds.all { id -> manifest.modules.any { it.id == id } }) {
            "admitted module closure references an unknown module"
        }
        return AdmittedPluginPackage(
            manifest = manifest,
            operationSurfaces = OperationDescriptorAdmission.validate(
                manifest,
                operationDescriptorResource,
                includedModuleIds,
            ),
        )
    }

    fun canonicalManifest(manifest: PluginPackageManifest): String =
        JcsCanonicalizer.canonicalize(manifest.source)

    fun requireIdentifier(value: String): String = requireId(value)

    internal fun parseJsonObject(source: String, label: String): JsonObject {
        JsonScanner(source).scan()
        return try {
            json.parseToJsonElement(source).jsonObject
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("invalid $label JSON", error)
        }
    }

    internal fun canonicalizeJson(source: String): String =
        JcsCanonicalizer.canonicalize(parseJsonObject(source, "plugin v2"))

    private fun parseManifest(source: String): PluginPackageManifest =
        ManifestParser.parse(HoconManifestParser.parse(source))
}

private object ManifestParser {
    fun parse(root: JsonObject): PluginPackageManifest {
        val reader = root.reader(
            "manifest",
            setOf("apiVersion", "format", "plugin", "target", "hostApi", "files", "main", "content"),
        )
        return PluginPackageManifest(
            apiVersion = reader.int("apiVersion", minimum = 2, maximum = 2),
            format = reader.int("format", minimum = 2, maximum = 2),
            plugin = plugin(reader.obj("plugin")),
            target = target(reader.obj("target"), "target"),
            hostApi = hostApi(reader.obj("hostApi")),
            files = reader.array("files").objects("files").map(::file),
            main = module(reader.obj("main"), "main"),
            content = reader.array("content").objects("content").mapIndexed { index, value ->
                module(value, "content[$index]")
            },
            source = root,
        )
    }

    private fun plugin(value: JsonObject): PluginInfoModel {
        val reader = value.reader(
            "plugin",
            setOf("groupId", "pluginId", "versionCode", "versionName"),
            setOf("groupId", "pluginId", "versionCode", "versionName", "name", "vendor"),
        )
        return PluginInfoModel(
            coordinate = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(
                reader.id("groupId"),
                reader.id("pluginId"),
            ),
            versionCode = reader.long("versionCode", minimum = 1),
            versionName = reader.string("versionName").also { require(it.isNotEmpty()) },
            name = reader.optionalString("name"),
            vendor = reader.optionalString("vendor"),
        )
    }

    private fun target(value: JsonObject, label: String): TargetModel {
        val reader = value.reader(
            label,
            setOf("platform", "architecture"),
            setOf("platform", "architecture", "minimumPlatformVersion"),
        )
        return TargetModel(
            platform = reader.enum("platform"),
            architecture = reader.enum("architecture"),
            minimumPlatformVersion = reader.optionalInt("minimumPlatformVersion"),
        )
    }

    private fun hostApi(value: JsonObject): HostApiRangeModel {
        val reader = value.reader(
            "hostApi",
            setOf("major", "minMinor"),
            setOf("major", "minMinor", "maxMinor"),
        )
        return HostApiRangeModel(
            major = reader.int("major", minimum = 1),
            minMinor = reader.int("minMinor"),
            maxMinor = reader.optionalInt("maxMinor"),
        )
    }

    private fun file(value: JsonObject): FileModel {
        val reader = value.reader(
            "file",
            setOf("path", "usage"),
            setOf("path", "usage", "kind", "target", "sha256"),
        )
        return FileModel(
            path = reader.path("path"),
            usage = reader.id("usage"),
            kind = when (val kind = reader.optionalString("kind")) {
                null, "file" -> FileKindModel.FILE
                "directory" -> FileKindModel.DIRECTORY
                else -> fail("file.kind has unsupported value $kind")
            },
            target = reader.optionalObj("target")?.let { target(it, "file.target") },
            sha256 = reader.optionalString("sha256")?.takeIf(String::isNotBlank)?.also {
                require(SHA256.matches(it)) { "file.sha256 is not lowercase SHA-256" }
            },
        )
    }

    private fun module(value: JsonObject, label: String): ModuleModel {
        val required = setOf(
            "id",
            "loading",
            "dependencies",
            "codeRoots",
            "extensionPoints",
            "extensions",
            "nativeLibraries",
            "resources",
            "i18n",
        )
        val reader = value.reader(label, required, required + setOf("target", "settings", "migrations"))
        return ModuleModel(
            id = reader.id("id"),
            loading = reader.enum("loading"),
            target = reader.optionalObj("target")?.let { target(it, "$label.target") },
            dependencies = reader.array("dependencies").objects("$label.dependencies").map(::dependency),
            codeRoots = reader.array("codeRoots").strings("$label.codeRoots").map(::requirePath),
            extensionPoints = reader.array("extensionPoints").objects("$label.extensionPoints").map(::extensionPoint),
            extensions = reader.array("extensions").objects("$label.extensions").map(::extension),
            nativeLibraries = reader.array("nativeLibraries").objects("$label.nativeLibraries").map(::nativeLibrary),
            resources = reader.array("resources").objects("$label.resources").map(::resource),
            i18n = reader.array("i18n").objects("$label.i18n").map(::i18n),
            settings = reader.optionalObj("settings")?.let { settings(it, "$label.settings") },
            migrations = reader.optionalArray("migrations")?.objects("$label.migrations")?.mapIndexed { index, entry ->
                val migration = entry.reader(
                    "$label.migrations[$index]",
                    setOf(
                        "scope", "scopeId", "fromVersion", "toVersion", "idempotencyKey",
                        "implementationPoint", "implementationId",
                    ),
                    setOf(
                        "scope", "scopeId", "fromVersion", "toVersion", "idempotencyKey",
                        "implementationPoint", "implementationId", "sourceContract", "targetContract",
                        "targetCodecGroupId", "targetCodecPluginId", "targetCodecModuleId",
                        "targetCodecPoint", "targetCodecId",
                    ),
                )
                DataMigrationModel(
                    migration.enum("scope"),
                    migration.stableCode("scopeId"),
                    migration.long("fromVersion"),
                    migration.long("toVersion", minimum = 1),
                    migration.stableCode("idempotencyKey"),
                    migration.id("implementationPoint"),
                    migration.id("implementationId"),
                    migration.optionalString("sourceContract")?.let(::requireStableCode),
                    migration.optionalString("targetContract")?.let(::requireStableCode),
                    migration.optionalString("targetCodecGroupId")?.let(::requireId),
                    migration.optionalString("targetCodecPluginId")?.let(::requireId),
                    migration.optionalString("targetCodecModuleId")?.let(::requireId),
                    migration.optionalString("targetCodecPoint")?.let(::requireId),
                    migration.optionalString("targetCodecId")?.let(::requireId),
                )
            }.orEmpty(),
        )
    }

    private fun settings(value: JsonObject, label: String): SettingsModel {
        val reader = value.reader(
            label,
            setOf("schemaVersion", "defaultPolicy", "migrations"),
        )
        return SettingsModel(
            schemaVersion = reader.long("schemaVersion", minimum = 1),
            defaultPolicy = reader.enum("defaultPolicy"),
            migrations = reader.array("migrations").objects("$label.migrations").mapIndexed { index, entry ->
                val migration = entry.reader(
                    "$label.migrations[$index]",
                    setOf("fromVersion", "toVersion", "idempotencyKey", "implementationPoint", "implementationId"),
                )
                SettingsMigrationModel(
                    fromVersion = migration.long("fromVersion"),
                    toVersion = migration.long("toVersion", minimum = 1),
                    idempotencyKey = migration.stableCode("idempotencyKey"),
                    implementationPoint = migration.id("implementationPoint"),
                    implementationId = migration.id("implementationId"),
                )
            },
        )
    }

    private fun dependency(value: JsonObject): DependencyModel {
        val reader = value.reader(
            "dependency",
            setOf("groupId", "pluginId"),
            setOf("groupId", "pluginId", "moduleId", "version"),
        )
        val versionReader = reader.obj("version").reader(
            "dependency.version",
            setOf("minVersionCode"),
            setOf("minVersionCode", "maxVersionCode"),
        )
        return DependencyModel(
            coordinate = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(
                reader.id("groupId"),
                reader.id("pluginId"),
            ),
            moduleId = reader.optionalString("moduleId")?.let(::requireId),
            version = PluginVersionRangeModel(
                minVersionCode = versionReader.long("minVersionCode", minimum = 1),
                maxVersionCode = versionReader.optionalLong("maxVersionCode", minimum = 1),
            ),
        )
    }

    private fun extensionPoint(value: JsonObject): ExtensionPointModel {
        val reader = value.reader(
            "extensionPoint",
            setOf("id", "cardinality"),
            setOf("id", "interfaceClass", "beanClass", "cardinality"),
        )
        return ExtensionPointModel(
            id = reader.id("id"),
            interfaceClass = reader.optionalString("interfaceClass")?.let(::requireClassName),
            beanClass = reader.optionalString("beanClass")?.let(::requireClassName),
            cardinality = reader.enum("cardinality"),
        )
    }

    private fun extension(value: JsonObject): ExtensionModel {
        val reader = value.reader(
            "extension",
            setOf("point", "id", "properties"),
            setOf("point", "id", "implementationClass", "properties", "order"),
        )
        val point = reader.id("point")
        val properties = reader.obj("properties")
        return ExtensionModel(
            point = point,
            id = reader.id("id"),
            implementationClass = reader.optionalString("implementationClass")?.let(::requireClassName),
            properties = properties,
            order = reader.optionalInt("order", minimum = Int.MIN_VALUE),
            coreProperties = coreProperties(point, properties),
        )
    }

    private fun coreProperties(point: String, value: JsonObject): CoreExtensionPropertiesModel? = when (point) {
        "lsprivilege.extractionCatalog" -> {
            value.reader(point, emptySet())
            ExtractionCatalogBeanModel
        }
        "lsprivilege.artifactResource" -> value.reader(
            point,
            setOf("kind", "resourceId", "mediaType", "displayNameKey"),
        ).let { reader ->
            ArtifactResourceBeanModel(
                kind = reader.id("kind"),
                resourceId = reader.id("resourceId"),
                mediaType = reader.string("mediaType"),
                displayNameKey = reader.id("displayNameKey"),
            )
        }
        "lsprivilege.operationSurface" -> value.reader(
            point,
            setOf("contractId", "contributionClass", "dispatcherClass", "requestEncoderClass", "descriptorResource"),
        ).let { reader ->
            OperationSurfaceBeanModel(
                contractId = reader.id("contractId"),
                contributionClass = requireClassName(reader.string("contributionClass")),
                dispatcherClass = requireClassName(reader.string("dispatcherClass")),
                requestEncoderClass = requireClassName(reader.string("requestEncoderClass")),
                descriptorResource = reader.path("descriptorResource"),
            )
        }
        else -> null
    }

    private fun operationRef(value: JsonObject): OperationRefModel {
        val reader = value.reader("operationRef", setOf("contractId", "dispatchKey"))
        return OperationRefModel(reader.id("contractId"), reader.stableCode("dispatchKey"))
    }

    private fun nativeLibrary(value: JsonObject): NativeLibraryModel {
        val reader = value.reader(
            "nativeLibrary",
            setOf("logicalName", "path", "platform", "architecture"),
            setOf("logicalName", "path", "platform", "architecture", "elfClass", "elfMachine"),
        )
        val elfClass = reader.optionalInt("elfClass")
        require(elfClass == null || elfClass == 32 || elfClass == 64) {
            "nativeLibrary.elfClass must be 32 or 64"
        }
        return NativeLibraryModel(
            logicalName = reader.id("logicalName"),
            path = reader.path("path"),
            platform = reader.enum("platform"),
            architecture = reader.enum("architecture"),
            elfClass = elfClass,
            elfMachine = reader.optionalInt("elfMachine", maximum = 65535),
        )
    }

    private fun resource(value: JsonObject): ResourceModel {
        val reader = value.reader(
            "resource",
            setOf("id", "path"),
            setOf("id", "path", "mediaType", "typeId", "contractId"),
        )
        return ResourceModel(
            reader.id("id"), reader.path("path"), reader.optionalString("mediaType"),
            reader.optionalString("typeId"), reader.optionalString("contractId")?.let(::requireStableCode),
        )
    }

    private fun i18n(value: JsonObject): I18nBundleModel {
        val reader = value.reader(
            "i18n",
            setOf("namespace", "locale", "path"),
            setOf("namespace", "locale", "path", "default"),
        )
        return I18nBundleModel(
            reader.id("namespace"),
            reader.string("locale"),
            reader.path("path"),
            reader.optionalBoolean("default") ?: false,
        )
    }
}

internal class ObjectReader(
    private val value: JsonObject,
    private val label: String,
    required: Set<String>,
    optional: Set<String>,
) {
    init {
        val allowed = required + optional
        require(value.keys.containsAll(required)) { "$label is missing ${required - value.keys}" }
        require(value.keys.all(allowed::contains)) { "$label has unknown members ${value.keys - allowed}" }
        require(value.values.none { it is JsonNull }) { "$label does not permit null" }
    }

    fun obj(name: String): JsonObject = element(name).asObject("$label.$name")
    fun optionalObj(name: String): JsonObject? = value[name]?.asObject("$label.$name")
    fun array(name: String): JsonArray = element(name) as? JsonArray ?: fail("$label.$name must be an array")
    fun optionalArray(name: String): JsonArray? = value[name]?.let {
        it as? JsonArray ?: fail("$label.$name must be an array")
    }
    fun string(name: String): String = element(name).asString("$label.$name")
    fun optionalString(name: String): String? = value[name]?.asString("$label.$name")
    fun id(name: String): String = requireId(string(name))
    fun stableCode(name: String): String = requireStableCode(string(name))
    fun path(name: String): String = requirePath(string(name))
    fun sha256(name: String): String = string(name).also {
        require(SHA256.matches(it)) { "$label.$name is not lowercase SHA-256" }
    }
    fun boolean(name: String): Boolean =
        (element(name) as? JsonPrimitive)?.booleanOrNull ?: fail("$label.$name must be boolean")
    fun optionalBoolean(name: String): Boolean? =
        value[name]?.let { (it as? JsonPrimitive)?.booleanOrNull ?: fail("$label.$name must be boolean") }
    fun long(name: String, minimum: Long = 0, maximum: Long = SAFE_INTEGER): Long =
        element(name).asLong("$label.$name").also {
            require(it in minimum..maximum) { "$label.$name is out of range" }
        }
    fun optionalLong(name: String, minimum: Long = 0, maximum: Long = SAFE_INTEGER): Long? =
        value[name]?.asLong("$label.$name")?.also {
            require(it in minimum..maximum) { "$label.$name is out of range" }
        }
    fun int(name: String, minimum: Int = 0, maximum: Int = Int.MAX_VALUE): Int =
        long(name, minimum.toLong(), maximum.toLong()).toInt()
    fun optionalInt(name: String, minimum: Int = 0, maximum: Int = Int.MAX_VALUE): Int? =
        optionalLong(name, minimum.toLong(), maximum.toLong())?.toInt()
    inline fun <reified T : Enum<T>> enum(name: String): T = enumValue(string(name), "$label.$name")

    private fun element(name: String): JsonElement = value[name] ?: fail("$label.$name is required")
}

internal fun JsonObject.reader(
    label: String,
    required: Set<String>,
    optional: Set<String> = required,
): ObjectReader = ObjectReader(this, label, required, optional)

internal fun JsonElement.asObject(label: String): JsonObject = this as? JsonObject
    ?: fail("$label must be an object")
internal fun JsonElement.asString(label: String): String =
    (this as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
        ?: fail("$label must be a string")
internal fun JsonElement.asLong(label: String): Long =
    (this as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull
        ?: fail("$label must be an integer")
internal fun JsonArray.objects(label: String): List<JsonObject> =
    mapIndexed { index, item -> item.asObject("$label[$index]") }
internal fun JsonArray.strings(label: String): List<String> =
    mapIndexed { index, item -> item.asString("$label[$index]") }
internal fun fail(message: String): Nothing = throw IllegalArgumentException(message)

private const val SAFE_INTEGER = 9_007_199_254_740_991L
private val ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
private val STABLE_CODE = Regex("[A-Za-z0-9][A-Za-z0-9._:/-]*")
private val SHA256 = Regex("[0-9a-f]{64}")
private val CLASS_NAME = Regex("(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)+[A-Za-z_$][A-Za-z0-9_$]*")

internal fun requireId(value: String): String = value.also {
    require(ID.matches(it)) { "invalid identifier: $it" }
}

internal fun requireStableCode(value: String): String = value.also {
    require(STABLE_CODE.matches(it)) { "invalid stable code: $it" }
}

internal fun requirePath(value: String): String = value.also {
    require(it.isNotEmpty() && !it.startsWith('/') && '\\' !in it) { "invalid package path: $it" }
    require(it.split('/').none { segment -> segment.isEmpty() || segment == "." || segment == ".." }) {
        "package path contains an unsafe segment: $it"
    }
}

internal fun requireClassName(value: String): String = value.also {
    require(CLASS_NAME.matches(it)) { "invalid Java binary class name: $it" }
}

internal inline fun <reified T : Enum<T>> enumValue(value: String, label: String): T =
    enumValues<T>().firstOrNull { it.name == value } ?: fail("$label has unsupported value $value")

private class JsonScanner(private val source: String) {
    private var index = 0

    fun scan() {
        skipWhitespace()
        parseValue()
        skipWhitespace()
        require(index == source.length) { "trailing JSON content at offset $index" }
    }

    private fun parseValue() {
        require(index < source.length) { "missing JSON value" }
        when (source[index]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            '-', in '0'..'9' -> parseInteger()
            else -> fail("invalid JSON value at offset $index")
        }
    }

    private fun parseObject() {
        index++
        skipWhitespace()
        if (consume('}')) return
        val names = mutableSetOf<String>()
        while (true) {
            require(index < source.length && source[index] == '"') {
                "object key must be a string at offset $index"
            }
            val name = parseString()
            require(names.add(name)) { "duplicate JSON member: $name" }
            skipWhitespace()
            require(consume(':')) { "missing ':' at offset $index" }
            skipWhitespace()
            parseValue()
            skipWhitespace()
            if (consume('}')) return
            require(consume(',')) { "missing ',' at offset $index" }
            skipWhitespace()
        }
    }

    private fun parseArray() {
        index++
        skipWhitespace()
        if (consume(']')) return
        while (true) {
            parseValue()
            skipWhitespace()
            if (consume(']')) return
            require(consume(',')) { "missing ',' at offset $index" }
            skipWhitespace()
        }
    }

    private fun parseString(): String {
        require(consume('"'))
        val output = StringBuilder()
        while (index < source.length) {
            when (val character = source[index++]) {
                '"' -> return output.toString().also(::requireNfcAndScalar)
                '\\' -> output.append(parseEscape())
                else -> {
                    require(character.code >= 0x20) { "control character in JSON string" }
                    output.append(character)
                }
            }
        }
        fail("unterminated JSON string")
    }

    private fun parseEscape(): Char = when (
        val character = source.getOrNull(index++) ?: fail("unterminated JSON escape")
    ) {
        '"', '\\', '/' -> character
        'b' -> '\b'
        'f' -> '\u000c'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> {
            require(index + 4 <= source.length) { "short unicode escape" }
            source.substring(index, index + 4).toIntOrNull(16)?.toChar().also { index += 4 }
                ?: fail("invalid unicode escape")
        }
        else -> fail("invalid JSON escape: \\$character")
    }

    private fun parseInteger() {
        val start = index
        consume('-')
        require(index < source.length)
        if (consume('0')) {
            require(index == source.length || source[index] !in '0'..'9') {
                "leading zero in JSON number"
            }
        } else {
            require(source[index] in '1'..'9') { "invalid integer at offset $index" }
            while (index < source.length && source[index] in '0'..'9') index++
        }
        require(
            index == source.length ||
                source[index] != '.' && source[index] != 'e' && source[index] != 'E',
        ) { "manifest numbers must be integers" }
        val value = source.substring(start, index).toLongOrNull()
            ?: fail("integer outside signed 64-bit range")
        require(value in -SAFE_INTEGER..SAFE_INTEGER) { "integer outside I-JSON safe range" }
    }

    private fun literal(value: String) {
        require(source.regionMatches(index, value, 0, value.length)) {
            "invalid literal at offset $index"
        }
        index += value.length
    }

    private fun skipWhitespace() {
        while (index < source.length && source[index] in setOf(' ', '\t', '\n', '\r')) index++
    }

    private fun consume(expected: Char): Boolean =
        index < source.length && source[index] == expected && run {
            index++
            true
        }
}

private fun requireNfcAndScalar(value: String) {
    require(Normalizer.isNormalized(value, Normalizer.Form.NFC)) {
        "all JSON strings must already be NFC"
    }
    var index = 0
    while (index < value.length) {
        val character = value[index]
        when {
            Character.isHighSurrogate(character) -> {
                require(index + 1 < value.length && Character.isLowSurrogate(value[index + 1])) {
                    "unpaired high surrogate"
                }
                index += 2
            }
            Character.isLowSurrogate(character) -> fail("unpaired low surrogate")
            else -> index++
        }
    }
}

private object JcsCanonicalizer {
    fun canonicalize(value: JsonElement): String = buildString { appendValue(value) }

    private fun StringBuilder.appendValue(value: JsonElement) {
        when (value) {
            JsonNull -> append("null")
            is JsonObject -> {
                append('{')
                value.entries.sortedBy(Map.Entry<String, JsonElement>::key)
                    .forEachIndexed { index, (key, child) ->
                        if (index > 0) append(',')
                        appendString(key)
                        append(':')
                        appendValue(child)
                    }
                append('}')
            }
            is JsonArray -> {
                append('[')
                value.forEachIndexed { index, child ->
                    if (index > 0) append(',')
                    appendValue(child)
                }
                append(']')
            }
            is JsonPrimitive -> when {
                value.isString -> appendString(value.content)
                value.booleanOrNull != null -> append(value.content)
                else -> append(value.longOrNull ?: fail("JCS manifest number must be an integer"))
            }
        }
    }

    private fun StringBuilder.appendString(value: String) {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\u000c' -> append("\\f")
                '\r' -> append("\\r")
                else -> if (character.code < 0x20) {
                    append("\\u%04x".format(character.code))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }
}

private fun sha256(input: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(input)

private fun ByteArray.toLowerHex(): String =
    joinToString("") { "%02x".format(it.toInt() and 0xff) }
