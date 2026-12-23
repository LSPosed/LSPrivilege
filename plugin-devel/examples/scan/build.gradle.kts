import org.lsposed.lsprivilege.buildlogic.pluginpackage.AndroidPluginExtension

plugins {
    base
    id("org.lsposed.lsprivilege.android-plugin") apply false
}

subprojects {
    group = "example.scan"
    version = "1.0.0"
    plugins.withId("org.lsposed.lsprivilege.android-plugin") {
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
    dependsOn(subprojects.map { "${it.path}:androidPluginDistribution" })
}
