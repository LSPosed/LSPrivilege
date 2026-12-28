@file:Suppress("UnstableApiUsage")

import com.android.build.api.variant.HostTestBuilder
import groovy.json.JsonOutput
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.ConcurrentHashMap
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.internal.tasks.testing.filter.DefaultTestFilter
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidReflectionCacheCompatibility

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("kotlin-parcelize")
}

AndroidReflectionCacheCompatibility.register(project)
androidComponents {
    onVariants { variant ->
        AndroidReflectionCacheCompatibility.useFor(variant.runtimeConfiguration)
        variant.nestedComponents.forEach { AndroidReflectionCacheCompatibility.useFor(it.runtimeConfiguration) }
    }
}

// Keep this module's output under the repository-root build/ directory.
layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("androidApp"))

val appName = "LSPrivilege"
val appVersionName = "2.0.12"

abstract class UnitTestXmlRuns : org.gradle.api.services.BuildService<org.gradle.api.services.BuildServiceParameters.None> {
    val started = ConcurrentHashMap<String, File>()
    val completed = ConcurrentHashMap<String, File>()
    val reported = ConcurrentHashMap<String, File>()
}

/** Derive test-only Host entry roots with R8's tracer; do not keep entire Host packages. */
abstract class InstrumentedHostKeepRules @javax.inject.Inject constructor(
    private val exec: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:Classpath abstract val sourceJars: org.gradle.api.provider.ListProperty<org.gradle.api.file.RegularFile>
    @get:Classpath abstract val sourceDirectories: org.gradle.api.provider.ListProperty<org.gradle.api.file.Directory>
    @get:Classpath abstract val targetJars: org.gradle.api.provider.ListProperty<org.gradle.api.file.RegularFile>
    @get:Classpath abstract val targetDirectories: org.gradle.api.provider.ListProperty<org.gradle.api.file.Directory>
    @get:Classpath abstract val bootClasspath: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val tracer: org.gradle.api.file.RegularFileProperty
    @get:OutputDirectory abstract val rulesDirectory: DirectoryProperty

    @TaskAction fun generate() {
        val targets = targetJars.get().map { it.asFile } + targetDirectories.get().map { it.asFile }
        val sources = (sourceJars.get().map { it.asFile } + sourceDirectories.get().map { it.asFile })
            .filter { it !in targets }
        fun archives(files: List<File>, prefix: String): List<File> = files.filter(File::exists).mapIndexed { index, input ->
            if (input.isFile) input else temporaryDir.resolve("$prefix-$index.jar").also { jar ->
                ZipOutputStream(jar.outputStream()).use { output ->
                    input.walkTopDown().filter { it.isFile && it.extension == "class" }.forEach { file ->
                        output.putNextEntry(ZipEntry(file.relativeTo(input).invariantSeparatorsPath))
                        file.inputStream().use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
            }
        }
        val output = rulesDirectory.file("instrumented-host.keep").get().asFile
        check(!output.parentFile.exists() || output.parentFile.deleteRecursively())
        check(output.parentFile.mkdirs())
        // The complete runner contains optional desktop APIs and hidden platform calls absent from android.jar.
        // Tracing only derives roots in the supplied Host targets; R8 and device execution still validate the APKs.
        val arguments = mutableListOf("--keep-rules", "--allowobfuscation",
            "--map-diagnostics:MissingDefinitionsDiagnostic", "error", "warning", "--output", output.absolutePath)
        archives(sources, "source").forEach { arguments += listOf("--source", it.absolutePath) }
        archives(targets, "target").forEach { arguments += listOf("--target", it.absolutePath) }
        bootClasspath.files.forEach { arguments += listOf("--lib", it.absolutePath) }
        exec.javaexec {
            classpath(tracer)
            mainClass.set("com.android.tools.r8.tracereferences.TraceReferences")
            args(arguments)
        }.assertNormalExitValue()
    }
}

abstract class StageBundledPluginArchives : org.gradle.api.DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE)
    abstract val archives: ConfigurableFileCollection
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty

    @TaskAction
    fun stage() {
        val output = assetsDirectory.get().asFile
        output.deleteRecursively()
        val archiveDirectory = output.resolve("lsprivilege-plugins/archives")
        check(archiveDirectory.mkdirs() || archiveDirectory.isDirectory)
        val paths = archives.files.sortedWith(compareBy<File>({ it.name }, { it.absolutePath }))
            .mapIndexed { index, source ->
                check(source.isFile) { "bundled plugin archive is missing: ${source.absolutePath}" }
                val path = "lsprivilege-plugins/archives/${index.toString().padStart(4, '0')}.zip"
                source.copyTo(output.resolve(path), overwrite = false)
                path
            }
        output.resolve("lsprivilege-plugins/index.json").writeText(JsonOutput.toJson(mapOf("archives" to paths)))
    }
}


