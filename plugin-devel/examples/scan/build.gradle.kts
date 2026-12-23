import org.lsposed.lsprivilege.buildlogic.pluginpackage.AndroidPluginExtension
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.attributes.java.TargetJvmEnvironment

plugins {
    base
    id("com.android.library") version "9.1.0" apply false
    id("org.lsposed.lsprivilege.android-plugin") apply false
}

subprojects {
    group = "example.scan"
    version = "1.0.0"
    plugins.withId("org.lsposed.lsprivilege.android-plugin") {
        configurations.named("androidPluginBundleElements") {
            attributes {
                attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
                attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
                attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
                attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(TargetJvmEnvironment.ANDROID))
            }
        }
        extensions.configure<AndroidPluginExtension> {
            compileSdk.set(rootProject.providers.gradleProperty("scanCompileSdk"))
            buildToolsVersion.set(rootProject.providers.gradleProperty("scanBuildTools"))
            minSdk.set(rootProject.providers.gradleProperty("scanMinSdk").map(String::toInt))
            rootProject.providers.gradleProperty("scanAndroidSdk").orNull?.let { sdkDirectory.set(file(it)) }
        }
        dependencies {
            add("implementation", "org.lsposed.lsprivilege.local:lsprivilege-plugin-api:1.0.0")
            add("androidPluginProcessor", "org.lsposed.lsprivilege.local:operation-ksp:1.0.0")
        }
    }
}

tasks.assemble {
    dependsOn(subprojects.filter { it.name != "scan-helper" }.map { "${it.path}:androidPluginDistribution" })
}
