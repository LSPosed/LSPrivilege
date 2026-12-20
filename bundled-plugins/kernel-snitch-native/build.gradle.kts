import org.gradle.api.tasks.Sync

plugins {
    id("com.android.library")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("bundled-plugins/kernel-snitch-native"))

android {
    namespace = "org.lsposed.lsprivilege.firstparty.kernelsnitch.nativeproducer"
    compileSdk = 37
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 31
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DGLKS_BUILD_TESTS=OFF")
                targets += listOf("lsprivilege_kernel_snitch", "glks_a301so_device_test")
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildFeatures {
        buildConfig = false
    }
}

val releaseAar = layout.buildDirectory.file("outputs/aar/kernel-snitch-native-release.aar")
val stagedAndroidArm64 = layout.buildDirectory.dir("outputs/native/androidArm64")
val stageKernelSnitchAndroidArm64 = tasks.register<Sync>("stageKernelSnitchAndroidArm64") {
    dependsOn("bundleReleaseAar")
    from(releaseAar.map(::zipTree)) {
        include("jni/arm64-v8a/liblsprivilege_kernel_snitch.so")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(stagedAndroidArm64)
}

val deviceTestExecutables = fileTree(layout.buildDirectory.dir("intermediates/cxx")) {
    include("RelWithDebInfo/**/obj/arm64-v8a/glks_a301so_device_test")
}
val stageKernelSnitchA301soDeviceTest = tasks.register<Sync>(
    "stageKernelSnitchA301soDeviceTest",
) {
    group = "verification"
    description = "Builds and stages the A301SO ARM64 KernelSnitch device-test executable."
    dependsOn("externalNativeBuildRelease")
    from(deviceTestExecutables) {
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("outputs/deviceTest/androidArm64"))
}

val kernelSnitchAndroidArm64Elements = configurations.create("kernelSnitchAndroidArm64Elements") {
    isCanBeConsumed = true
    isCanBeResolved = false
}

artifacts {
    add(kernelSnitchAndroidArm64Elements.name, stagedAndroidArm64.map {
        it.file("liblsprivilege_kernel_snitch.so")
    }) {
        builtBy(stageKernelSnitchAndroidArm64)
        type = "so"
    }
}

val hostCmakeOutput = layout.buildDirectory.dir("cmake/host")
val configureKernelSnitchNativeHost = tasks.register<Exec>("configureKernelSnitchNativeHost") {
    inputs.files(fileTree("src/main/cpp") { include("**/*.c", "**/*.h", "CMakeLists.txt") })
    inputs.files(fileTree("src/test/cpp") { include("**/*.c", "**/*.h") })
    outputs.file(hostCmakeOutput.map { it.file("CMakeCache.txt") })
    commandLine(
        "cmake", "-S", file("src/main/cpp").absolutePath,
        "-B", hostCmakeOutput.get().asFile.absolutePath,
        "-DGLKS_BUILD_TESTS=ON",
    )
}
val buildKernelSnitchNativeHost = tasks.register<Exec>("buildKernelSnitchNativeHost") {
    dependsOn(configureKernelSnitchNativeHost)
    inputs.file(hostCmakeOutput.map { it.file("CMakeCache.txt") })
    inputs.files(fileTree("src/main/cpp") { include("**/*.c", "**/*.h", "CMakeLists.txt") })
    inputs.files(fileTree("src/test/cpp") { include("**/*.c", "**/*.h") })
    outputs.file(hostCmakeOutput.map { it.file("glks_contract_test") })
    commandLine("cmake", "--build", hostCmakeOutput.get().asFile.absolutePath, "--parallel")
}
tasks.register<Exec>("kernelSnitchNativeHostTest") {
    group = "verification"
    description = "Builds and runs host-portable KernelSnitch contract tests."
    dependsOn(buildKernelSnitchNativeHost)
    commandLine("ctest", "--test-dir", hostCmakeOutput.get().asFile.absolutePath, "--output-on-failure")
}
