import aQute.bnd.gradle.Index
import org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidDexBundleTask
import org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidPluginFeatureTask
import org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidFeatureBundleInput

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.lsposed.lsprivilege.plugin-sdk")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

android {
    namespace = "org.lsposed.lsprivilege.firstparty.diagnose"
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
    sourceSets.getByName("main").resources.srcDir("src/main/pluginResources")
}

dependencies {
    compileOnly(kotlin("reflect"))
    implementation(project(":plugin-devel:api"))
    implementation(project(":plugin-devel:ui-api"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly(project(":bundled-plugins:diagnose-plan-provider"))
}

androidPlugin {
    minSdk.set(31)
    data {
        canonicalCodec("diagnose.bound.shared", "diagnose.codec.primary")
        codec("diagnose.bound.unique", "diagnose.codec.primary")
        codec("diagnose.bound.shared", "diagnose.codec.alternative")
        codec("diagnose.bound.broken", "diagnose.codec.broken")
        resource("diagnose.packaged-plan", "diagnose.packaged-plan", "org.lsposed.lsprivilege.firstparty.diagnose.plan",
            "Bundled plan", "application/json")
        canonicalCodec("org.lsposed.lsprivilege.firstparty.diagnose.plan",
            "org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanCodec")
        resourceMigration("diagnose.package-copy", "diagnose.packaged-plan", 0, 1, "diagnose.migration",
            "org.lsposed.lsprivilege.firstparty.diagnose.plan", "org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
        artifact("diagnose.fixture", "diagnose.fixture", "diagnose.packaged", "Bundled Diagnose fixture", "text/plain")
        canonicalCodec("org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy",
            "org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanCodec")
        resourceMigration("diagnose.plan-to-legacy", "org.lsposed.lsprivilege.firstparty.diagnose.plan", 0, 1,
            "diagnose.migration", "org.lsposed.lsprivilege.firstparty.diagnose.plan",
            "org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
        resourceMigration("diagnose.plan-stale", "org.lsposed.lsprivilege.firstparty.diagnose.plan", 1, 3,
            "diagnose.migration", "org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy",
            "org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
        resourceMigration("diagnose.plan-rejected", "org.lsposed.lsprivilege.firstparty.diagnose.plan", 1, 2,
            "diagnose.migration", "org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy",
            "org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
        settingsMigration("diagnose.settings-v0-v1", 0, 1, "diagnose.settings-migration")
        settingsMigration("diagnose.settings-empty", 0, 1, "diagnose.empty-settings-migration")
        storageMigration("diagnose.storage-v0-v1", 0, 1, "diagnose.storage-migration")
        storageMigration("diagnose.storage-rejected", 1, 2, "diagnose.storage-migration")
    }
    content {
        file("diagnose.packaged-plan", "diagnose-package-plan.json", "application/json")
        file("diagnose.fixture", "diagnose-fixture.txt", "text/plain")
        localization("diagnose", "en", "diagnose-en.json", default = true)
        localization("diagnose", "zh-Hans", "diagnose-zh-Hans.json")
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
        exclude("META-INF/MANIFEST.MF", "diagnose-version.txt", "diagnose-package-plan.json")
    }
    from(layout.projectDirectory.dir("src/test/pluginResources"))
    val privateJna = zipTree(versionTwoPrivateJna.elements.map { it.single().asFile })
    from(privateJna) {
        include("classes.jar")
        rename("classes.jar", "jna.jar")
        into("libs")
    }
    from(privateJna) { include("jni/arm64-v8a/libjnidispatch.so", "jni/x86_64/libjnidispatch.so") }
    archiveBaseName.set("diagnose")
    archiveVersion.set("2.0.0")
    manifest.attributes("Bundle-ManifestVersion" to "2", "Bundle-SymbolicName" to "org.lsposed.lsprivilege.firstparty.diagnose",
        "Bundle-Version" to "2.0.0", "Bundle-ClassPath" to ".,libs/jna.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
val versionTwoAndroid = tasks.register<AndroidDexBundleTask>("diagnoseVersionTwoBundle") {
    jvmBundle.set(versionTwoJvm.flatMap { it.archiveFile })
    dataJson.set(primaryAndroid.flatMap { it.dataJson })
    d8Jar.set(primaryAndroid.flatMap { it.d8Jar })
    javaExecutable.set(primaryAndroid.flatMap { it.javaExecutable })
    libraries.from(primaryAndroid.map { it.libraries })
    classpath.from(primaryAndroid.map { it.classpath })
    minSdk.set(primaryAndroid.flatMap { it.minSdk })
    androidBundle.set(layout.buildDirectory.file("outputs/android-plugin/diagnose-2.0.0-android.jar"))
}
val versionTwoFeature = tasks.register<AndroidPluginFeatureTask>("diagnoseVersionTwoFeature") {
    dependsOn(versionTwoAndroid)
    groupId.set("org.lsposed.lsprivilege.firstparty")
    artifactId.set("diagnose")
    artifactVersion.set("2.0.0")
    bundles.set(versionTwoAndroid.flatMap { it.androidBundle }.map {
        listOf(AndroidFeatureBundleInput("org.lsposed.lsprivilege.firstparty:diagnose:jar:android:2.0.0", it.asFile))
    })
    featureFile.set(layout.buildDirectory.file("diagnose-version-two/diagnose-2.0.0-android.osgifeature"))
}
val versionTwoRepository = layout.buildDirectory.dir("diagnose-version-two/repository")
val stageVersionTwo = tasks.register<Sync>("stageDiagnoseVersionTwo") {
    from(versionTwoAndroid.flatMap { it.androidBundle })
    from(versionTwoFeature.flatMap { it.featureFile })
    into(versionTwoRepository.map { it.dir("org/lsposed/lsprivilege/firstparty/diagnose/2.0.0") })
}
val versionTwoIndex = tasks.register<Index>("indexDiagnoseVersionTwo") {
    dependsOn(stageVersionTwo)
    bundles.from(fileTree(versionTwoRepository).matching { include("**/*.jar") })
    destinationDirectory.set(layout.buildDirectory.dir("diagnose-version-two/index"))
    indexName.set("repository.xml")
    repositoryName.set("diagnose-version-two")
    base.set(versionTwoRepository.map { it.asFile.toURI() })
}
val versionTwoDistribution = tasks.register<Zip>("diagnoseVersionTwoDistribution") {
    dependsOn(versionTwoIndex)
    from(versionTwoRepository)
    from(versionTwoIndex.flatMap { it.indexUncompressed })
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
