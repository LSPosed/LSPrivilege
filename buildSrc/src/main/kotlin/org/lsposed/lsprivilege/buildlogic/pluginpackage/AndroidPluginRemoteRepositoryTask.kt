package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.osgi.repository.XMLResourceGenerator
import aQute.bnd.osgi.resource.CapReqBuilder
import aQute.bnd.osgi.resource.ResourceBuilder
import java.net.URI
import java.security.MessageDigest
import java.util.ServiceLoader
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.osgi.framework.Version
import org.osgi.resource.Resource
import org.osgi.service.feature.FeatureService

/** Remote metadata is generated after the offline ZIP, and never goes back inside it. */
abstract class AndroidPluginRemoteRepositoryTask : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val stagedRepository: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val distributionFile: RegularFileProperty
    @get:Input abstract val distributionPath: Property<String>
    @get:Input abstract val repositoryName: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction fun generate() {
        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        output.mkdirs()
        stagedRepository.get().asFile.copyRecursively(output, overwrite = true)
        val archive = output.resolve(distributionPath.get())
        archive.parentFile.mkdirs()
        distributionFile.get().asFile.copyTo(archive, overwrite = true)
        val resources = mutableListOf<Resource>()
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        fun sha(file: java.io.File): String = file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        fun builder(file: java.io.File, mime: String, featureId: String? = null): Pair<ResourceBuilder, String> {
            val hash = sha(file)
            val builder = ResourceBuilder()
            builder.addCapability(CapReqBuilder("osgi.identity")
                .addAttribute("osgi.identity", "lsprivilege.content.$hash")
                .addAttribute("type", "unknown").addAttribute("version", Version.emptyVersion)
                .apply { if (featureId != null) addAttribute("lsprivilege.feature.id", featureId) })
            builder.addContentCapability(URI(file.relativeTo(output).invariantSeparatorsPath), hash, file.length(), mime)
            return builder to hash
        }
        val (zip, _) = builder(archive, "application/zip")
        output.walkTopDown().filter { it.isFile && it.extension == "jar" }.forEach { file ->
            resources += ResourceBuilder().apply { addFile(file, URI(file.relativeTo(output).invariantSeparatorsPath)) }.build()
        }
        output.walkTopDown().filter { it.isFile && it.extension == "osgifeature" }.forEach { file ->
            val feature = file.reader(Charsets.UTF_8).use(service::readFeature)
            val (resource, hash) = builder(file, "application/json", feature.id.toString())
            resources += resource.build()
            zip.addRequirement(CapReqBuilder("osgi.content").addDirective("filter", "(osgi.content=$hash)")
                .addDirective("effective", "meta").addDirective("resolution", "optional").addDirective("classifier", "feature"))
        }
        resources += zip.build()
        XMLResourceGenerator().name(repositoryName.get()).base(output.toURI()).resources(resources)
            .save(output.resolve("repository.xml"))
    }
}
