package org.lsposed.lsprivilege.buildlogic.pluginpackage

import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.json.JsonMapper
import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.dialect.Dialects
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/** Derives a final package only from this target's current Gradle provider outputs. */
abstract class PackageGlPluginTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceManifestFile: RegularFileProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val schemaFile: RegularFileProperty

    @get:Input abstract val targetPlatform: Property<String>
    @get:Input abstract val targetArchitecture: Property<String>
    @get:Input @get:Optional abstract val targetMinPlatform: Property<Int>
    @get:Input abstract val bindingsJson: Property<String>

    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.NONE)
    abstract val d8JarFile: RegularFileProperty

    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.NONE)
    abstract val javaExecutable: RegularFileProperty

    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val bindingFiles: ConfigurableFileCollection

    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val operationsFile: RegularFileProperty

    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val operationFiles: ConfigurableFileCollection

    @get:OutputDirectory abstract val stagingDirectory: org.gradle.api.file.DirectoryProperty
    @get:OutputFile abstract val archiveFile: RegularFileProperty

    @TaskAction
    fun packagePlugin() {
        val output = archiveFile.get().asFile
        requireBuild(output.name.endsWith(".glplugin.zip")) { "plugin archive must end with .glplugin.zip" }
        val stage = stagingDirectory.get().asFile
        stage.deleteRecursively()
        requireBuild(stage.mkdirs() || stage.isDirectory) { "could not create target staging directory" }
        val temporary = output.resolveSibling(".${output.name}.${name}.part")
        Files.deleteIfExists(temporary.toPath())
        try {
            val sourceBytes = sourceManifestFile.get().asFile.readBytes()
            val sourceText = decodeUtf8Strict(sourceBytes)
            val source = HoconManifestCodec.parseObject(sourceText, "source manifest")
            validateSourceManifest(source)
            val bindings = parseBindings(bindingsJson.get())
            bindings.filter { it.role == "CODE" }.groupBy { it.moduleId }.forEach { (moduleId, roots) ->
                PluginCodeProfile.validate(moduleId, roots.flatMap { it.files }.map(::File))
            }
            val derived = deriveManifest(source, bindings, stage)
            val manifest = derived.manifest
            stageOperationDescriptors(stage)
            val payloadFiles = collectPayloadFiles(stage)
            val declarations = fileTable(payloadFiles, derived.directoryPaths)
            manifest.set<JsonNode>("files", MAPPER.valueToTree(declarations))
            validateSchema(MAPPER.writeValueAsString(manifest))
            val finalManifestBytes = HoconManifestCodec.renderObject(manifest)
            Files.write(stage.resolve(MANIFEST_PATH).toPath(), finalManifestBytes)
            output.parentFile.mkdirs()
            ZipOutputStream(temporary.outputStream()).use { zip ->
                putEntry(zip, MANIFEST_PATH, finalManifestBytes)
                payloadFiles.sortedBy { it.relativeTo(stage).invariantSeparatorsPath }
                    .forEach { putEntry(zip, it.relativeTo(stage).invariantSeparatorsPath, it) }
            }
            verifyProducedArchive(temporary, finalManifestBytes, declarations.associate { it.path to it })
            try {
                Files.move(temporary.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (failure: java.nio.file.AtomicMoveNotSupportedException) {
                throw GradleException("filesystem does not support atomic plugin archive publication", failure)
            }
            logger.lifecycle("GLPLUGIN_V2_PACKAGE=PASS TARGET={} ARCHIVE={}", targetPlatform.get(), output.name)
        } catch (failure: Exception) {
            stage.deleteRecursively()
            throw failure
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    }

    private fun validateSourceManifest(source: JsonNode) {
        val allowedRoot = setOf("format", "plugin", "hostApi", "main", "content")
        requireBuild(source.fieldNames().asSequence().toSet() == allowedRoot) {
            "source manifest must contain only stable plugin/module semantics; expected $allowedRoot"
        }
        val main = source.path("main")
        val content = source.path("content")
        requireBuild(main.isObject && content.isArray) {
            "source manifest must contain main object and content array before package derivation"
        }
        val sourceModules = listOf(main) + content.toList()
        val moduleIds = sourceModules.map { module ->
            module.path("id").textValue()?.takeIf(String::isNotBlank)
                ?: fail("source module id must be a non-empty string")
        }
        requireBuild(moduleIds.size == moduleIds.toSet().size) {
            "source module ids must be globally unique across main and content modules"
        }
        val modules = sourceModules.map { it as ObjectNode }
        modules.forEach { module ->
            requireBuild(module.has("loading") && module.has("dependencies")) {
                "source module must declare loading and dependencies"
            }
            val allowedModule = setOf(
                "id", "loading", "dependencies", "extensionPoints", "extensions", "resources", "i18n", "settings",
            )
            requireBuild(module.fieldNames().asSequence().all { it in allowedModule }) {
                "source module contains non-authoring or unknown fields"
            }
            requireBuild(!module.has("target") && !module.has("codeRoots") && !module.has("nativeLibraries")) {
                "source manifest cannot declare target or derived code/native paths"
            }
            val resources = module.path("resources")
            if (resources.isArray) resources.forEach { resource ->
                requireBuild(resource.fieldNames().asSequence().toSet().all { it == "id" || it == "mediaType" }) {
                    "source resources declare semantic id/mediaType only; paths are derived"
                }
            }
            val i18n = module.path("i18n")
            if (i18n.isArray) i18n.forEach { locale ->
                requireBuild(
                    locale.fieldNames().asSequence().toSet().let { fields ->
                        fields == setOf("namespace", "locale") || fields == setOf("namespace", "locale", "default")
                    },
                ) {
                    "source i18n declares namespace/locale and optional default only; paths are derived"
                }
            }
            requireBuild(!module.has("nativeLibraries")) { "native logicalName belongs to the Gradle artifact binding" }
        }
    }

    private fun deriveManifest(source: JsonNode, bindings: List<Binding>, stage: File): DerivedManifest {
        val result = source.deepCopy<ObjectNode>()
        result.put("apiVersion", 2)
        val target = result.putObject("target")
        target.put("platform", targetPlatform.get())
        target.put("architecture", targetArchitecture.get())
        targetMinPlatform.orNull?.let { target.put("minimumPlatformVersion", it) }
        val moduleNodes = modules(result).associateBy { it.path("id").textValue() }
        val operationData = operationsFile.orNull?.asFile?.let { file ->
            requireBuild(file.isFile) { "generated operation facts are missing: ${file.name}" }
            parseStrictJson(decodeUtf8Strict(file.readBytes()))
        }
        operationData?.let { generated ->
            generated.path("modules").forEach { generatedModule ->
                val moduleId = generatedModule.path("moduleId").textValue()
                val module = moduleNodes[moduleId] ?: fail("generated operation module is not declared in source manifest: $moduleId")
                val extensions = module.path("extensions") as? com.fasterxml.jackson.databind.node.ArrayNode
                    ?: fail("module $moduleId must declare extensions[]")
                generatedModule.path("extensions").forEach { extension -> extensions.add(extension) }
            }
        }
        val seenDestinations = linkedSetOf<String>()
        val bindingSemanticKeys = linkedSetOf<String>()
        val directoryPaths = linkedSetOf<String>()
        bindings.forEach { binding ->
            val module = moduleNodes[binding.moduleId] ?: fail("artifact binding references undeclared module ${binding.moduleId}")
            requireBuild(binding.files.isNotEmpty()) { "artifact binding has no provider outputs: ${binding.moduleId}/${binding.role}" }
            val directory = binding.files.singleOrNull()?.let(::File)?.takeIf(File::isDirectory)
            if (directory != null) {
                requireBuild(binding.role == "RESOURCE" || binding.role == "DATA") {
                    "only RESOURCE or DATA artifact bindings may use a directory provider"
                }
                requireBuild(!Files.isSymbolicLink(directory.toPath())) {
                    "artifact provider output is a symbolic-link directory: ${directory.name}"
                }
                val id = required(binding.resourceId, "resourceId")
                val prefix = if (binding.role == "RESOURCE") "resources" else "data"
                val relative = "$prefix/${binding.moduleId}/$id"
                validatePackagePath(relative)
                requireBuild(seenDestinations.add(relative)) {
                    "two artifact bindings produce the same path: $relative"
                }
                copyDirectoryProvider(directory, stage.resolve(relative))
                val declaration = module.path("resources").firstOrNull { it.path("id").textValue() == id }
                    ?: fail("resource artifact binding has no source semantic declaration: ${binding.moduleId}/$id")
                requireBuild(bindingSemanticKeys.add("resource:${binding.moduleId}:$id")) {
                    "resource has multiple providers: $id"
                }
                (declaration as ObjectNode).put("path", relative)
                declaration.path("mediaType").textValue()?.let { (declaration as ObjectNode).put("mediaType", it) }
                directoryPaths += relative
                return@forEach
            }
            binding.files.map(::File).sortedBy(File::getName).forEach { input ->
                requireBuild(input.isFile && !Files.isSymbolicLink(input.toPath())) { "artifact provider output is not a regular file: ${input.name}" }
                val relative = when (binding.role) {
                    "CODE" -> "modules/${binding.moduleId}/code/${input.name}"
                    "NATIVE" -> "native/${required(binding.logicalName, "logicalName")}/${input.name}"
                    "RESOURCE" -> "resources/${binding.moduleId}/${required(binding.resourceId, "resourceId")}/${input.name}"
                    "DATA" -> "data/${binding.moduleId}/${required(binding.resourceId, "resourceId")}/${input.name}"
                    "I18N" -> "i18n/${binding.moduleId}/${required(binding.i18nNamespace, "i18nNamespace")}/${required(binding.i18nLocale, "i18nLocale")}.json"
                    else -> fail("unknown artifact role ${binding.role}")
                }
                validatePackagePath(relative)
                requireBuild(seenDestinations.add(relative)) { "two artifact bindings produce the same path: $relative" }
                val destination = stage.resolve(relative)
                destination.parentFile.mkdirs()
                if (binding.role == "CODE" && targetPlatform.get() == "ANDROID") {
                    dexAndroidCodeRoot(input, destination, stage)
                } else {
                    Files.copy(input.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                when (binding.role) {
                    "CODE" -> (module.get("codeRoots") as? com.fasterxml.jackson.databind.node.ArrayNode
                        ?: module.putArray("codeRoots")).add(relative)
                    "NATIVE" -> {
                        val logicalName = required(binding.logicalName, "logicalName")
                        val facts = inspectElf(destination)
                        validateElfTarget(facts)
                        val libraries = module.get("nativeLibraries") as? com.fasterxml.jackson.databind.node.ArrayNode
                            ?: module.putArray("nativeLibraries")
                        libraries.addObject().apply {
                            put("logicalName", logicalName)
                            put("path", relative)
                            put("platform", targetPlatform.get())
                            put("architecture", targetArchitecture.get())
                            put("elfClass", facts.elfClass)
                            put("elfMachine", facts.machine)
                        }
                        requireBuild(bindingSemanticKeys.add("native:$logicalName")) { "duplicate native logicalName: $logicalName" }
                    }
                    "RESOURCE", "DATA" -> {
                        val id = required(binding.resourceId, "resourceId")
                        val declaration = module.path("resources").firstOrNull { it.path("id").textValue() == id }
                            ?: fail("resource artifact binding has no source semantic declaration: ${binding.moduleId}/$id")
                        val resources = module.get("resources") as? com.fasterxml.jackson.databind.node.ArrayNode
                            ?: module.putArray("resources")
                        val item = resources.first { it.path("id").textValue() == id } as ObjectNode
                        requireBuild(bindingSemanticKeys.add("resource:${binding.moduleId}:$id")) { "resource has multiple providers: $id" }
                        item.put("path", relative)
                        declaration.path("mediaType").textValue()?.let { item.put("mediaType", it) }
                    }
                    "I18N" -> {
                        val namespace = required(binding.i18nNamespace, "i18nNamespace")
                        val locale = required(binding.i18nLocale, "i18nLocale")
                        val i18n = module.get("i18n") as? com.fasterxml.jackson.databind.node.ArrayNode
                            ?: module.putArray("i18n")
                        val declaration = i18n.firstOrNull {
                            it.path("namespace").textValue() == namespace && it.path("locale").textValue() == locale
                        } ?: fail("i18n artifact binding has no source declaration: $namespace/$locale")
                        requireBuild(bindingSemanticKeys.add("i18n:${binding.moduleId}:$namespace:$locale")) { "i18n entry has multiple providers" }
                        (declaration as ObjectNode).put("path", relative)
                    }
                }
            }
        }
        modules(result).forEach { module ->
            val moduleId = module.path("id").textValue()
            module.path("resources").forEach { resource ->
                requireBuild(resource.has("path")) { "resource has no provider binding: $moduleId/${resource.path("id").asText()}" }
            }
            module.path("i18n").forEach { locale ->
                requireBuild(locale.has("path")) { "i18n entry has no provider binding: $moduleId" }
            }
            if (!module.has("codeRoots")) module.set<JsonNode>("codeRoots", MAPPER.createArrayNode())
            if (!module.has("nativeLibraries")) module.set<JsonNode>("nativeLibraries", MAPPER.createArrayNode())
        }
        result.putArray("files")
        return DerivedManifest(result, directoryPaths)
    }

    private fun copyDirectoryProvider(source: File, destination: File) {
        val sourceRoot = source.toPath().toAbsolutePath().normalize()
        val files = Files.walk(sourceRoot).use { paths ->
            paths.peek { path ->
                requireBuild(!Files.isSymbolicLink(path)) {
                    "directory artifact provider contains a symbolic link: ${sourceRoot.relativize(path)}"
                }
            }.filter { it != sourceRoot }
                .peek { path ->
                    requireBuild(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        "directory artifact provider contains a non-file entry: ${sourceRoot.relativize(path)}"
                    }
                }
                .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .sorted()
                .toList()
        }
        requireBuild(files.isNotEmpty()) { "directory artifact provider is empty: ${source.name}" }
        files.forEach { input ->
            val child = sourceRoot.relativize(input).joinToString("/")
            validatePackagePath(child)
            val output = destination.resolve(child)
            output.parentFile.mkdirs()
            Files.copy(input, output.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun dexAndroidCodeRoot(input: File, destination: File, stage: File) {
        val d8 = d8JarFile.orNull?.asFile?.takeIf(File::isFile)
            ?: throw GradleException(
                "Android CODE packaging needs Android SDK Build Tools with lib/d8.jar; set ANDROID_HOME, " +
                    "ANDROID_SDK_ROOT, or sdk.dir in local.properties",
            )
        val java = javaExecutable.orNull?.asFile?.takeIf(File::isFile)
            ?: throw GradleException("Android CODE packaging needs the current Java executable")
        requireBuild(input.extension.equals("jar", ignoreCase = true)) {
            "Android CODE artifact must be a JAR so it can be converted to DEX: ${input.name}"
        }
        val sourceResources = linkedMapOf<String, ByteArray>()
        var classCount = 0
        try {
            ZipFile(input).use { source ->
                source.entries().asSequence().filterNot(ZipEntry::isDirectory).forEach { entry ->
                    when {
                        entry.name.endsWith(".class") -> classCount++
                        entry.name == "classes.dex" || entry.name.matches(Regex("classes[0-9]+\\.dex")) -> Unit
                        entry.name.equals("META-INF/MANIFEST.MF", ignoreCase = true) -> Unit
                        isJarSignature(entry.name) -> Unit
                        else -> sourceResources[entry.name] = source.getInputStream(entry).use { it.readBytes() }
                    }
                }
            }
        } catch (failure: Exception) {
            throw GradleException("Android CODE artifact is not a readable JAR: ${input.name}", failure)
        }
        requireBuild(classCount > 0) { "Android CODE artifact contains no .class files: ${input.name}" }

        val d8Output = Files.createTempDirectory(stage.toPath(), "d8-").toFile()
        try {
            val stdout = ByteArrayOutputStream()
            val stderr = ByteArrayOutputStream()
            val result = execOperations.exec {
                commandLine(
                    java.absolutePath,
                    "-cp",
                    d8.absolutePath,
                    "com.android.tools.r8.D8",
                    "--min-api",
                    targetMinPlatform.orNull?.toString() ?: "1",
                    "--output",
                    d8Output.absolutePath,
                    input.absolutePath,
                )
                standardOutput = stdout
                errorOutput = stderr
                isIgnoreExitValue = true
            }
            if (result.exitValue != 0) {
                throw GradleException(
                    "D8 failed for Android CODE artifact ${input.name}:\n${stderr.toString(Charsets.UTF_8)}\n${stdout.toString(Charsets.UTF_8)}",
                )
            }
            val dexFiles = d8Output.listFiles().orEmpty()
                .filter { it.isFile && it.name.matches(Regex("classes([2-9]|[1-9][0-9]+)?\\.dex")) }
                .sortedBy { file ->
                    if (file.name == "classes.dex") 1 else file.name.removePrefix("classes").removeSuffix(".dex").toInt()
                }
            requireBuild(dexFiles.any { it.name == "classes.dex" }) { "D8 produced no classes.dex for ${input.name}" }
            ZipOutputStream(destination.outputStream()).use { output ->
                (dexFiles.map { it.name to it } + sourceResources.map { it.key to it.value })
                    .sortedBy { it.first }
                    .forEach { (name, content) ->
                        val entry = ZipEntry(name)
                        output.putNextEntry(entry)
                        when (content) {
                            is File -> content.inputStream().use { it.copyTo(output) }
                            is ByteArray -> output.write(content)
                        }
                        output.closeEntry()
                    }
            }
        } finally {
            d8Output.deleteRecursively()
        }
    }

    private fun isJarSignature(path: String): Boolean {
        val normalized = path.uppercase()
        if (!normalized.startsWith("META-INF/")) return false
        val fileName = normalized.substringAfterLast('/')
        return fileName.endsWith(".SF") || fileName.endsWith(".RSA") ||
            fileName.endsWith(".DSA") || fileName.endsWith(".EC")
    }

    private fun parseBindings(json: String): List<Binding> = try {
        val root = MAPPER.readTree(json) ?: fail("artifact bindings must contain one JSON array")
        requireBuild(root.isArray) { "artifact bindings must be a JSON array" }
        root.map { item ->
            requireBuild(item.isObject) { "artifact binding must be an object" }
            Binding(
                moduleId = item.path("moduleId").textValue() ?: fail("artifact binding moduleId must be a string"),
                role = item.path("role").textValue() ?: fail("artifact binding role must be a string"),
                logicalName = item.path("logicalName").takeIf(JsonNode::isTextual)?.textValue(),
                resourceId = item.path("resourceId").takeIf(JsonNode::isTextual)?.textValue(),
                i18nNamespace = item.path("i18nNamespace").takeIf(JsonNode::isTextual)?.textValue(),
                i18nLocale = item.path("i18nLocale").takeIf(JsonNode::isTextual)?.textValue(),
                files = item.path("files").map { node -> node.textValue() ?: fail("artifact provider path must be a string") },
            )
        }
    } catch (failure: GradleException) {
        throw failure
    } catch (failure: Exception) {
        fail("artifact bindings are invalid: ${failure.message}", failure)
    }

    private fun fileTable(files: List<File>, directoryPaths: Set<String>): List<FileDeclaration> {
        val declarations = files.mapNotNull { file ->
            val path = file.relativeTo(stagingDirectory.get().asFile).invariantSeparatorsPath
            if (directoryPaths.any { path.startsWith("$it/") }) null
            else FileDeclaration(path, usageFor(path), "file", digest(file))
        }.toMutableList()
        directoryPaths.sorted().forEach { path ->
            declarations += FileDeclaration(path, usageFor(path), "directory", null)
        }
        return declarations
    }

    private fun usageFor(path: String): String = when {
        path.startsWith("modules/") && "/code/" in path -> "code"
        path.startsWith("native/") -> "native-search"
        path.startsWith("resources/") -> "resource"
        path.startsWith("data/") -> "data"
        path.startsWith("i18n/") -> "i18n"
        path.startsWith("META-INF/lsprivilege/operation-descriptors/") -> "module-registration"
        else -> fail("cannot derive files[].usage for staged payload: $path")
    }

    private fun stageOperationDescriptors(stage: File) {
        val descriptors = operationFiles.asFileTree.matching {
            include("**/META-INF/lsprivilege/operation-descriptors/*.json")
        }.files
        val names = linkedSetOf<String>()
        descriptors.sortedBy(File::getName).forEach { source ->
            requireBuild(source.isFile && !Files.isSymbolicLink(source.toPath())) {
                "generated operation descriptor is not a regular file: ${source.name}"
            }
            requireBuild(names.add(source.name)) { "duplicate generated operation descriptor: ${source.name}" }
            val relative = "META-INF/lsprivilege/operation-descriptors/${source.name}"
            val destination = stage.resolve(relative)
            destination.parentFile.mkdirs()
            Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun validateSchema(json: String) {
        val schema = SchemaRegistry.withDialect(Dialects.getDraft202012())
            .getSchema(schemaFile.get().asFile.readText(Charsets.UTF_8), InputFormat.JSON)
        val errors = schema.validate(json, InputFormat.JSON)
        requireBuild(errors.isEmpty()) { "final manifest does not match format-2 schema: ${errors.joinToString("; ")}" }
    }

    private fun collectPayloadFiles(root: File): List<File> {
        val canonical = root.canonicalFile.toPath()
        return root.walkTopDown().onEnter { directory ->
            requireBuild(!Files.isSymbolicLink(directory.toPath())) { "staging contains a symbolic link" }
            true
        }.filter { it.isFile }.onEach { file ->
            requireBuild(!Files.isSymbolicLink(file.toPath()) && file.canonicalFile.toPath().startsWith(canonical)) {
                "staged entry is unsafe: ${file.name}"
            }
            validatePackagePath(file.relativeTo(root).invariantSeparatorsPath)
        }.toList()
    }

    private fun modules(node: JsonNode): List<ObjectNode> = buildList {
        node.path("main").takeIf(JsonNode::isObject)?.let { add(it as ObjectNode) }
        node.path("content").takeIf(JsonNode::isArray)?.forEach { if (it.isObject) add(it as ObjectNode) }
    }

    private fun inspectElf(file: File): ElfFacts {
        val bytes = file.inputStream().use { it.readNBytes(20) }
        requireBuild(bytes.size == 20 && bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()) { "native provider output is not ELF: ${file.name}" }
        val elfClass = when (bytes[4].toInt()) { 1 -> 32; 2 -> 64; else -> fail("invalid ELF class: ${file.name}") }
        val littleEndian = bytes[5].toInt() == 1
        requireBuild(littleEndian || bytes[5].toInt() == 2) { "invalid ELF byte order: ${file.name}" }
        val a = bytes[18].toInt() and 0xff
        val b = bytes[19].toInt() and 0xff
        return ElfFacts(elfClass, if (littleEndian) a or (b shl 8) else (a shl 8) or b)
    }

    private fun parseStrictJson(json: String): JsonNode = try {
        MAPPER.readTree(json) ?: fail("generated operation facts must contain one JSON object")
    } catch (failure: Exception) {
        fail("generated operation facts are not strict JSON: ${failure.message}", failure)
    }.also { requireBuild(it.isObject) { "generated operation facts must be a JSON object" } }

    private fun validateElfTarget(facts: ElfFacts) {
        val expected = when (targetArchitecture.get()) { "ARM64" -> 64 to 183; "ARMV7" -> 32 to 40; "X86" -> 32 to 3; "X86_64" -> 64 to 62; else -> fail("native output requires a concrete architecture") }
        requireBuild(facts.elfClass == expected.first && facts.machine == expected.second) {
            "ELF facts do not match ${targetPlatform.get()}/${targetArchitecture.get()}: ${facts.elfClass}/${facts.machine}"
        }
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (failure: Exception) { fail("manifest must be valid UTF-8", failure) }

    private fun verifyProducedArchive(archive: File, manifestBytes: ByteArray, declarations: Map<String, FileDeclaration>) {
        ZipFile(archive).use { zip ->
            val entries = zip.entries().asSequence().filterNot(ZipEntry::isDirectory).toList()
            val actual = entries.map(ZipEntry::getName).filterNot { it == MANIFEST_PATH }.toSet()
            val declaredFiles = declarations.values.filter { it.kind == "file" }.associateBy(FileDeclaration::path)
            val declaredDirectories = declarations.values.filter { it.kind == "directory" }
            val missingFiles = declaredFiles.keys - actual
            val missingDirectories = declaredDirectories.filterNot { directory ->
                actual.any { it.startsWith("${directory.path}/") }
            }.mapTo(linkedSetOf(), FileDeclaration::path)
            val extra = actual.filterNot { path ->
                path in declaredFiles || declaredDirectories.any { path.startsWith("${it.path}/") }
            }.toSet()
            requireBuild(MANIFEST_PATH in entries.map(ZipEntry::getName) && missingFiles.isEmpty() && missingDirectories.isEmpty() && extra.isEmpty()) {
                "produced ZIP entries differ from files[]: missingFiles=$missingFiles, missingDirectories=$missingDirectories, extra=$extra"
            }
            requireBuild(zip.getInputStream(zip.getEntry(MANIFEST_PATH)).use { it.readBytes() }.contentEquals(manifestBytes)) {
                "produced ZIP manifest differs from validated bytes"
            }
            declaredFiles.values.forEach { declaration ->
                val entry = requireNotNull(zip.getEntry(declaration.path))
                requireBuild(digest(zip.getInputStream(entry)) == declaration.sha256) { "ZIP SHA-256 mismatch: ${declaration.path}" }
            }
        }
    }

    private fun digest(file: File): String = file.inputStream().use(::digest)
    private fun digest(input: java.io.InputStream): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        while (true) { val count = input.read(buffer); if (count < 0) break; if (count > 0) sha.update(buffer, 0, count) }
        return sha.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
    private fun validatePackagePath(path: String) {
        requireBuild(path.isNotEmpty() && !path.startsWith('/') && '\\' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
            "unsafe package path: $path"
        }
    }
    private fun putEntry(zip: ZipOutputStream, path: String, file: File) {
        zip.putNextEntry(ZipEntry(path)); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
    }
    private fun putEntry(zip: ZipOutputStream, path: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
    }
    private fun required(value: String?, field: String): String = value?.takeIf(String::isNotBlank) ?: fail("artifact binding requires $field")
    private fun requireBuild(condition: Boolean, message: () -> String) { if (!condition) fail(message()) }
    private fun fail(message: String, cause: Throwable? = null): Nothing = throw GradleException(message, cause)

    private data class Binding(
        val moduleId: String,
        val role: String,
        val logicalName: String?,
        val resourceId: String?,
        val i18nNamespace: String?,
        val i18nLocale: String?,
        val files: List<String>,
    )
    private data class DerivedManifest(val manifest: ObjectNode, val directoryPaths: Set<String>)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private data class FileDeclaration(val path: String, val usage: String, val kind: String, val sha256: String?)
    private data class ElfFacts(val elfClass: Int, val machine: Int)
    private companion object {
        const val MANIFEST_PATH = "plugin.conf"
        val MAPPER = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()
    }
}
