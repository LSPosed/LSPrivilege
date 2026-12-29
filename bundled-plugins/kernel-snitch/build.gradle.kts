import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import org.gradle.api.tasks.Sync

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.plugin-sdk")
}

kotlin {
    android {
        namespace = "org.lsposed.lsprivilege.firstparty.kernelsnitch"
        compileSdk = 37
        minSdk = 31
        withHostTest {}
        lint {
            warningsAsErrors = true
            disable += setOf("ChromeOsAbiSupport", "GradleDependency", "NewerVersionAvailable")
        }

    }
    jvm()
    jvmToolchain(21)
    sourceSets {
        listOf(androidMain.get(), jvmMain.get()).forEach {
            it.kotlin.srcDir("src/main/kotlin")
            it.resources.srcDirs("src/main/resources", "src/main/pluginResources")
        }
        getByName("androidHostTest") {
            kotlin.srcDir("src/test/kotlin")
            resources.srcDir("src/test/resources")
        }
    }
}
val androidComponents = extensions.getByType<KotlinMultiplatformAndroidComponentsExtension>()

lsprivilegePlugin {
    group = "org.lsposed.lsprivilege.firstparty"
    id = "kernel-snitch"
    version = "1.0.0"

}

dependencies {
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", project(":plugin-devel:api")) }
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", "org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0") }
    add("androidHostTestImplementation", "org.jetbrains.kotlin:kotlin-test-junit5:2.4.20")
    add("androidHostTestImplementation", "org.junit.jupiter:junit-jupiter:6.0.1")
    add("androidHostTestRuntimeOnly", "org.junit.platform:junit-platform-launcher:6.0.1")
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }

// This plugin owns native compilation. The SDK consumes only the resulting AAR files.
val nativeSdk = androidComponents.sdkComponents.sdkDirectory
val nativeCmake = nativeSdk.map { it.file("cmake/3.22.1/bin/cmake").asFile.absolutePath }
val nativeNinja = nativeSdk.map { it.file("cmake/3.22.1/bin/ninja").asFile.absolutePath }
val nativeToolchain = nativeSdk.map { it.file("ndk/30.0.16248370/build/cmake/android.toolchain.cmake").asFile.absolutePath }
androidComponents.onVariants { variant ->
    listOf("arm64-v8a").forEach { abi ->
        val suffix = abi.replace("-", "_")
        val cmakeDirectory = layout.buildDirectory.dir("native/$abi")
        val nativeDirectory = objects.directoryProperty().apply {
            set(layout.buildDirectory.dir("generated/native/$abi/jni"))
        }
        val configureNative = tasks.register<Exec>("configureNative_$suffix") {
            inputs.file("src/main/cpp/CMakeLists.txt")
            inputs.file(nativeToolchain)
            inputs.property("minimumApi", variant.minSdk.apiLevel)
            outputs.file(cmakeDirectory.map { it.file("CMakeCache.txt") })
            commandLine(nativeCmake.get(), "-S", layout.projectDirectory.dir("src/main/cpp").asFile,
                "-B", cmakeDirectory.get().asFile, "-G", "Ninja",
                "-DCMAKE_MAKE_PROGRAM=${nativeNinja.get()}",
                "-DCMAKE_TOOLCHAIN_FILE=${nativeToolchain.get()}",
                "-DANDROID_ABI=$abi", "-DANDROID_PLATFORM=android-${variant.minSdk.apiLevel}",
                "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
                "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${nativeDirectory.get().dir(abi).asFile}", "-DKS_BUILD_TESTS=OFF")
        }
        val buildNative = tasks.register<Exec>("buildNative_$suffix") {
            dependsOn(configureNative)
            inputs.dir("src/main/cpp")
            inputs.dir("src/test/cpp")
            outputs.dir(nativeDirectory)
            commandLine(nativeCmake.get(), "--build", cmakeDirectory.get().asFile, "--parallel", "2")
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildNative) { nativeDirectory }
    }
}

tasks.register<Sync>("stageKernelSnitchA301soDeviceTest") {
    group = "verification"
    description = "Builds and stages the A301SO ARM64 KernelSnitch device-test executable."
    dependsOn("buildNative_arm64_v8a")
    from(layout.buildDirectory.file("native/arm64-v8a/kernel_snitch_a301so_device_test"))
    into(layout.buildDirectory.dir("outputs/deviceTest/androidArm64"))
}

// Native compilation is owned by this plugin; the SDK reads the resulting JAR resources.
val desktopOs = System.getProperty("os.name").lowercase()
val desktopArch = System.getProperty("os.arch").let {
    when (it) { "amd64", "x86_64" -> "x86-64"; "arm64", "aarch64" -> "aarch64"; else -> it }
}
val desktopPrefix = when {
    desktopOs.startsWith("mac") -> "darwin-$desktopArch"
    desktopOs.startsWith("windows") -> "win32-$desktopArch"
    desktopOs.startsWith("linux") -> "linux-$desktopArch"
    else -> error("Native build is not configured for $desktopOs")
}
if (desktopOs.startsWith("linux")) {
val desktopNativeDirectory = layout.buildDirectory.dir("generated/desktop-native")
val desktopNativeBuild = layout.buildDirectory.dir("native/desktop")
val desktopJava = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
val configureDesktopNative = tasks.register<Exec>("configureDesktopNative") {
    inputs.file("src/main/cpp/CMakeLists.txt")
    outputs.file(desktopNativeBuild.map { it.file("CMakeCache.txt") })
    environment("JAVA_HOME", desktopJava.get().metadata.installationPath.asFile)
    commandLine(nativeCmake.get(), "-S", layout.projectDirectory.dir("src/main/cpp").asFile,
        "-B", desktopNativeBuild.get().asFile, "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
        "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${desktopNativeDirectory.get().dir("native/$desktopPrefix").asFile}",
        "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY=${desktopNativeDirectory.get().dir("native/$desktopPrefix").asFile}",
        "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY_RELWITHDEBINFO=${desktopNativeDirectory.get().dir("native/$desktopPrefix").asFile}",
        "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY_RELWITHDEBINFO=${desktopNativeDirectory.get().dir("native/$desktopPrefix").asFile}")
}
val buildDesktopNative = tasks.register<Exec>("buildDesktopNative") {
    dependsOn(configureDesktopNative)
    inputs.dir("src/main/cpp")
    val output = desktopNativeDirectory.map { it.dir("native/$desktopPrefix").asFile }
    outputs.dir(desktopNativeDirectory)
    doFirst { check(output.get().isDirectory || output.get().mkdirs()) }
    commandLine(nativeCmake.get(), "--build", desktopNativeBuild.get().asFile, "--config", "RelWithDebInfo", "--parallel", "2")
}
kotlin.sourceSets.named("jvmMain") { resources.srcDir(buildDesktopNative) }
}
