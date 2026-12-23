pluginManagement {
    plugins {
        // Match the committed Android producer's Kotlin compiler line.
        id("org.jetbrains.kotlin.jvm") version "2.4.20"
        id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20"
    }
    repositories { gradlePluginPortal(); mavenCentral(); google() }
}
dependencyResolutionManagement {
    repositories { mavenCentral(); google() }
}
rootProject.name = "scan-source-sdk"
include(":plugin-devel:api", ":plugin-devel:operation-ksp")
project(":plugin-devel").projectDir = file("../../..")
project(":plugin-devel:api").projectDir = file("../../../api")
project(":plugin-devel:operation-ksp").projectDir = file("../../../operation-ksp")
