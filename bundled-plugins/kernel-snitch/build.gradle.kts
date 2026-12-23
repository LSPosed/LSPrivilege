import org.gradle.api.tasks.Sync

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.plugin-package")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

android {
    namespace = "org.lsposed.lsprivilege.firstparty.kernelsnitch"
    compileSdk = 37
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 31
        ndk {
            abiFilters += "arm64-v8a"
        }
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
    buildFeatures {
        buildConfig = false
    }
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
    lsprivilegeOperationProcessor(project(":plugin-devel:operation-ksp"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

val releaseAar = layout.buildDirectory.file("outputs/aar/kernel-snitch-release.aar")
val stagedCode = layout.buildDirectory.file("outputs/plugin/code/kernel-snitch.jar")
val stagedAndroidArm64 = layout.buildDirectory.file(
    "outputs/plugin/native/androidArm64/liblsprivilege_kernel_snitch.so",
)

val stageKernelSnitchCode = tasks.register<Sync>("stageKernelSnitchCode") {
    dependsOn("bundleReleaseAar")
    from(releaseAar.map(::zipTree)) {
        include("classes.jar")
        rename { "kernel-snitch.jar" }
    }
    into(stagedCode.map { it.asFile.parentFile })
}

val stageKernelSnitchAndroidArm64 = tasks.register<Sync>("stageKernelSnitchAndroidArm64") {
    dependsOn("bundleReleaseAar")
    from(releaseAar.map(::zipTree)) {
        include("jni/arm64-v8a/liblsprivilege_kernel_snitch.so")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(stagedAndroidArm64.map { it.asFile.parentFile })
}

val deviceTestExecutables = fileTree(layout.buildDirectory.dir("intermediates/cxx")) {
    include("RelWithDebInfo/**/obj/arm64-v8a/kernel_snitch_a301so_device_test")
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

val kernelSnitchCodeArtifact = files(stagedCode).builtBy(stageKernelSnitchCode)
val kernelSnitchNativeArtifact = files(stagedAndroidArm64).builtBy(stageKernelSnitchAndroidArm64)

lsprivilegePluginPackage {
    sourceManifest.set(layout.projectDirectory.file("plugin.conf"))
    operationModuleId.set("kernel-snitch")
    targets {
        register("androidArm64") {
            platform.set("ANDROID")
            architecture.set("ARM64")
            minPlatform.set(31)
            operationOutputs.from(tasks.named("kspReleaseKotlin"))
            artifacts {
                register("kernelSnitchCode") {
                    moduleId.set("kernel-snitch")
                    role.set("CODE")
                    from(kernelSnitchCodeArtifact)
                }
                register("kernelSnitchNative") {
                    moduleId.set("kernel-snitch")
                    role.set("NATIVE")
                    logicalName.set("lsprivilege_kernel_snitch")
                    from(kernelSnitchNativeArtifact)
                }
            }
        }
    }
}
