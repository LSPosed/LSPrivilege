package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.util.ServiceLoader
import java.io.File
import java.util.zip.ZipFile
import com.fasterxml.jackson.databind.ObjectMapper
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.osgi.service.feature.FeatureService
import org.osgi.service.feature.FeatureExtension

data class AndroidFeatureBundleInput(@get:Input val id: String,
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) val file: File)

abstract class AndroidPluginFeatureTask : DefaultTask() {
    @get:Input abstract val groupId: Property<String>
    @get:Input abstract val artifactId: Property<String>
    @get:Input abstract val artifactVersion: Property<String>
    @get:Nested abstract val bundles: ListProperty<AndroidFeatureBundleInput>
    @get:OutputFile abstract val featureFile: RegularFileProperty

    @TaskAction fun generate() {
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        val group = groupId.get()
        val artifact = artifactId.get()
        val version = artifactVersion.get()
        val factory = service.builderFactory
        val builder = factory.newFeatureBuilder(service.getID(group, artifact, version, "osgifeature", "android"))
        val mapper = ObjectMapper()
        val projection = mapper.createObjectNode().put("schemaVersion", 1)
        val entries = projection.putArray("bundles")
        bundles.get().forEach { bundle ->
            builder.addBundles(factory.newBundleBuilder(service.getIDfromMavenCoordinates(bundle.id)).build())
            val entry = entries.addObject().put("id", bundle.id)
            ZipFile(bundle.file).use { zip ->
                val resource = zip.getEntry("META-INF/lsprivilege/declarations.json")
                if (resource == null) entry.putNull("projection") else {
                    val tree = zip.getInputStream(resource).use { requireNotNull(mapper.readTree(it)) { "Empty declaration JSON in ${bundle.id}" } }
                    entry.set<com.fasterxml.jackson.databind.JsonNode>("projection", tree)
                }
            }
        }
        builder.addExtensions(factory.newExtensionBuilder("lsprivilege.declarations", FeatureExtension.Type.JSON, FeatureExtension.Kind.OPTIONAL)
            .setJSON(mapper.writeValueAsString(projection)).build())
        val feature = builder.build()
        val output = featureFile.get().asFile
        output.parentFile.mkdirs()
        output.bufferedWriter(Charsets.UTF_8).use { service.writeFeature(feature, it) }
    }
}
