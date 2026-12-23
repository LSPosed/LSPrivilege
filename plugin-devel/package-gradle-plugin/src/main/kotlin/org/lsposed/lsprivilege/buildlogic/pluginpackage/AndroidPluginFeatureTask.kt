package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.util.ServiceLoader
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.osgi.service.feature.FeatureService

abstract class AndroidPluginFeatureTask : DefaultTask() {
    @get:Input abstract val groupId: Property<String>
    @get:Input abstract val artifactId: Property<String>
    @get:Input abstract val artifactVersion: Property<String>
    @get:OutputFile abstract val featureFile: RegularFileProperty

    @TaskAction fun generate() {
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        val group = groupId.get()
        val artifact = artifactId.get()
        val version = artifactVersion.get()
        val factory = service.builderFactory
        val feature = factory.newFeatureBuilder(service.getID(group, artifact, version, "osgifeature", "android"))
            .addBundles(factory.newBundleBuilder(service.getID(group, artifact, version, "jar", "android")).build()).build()
        val output = featureFile.get().asFile
        output.parentFile.mkdirs()
        output.bufferedWriter(Charsets.UTF_8).use { service.writeFeature(feature, it) }
    }
}
