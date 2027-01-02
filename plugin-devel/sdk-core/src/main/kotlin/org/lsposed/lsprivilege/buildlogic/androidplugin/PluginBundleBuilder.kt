package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.File
import java.nio.file.Files

/** Builds the same plugin format from resolved inputs, without a build-system runtime. */
class PluginBundleBuilder(
    val inputFile: File,
    val outputFile: File,
    val temporaryDir: File,
    val javaExecutable: File,
    val dataJson: String,
    val modulesJson: String,
    val identityJson: String,
    val pluginDependencyCandidatesJson: String,
    val hostApiJson: String,
    val resolvedCompileArtifacts: Set<File>,
    val pluginArtifacts: Set<File>,
    val hostPluginApiArtifacts: Set<File>,
    val hostPluginUiApiArtifacts: Set<File>,
    val targetPlatform: String,
    val libraries: Set<File> = emptySet(),
    val classpath: Set<File> = emptySet(),
    val nativeInputs: List<PluginNativeInput> = emptyList(),
    val d8Jar: File? = null,
    val androidJar: File? = null,
    val nativeInspector: File? = null,
    val nativePlatformLibraries: Map<String, List<String>> = emptyMap(),
    val minimumJava: Int = 21,
    val minSdk: Int = 1,
    val compileSdk: String = "",
    val runTool: (List<String>) -> ByteArray = SdkToolProcess::run,
    val presentationJson: String = "{}",
) {
    companion object {
        /** Package-name boundaries remain explicit even when adjacent dotted namespaces share the same segments. */
        @JvmStatic
        fun distributionPath(file: File): String = java.util.zip.ZipFile(file).use { archive ->
            val conf = archive.getInputStream(requireNotNull(archive.getEntry("META-INF/lsprivilege/plugin.conf")))
                .use(com.fasterxml.jackson.databind.ObjectMapper()::readTree)
            val identity = conf.get("identity")
            val platform = conf.path("target").path("platform").asText()
            "${identity.path("authorPackage").asText().replace('.', '/')}/@group/${identity.path("groupPackage").asText().replace('.', '/')}/@plugin/" +
                "${identity.path("id").asText()}/${identity.path("versionCode").asLong()}/${identity.path("contractHash").asText()}/" +
                "${identity.path("id").asText()}-$platform.jar"
        }
    }

    fun build() {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val requestedPresentation = PluginPresentationDeclaration.validateInput(mapper.readTree(presentationJson))
        val output = outputFile
        Files.deleteIfExists(output.toPath())
        val work = temporaryDir.resolve("roots")
        check(!work.exists() || work.deleteRecursively()) { "Cannot clear previous D8 roots: $work" }
        check(work.mkdirs()) { "Cannot create D8 roots: $work" }
        fun digest(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val entries = readAndroidArchive(inputFile.readBytes())
        val producerInput = entries["META-INF/lsprivilege/plugin-producer.json"]?.let(mapper::readTree)
            ?: mapper.createObjectNode()
        val nativeOwners = linkedMapOf<String, String>()
        nativeInputs.forEach { input ->
            val missing = input.files.filterNot(File::exists)
            require(missing.isEmpty()) { "Native producer output is missing: $missing" }
            val files = input.files.flatMap { if (it.isDirectory) it.walkTopDown().filter(File::isFile).toList() else listOf(it) }.filter { it.isFile && PluginNativeInput.isLibrary(it.name) }
            require(files.isNotEmpty()) { "Native producer has no dynamic library output for ${input.directory}: ${input.files}" }
            files.sortedBy { it.absolutePath }.forEach { file ->
                val path = "${input.directory}/${file.name}"
                require(path !in entries) { "Native library has multiple package sources: $path" }
                entries[path] = file.readBytes()
                nativeOwners[path] = input.module
            }
        }
        val layout = PluginSourceLayout(entries, modulesJson)
        val moduleInputs = layout.moduleInputs
        val effectiveModuleRoots = layout.effectiveModuleRoots
        val classModuleOwners = layout.classModuleOwners
        val originalRoots = layout.originalRoots
        val nativeFacts = if (targetPlatform == "android") AndroidNativeProjection.inspect(
            entries,
            nativeInspector,
            nativePlatformLibraries,
            temporaryDir,
            runTool,
        ) else mapper.createObjectNode().also { facts ->
            val native = facts.putArray("libraries")
            entries.filterKeys { path ->
                path.startsWith("native/") && PluginNativeInput.isLibrary(path.substringAfterLast('/'))
            }.toSortedMap().forEach { (path, bytes) ->
                require(path.split('/').size == 3) { "Native JVM resource must use native/<JNA resource prefix>/<file>: $path" }
                native.addObject().put("path", path).put("abi", path.split('/')[1])
                    .put("sha256", digest(bytes))
            }
        }
        val apiPath = OperationReferenceArtifacts.RUNTIME_TYPES_PATH
        val declarations = entries["META-INF/lsprivilege/declarations.json"]?.let(mapper::readTree)
            ?: mapper.createObjectNode().put("schemaVersion", 1).apply { putArray("declarations") }
        val info = PluginInfoProjection.collect(entries, originalRoots, classModuleOwners)
        val data = mapper.readTree(dataJson)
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
            "Native producer output is not a supported library for ${targetPlatform}"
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
        var contractFacts: com.fasterxml.jackson.databind.JsonNode? = null
        var completedIdentity: com.fasterxml.jackson.databind.JsonNode? = null
        run {
            val owners = linkedMapOf<String, SelectedAndroidCodeRoot>()
            val classes = linkedMapOf<String, ByteArray>()
            originalRoots.forEach { selected -> selected.root.classes.forEach { (name, bytes) ->
                val internalName = org.objectweb.asm.ClassReader(bytes).className
                require(owners.put("$internalName.class", selected) == null) { "Duplicate class across Android code roots: $internalName" }
                classes["$internalName.class"] = bytes
            } }
            val businessTypes = declarations.path("declarations").flatMap { declaration -> listOf(
                declaration.path("publication").path("declaredProductType").asText().replace('.', '/'),
                declaration.path("publication").path("definitionProvider").asText().replace('.', '/')) }.toSet()
            val analysisClasses = originalRoots.filter { selected -> selected.root.classes.values.any {
                org.objectweb.asm.ClassReader(it).className in businessTypes
            } }.flatMap { it.root.classes.values }.map { org.objectweb.asm.ClassReader(it).className }.toSet() +
                classes.values.mapNotNull { bytes ->
                    val node = org.objectweb.asm.tree.ClassNode()
                    org.objectweb.asm.ClassReader(bytes).accept(node, org.objectweb.asm.ClassReader.SKIP_CODE or org.objectweb.asm.ClassReader.SKIP_DEBUG or org.objectweb.asm.ClassReader.SKIP_FRAMES)
                    node.name.takeIf { PluginEnvironmentSources.moduleId(node) != null }
                }
            val transferCount = TransferEntryInstrumentation.validate(classes)
            PluginContractProjection.assignModules(declarations.path("declarations"), classModuleOwners)
            val projection = OperationClassProjection.project(classes, declarations.path("declarations"))
            val contracts = PluginContractProjection.generate(projection.api, declarations.path("declarations"), classModuleOwners, declarations.get("annotationDefaults"))
            val identity = PluginIdentityDeclaration.complete(mapper.readTree(identityJson), contracts)
            contractFacts = contracts
            completedIdentity = identity
            OperationEntryReferences.write(classes, declarations.path("declarations"), resolvedCompileArtifacts, analysisClasses, mapper.createObjectNode().set<com.fasterxml.jackson.databind.JsonNode>("identity", identity), classModuleOwners)
            val instrumented = TransferEntryInstrumentation.rewrite(projection.implementation, transferCount)
            val producer = entries["META-INF/lsprivilege/plugin-producer.json"]?.let(mapper::readTree) as? com.fasterxml.jackson.databind.node.ObjectNode
                ?: mapper.createObjectNode()
            producer.set<com.fasterxml.jackson.databind.JsonNode>("identity", identity)
            entries[OperationReferenceArtifacts.API_PATH] = OperationReferenceArtifacts.contract(
                projection, declarations.path("declarations"), producer, digest(inputFile.readBytes()), classModuleOwners,
            )
            originalRoots.forEach { selected ->
                val root = selected.root
                val implementation = instrumented.filterKeys { name ->
                    owners.getValue(projection.implementationOrigins.getValue(name)) === selected
                }
                if (root.prefix == null) {
                    val converted = LinkedHashMap(root.entries)
                    converted.remove(PluginInfoProjection.DECLARATIONS_PATH)
                    root.classes.keys.forEach(converted::remove)
                    converted.putAll(implementation)
                    entries[root.path] = writeAndroidArchive(converted)
                } else {
                    entries.remove(root.prefix + PluginInfoProjection.DECLARATIONS_PATH)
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
            info?.let { facts ->
                val original = facts.path("declaredProductType").asText().replace('.', '/')
                if ("${original}__Implementation.class" in projection.implementation) {
                    facts.put("declaredProductType", original.replace('/', '.') + "__Implementation")
                }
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
        if (targetPlatform == "android") {
        val programJars = roots.mapIndexed { index, root ->
            work.resolve("program-$index.jar").apply { writeBytes(writeAndroidArchive(root.classes)) }
        }
        val libraryFiles = libraries + listOfNotNull(androidJar)
        check(roots.none { it.classes.isNotEmpty() } || libraryFiles.isNotEmpty()) { "D8 requires the selected platform library inputs" }
        roots.forEachIndexed { index, root ->
            if (root.classes.isEmpty()) return@forEachIndexed
            val dexDirectory = work.resolve("dex-$index").apply { mkdirs() }
            val args = mutableListOf(javaExecutable.absolutePath, "-cp", requireNotNull(d8Jar).absolutePath,
                "com.android.tools.r8.D8", "--release", "--min-api", minSdk.toString(), "--output", dexDirectory.absolutePath)
            libraryFiles.forEach { args += listOf("--lib", it.absolutePath) }
            // Other code roots describe types; only this root is a D8 program input.
            (programJars.filterIndexed { other, _ -> other != index } + classpath).forEach {
                args += listOf("--classpath", it.absolutePath)
            }
            args += programJars[index].absolutePath
            runTool(args)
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
            require(targetPlatform == "jvm") { "Unsupported bytecode platform: ${targetPlatform}" }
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
        val identity = requireNotNull(completedIdentity)
        require(requestedPresentation.path("versionCode").asLong() == identity.path("versionCode").asLong()) { "Presentation versionCode must project the identity version" }
        val declarationsOutput = declarations.path("declarations")
        declarationsOutput.forEach { declaration ->
            (declaration as com.fasterxml.jackson.databind.node.ObjectNode).remove(listOf("contractLeafId", "contractSurface"))
        }
        val pluginConf = mapper.createObjectNode().put("schemaVersion", 3)
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("identity", identity)
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("contracts", requireNotNull(contractFacts))
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("producer", mapper.createObjectNode().also { source ->
            listOf("group", "artifact", "version", "variant").forEach { field ->
                producerInput.get(field)?.let { source.set<com.fasterxml.jackson.databind.JsonNode>(field, it) }
            }
        })
        pluginConf.put("sourceArtifactSha256", digest(inputFile.readBytes()))
        pluginConf.putObject("target").also { target ->
            target.put("platform", targetPlatform)
            if (targetPlatform == "android") target.put("minimumApi", minSdk).put("compileSdk", compileSdk)
            else target.put("minimumJava", minimumJava)
        }
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>(
            "hostApi",
            mapper.readTree(resolvedHostApi(
                hostApiJson,
                hostPluginApiArtifacts,
                hostPluginUiApiArtifacts,
            )),
        )
        val sourceModules = originalRoots.filter { it.root.classes.isNotEmpty() }.map { it.moduleId }.distinct()
        val dependencies = mapper.readTree(resolvedPluginDependencies(
            pluginDependencyCandidatesJson,
            resolvedCompileArtifacts,
            pluginArtifacts,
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
        val presentation = mapper.createObjectNode()
        requestedPresentation.properties().forEach { (name, value) ->
            if (name == "icon") {
                val resourceId = value.asText()
                val file = content.path("files").singleOrNull { it.path("id").asText() == resourceId }
                require(file != null && file.path("kind").asText() == "file") {
                    "Plugin icon must reference one declared package file: $resourceId"
                }
                presentation.putObject("icon").put("resourceId", resourceId)
                    .put("moduleId", file.path("moduleId").asText("main"))
            } else {
                presentation.set<com.fasterxml.jackson.databind.JsonNode>(name, value)
            }
        }
        info?.let { facts ->
            listOf("implementation", "definitionProvider", "declaredProductType").forEach { field ->
                val name = facts.path(field).asText()
                require(name in finalClasses || name in finalApiClasses) {
                    "PluginInfo $field is absent from final code: $name"
                }
            }
            presentation.set<com.fasterxml.jackson.databind.JsonNode>("info", facts)
        }
        pluginConf.set<com.fasterxml.jackson.databind.JsonNode>("presentation", presentation)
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
