pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "lsprivilege-sdk"

include(":sdk-core")
project(":sdk-core").projectDir = file("../sdk-core")