val unitTestXmlRuns = gradle.sharedServices.registerIfAbsent("unitTestXmlRuns", UnitTestXmlRuns::class) {}

/** Keeps producer freshness/full-scope proof here; Allure owns parsing, statistics and reports. */
abstract class UnitTestAllureReportTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.Input
    abstract val producerPath: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.InputFile
    abstract val reportBridge: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val reportDirectory: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.services.ServiceReference("unitTestXmlRuns")
    abstract val runs: org.gradle.api.provider.Property<UnitTestXmlRuns>

    @get:javax.inject.Inject
    abstract val execOps: org.gradle.process.ExecOperations

    @org.gradle.api.tasks.TaskAction
    fun verifyResults() {
        reportDirectory.get().asFile.deleteRecursively()
        // The executing Test supplies its actual report location; no inferred success dependency.
        val root = runs.get().started[producerPath.get()] ?: error(
            "no current-run unit-test execution evidence for ${producerPath.get()}; old XML is not execution evidence",
        )
        val completed = runs.get().completed[producerPath.get()] == root.canonicalFile
        logger.lifecycle("UNIT_TEST_PRODUCER={} COMPLETED={}", producerPath.get(), completed)
        execOps.exec {
            commandLine(listOf("python3", reportBridge.get().asFile.absolutePath,
                "--scope", reportDirectory.get().asFile.name, "--output", reportDirectory.get().asFile.absolutePath,
                root.absolutePath) + (if (completed) emptyList() else listOf("--runner-failed")))
        }.assertNormalExitValue()
        runs.get().reported[producerPath.get()] = root.canonicalFile
    }
}

val gitVersionCode = runCatching {
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
    }.standardOutput.asText.get().trim().toInt()
}.getOrElse {
    logger.warn("git rev-list failed (${it.message}); versionCode falls back to 1")
    1
}

val buildInfoSrc = layout.buildDirectory.dir("generated/source/buildInfo")
val bundledPluginProjects = listOf(
    ":bundled-plugins:diagnose",
    ":bundled-plugins:diagnose-plan-provider",
    ":bundled-plugins:kernel-snitch",
)
val bundledPluginDistributions = configurations.create("bundledPluginDistributions") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies {
    bundledPluginProjects.forEach { projectPath ->
        add(
            bundledPluginDistributions.name,
            project(mapOf("path" to projectPath, "configuration" to "androidPluginDistributionElements")),
        )
    }
}
val diagnoseContainerVersionTwo = configurations.create("diagnoseContainerVersionTwo") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    add(diagnoseContainerVersionTwo.name, project(mapOf("path" to ":bundled-plugins:diagnose",
        "configuration" to "diagnoseVersionTwoDistributionElements")))
}
val stageContainerVersionTwo = tasks.register<StageBundledPluginArchives>("stageContainerVersionTwo") {
    archives.from(diagnoseContainerVersionTwo)
    assetsDirectory.set(layout.buildDirectory.dir("generated/assets/containerVersionTwo"))
}

val bundledPluginAssets = layout.buildDirectory.dir("generated/assets/bundledPlugins")
val stageBundledPluginArchives = tasks.register<StageBundledPluginArchives>("stageBundledPluginArchives") {
    archives.from(bundledPluginDistributions)
    assetsDirectory.set(bundledPluginAssets)
}

tasks.withType<Test>().matching { it.name == "testDebugUnitTest" || it.name == "testReleaseUnitTest" }.configureEach {
    dependsOn(stageBundledPluginArchives)
    systemProperty("lsprivilege.bundledPluginAssets", bundledPluginAssets.get().asFile.absolutePath)
    systemProperty("android.sdkDirectory", androidComponents.sdkComponents.sdkDirectory.get().asFile.absolutePath)
    systemProperty("android.buildToolsVersion", android.buildToolsVersion)
}

