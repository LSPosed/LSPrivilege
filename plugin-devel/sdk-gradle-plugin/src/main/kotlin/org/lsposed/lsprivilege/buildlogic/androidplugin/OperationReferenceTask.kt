package org.lsposed.lsprivilege.buildlogic.androidplugin

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class OperationReferenceTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val producer: RegularFileProperty
    @get:Input abstract val identityJson: Property<String>
    @get:Input abstract val modulesJson: Property<String>
    @get:OutputFile abstract val api: RegularFileProperty
    @get:OutputFile abstract val compileOnly: RegularFileProperty

    init { modulesJson.convention("[{\"id\":\"main\"}]") }

    @TaskAction fun generate() = OperationReferenceArtifacts.generate(
        producer.get().asFile, api.get().asFile, compileOnly.get().asFile, modulesJson.get(), identityJson.get(),
    )
}
