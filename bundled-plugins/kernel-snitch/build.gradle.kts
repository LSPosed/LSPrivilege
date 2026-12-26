import org.gradle.api.tasks.Sync

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.android-plugin")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

android {
    namespace = "org.lsposed.lsprivilege.firstparty.kernelsnitch"
    compileSdk = 37
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 31
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += "-DKS_BUILD_TESTS=OFF"
                targets += listOf("lsprivilege_kernel_snitch", "kernel_snitch_a301so_device_test")
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildFeatures { buildConfig = false }
    lint {
        warningsAsErrors = true
        disable += setOf("ChromeOsAbiSupport", "GradleDependency", "NewerVersionAvailable")
    }
}

dependencies {
    implementation(project(":plugin-devel:api"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5:2.4.20")
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }

androidPlugin { minSdk.set(31) }

val deviceTestExecutables = fileTree(layout.buildDirectory.dir("intermediates/cxx")) {
    include("RelWithDebInfo/**/obj/arm64-v8a/kernel_snitch_a301so_device_test")
}
tasks.register<Sync>("stageKernelSnitchA301soDeviceTest") {
    group = "verification"
    description = "Builds and stages the A301SO ARM64 KernelSnitch device-test executable."
    dependsOn("externalNativeBuildRelease")
    from(deviceTestExecutables) {
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("outputs/deviceTest/androidArm64"))
}
