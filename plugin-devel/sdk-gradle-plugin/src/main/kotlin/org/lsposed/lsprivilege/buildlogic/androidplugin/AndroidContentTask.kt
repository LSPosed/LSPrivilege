package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.ObjectMapper
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

open class AndroidContentDeclaration @Inject constructor() {
    internal val files = arrayListOf<Map<String, String>>()
    internal val localization = arrayListOf<Map<String, Any>>()
    fun file(id: String, path: String, mediaType: String? = null) = resource(id, "file", path, mediaType)
    fun directory(id: String, path: String, mediaType: String? = null) = resource(id, "directory", path, mediaType)
    private fun resource(id: String, kind: String, path: String, mediaType: String?) {
        files += linkedMapOf("id" to id, "kind" to kind, "path" to path).apply { mediaType?.let { put("mediaType", it) } }
    }
    fun localization(namespace: String, locale: String, path: String, default: Boolean = false) {
        localization += linkedMapOf("namespace" to namespace, "locale" to locale, "path" to path, "default" to default)
    }
}

abstract class AndroidContentTask : DefaultTask() {
    @get:Input abstract val filesJson: ListProperty<String>
    @get:Input abstract val localizationJson: ListProperty<String>
    @get:Optional @get:Input abstract val producerMetadataJson: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun generate() {
        val mapper = ObjectMapper()
        val tree = mapper.createObjectNode().put("schemaVersion", 1)
        val files = tree.putArray("files")
        filesJson.get().forEach { files.add(mapper.readTree(it)) }
        val localization = tree.putArray("localization")
        localizationJson.get().forEach { localization.add(mapper.readTree(it)) }
        val output = outputDirectory.file("META-INF/lsprivilege/content.json").get().asFile
        output.parentFile.mkdirs()
        output.writeBytes(mapper.writeValueAsBytes(tree))
        producerMetadataJson.orNull?.let { producer ->
            outputDirectory.file("META-INF/lsprivilege/plugin-producer.json").get().asFile
                .writeBytes(mapper.writeValueAsBytes(mapper.readTree(producer)))
        }
    }
}
