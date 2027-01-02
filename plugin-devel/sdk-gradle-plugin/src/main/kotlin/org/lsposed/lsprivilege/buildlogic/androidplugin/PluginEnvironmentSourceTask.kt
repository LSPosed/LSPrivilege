package org.lsposed.lsprivilege.buildlogic.androidplugin

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

abstract class PluginEnvironmentSourceTask : DefaultTask() {
    @get:Input abstract val authorPackage: Property<String>
    @get:Input abstract val groupPackage: Property<String>
    @get:Input abstract val plugin: Property<String>
    @get:Input abstract val modulesJson: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction fun generate() {
        val output = outputDirectory.get().asFile
        check(!output.exists() || output.deleteRecursively()) { "Cannot clear generated PluginEnv sources: $output" }
        PluginEnvironmentSources.generate(authorPackage.get(), groupPackage.get(), plugin.get(), modulesJson.get(), output)
    }
}
