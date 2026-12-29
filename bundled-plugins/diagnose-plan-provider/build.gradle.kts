import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.plugin-sdk")
}

kotlin {
    android {
        namespace = "org.lsposed.lsprivilege.firstparty.diagnose.planprovider"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 31
        withHostTest {}
        packaging.jniLibs.excludes += "**/libdiagnose_state.so"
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

// Standalone publication consumption builds the same source, without overwriting root-build outputs.
if (rootProject == project) layout.buildDirectory.set(layout.projectDirectory.dir("build/standalone"))

val precompiledFunctions = configurations.create("precompiledFunctions") {
    isCanBeConsumed = false
    isTransitive = false
}
val preparePrecompiledFunctions by tasks.registering(Sync::class) {
    from(precompiledFunctions) { rename { "commons-lang3.jar" }; into("libs") }
    into(layout.buildDirectory.dir("generated/precompiled-functions"))
}
val precompiledFunctionDirectory = objects.directoryProperty().apply {
    set(layout.dir(preparePrecompiledFunctions.map { it.destinationDir }))
}

val privateJna = configurations.create("privateJna") { isTransitive = false }
val preparePrivateJna by tasks.registering(Sync::class) {
    val archive = zipTree(privateJna.elements.map { it.single().asFile })
    from(archive) {
        include("classes.jar")
        rename("classes.jar", "jna.jar")
        into("resources/libs")
    }
    from(archive) {
        include("jni/arm64-v8a/libjnidispatch.so", "jni/x86_64/libjnidispatch.so")
    }
    into(layout.buildDirectory.dir("generated/private-jna"))
}
val privateJnaDirectory = objects.directoryProperty().apply {
    set(layout.dir(preparePrivateJna.map { it.destinationDir.resolve("resources") }))
}
val privateJnaNativeDirectory = objects.directoryProperty().apply {
    set(layout.dir(preparePrivateJna.map { it.destinationDir.resolve("jni") }))
}

androidComponents.onVariants { variant ->
    variant.sources.resources?.addGeneratedSourceDirectory(preparePrecompiledFunctions) { precompiledFunctionDirectory }
    variant.sources.resources?.addGeneratedSourceDirectory(preparePrivateJna) { privateJnaDirectory }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(preparePrivateJna) { privateJnaNativeDirectory }
}

lsprivilegePlugin {
    group = "org.lsposed.lsprivilege.firstparty"
    id = "diagnose-plan-provider"
    version = "1.0.0"

}

dependencies {
    add(precompiledFunctions.name, "org.apache.commons:commons-lang3:3.18.0")
    listOf("androidMain", "jvmMain").forEach { add("${it}CompileOnly", files(precompiledFunctions)) }
    add(privateJna.name, "net.java.dev.jna:jna:5.19.1@aar")
    add("androidMainCompileOnly", rootProject.findProject(":bundled-plugins:diagnose")?.let {
        project(mapOf("path" to it.path, "configuration" to "androidPluginJvmApiElements"))
    } ?: "org.lsposed.lsprivilege.firstparty:diagnose:1.0.0:jvm@jar")
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2") }
    add(
        "androidPluginBundles",
        rootProject.findProject(":bundled-plugins:diagnose")?.let {
            project(mapOf("path" to it.path, "configuration" to "androidPluginBundleElements"))
        } ?: "org.lsposed.lsprivilege.firstparty:diagnose:1.0.0:android@jar",
    )
}

val primaryAndroid = tasks.named<org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidDexBundleTask>("androidPluginBundle")
val versionTwoAndroid = tasks.register<org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidDexBundleTask>("diagnoseProviderVersionTwoBundle") {
    jvmBundle.set(primaryAndroid.flatMap { it.jvmBundle })
    dataJson.set(primaryAndroid.flatMap { it.dataJson })
    modulesJson.set(primaryAndroid.flatMap { it.modulesJson })
    releaseJson.set(primaryAndroid.flatMap { it.releaseJson }.map { source ->
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val release = mapper.readTree(source) as com.fasterxml.jackson.databind.node.ObjectNode
        release.put("version", "2.0.0")
        mapper.writeValueAsString(release)
    })
    pluginDependencyCandidatesJson.set(primaryAndroid.flatMap { it.pluginDependencyCandidatesJson })
    hostApiJson.set(primaryAndroid.flatMap { it.hostApiJson })
    resolvedCompileArtifacts.from(primaryAndroid.map { it.resolvedCompileArtifacts })
    androidPluginArtifacts.from(primaryAndroid.map { it.androidPluginArtifacts })
    hostPluginApiArtifacts.from(primaryAndroid.map { it.hostPluginApiArtifacts })
    hostPluginUiApiArtifacts.from(primaryAndroid.map { it.hostPluginUiApiArtifacts })
    compileSdk.set(primaryAndroid.flatMap { it.compileSdk })
    d8Jar.set(primaryAndroid.flatMap { it.d8Jar })
    androidJar.set(primaryAndroid.flatMap { it.androidJar })
    javaExecutable.set(primaryAndroid.flatMap { it.javaExecutable })
    libraries.from(primaryAndroid.map { it.libraries })
    classpath.from(primaryAndroid.map { it.classpath })
    minSdk.set(primaryAndroid.flatMap { it.minSdk })
    androidBundle.set(layout.buildDirectory.file("outputs/android-plugin/diagnose-plan-provider-2.0.0-android.jar"))
}
val versionTwoDistribution = tasks.register<Zip>("diagnoseProviderVersionTwoDistribution") {
    dependsOn(tasks.named<Zip>("androidPluginDistribution"))
    from(zipTree(layout.buildDirectory.file("outputs/android-plugin/diagnose-plan-provider-${project.version}-android.zip").get().asFile)) {
        exclude("org/lsposed/lsprivilege/firstparty/diagnose-plan-provider/1.0.0/diagnose-plan-provider-1.0.0-android.jar")
    }
    from(versionTwoAndroid.flatMap { it.androidBundle }) {
        into("org/lsposed/lsprivilege/firstparty/diagnose-plan-provider/2.0.0")
    }
    destinationDirectory.set(layout.buildDirectory.dir("outputs/android-plugin"))
    archiveFileName.set("diagnose-plan-provider-2.0.0-android.zip")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
configurations.create("diagnoseProviderVersionTwoDistributionElements") {
    isCanBeResolved = false
    isCanBeConsumed = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, "lsprivilege-distribution"))
    outgoing.artifact(versionTwoDistribution.flatMap { it.archiveFile })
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
            inputs.dir("../diagnose/src/main/cpp")
            outputs.dir(nativeDirectory)
            commandLine(nativeCmake.get(), "--build", cmakeDirectory.get().asFile, "--parallel", "2")
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildNative) { nativeDirectory }
    }
}