val generateBuildInfo = tasks.register("generateBuildInfo") {
    description = "generateBuildInfo"
    val outputDirectory = buildInfoSrc
    outputs.dir(outputDirectory)
    // Always rewrite so the debug UI shows the timestamp of the installed build.
    outputs.upToDateWhen { false }
    doLast {
        val directory = outputDirectory.get().asFile.resolve("org/lsposed/lsprivilege")
        directory.mkdirs()
        // CPP-BUILD-02: this task is the only writer of the directory, so any
        // other file is a stale duplicate that must not reach the Kotlin build.
        directory.listFiles()?.forEach { stale -> if (stale.isFile) stale.delete() }
        val timeMillis = System.currentTimeMillis()
        val label = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
            .format(Date(timeMillis))
        directory.resolve("BuildInfo.kt").writeText(
            buildString {
                appendLine("package org.lsposed.lsprivilege")
                appendLine()
                appendLine("/** Generated per build; shown only by debug builds. */")
                appendLine("object BuildInfo {")
                appendLine("    const val BUILD_TIME_EPOCH_MILLIS: Long = ${timeMillis}L")
                appendLine("    const val BUILD_TIME_LABEL: String = \"$label\"")
                appendLine("}")
            },
        )
    }
}

android {
    testBuildType = providers.gradleProperty("androidTestBuildType").getOrElse("debug")
    namespace = "org.lsposed.lsprivilege"
    ndkVersion = "30.0.16248370"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    defaultConfig {
        applicationId = "org.lsposed.lsprivilege"
        minSdk = 31
        targetSdk = 37
        versionCode = gitVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        /* Direct-cleanup D1e: generated app BuildConfig is the single build-metadata authority. */
        buildConfigField("boolean", "IS_PR_BUILD", "false")
    }
    androidResources {
        localeFilters += listOf("en", "zh-rCN")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        /* Robolectric 4.17 needs these JDK module openings on Java 17+ test workers. */
        unitTests.all {
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
            )
        }
    }
    sourceSets {
        named("debug") {
            kotlin.directories.add(rootProject.file("bundled-plugins/diagnose/src/hostTest/kotlin").absolutePath)
        }
        if (testBuildType == "release") {
            named("release") {
                kotlin.directories.add(rootProject.file("bundled-plugins/diagnose/src/hostTest/kotlin").absolutePath)
            }
        }
        named("main") {
            kotlin.directories.add(buildInfoSrc.get().asFile.absolutePath)
            res.directories.add(rootProject.file("shared/src/jvmSharedMain/composeResources").absolutePath)
            /* A6-4 finishing script, copied from the repository source. */
        }
    }
    val properties = Properties()
    runCatching { properties.load(project.rootProject.file("local.properties").inputStream()) }
    val keystorePath = (properties.getProperty("KEYSTORE_PATH") ?: System.getenv("KEYSTORE_PATH"))?.trim()?.takeIf { it.isNotEmpty() }
    val keystorePwd = properties.getProperty("KEYSTORE_PASS") ?: System.getenv("KEYSTORE_PASS")
    val alias = properties.getProperty("KEY_ALIAS") ?: System.getenv("KEY_ALIAS")
    val pwd = properties.getProperty("KEY_PASSWORD") ?: System.getenv("KEY_PASSWORD")
    val keystoreFile = keystorePath?.let(::file)?.takeIf { it.isFile && it.length() > 0L }
    if (keystoreFile != null) {
        signingConfigs {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePwd
                keyAlias = alias
                keyPassword = pwd
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        release {
            optimization.enable = true
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keystoreFile != null) "release" else "debug")
        }
        debug {
            signingConfig = signingConfigs.getByName(if (keystoreFile != null) "release" else "debug")
        }
    }
    buildFeatures {
        buildConfig = true
        aidl = true
        /* 2026-10-17：模块必须声明 Compose，Android Studio 才会把 @Preview 当预览渲染
         * （没有这一行，gutter 上的图标只会给出运行配置，预览面板不启动）。 */
        compose = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    // The native exploit runtime is deliberately shipped only for arm64.
    lint {
        disable += "ChromeOsAbiSupport"
    }
    packaging {
        resources {
            excludes += "META-INF/DEPENDENCIES"
        }
        jniLibs {
            useLegacyPackaging = true
            excludes += "lib/*/libandroidx.graphics.path.so"
            excludes += setOf(
                "lib/armeabi/**",
                "lib/armeabi-v7a/**",
                "lib/mips/**",
                "lib/mips64/**",
                "lib/x86/**",
                "lib/x86_64/**",
            )
        }
        dex {
            useLegacyPackaging = true
        }
    }
    splits {
        abi {
            isEnable = true
            isUniversalApk = false
            reset()
            include("arm64-v8a")
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(stageBundledPluginArchives) { task -> task.assetsDirectory }
        variant.hostTests.values.forEach { hostTest ->
            hostTest.configureTestTask { testTask ->
                // Configure after AGP installs the classpath so the app's Kotlin/AIDL outputs remain present.
                testTask.classpath += files(tasks.named(variant.computeTaskName("bundle", "ClassesToCompileJar")))
            }
        }
        if (variant.name == "release" && android.testBuildType == "release") {
            val test = variant.deviceTests.values.single()
            val buildTools = android.buildToolsVersion
            val roots = tasks.register<InstrumentedHostKeepRules>("generateReleaseInstrumentedHostKeepRules") {
                tracer.set(androidComponents.sdkComponents.sdkDirectory.map { it.file("build-tools/$buildTools/lib/d8.jar") })
                bootClasspath.from(androidComponents.sdkComponents.bootClasspath)
                rulesDirectory.set(layout.buildDirectory.dir("generated/keepRules/releaseInstrumentedHost"))
            }
            test.artifacts.forScope(com.android.build.api.variant.ScopedArtifacts.Scope.ALL).use(roots).toGet(
                com.android.build.api.artifact.ScopedArtifact.CLASSES,
                InstrumentedHostKeepRules::sourceJars, InstrumentedHostKeepRules::sourceDirectories)
            variant.artifacts.forScope(com.android.build.api.variant.ScopedArtifacts.Scope.ALL).use(roots).toGet(
                com.android.build.api.artifact.ScopedArtifact.CLASSES,
                InstrumentedHostKeepRules::targetJars, InstrumentedHostKeepRules::targetDirectories)
            variant.sources.keepRules?.addGeneratedSourceDirectory(roots) { it.rulesDirectory }
        }
        variant.deviceTests.values.forEach { test ->
            test.sources.assets?.addGeneratedSourceDirectory(stageContainerVersionTwo) { task -> task.assetsDirectory }
        }
    }
    /** Enables the release host-test component required by the R6 debug/release parity gate. */
    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        variantBuilder.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
}

listOf("Debug", "Release").forEach { variant ->
    val producerName = "test${variant}UnitTest"
    val producerIdentity = "$path:$producerName"
    val freshResultsRequired = objects.property<Boolean>().convention(false)
    val evidence = unitTestXmlRuns
    val allureOutput = rootProject.layout.buildDirectory.dir("reports/allure/android-${variant.lowercase()}")
    val report = tasks.register<UnitTestAllureReportTask>("report${variant}UnitTestAllure") {
        val producer = tasks.named<Test>(producerName)
        producerPath.set(producerIdentity)
        reportBridge.set(rootProject.layout.projectDirectory.file("tools/allure_report.py"))
        reportDirectory.set(allureOutput)
        onlyIf { freshResultsRequired.get() }
        outputs.upToDateWhen { false }
        dependsOn(providers.provider { if (freshResultsRequired.get()) listOf(":prepareAllure") else emptyList<String>() })
        mustRunAfter(producer)
    }
    tasks.withType<Test>().matching { it.name == producerName }.configureEach {
        // The existing verification entry reruns only its Test; direct Test retains caching.
        outputs.upToDateWhen { !freshResultsRequired.get() }
        // Finalizers run after a failed Test too; only the existing gate enables this report.
        finalizedBy(report)
        usesService(evidence)
        doFirst {
            evidence.get().completed.remove(path)
            evidence.get().started.remove(path)
            evidence.get().reported.remove(path)
            allureOutput.get().asFile.deleteRecursively()
            val test = this as Test
            if (freshResultsRequired.get()) {
                check(test.filter.includePatterns.isEmpty() && test.filter.excludePatterns.isEmpty() &&
                    // Gradle 9 exposes task-bound CLI filters only on this implementation.
                    (test.filter as DefaultTestFilter).commandLineIncludePatterns.isEmpty() &&
                    test.includes.isEmpty() && test.excludes.isEmpty()) {
                    "full-variant verification requires an unfiltered Test; use $path directly for selected tests"
                }
            }
            val directory = (this as Test).reports.junitXml.outputLocation.get().asFile
            directory.walkTopDown().filter { it.isFile && it.extension.equals("xml", ignoreCase = true) }
                .forEach { Files.delete(it.toPath()) }
            evidence.get().started[path] = directory.canonicalFile
        }
        doLast {
            evidence.get().completed[path] =
                (this as Test).reports.junitXml.outputLocation.get().asFile.canonicalFile
        }
    }
    tasks.register("verify${variant}UnitTestXml") {
        group = "verification"
        description = "Verifies current full $variant unit tests and creates the Allure human/agent report."
        val producer = tasks.named<Test>(producerName)
        freshResultsRequired.set(true)
        dependsOn(producer)
        // A success-dependency on the finalizer would cancel it when Test fails in Gradle 9.
        mustRunAfter(report)
        usesService(evidence)
        doLast {
            if (!evidence.get().reported.containsKey(producerIdentity)) {
                allureOutput.get().asFile.deleteRecursively()
                error("missing current-run Allure verification for $producerIdentity")
            }
        }
    }
}

base {
    archivesName.set("$appName-v$appVersionName($gitVersionCode)")
}

kotlin {
    jvmToolchain(21)
    /* LSPrivilege dual-skin UI uses these Material3 experimental APIs. */
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }
}

