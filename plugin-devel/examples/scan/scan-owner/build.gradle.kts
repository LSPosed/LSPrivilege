plugins {
    id("com.android.library")
    id("org.lsposed.lsprivilege.android-plugin")
}

android {
    namespace = "example.scan.owner"
    compileSdk = 37
    ndkVersion = "30.0.16248370"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildToolsVersion = rootProject.providers.gradleProperty("scanBuildTools").get()
    defaultConfig {
        minSdk = rootProject.providers.gradleProperty("scanMinSdk").get().toInt()
        ndk { abiFilters += "arm64-v8a" }
    }
}

// A file dependency is embedded by AGP; a module dependency remains an external dependency.
val embeddedJar by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}


dependencies {
    implementation(project(":scan-api"))
    add(embeddedJar.name, project(":scan-helper"))
    implementation(files(embeddedJar))
}

androidPlugin {
    exportedPackages.add("example.scan.owner;version=1.0.0")
    content {
        file("about", "example/scan/owner/about.txt", "text/plain")
        localization("example.scan.owner", "en", "example/scan/owner/i18n/en.properties", default = true)
    }
}
