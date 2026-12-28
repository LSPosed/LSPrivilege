// Build this same bundled plugin independently against a published SDK.
pluginManagement {
    repositories {
        maven { url = uri(providers.gradleProperty("pluginSdkPublishRepository").get()) }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("org.lsposed.lsprivilege.plugin-sdk") version providers.gradleProperty("pluginSdkVersion").get()
        id("com.android.library") version "9.5.3"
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
rootProject.name = "diagnose-plan-provider"
