package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*

/** Catalog bytes are generated after the distribution; the publisher signs those exact bytes. */
abstract class AndroidPluginRemoteRepositoryTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val distributionFile: RegularFileProperty
    @get:Input abstract val distributionPath: Property<String>
    @get:Input abstract val repositoryName: Property<String>
    @get:Input abstract val generation: Property<Long>
    @get:Input abstract val issuedAtEpochMillis: Property<Long>
    @get:Input abstract val expiresAtEpochMillis: Property<Long>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction fun generate() {
        require(generation.get() >= 0 && issuedAtEpochMillis.get() >= 0 && expiresAtEpochMillis.get() > issuedAtEpochMillis.get())
        val relative = distributionPath.get()
        require(relative.split('/').all { it.isNotBlank() && it != "." && it != ".." } && '\\' !in relative)
        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        check(output.mkdirs())
        val archive = output.resolve(relative)
        archive.parentFile.mkdirs()
        distributionFile.get().asFile.copyTo(archive)
        fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val archiveSha = sha(archive.readBytes())
        val mapper = ObjectMapper()
        val entries = mapper.createArrayNode()
        val releases = hashSetOf<String>()
        ZipFile(archive).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".jar") }.forEach { entry ->
                val jar = zip.getInputStream(entry).use { it.readBytes() }
                val descriptors = mutableListOf<ByteArray>()
                ZipInputStream(ByteArrayInputStream(jar)).use { input ->
                    while (true) {
                        val nested = input.nextEntry ?: break
                        if (nested.name == "META-INF/lsprivilege/plugin.conf") descriptors += input.readBytes()
                    }
                }
                val bytes = descriptors.single()
                val description = mapper.readTree(bytes)
                val release = description.get("identity")
                val presentation = PluginPresentationDeclaration.validateProductInformation(description.get("presentation"))
                require(releases.add(release.toString())) { "Repeated release in distribution" }
                entries.addObject().apply {
                    set<com.fasterxml.jackson.databind.JsonNode>("identity", release)
                    set<com.fasterxml.jackson.databind.JsonNode>("presentation", presentation)
                    put("descriptionSha256", sha(bytes))
                    put("archiveSha256", archiveSha)
                    put("archiveLength", archive.length())
                    putArray("locations").add(relative)
                }
            }
        }
        require(!entries.isEmpty) { "Distribution has no plugin releases" }
        val catalog = mapper.createObjectNode().apply {
            put("schemaVersion", 2)
            put("repositoryId", repositoryName.get())
            put("generation", generation.get())
            put("issuedAtEpochMillis", issuedAtEpochMillis.get())
            put("expiresAtEpochMillis", expiresAtEpochMillis.get())
            set<com.fasterxml.jackson.databind.JsonNode>("entries", entries)
        }
        mapper.writeValue(output.resolve("repository-catalog.json"), catalog)
    }
}
