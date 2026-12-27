plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.plugin-sdk")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

android {
    namespace = "org.lsposed.lsprivilege.firstparty.diagnose.planprovider"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "30.0.16248370"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    defaultConfig {
        minSdk = 31
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // The state library belongs to the Diagnose dependency bundle.
    packaging.jniLibs.excludes += "**/libdiagnose_state.so"
}

dependencies {
    implementation(project(":plugin-devel:api"))
    compileOnly(project(mapOf("path" to ":bundled-plugins:diagnose", "configuration" to "androidPluginJvmApiElements")))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    add(
        "androidPluginBundles",
        project(mapOf(
            "path" to ":bundled-plugins:diagnose",
            "configuration" to "androidPluginBundleElements",
        )),
    )
}
