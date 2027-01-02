import org.jetbrains.kotlin.konan.target.HostManager
import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.lsposed.lsprivilege.plugin-sdk")
}

kotlin {
    android {
        namespace = "org.lsposed.lsprivilege.firstparty.diagnose"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 31
        withHostTest {}
    }
    jvm()
    jvmToolchain(21)
    sourceSets {
        listOf(androidMain.get(), jvmMain.get()).forEach {
            it.kotlin.srcDir("src/main/kotlin")
        }
    }
}
val androidComponents = extensions.getByType<KotlinMultiplatformAndroidComponentsExtension>()

dependencies {
    listOf("androidMain", "jvmMain").forEach { source ->
        add("${source}Implementation", project(":plugin-devel:api"))
        add("${source}Implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    }
    add("androidHostTestImplementation", "junit:junit:4.13.2")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

lsprivilegePlugin {
    authorPackage = "org.lsposed"
    groupPackage = "org.lsposed.lsprivilege.firstparty"
    id = "diagnose"
    versionCode = rootProject.extra["repositoryVersionCode"] as Long
    presentation {
        versionName = "1.0.0"
        author = "LSPrivilege contributors"
        displayName = "Diagnose"
        description = "Checks native identity, logs and Payload/Finish handoff."
    }
}

tasks.named<org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidPluginRemoteRepositoryTask>("androidPluginRemoteRepository") {
    generation.set(providers.gradleProperty("pluginRepositoryGeneration").map(String::toLong).orElse(1L))
}

// This plugin owns native compilation. The SDK consumes only the resulting AAR files.
val nativeSdk = androidComponents.sdkComponents.sdkDirectory
val nativeCmake = nativeSdk.map { it.file("cmake/3.22.1/bin/cmake").asFile.absolutePath }
val nativeNinja = nativeSdk.map { it.file("cmake/3.22.1/bin/ninja").asFile.absolutePath }
val nativeToolchain = nativeSdk.map { it.file("ndk/30.0.16248370/build/cmake/android.toolchain.cmake").asFile.absolutePath }
androidComponents.onVariants { variant ->
    listOf("arm64-v8a", "x86_64").forEach { abi ->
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
                "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${nativeDirectory.get().dir(abi).asFile}")
        }
        val buildNative = tasks.register<Exec>("buildNative_$suffix") {
            dependsOn(configureNative)
            inputs.dir("src/main/cpp")
            inputs.dir(rootProject.file("plugin-devel/native-source/common"))

            outputs.dir(nativeDirectory)
            commandLine(nativeCmake.get(), "--build", cmakeDirectory.get().asFile, "--parallel", "2")
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildNative) { nativeDirectory }
    }
}

// Native compilation remains local; the SDK packages the declared task output.
val desktopNativeDirectory = layout.buildDirectory.dir("native/desktop/libraries")
val desktopNativeBuild = layout.buildDirectory.dir("native/desktop")
val desktopJava = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
val configureDesktopNative = tasks.register<Exec>("configureDesktopNative") {
    inputs.file("src/main/cpp/CMakeLists.txt")
    outputs.file(desktopNativeBuild.map { it.file("CMakeCache.txt") })
    environment("JAVA_HOME", desktopJava.get().metadata.installationPath.asFile)
    commandLine(nativeCmake.get(), "-S", layout.projectDirectory.dir("src/main/cpp").asFile,
        "-B", desktopNativeBuild.get().asFile, "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
        "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${desktopNativeDirectory.get().asFile}",
        "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY=${desktopNativeDirectory.get().asFile}",
        "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY_RELWITHDEBINFO=${desktopNativeDirectory.get().asFile}",
        "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY_RELWITHDEBINFO=${desktopNativeDirectory.get().asFile}")
}
val buildDesktopNative = tasks.register<Exec>("buildDesktopNative") {
    dependsOn(configureDesktopNative)
    inputs.dir("src/main/cpp")
    inputs.dir(rootProject.file("plugin-devel/native-source/common"))
    val output = desktopNativeDirectory.map { it.asFile }
    outputs.dir(desktopNativeDirectory)
    doFirst { check(output.get().isDirectory || output.get().mkdirs()) }
    commandLine(nativeCmake.get(), "--build", desktopNativeBuild.get().asFile, "--config", "RelWithDebInfo", "--parallel", "2")
}
lsprivilegePlugin { nativeLibrary(buildDesktopNative, target = HostManager.host) }