// The ordinary JVM compilation and its matching distribution carry the same exact dependency.
dependencies {
    add("jvmMainCompileOnly", rootProject.findProject(":bundled-plugins:diagnose")?.let {
        project(mapOf("path" to it.path, "configuration" to "jvmRuntimeElements"))
    } ?: "org.lsposed.lsprivilege.firstparty:diagnose-jvm:1.0.0")
    add("jvmPluginBundles", rootProject.findProject(":bundled-plugins:diagnose")?.let {
        project(mapOf("path" to it.path, "configuration" to "jvmPluginBundleElements"))
    } ?: "org.lsposed.lsprivilege.firstparty:diagnose:1.0.0:jvm-plugin@jar")
}
kotlin.sourceSets.named("jvmMain") { resources.srcDir(preparePrecompiledFunctions) }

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
    inputs.dir("../diagnose/src/main/cpp")
    val output = desktopNativeDirectory.map { it.dir("native/$desktopPrefix").asFile }
    outputs.dir(desktopNativeDirectory)
    doFirst { check(output.get().isDirectory || output.get().mkdirs()) }
    commandLine(nativeCmake.get(), "--build", desktopNativeBuild.get().asFile, "--config", "RelWithDebInfo", "--parallel", "2")
}
kotlin.sourceSets.named("jvmMain") { resources.srcDir(buildDesktopNative) }

tasks.named<Copy>("jvmProcessResources") { exclude("native/*/libdiagnose_state.*", "native/*/diagnose_state.dll") }
