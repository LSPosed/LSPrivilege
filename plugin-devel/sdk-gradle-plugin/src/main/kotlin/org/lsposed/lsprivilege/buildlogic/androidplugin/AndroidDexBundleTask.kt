package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.api.provider.ListProperty

private data class PluginModuleInput(
    val id: String,
    val codeRoots: List<String>,
    val codeRootsExplicit: Boolean,
    val contentIds: Set<String>,
    val nativePaths: Set<String>,
)

private data class SelectedAndroidCodeRoot(val moduleId: String, val root: AndroidCodeRoot)

abstract class AndroidDexBundleTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val jvmBundle: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val d8Jar: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val androidJar: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val javaExecutable: RegularFileProperty
    @get:Classpath abstract val libraries: ConfigurableFileCollection
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    @get:Input abstract val dataJson: Property<String>
    @get:Input abstract val modulesJson: Property<String>
    @get:Input abstract val releaseJson: Property<String>
    @get:Input abstract val pluginDependencyCandidatesJson: Property<String>
    @get:Input abstract val hostApiJson: Property<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val resolvedCompileArtifacts: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val androidPluginArtifacts: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val hostPluginApiArtifacts: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val hostPluginUiApiArtifacts: ConfigurableFileCollection
    @get:Nested abstract val nativeInputs: ListProperty<NativeLibraryInput>
    @get:Input abstract val targetPlatform: Property<String>
    @get:Input abstract val minimumJava: Property<Int>
    @get:Input abstract val compileSdk: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val nativeInspector: RegularFileProperty
    @get:Input abstract val nativePlatformLibraries: MapProperty<String, List<String>>
    @get:OutputFile abstract val androidBundle: RegularFileProperty

    init {
        nativeInputs.convention(emptyList())
        targetPlatform.convention("android")
        minimumJava.convention(21)
        compileSdk.convention("")
        minSdk.convention(1)
        nativePlatformLibraries.convention(emptyMap())
    }

    @TaskAction fun convert() {
        val output = androidBundle.get().asFile
        Files.deleteIfExists(output.toPath())
        val work = temporaryDir.resolve("roots")
        check(!work.exists() || work.deleteRecursively()) { "Cannot clear previous D8 roots: $work" }
        check(work.mkdirs()) { "Cannot create D8 roots: $work" }
        fun digest(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val entries = readAndroidArchive(jvmBundle.get().asFile.readBytes())
        val nativeOwners = linkedMapOf<String, String>()
        nativeInputs.get().forEach { input ->
            val missing = input.files.files.filterNot(File::exists)
            require(missing.isEmpty()) { "Native producer output is missing: $missing" }
            val files = input.files.asFileTree.files.filter { it.isFile && NativeLibraryInput.isLibrary(it.name) }
            require(files.isNotEmpty()) { "Native producer has no dynamic library output for ${input.directory.get()}: ${input.files.files}" }
            files.sortedBy { it.absolutePath }.forEach { file ->
                val path = "${input.directory.get()}/${file.name}"
                require(path !in entries) { "Native library has multiple package sources: $path" }
                entries[path] = file.readBytes()
                nativeOwners[path] = input.module.get()
            }
        }
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val moduleInputs = mapper.readTree(modulesJson.get()).map { node ->
            PluginModuleInput(
                id = node.path("id").asText(),
                codeRoots = node.path("codeRoots").map { canonicalAndroidCodeRoot(it.asText()) },
                codeRootsExplicit = node.path("codeRootsExplicit").asBoolean(false),
                contentIds = node.path("contentIds").map { it.asText() }.toSet(),
                nativePaths = node.path("nativePaths").map { it.asText() }.toSet(),
            )
        }
        require(moduleInputs.isNotEmpty() && moduleInputs.first().id == "main") {
            "Unified plugin.conf requires the producer main module first"
        }
        require(moduleInputs.map { it.id }.distinct().size == moduleInputs.size && moduleInputs.all {
            it.id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*"))
        }) { "Module ids must be stable, valid and unique" }
        val declaredRootOwners = linkedMapOf<String, String>()
        moduleInputs.forEach { module ->
            module.codeRoots.forEach { root ->
                val normalized = canonicalAndroidCodeRoot(root)
                val previous = declaredRootOwners.putIfAbsent(normalized, module.id)
                require(previous == null || previous == module.id) {
                    "Code root '$normalized' is assigned to both module $previous and ${module.id}"
                }
                require(previous == null) { "Code root '$normalized' is repeated in module ${module.id}" }
            }
        }
        val nativeFacts = if (targetPlatform.get() == "android") AndroidNativeProjection.inspect(
            entries,
            nativeInspector.orNull?.asFile,
            nativePlatformLibraries.get(),
            exec,
            temporaryDir,
        ) else mapper.createObjectNode().also { facts ->
            val native = facts.putArray("libraries")
            entries.filterKeys { path ->
                path.startsWith("native/") && NativeLibraryInput.isLibrary(path.substringAfterLast('/'))
            }.toSortedMap().forEach { (path, bytes) ->
                require(path.split('/').size == 3) { "Native JVM resource must use native/<JNA resource prefix>/<file>: $path" }
                native.addObject().put("path", path).put("abi", path.split('/')[1])
                    .put("sha256", digest(bytes))
            }
        }
        val secondaryRoots = moduleInputs.drop(1).flatMap { it.codeRoots }.toSet()
        val effectiveModuleRoots = linkedMapOf<String, List<String>>()
        moduleInputs.forEach { module ->
            val roots = if (module.id == "main" && !module.codeRootsExplicit) {
                defaultAndroidCodeRoots(entries, secondaryRoots)
            } else module.codeRoots
            effectiveModuleRoots[module.id] = roots.map(::canonicalAndroidCodeRoot)
        }
        val selectedRoots = moduleInputs.flatMap { module ->
            effectiveModuleRoots.getValue(module.id).flatMap { path ->
                androidCodeRoots(entries, listOf(path)).map { root -> SelectedAndroidCodeRoot(module.id, root) }
            }
        }
        val rootClassCandidates = linkedMapOf<String, MutableList<Pair<SelectedAndroidCodeRoot, String>>>()
        selectedRoots.forEach { selected ->
            selected.root.classes.forEach { (logicalPath, bytes) ->
                val internalName = org.objectweb.asm.ClassReader(bytes).className
                val physicalPath = selected.root.prefix?.let { it + logicalPath } ?: "${selected.root.path}!/$logicalPath"
                rootClassCandidates.getOrPut(internalName) { arrayListOf() } += selected to physicalPath
            }
        }
        val rootClassOwners = linkedMapOf<SelectedAndroidCodeRoot, MutableSet<String>>()
        val classModuleOwners = linkedMapOf<String, String>()
        rootClassCandidates.forEach { (className, candidates) ->
            val physical = candidates.map { it.second }.distinct()
            require(physical.size == 1) { "Duplicate class across Android code roots: $className (${physical.joinToString()})" }
            val selected = candidates.maxBy { it.first.root.path.trimEnd('/').length }.first
            rootClassOwners.getOrPut(selected) { linkedSetOf() } += className
            classModuleOwners[className] = selected.moduleId
        }
        val originalRoots = selectedRoots.map { selected ->
            val selectedClasses = selected.root.classes.filterValues { bytes ->
                org.objectweb.asm.ClassReader(bytes).className in rootClassOwners[selected].orEmpty()
            }.toMap(LinkedHashMap())
            SelectedAndroidCodeRoot(selected.moduleId, AndroidCodeRoot(
                selected.root.path,
                selected.root.prefix,
                selected.root.entries,
                selectedClasses,
            ))
        }

        val apiPath = "META-INF/lsprivilege/api.jar"
        val declarations = entries["META-INF/lsprivilege/declarations.json"]?.let(mapper::readTree)
            ?: mapper.createObjectNode().put("schemaVersion", 1).apply { putArray("declarations") }
        val data = mapper.readTree(dataJson.get())
        AndroidDataDeclaration.merge(declarations as com.fasterxml.jackson.databind.node.ObjectNode, data)
        val content = entries["META-INF/lsprivilege/content.json"]?.let(mapper::readTree)
            ?: mapper.createObjectNode().put("schemaVersion", 1).apply {
                putArray("files")
                putArray("localization")
            }
        fun contentPath(value: String): String {
            require(value.isNotEmpty() && !value.startsWith('/') && '\\' !in value &&
                value.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Invalid content path: $value" }
            return value
        }
        content.path("files").forEach { item ->
            val path = contentPath(item.path("path").asText())
            require(when (item.path("kind").asText()) {
                "file" -> entries[path] != null
                "directory" -> entries.keys.any { it.startsWith("$path/") }
                else -> false
            }) { "Declared content is absent from final bundle: $path" }
        }
        content.path("localization").forEach { item ->
            val path = contentPath(item.path("path").asText())
            require(entries[path] != null) { "Missing localization content: $path" }
        }
        val contentRecords = (content.path("files").map { it to it.path("id").asText() } +
            content.path("localization").map { it to "" })
        val requestedContentIds = moduleInputs.flatMap { module -> module.contentIds.map { module.id to it } }
        requestedContentIds.forEach { (moduleId, requested) ->
            val matches = contentRecords.filter { (item, id) -> id == requested || item.path("path").asText() == requested }
            require(matches.size == 1) {
                "Module $moduleId content reference '$requested' must match exactly one declared content item; found ${matches.size}"
            }
        }
        val contentOwnerById = linkedMapOf<String, String>()
        val contentOwnerByPath = linkedMapOf<String, String>()
        contentRecords.forEach { (item, id) ->
            val path = item.path("path").asText()
            val owners = moduleInputs.filter { module -> id in module.contentIds || path in module.contentIds }
            require(owners.size <= 1) { "Content '$path' is assigned to multiple modules: ${owners.map { it.id }}" }
            val owner = owners.singleOrNull()?.id ?: "main"
            (item as com.fasterxml.jackson.databind.node.ObjectNode).put("moduleId", owner)
            if (id.isNotEmpty()) contentOwnerById[id] = owner
            contentOwnerByPath[path] = owner
        }
        val contentFiles = content.path("files")
        (data.path("artifacts").toList() + data.path("resources").toList()).forEach { artifact ->
            val resource = contentFiles?.singleOrNull { it.path("id").asText() == artifact.path("resource").asText() }
            require(resource != null && resource.path("kind").asText() == "file" &&
                entries.containsKey(resource.path("path").asText())) {
                "Packaged data must reference one declared file in the same bundle: $artifact"
            }
        }
        listOf("artifacts", "resources").forEach { key ->
            data.path(key).forEach { item ->
                val owner = contentOwnerById[item.path("resource").asText()] ?: "main"
                (item as com.fasterxml.jackson.databind.node.ObjectNode).put("moduleId", owner)
            }
        }
        val nativeLibraries = nativeFacts?.path("libraries")
        require(nativeOwners.values.all { owner -> moduleInputs.any { it.id == owner } }) { "Native producer references an undeclared module: ${nativeOwners.values}" }
        require(nativeOwners.keys.all { path -> nativeLibraries?.any { it.path("path").asText() == path } == true }) {
            "Native producer output is not a supported library for ${targetPlatform.get()}"
        }
        val nativeClaims = moduleInputs.flatMap { module -> module.nativePaths.map { it to module.id } }
            .groupBy({ it.first }, { it.second })
        nativeClaims.forEach { (path, owners) ->
            require(owners.size == 1) { "Native path '$path' is assigned to multiple modules: $owners" }
            require(nativeLibraries?.any { it.path("path").asText() == path } == true) {
                "Module ${owners.single()} native path '$path' is absent from the produced bundle"
            }
        }
        nativeLibraries?.forEach { library ->
            val path = library.path("path").asText()
            val declared = nativeClaims[path]?.singleOrNull()
            val producer = nativeOwners[path]
            require(declared == null || producer == null || declared == producer) { "Conflicting native module ownership for $path" }
            val owner = producer ?: declared ?: "main"
            (library as com.fasterxml.jackson.databind.node.ObjectNode).put("moduleId", owner)
        }
        var apiClasses: Map<String, ByteArray> = emptyMap()
        var apiModuleOwners: Map<String, String> = emptyMap()
        run {
            val owners = linkedMapOf<String, SelectedAndroidCodeRoot>()
            val classes = linkedMapOf<String, ByteArray>()
            originalRoots.forEach { selected -> selected.root.classes.forEach { (name, bytes) ->
                val internalName = org.objectweb.asm.ClassReader(bytes).className
                require(owners.put("$internalName.class", selected) == null) { "Duplicate class across Android code roots: $internalName" }
                classes["$internalName.class"] = bytes
            } }
            val projection = OperationClassProjection.project(classes, declarations.path("declarations"))
            originalRoots.forEach { selected ->
                val root = selected.root
                val implementation = projection.implementation.filterKeys { name ->
                    owners.getValue(projection.implementationOrigins.getValue(name)) === selected
                }
                if (root.prefix == null) {
                    val converted = LinkedHashMap(root.entries)
                    root.classes.keys.forEach(converted::remove)
                    converted.putAll(implementation)
                    entries[root.path] = writeAndroidArchive(converted)
                } else {
                    root.classes.keys.forEach { entries.remove(root.prefix + it) }
                    implementation.forEach { (name, bytes) -> entries[root.prefix + name] = bytes }
                }
            }
            apiClasses = projection.api
            apiModuleOwners = apiClasses.keys.associateWith { className ->
                classModuleOwners[className.removeSuffix(".class")]
                    ?: error("Projected API class has no exact code-root module: $className")
            }
            declarations.path("declarations").forEach { declaration ->
                val publication = declaration.path("publication")
                val original = publication.path("declaredProductType").asText().replace('.', '/')
                if ("${original}__Implementation.class" in projection.implementation) {
                    (publication as com.fasterxml.jackson.databind.node.ObjectNode)
                        .put("declaredProductType", original.replace('/', '.') + "__Implementation")
                }
            }
            declarations.path("declarations").forEach { declaration ->
                val publication = declaration.path("publication")
                val source = publication.path("source").asText().replace('.', '/')
                val type = declaration.path("type").asText().replace('.', '/')
                val moduleId = classModuleOwners[source] ?: classModuleOwners[type] ?: "main"
                (declaration as com.fasterxml.jackson.databind.node.ObjectNode).put("moduleId", moduleId)
            }
            entries["META-INF/lsprivilege/declarations.json"] = mapper.writeValueAsBytes(declarations)
        }
        entries["META-INF/lsprivilege/declarations.json"] = mapper.writeValueAsBytes(declarations)
        val apiRoot = apiClasses.takeIf { it.isNotEmpty() }?.let { AndroidCodeRoot(apiPath, null, LinkedHashMap(it.toSortedMap())) }
        val finalSelections = moduleInputs.flatMap { module ->
            effectiveModuleRoots.getValue(module.id).flatMap { path ->
                androidCodeRoots(entries, listOf(path)).map { SelectedAndroidCodeRoot(module.id, it) }
            }
        }
        val finalCandidates = linkedMapOf<String, MutableList<Pair<SelectedAndroidCodeRoot, String>>>()
        finalSelections.forEach { selected ->
            selected.root.classes.forEach { (logicalPath, bytes) ->
                val internalName = org.objectweb.asm.ClassReader(bytes).className
                val physicalPath = selected.root.prefix?.let { it + logicalPath } ?: "${selected.root.path}!/$logicalPath"
                finalCandidates.getOrPut(internalName) { arrayListOf() } += selected to physicalPath
            }
        }
        val finalOwners = linkedMapOf<SelectedAndroidCodeRoot, MutableSet<String>>()
        finalCandidates.forEach { (className, candidates) ->
            val physical = candidates.map { it.second }.distinct()
            require(physical.size == 1) { "Duplicate final class across Android module roots: $className" }
            val owner = candidates.maxBy { it.first.root.path.trimEnd('/').length }.first
            finalOwners.getOrPut(owner) { linkedSetOf() } += className
        }
        val finalCodeRoots = finalSelections.map { selected ->
            val classes = selected.root.classes.filterValues { bytes ->
                org.objectweb.asm.ClassReader(bytes).className in finalOwners[selected].orEmpty()
            }.toMap(LinkedHashMap())
            AndroidCodeRoot(selected.root.path, selected.root.prefix, selected.root.entries, classes)
        }
        val roots = finalCodeRoots + listOfNotNull(apiRoot)
        val ownClasses = roots.flatMap { it.classes.keys }.map { it.removeSuffix(".class").replace('/', '.') }
        require(ownClasses.distinct().size == ownClasses.size) { "Duplicate classes across Android code roots" }
        val finalClasses = linkedSetOf<String>()
        val finalApiClasses = linkedSetOf<String>()
        if (targetPlatform.get() == "android") {
        val programJars = roots.mapIndexed { index, root ->
            work.resolve("program-$index.jar").apply { writeBytes(writeAndroidArchive(root.classes)) }
        }
        val libraryFiles = libraries.files + listOfNotNull(androidJar.orNull?.asFile)
        check(roots.none { it.classes.isNotEmpty() } || libraryFiles.isNotEmpty()) { "D8 requires the selected platform library inputs" }
        roots.forEachIndexed { index, root ->
            if (root.classes.isEmpty()) return@forEachIndexed
            val dexDirectory = work.resolve("dex-$index").apply { mkdirs() }
            val diagnostics = ByteArrayOutputStream()
            val args = mutableListOf(javaExecutable.get().asFile.absolutePath, "-cp", d8Jar.get().asFile.absolutePath,
                "com.android.tools.r8.D8", "--release", "--min-api", minSdk.get().toString(), "--output", dexDirectory.absolutePath)
            libraryFiles.forEach { args += listOf("--lib", it.absolutePath) }
            // Other code roots describe types; only this root is a D8 program input.
            (programJars.filterIndexed { other, _ -> other != index } + classpath.files).forEach {
                args += listOf("--classpath", it.absolutePath)
            }
            args += programJars[index].absolutePath
            val result = exec.exec {
                commandLine(args)
                standardOutput = diagnostics
                errorOutput = diagnostics
                isIgnoreExitValue = true
            }
            check(result.exitValue == 0) { "D8 failed for ${jvmBundle.get().asFile.name} root '${root.path}':\n$diagnostics" }
            val dex = dexDirectory.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("classes([2-9]|[1-9][0-9]+)?\\.dex")) }
            check(dex.any { it.name == "classes.dex" }) { "D8 produced no classes.dex for root '${root.path}'" }
            dex.forEach { file ->
                val parsed = org.jf.dexlib2.dexbacked.DexBackedDexFile(null, file.readBytes())
                parsed.classes.forEach { definition ->
                    val name = definition.type.removePrefix("L").removeSuffix(";").replace('/', '.')
                    val names = if (root === apiRoot) finalApiClasses else finalClasses
                    check(names.add(name)) { "Duplicate final DEX class: $name" }
                }
            }
            val converted = LinkedHashMap(root.entries).apply {
                root.classes.keys.forEach(::remove)
                dex.sortedBy { it.name }.forEach { file ->
                    check(!containsKey(file.name)) { "Bundle input unexpectedly contains DEX: ${root.path}/${file.name}" }
                    put(file.name, file.readBytes())
                }
            }
            if (root.prefix == null) entries[root.path] = writeAndroidArchive(converted)
            else {
                root.classes.keys.forEach { entries.remove(root.prefix + it) }
                dex.forEach { entries[root.prefix + it.name] = it.readBytes() }
            }
        }
        } else {
            require(targetPlatform.get() == "jvm") { "Unsupported bytecode platform: ${targetPlatform.get()}" }
            roots.forEach { root ->
                val names = if (root === apiRoot) finalApiClasses else finalClasses
                root.classes.values.forEach { names += org.objectweb.asm.ClassReader(it).className.replace('/', '.') }
                if (root === apiRoot) entries[root.path] = writeAndroidArchive(root.classes)
            }
        }
        val declarationsPath = "META-INF/lsprivilege/declarations.json"
        val contentMetadataPath = "META-INF/lsprivilege/content.json"
        val nativePath = "META-INF/lsprivilege/native-libraries.json"
        val producerMetadataPath = "META-INF/lsprivilege/plugin-producer.json"
        entries.remove(declarationsPath)
        entries.remove(contentMetadataPath)
        entries.remove(nativePath)
        entries.remove(producerMetadataPath)
        entries.remove("META-INF/lsprivilege/code-space.json")
        val release = mapper.readTree(releaseJson.get())
        val declarationsOutput = declarations.path("declarations")
        val pluginConf = mapper.createObjectNode().put("schemaVersion", 1)
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("release", release)
        pluginConf.put("sourceArtifactSha256", digest(jvmBundle.get().asFile.readBytes()))
        pluginConf.putObject("target").also { target ->
            target.put("platform", targetPlatform.get())
            if (targetPlatform.get() == "android") target.put("minimumApi", minSdk.get()).put("compileSdk", compileSdk.get())
            else target.put("minimumJava", minimumJava.get())
        }
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>(
            "hostApi",
            mapper.readTree(resolvedHostApi(
                hostApiJson.get(),
                hostPluginApiArtifacts.files,
                hostPluginUiApiArtifacts.files,
            )),
        )
        val sourceModules = originalRoots.filter { it.root.classes.isNotEmpty() }.map { it.moduleId }.distinct()
        val dependencies = mapper.readTree(resolvedPluginDependencies(
            pluginDependencyCandidatesJson.get(),
            resolvedCompileArtifacts.files,
            androidPluginArtifacts.files,
            sourceModules,
        )) as com.fasterxml.jackson.databind.node.ArrayNode
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("dependencies", dependencies)
        val modules = pluginConf.putArray("modules")
        val moduleDataIds = moduleInputs.associate { it.id to linkedSetOf<String>() }.toMutableMap()
        listOf("artifacts", "resources").forEach { key ->
            data.path(key).forEach { item ->
                moduleDataIds.getValue(item.path("moduleId").asText("main")) += item.path("id").asText()
            }
        }
        moduleInputs.forEachIndexed { index, moduleInput ->
            val module = modules.addObject()
                .put("id", moduleInput.id)
                .put("artifact", moduleInput.id)
                .put("order", index)
            module.putArray("codeRoots").also { rootArray ->
                effectiveModuleRoots.getValue(moduleInput.id).forEachIndexed { rootOrder, path ->
                    rootArray.addObject().put("path", path).put("order", rootOrder)
                }
            }
            module.putArray("apiTypes").also { apiTypes ->
                apiModuleOwners.filterValues { it == moduleInput.id }.keys.sorted().forEach(apiTypes::add)
            }
            module.putArray("contentIds").also { contentIds ->
                contentRecords.filter { (item, _) -> item.path("moduleId").asText() == moduleInput.id }
                    .forEach { (item, id) -> contentIds.add(if (id.isNotEmpty()) id else item.path("path").asText()) }
            }
            module.putArray("dataIds").also { dataIds -> moduleDataIds.getValue(moduleInput.id).forEach(dataIds::add) }
            module.putArray("nativePaths").also { paths ->
                nativeLibraries?.filter { it.path("moduleId").asText() == moduleInput.id }
                    ?.forEach { paths.add(it.path("path").asText()) }
            }
            module.putArray("dependencyIds").also { dependencyIds ->
                dependencies.filter { edge -> edge.path("sourceModules").any { it.asText() == moduleInput.id } }
                    .forEach { dependencyIds.add(it.path("id").asText()) }
            }
        }
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("declarations", declarationsOutput)
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("data", data)
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>(
            "content",
            content,
        )
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>(
            "nativeLibraries",
            nativeLibraries ?: mapper.createArrayNode(),
        )
        entries["META-INF/lsprivilege/plugin.conf"] = mapper.writeValueAsBytes(pluginConf)
        val temporary = temporaryDir.resolve("android-bundle.jar")
        try {
            temporary.writeBytes(writeAndroidArchive(entries))
            output.parentFile.mkdirs()
            Files.move(temporary.toPath(), output.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }
}
