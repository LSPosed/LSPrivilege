// Build this same bundled plugin independently against a published SDK.
pluginManagement {
    repositories {
        maven { url = uri(providers.gradleProperty("pluginSdkPublishRepository").get()) }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("org.jetbrains.kotlin.multiplatform") version "2.5.0"
        id("com.android.kotlin.multiplatform.library") version "9.5.3"
        id("org.lsposed.lsprivilege.plugin-sdk") version providers.gradleProperty("pluginSdkVersion").get()
        id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0"
    }
}
dependencyResolutionManagement {
    repositories {
        maven { url = uri(providers.gradleProperty("pluginSdkPublishRepository").get()) }
        google()
        mavenCentral()
    }
}
// The plugin id is independent of this Gradle consumer project name.
rootProject.name = "diagnose-provider-consumer"
