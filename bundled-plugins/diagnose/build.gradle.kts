import org.jetbrains.kotlin.konan.target.HostManager
import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidDexBundleTask

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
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
            it.resources.srcDirs("src/main/resources", "src/main/pluginResources")
        }
        getByName("androidHostTest") {
            kotlin.srcDir("src/test/kotlin")
            resources.srcDir("src/test/resources")
        }
    }
}
val androidComponents = extensions.getByType<KotlinMultiplatformAndroidComponentsExtension>()

val moduleProbeClasses = tasks.register<JavaCompile>("compileModuleProbe") {
    source(layout.projectDirectory.dir("src/moduleProbe/java"))
    classpath = files()
    destinationDirectory.set(layout.buildDirectory.dir("classes/module-probe"))
    javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    options.release.set(17)
}
val moduleProbeJar = tasks.register<Jar>("packageModuleProbe") {
    from(moduleProbeClasses.flatMap { it.destinationDirectory })
    archiveFileName.set("diagnose-module-probe.jar")
    destinationDirectory.set(layout.buildDirectory.dir("generated/module-probe/resources/libs"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
val moduleProbeResources = objects.directoryProperty().apply {
    set(layout.dir(moduleProbeJar.map { it.destinationDirectory.get().asFile.parentFile }))
}
androidComponents.onVariants { variant ->
    variant.sources.resources?.addGeneratedSourceDirectory(moduleProbeJar) { moduleProbeResources }
}
kotlin.sourceSets.getByName("jvmMain").resources.srcDir(files(moduleProbeResources).builtBy(moduleProbeJar))

fun privateJavaCpp(name: String, release: String) = configurations.create(name) {
    isCanBeConsumed = false
    isTransitive = false
}.also { configuration ->
    dependencies.add(configuration.name, "org.bytedeco:javacpp:$release")
    dependencies.add(configuration.name, "org.bytedeco:javacpp:$release:android-arm64")
    dependencies.add(configuration.name, "org.bytedeco:javacpp:$release:android-x86_64")
}
val javaCppOne = privateJavaCpp("privateJavaCppOne", "1.5.13")
val javaCppTwo = privateJavaCpp("privateJavaCppTwo", "1.5.14")
fun prepareJavaCpp(name: String, artifacts: Configuration) = tasks.register<Sync>(name) {
    from(artifacts) {
        include("javacpp-*.jar")
        exclude("*-android-*.jar")
        rename { "javacpp.jar" }
        into("resources/libs")
    }
    listOf("android-arm64", "android-x86_64").forEach { classifier ->
        from(zipTree(artifacts.elements.map { files ->
            files.single { it.asFile.name.endsWith("-$classifier.jar") }.asFile
        })) {
            include("lib/*/libjnijavacpp.so")
            eachFile { path = path.replaceFirst("lib/", "jni/") }
            includeEmptyDirs = false
        }
    }
    into(layout.buildDirectory.dir("generated/$name"))
}
val prepareJavaCppOne = prepareJavaCpp("prepareJavaCppOne", javaCppOne)
val prepareJavaCppTwo = prepareJavaCpp("prepareJavaCppTwo", javaCppTwo)
val javaCppResources = objects.directoryProperty().apply {
    set(layout.dir(prepareJavaCppOne.map { it.destinationDir.resolve("resources") }))
}
val javaCppNatives = objects.directoryProperty().apply {
    set(layout.dir(prepareJavaCppOne.map { it.destinationDir.resolve("jni") }))
}
androidComponents.onVariants { variant ->
    variant.sources.resources?.addGeneratedSourceDirectory(prepareJavaCppOne) { javaCppResources }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(prepareJavaCppOne) { javaCppNatives }
}

dependencies {
    listOf("androidMain", "jvmMain").forEach { add("${it}CompileOnly", kotlin("reflect")) }
    add("androidMainCompileOnly", "org.bytedeco:javacpp:1.5.13")
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", project(":plugin-devel:api")) }
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", project(":plugin-devel:ui-api")) }
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", "org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0") }
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2") }
    listOf("androidMain", "jvmMain").forEach { add("${it}Implementation", "org.jetbrains.compose.material3:material3:1.13.0") }
    add("androidHostTestImplementation", "junit:junit:4.13.2")
    add("androidHostTestRuntimeOnly", project(":bundled-plugins:diagnose-plan-provider"))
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
        description = "Checks the installed plugin Host and its available services."
    }

    data {
        resource("diagnose.packaged-plan", "diagnose.packaged-plan", "org.lsposed.lsprivilege.firstparty.diagnose.plan",
            "Bundled plan", "application/json")
        artifact("diagnose.fixture", "diagnose.fixture", "diagnose.packaged", "Bundled Diagnose fixture", "text/plain")
    }
    content {
        file("diagnose.packaged-plan", "diagnose-package-plan.json", "application/json")
        file("diagnose.fixture", "diagnose-fixture.txt", "text/plain")
        localization("diagnose", "en", "diagnose-en.json", default = true)
        localization("diagnose", "zh-Hans", "diagnose-zh-Hans.json")
    }
    module("diagnose.data") {
        content("diagnose.fixture")
    }
    module("diagnose.environment") {
        codeRoot("libs/diagnose-module-probe.jar")
    }
}

// A second real distribution of this plugin exercises caller selection and late resource loading.
val versionTwoPrivateJna = configurations.create("versionTwoPrivateJna") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies.add(versionTwoPrivateJna.name, "net.java.dev.jna:jna:5.19.1@aar")
val primaryAndroid = tasks.named<AndroidDexBundleTask>("androidPluginBundle")
val versionTwoJvm = tasks.register<Jar>("diagnoseVersionTwoJar") {
    from(primaryAndroid.flatMap { it.jvmBundle }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/lsprivilege/plugin-producer.json", "diagnose-version.txt", "diagnose-package-plan.json", "libs/javacpp.jar", "jni/*/libjnijavacpp.so")
    }
    from(layout.projectDirectory.dir("src/test/pluginResources"))
    from(prepareJavaCppTwo.map { it.destinationDir.resolve("resources") })
    from(prepareJavaCppTwo.map { it.destinationDir }) { include("jni/**") }
    val privateJna = zipTree(versionTwoPrivateJna.elements.map { it.single().asFile })
    from(privateJna) {
        include("classes.jar")
        rename("classes.jar", "jna.jar")
        into("libs")
    }
    from(privateJna) { include("jni/arm64-v8a/libjnidispatch.so", "jni/x86_64/libjnidispatch.so") }
    archiveBaseName.set("diagnose")
    archiveVersion.set("2.0.0")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
val versionTwoAndroid = tasks.register<AndroidDexBundleTask>("diagnoseVersionTwoBundle") {
    jvmBundle.set(versionTwoJvm.flatMap { it.archiveFile })
    dataJson.set(primaryAndroid.flatMap { it.dataJson })
    presentationJson.set(primaryAndroid.flatMap { it.presentationJson }.map { source ->
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val presentation = mapper.readTree(source) as com.fasterxml.jackson.databind.node.ObjectNode
        presentation.put("versionCode", presentation.get("versionCode").asLong() + 1L)
        presentation.put("versionName", "2.0.0")
        mapper.writeValueAsString(presentation)
    })
    modulesJson.set(primaryAndroid.flatMap { it.modulesJson }.map { source ->
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val modules = mapper.readTree(source) as com.fasterxml.jackson.databind.node.ArrayNode
        val main = modules.single { it.path("id").asText() == "main" } as com.fasterxml.jackson.databind.node.ObjectNode
        main.putArray("codeRoots").also { roots ->
            listOf(".", "libs/jna.jar", "libs/javacpp.jar").forEach(roots::add)
        }
        main.put("codeRootsExplicit", true)
        mapper.writeValueAsString(modules)
    })
    identityJson.set(primaryAndroid.flatMap { it.identityJson }.map { source ->
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val release = mapper.readTree(source) as com.fasterxml.jackson.databind.node.ObjectNode
        release.put("versionCode", release.get("versionCode").asLong() + 1L)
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
    androidBundle.set(layout.buildDirectory.file("outputs/android-plugin/diagnose-2.0.0-android.jar"))
}
val versionTwoDistribution = tasks.register<Zip>("diagnoseVersionTwoDistribution") {
    inputs.property("pluginMaterialPath", versionTwoAndroid.flatMap { it.androidBundle }.map { org.lsposed.lsprivilege.buildlogic.androidplugin.PluginBundleBuilder.distributionPath(it.asFile) })
    from(versionTwoAndroid.flatMap { it.androidBundle }) {
        eachFile { path = org.lsposed.lsprivilege.buildlogic.androidplugin.PluginBundleBuilder.distributionPath(file) }
    }
    destinationDirectory.set(layout.buildDirectory.dir("outputs/android-plugin"))
    archiveFileName.set("diagnose-2.0.0-android.zip")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
configurations.create("diagnoseVersionTwoDistributionElements") {
    isCanBeResolved = false
    isCanBeConsumed = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, "lsprivilege-distribution"))
    outgoing.artifact(versionTwoDistribution.flatMap { it.archiveFile })
}

// A resource-only member exercises the same SDK producer without KSP output or D8 inputs.
val dataOnlyContent = tasks.register<org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidContentTask>("diagnoseDataOnlyContent") {
    filesJson.set(listOf("""{"id":"diagnose.data-only","kind":"file","path":"data/diagnose-fixture.txt","mediaType":"text/plain"}""", """{"id":"data-json","kind":"file","path":"data/diagnose-data-only.json","mediaType":"application/json"}""", """{"id":"unrelated-json","kind":"file","path":"data/diagnose-data-unrelated.json","mediaType":"application/json"}""", """{"id":"rounded-json","kind":"file","path":"data/diagnose-data-rounded.json","mediaType":"application/json"}"""))
    localizationJson.set(emptyList())
    outputDirectory.set(layout.buildDirectory.dir("generated/diagnose-data-only-content"))
}
val dataOnlyJar = tasks.register<Jar>("diagnoseDataOnlyJar") {
    from(dataOnlyContent.flatMap { it.outputDirectory })
    from(layout.projectDirectory.file("src/main/pluginResources/diagnose-fixture.txt")) { into("data") }
    from(layout.projectDirectory.dir("src/main/pluginResources")) { include("diagnose-data-*.json"); into("data") }
    archiveBaseName.set("diagnose-data")
    archiveVersion.set("1.0.0")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
val dataOnlyAndroid = tasks.register<AndroidDexBundleTask>("diagnoseDataOnlyBundle") {
    jvmBundle.set(dataOnlyJar.flatMap { it.archiveFile })
    presentationJson.set(primaryAndroid.flatMap { it.presentationJson })
    dataJson.set("""{"schemaVersion":1,"artifacts":[{"id":"diagnose.data-only","resource":"diagnose.data-only","kind":"diagnose.data-only","displayName":"Data-only Diagnose","mediaType":"text/plain"}],"resources":[{"id":"data-json","resource":"data-json","contract":"diagnose.data.json","displayName":"JSON data","mediaType":"application/json"},{"id":"unrelated-json","resource":"unrelated-json","contract":"diagnose.data.unrelated","displayName":"Unrelated JSON","mediaType":"application/json"},{"id":"rounded-json","resource":"rounded-json","contract":"diagnose.data.rounded","displayName":"Rounded JSON","mediaType":"application/json"}]}""")
    javaExecutable.set(primaryAndroid.flatMap { it.javaExecutable })
    modulesJson.set("""[{"id":"main","codeRoots":[],"codeRootsExplicit":true,"contentIds":[],"nativePaths":[]}]""")
    identityJson.set(primaryAndroid.flatMap { it.identityJson }.map { source ->
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val release = mapper.readTree(source) as com.fasterxml.jackson.databind.node.ObjectNode
        release.put("id", "diagnose-data")
        mapper.writeValueAsString(release)
    })
    pluginDependencyCandidatesJson.set("""{"compileArtifacts":[],"androidBundles":[]}""")
    hostApiJson.set(primaryAndroid.flatMap { it.hostApiJson })
    resolvedCompileArtifacts.from(primaryAndroid.map { it.resolvedCompileArtifacts })
    hostPluginApiArtifacts.from(primaryAndroid.map { it.hostPluginApiArtifacts })
    hostPluginUiApiArtifacts.from(primaryAndroid.map { it.hostPluginUiApiArtifacts })
    compileSdk.set(primaryAndroid.flatMap { it.compileSdk })
    minSdk.set(primaryAndroid.flatMap { it.minSdk })
    androidBundle.set(layout.buildDirectory.file("diagnose-data-only/diagnose-data-1.0.0-android.jar"))
}
val dataOnlyDistribution = tasks.register<Zip>("diagnoseDataOnlyDistribution") {
    inputs.property("pluginMaterialPath", dataOnlyAndroid.flatMap { it.androidBundle }.map { org.lsposed.lsprivilege.buildlogic.androidplugin.PluginBundleBuilder.distributionPath(it.asFile) })
    from(dataOnlyAndroid.flatMap { it.androidBundle }) {
        eachFile { path = org.lsposed.lsprivilege.buildlogic.androidplugin.PluginBundleBuilder.distributionPath(file) }
    }
    destinationDirectory.set(layout.buildDirectory.dir("outputs/android-plugin"))
    archiveFileName.set("diagnose-data-1.0.0-android.zip")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
configurations.create("diagnoseDataOnlyDistributionElements") {
    isCanBeResolved = false
    isCanBeConsumed = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, "lsprivilege-distribution"))
    outgoing.capability("org.lsposed.lsprivilege.firstparty:diagnose-data:1.0.0")
    outgoing.artifact(dataOnlyDistribution.flatMap { it.archiveFile })
}

// Local HTTP test fixture; published repositories must explicitly advance their generation.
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
    val output = desktopNativeDirectory.map { it.asFile }
    outputs.dir(desktopNativeDirectory)
    doFirst { check(output.get().isDirectory || output.get().mkdirs()) }
    commandLine(nativeCmake.get(), "--build", desktopNativeBuild.get().asFile, "--config", "RelWithDebInfo", "--parallel", "2")
}
lsprivilegePlugin { nativeLibrary(buildDesktopNative, target = HostManager.host) }
