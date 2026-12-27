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
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

abstract class AndroidDexBundleTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val jvmBundle: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val d8Jar: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val androidJar: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val javaExecutable: RegularFileProperty
    @get:Classpath abstract val libraries: ConfigurableFileCollection
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    @get:Input abstract val dataJson: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val nativeInspector: RegularFileProperty
    @get:Input abstract val nativePlatformLibraries: MapProperty<String, List<String>>
    @get:OutputFile abstract val androidBundle: RegularFileProperty

    @TaskAction fun convert() {
        val output = androidBundle.get().asFile
        Files.deleteIfExists(output.toPath())
        val work = temporaryDir.resolve("roots")
        check(!work.exists() || work.deleteRecursively()) { "Cannot clear previous D8 roots: $work" }
        check(work.mkdirs()) { "Cannot create D8 roots: $work" }
        val entries = readAndroidArchive(jvmBundle.get().asFile.readBytes())
        AndroidNativeProjection.write(entries, nativeInspector.orNull?.asFile, nativePlatformLibraries.get(), exec, temporaryDir)
        val originalRoots = androidCodeRoots(entries)
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        fun digest(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val apiPath = "META-INF/lsprivilege/api.jar"
        val declarations = entries["META-INF/lsprivilege/declarations.json"]?.let(mapper::readTree)
        val data = mapper.readTree(dataJson.get())
        if (declarations != null) AndroidDataDeclaration.merge(declarations as com.fasterxml.jackson.databind.node.ObjectNode, data)
        else require(data.path("codecs").isEmpty && data.path("canonicalCodecs").isEmpty && data.path("resourceMigrations").isEmpty &&
            data.path("settingsMigrations").isEmpty && data.path("storageMigrations").isEmpty && data.path("artifacts").isEmpty && data.path("resources").isEmpty) {
            "Data declarations require a generated publication catalog"
        }
        val contentFiles = entries["META-INF/lsprivilege/content.json"]?.let(mapper::readTree)?.path("files")
        (data.path("artifacts").toList() + data.path("resources").toList()).forEach { artifact ->
            val resource = contentFiles?.singleOrNull { it.path("id").asText() == artifact.path("resource").asText() }
            require(resource != null && resource.path("kind").asText() == "file" &&
                entries.containsKey(resource.path("path").asText())) {
                "Packaged data must reference one declared file in the same bundle: $artifact"
            }
        }
        var apiClasses: Map<String, ByteArray> = emptyMap()
        if (declarations != null) {
            val owners = linkedMapOf<String, AndroidCodeRoot>()
            val classes = linkedMapOf<String, ByteArray>()
            originalRoots.forEach { root -> root.classes.forEach { (name, bytes) ->
                require(owners.put(name, root) == null) { "Duplicate class across Android code roots: $name" }
                classes[name] = bytes
            } }
            val projection = OperationClassProjection.project(classes, declarations.path("declarations"))
            originalRoots.forEach { root ->
                val implementation = projection.implementation.filterKeys { name ->
                    owners.getValue(projection.implementationOrigins.getValue(name)) === root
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
            declarations.path("declarations").forEach { declaration ->
                val publication = declaration.path("publication")
                val original = publication.path("declaredProductType").asText().replace('.', '/')
                if ("${original}__Implementation.class" in projection.implementation) {
                    (publication as com.fasterxml.jackson.databind.node.ObjectNode)
                        .put("declaredProductType", original.replace('/', '.') + "__Implementation")
                }
            }
            entries["META-INF/lsprivilege/declarations.json"] = mapper.writeValueAsBytes(declarations)
        }
        if (declarations != null) entries["META-INF/lsprivilege/declarations.json"] = mapper.writeValueAsBytes(declarations)
        val apiRoot = apiClasses.takeIf { it.isNotEmpty() }?.let { AndroidCodeRoot(apiPath, null, LinkedHashMap(it.toSortedMap())) }
        val roots = androidCodeRoots(entries) + listOfNotNull(apiRoot)
        val graph = mapper.createObjectNode().put("schemaVersion", 1)
            .put("sourceSha256", digest(jvmBundle.get().asFile.readBytes()))
        val ownClasses = roots.flatMap { it.classes.keys }.map { it.removeSuffix(".class").replace('/', '.') }
        require(ownClasses.distinct().size == ownClasses.size) { "Duplicate classes across Android code roots" }
        val finalClasses = linkedSetOf<String>()
        val finalApiClasses = linkedSetOf<String>()
        val dependencies = graph.putArray("dependencies")
        classpath.files.sortedBy { it.absolutePath }.forEach { file ->
            if (!file.isFile || file.extension != "jar") return@forEach
            java.util.zip.ZipFile(file).use { zip ->
                if (zip.getEntry("META-INF/lsprivilege/declarations.json") != null) {
                    dependencies.add(digest(file.readBytes()))
                }
            }
        }
        val programJars = roots.mapIndexed { index, root ->
            work.resolve("program-$index.jar").apply { writeBytes(writeAndroidArchive(root.classes)) }
        }
        val libraryFiles = libraries.files + listOfNotNull(androidJar.orNull?.asFile)
        check(libraryFiles.isNotEmpty()) { "D8 requires the selected platform library inputs" }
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
                    check(!containsKey(file.name)) { "bnd input unexpectedly contains DEX: ${root.path}/${file.name}" }
                    put(file.name, file.readBytes())
                }
            }
            if (root.prefix == null) entries[root.path] = writeAndroidArchive(converted)
            else {
                root.classes.keys.forEach { entries.remove(root.prefix + it) }
                dex.forEach { entries[root.prefix + it.name] = it.readBytes() }
            }
        }
        graph.putArray("classes").also { target -> finalClasses.sorted().forEach(target::add) }
        if (apiRoot == null) graph.putNull("api") else {
            graph.putObject("api").put("path", apiPath).put("sha256", digest(entries.getValue(apiPath)))
                .putArray("classes").also { target -> finalApiClasses.sorted().forEach(target::add) }
        }
        entries["META-INF/lsprivilege/code-space.json"] = mapper.writeValueAsBytes(graph)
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