// The app's instrumentation test exercises the real composite call while keeping its bridge
// out of shared Android production sources. Grant this test compilation friend access only to
// shared's Android main output so it can reach the internal execution entry and wire DTOs.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
    if (name == "compileDebugAndroidTestKotlin" || name == "compileReleaseAndroidTestKotlin") {
        val sharedAndroidCompileJar = project(":shared").tasks.named("bundleAndroidMainClassesToCompileJar")
        dependsOn(sharedAndroidCompileJar)
        compilerOptions.freeCompilerArgs.add(sharedAndroidCompileJar.map { task ->
            "-Xfriend-paths=${task.outputs.files.singleFile.absolutePath}"
        })
    }
}

// The exporter-agreement test compares against the freshly exported .bin set.
tasks.withType<Test>().configureEach {
    /* Forward the M3 one-off write-back switch to the forked test JVM. */
    providers.systemProperty("glk.m3.writeback").orNull?.let { systemProperty("glk.m3.writeback", it) }
}

tasks.named("preBuild") {
    dependsOn(generateBuildInfo)
}


dependencies {
    implementation(project(":shared"))
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation("org.jetbrains.kotlinx:kotlinx-rpc-krpc-core:0.10.4")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    /* Material3：新 UI 的默认套件（另一个是 miuix，见 ui/kit）；本仓无 BOM，版本显式写。
     * 1.5.0-alpha22 不是随手挑的：miuix 0.9.4 依赖的就是这一版，声明更低会被冲突解析顶上来，
     * 而"声明与实际不符"比版本标签难看更糟；miuix 升到稳定 material3 时这两行一起抬。 */
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    /* @Preview 的注解与预览渲染器（2026-10-17 用户要求加入 tooling.preview）：注解在 ui-tooling-preview，
     * 渲染器在 ui-tooling（只进 debug，不进 release APK）。 */
    implementation("androidx.compose.ui:ui-tooling-preview:1.12.1")
    debugImplementation("androidx.compose.ui:ui-tooling:1.12.1")
    implementation("org.luaj:luaj-jse:3.0.1")
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    /* LSPrivilege Compose shell and renderer dependencies. */
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    implementation("androidx.datastore:datastore:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    implementation("org.tukaani:xz:1.12")
    implementation("org.commonmark:commonmark:0.32.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.32.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.32.0")
    implementation("org.commonmark:commonmark-ext-autolink:0.32.0")
    implementation("org.commonmark:commonmark-ext-task-list-items:0.32.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    implementation("me.zhanghai.android.appiconloader:appiconloader:1.5.0")
    implementation("com.materialkolor:material-kolor:5.0.1")
    implementation("top.yukonga.miuix.kmp:miuix-blur:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-nav:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.17")
    /* Compose UI 测试（JVM/Robolectric）：版本与本仓 compose foundation 同源（1.12.1），
     * 无 BOM、无 version catalog ⇒ 必须显式版本。ui-test-manifest 未确认必需，暂不加。 */
    testImplementation("androidx.compose.ui:ui-test-junit4:1.12.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.12.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("org.apache.logging.log4j:log4j-core:2.26.1")
}
