plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.plugin-sdk")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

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

androidComponents.onVariants { variant ->
    variant.sources.resources?.addGeneratedSourceDirectory(preparePrecompiledFunctions) { precompiledFunctionDirectory }
    variant.sources.resources?.addGeneratedSourceDirectory(preparePrivateJna) { privateJnaDirectory }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(preparePrivateJna) { privateJnaNativeDirectory }
}

dependencies {
    add(precompiledFunctions.name, "org.apache.commons:commons-lang3:3.18.0")
    compileOnly(files(precompiledFunctions))
    add(privateJna.name, "net.java.dev.jna:jna:5.19.1@aar")
    compileOnly(rootProject.findProject(":bundled-plugins:diagnose")?.let {
        project(mapOf("path" to it.path, "configuration" to "androidPluginJvmApiElements"))
    } ?: "org.lsposed.lsprivilege.firstparty:diagnose:1.0.0:jvm@jar")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    add(
        "androidPluginBundles",
        rootProject.findProject(":bundled-plugins:diagnose")?.let {
            project(mapOf("path" to it.path, "configuration" to "androidPluginBundleElements"))
        } ?: "org.lsposed.lsprivilege.firstparty:diagnose:1.0.0:android@jar",
    )
}

val primaryFeature = tasks.named<org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidPluginFeatureTask>("androidPluginFeature")
val versionTwoFeature = tasks.register<org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidPluginFeatureTask>("diagnoseProviderVersionTwoFeature") {
    dependsOn(primaryFeature)
    groupId.set(primaryFeature.flatMap { it.groupId })
    artifactId.set(primaryFeature.flatMap { it.artifactId })
    artifactVersion.set("2.0.0")
    bundles.set(primaryFeature.flatMap { it.bundles })
    featureFile.set(layout.buildDirectory.file("android-plugin/feature/diagnose-plan-provider-2.0.0-android.osgifeature"))
}
val versionTwoDistribution = tasks.register<Zip>("diagnoseProviderVersionTwoDistribution") {
    from(tasks.named<Sync>("stageAndroidPluginRepository")) {
        exclude("**/*.osgifeature")
    }
    from(tasks.named<aQute.bnd.gradle.Index>("androidPluginRepository").flatMap { it.indexUncompressed })
    from(versionTwoFeature.flatMap { it.featureFile }) {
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
