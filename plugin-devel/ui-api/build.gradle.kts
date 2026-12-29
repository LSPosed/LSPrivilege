import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
    `maven-publish`
}

group = providers.gradleProperty("pluginSdkGroup").getOrElse("org.lsposed.lsprivilege")
version = providers.gradleProperty("pluginSdkVersion").getOrElse("unspecified")

publishing {
    providers.gradleProperty("pluginSdkPublishRepository").orNull?.let { destination ->
        repositories { maven { name = "pluginSdkRepository"; url = uri(destination) } }
    }
}
afterEvaluate {
    publishing.publications.withType<MavenPublication>().configureEach {
        artifactId = "lsprivilege-plugin-ui-api" + if (name == "kotlinMultiplatform") "" else "-$name"
    }
}
val sdkPublicationVersion = version.toString()
tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
    val versionToPublish = sdkPublicationVersion
    doFirst { require(versionToPublish != "unspecified") { "Set pluginSdkVersion before publishing UI API" } }
}

abstract class VerifyUiApiDumpTask : DefaultTask() {
    @get:InputFile
    abstract val expected: RegularFileProperty

    @get:InputFile
    abstract val actual: RegularFileProperty

    @TaskAction
    fun verify() {
        check(expected.get().asFile.readBytes().contentEquals(actual.get().asFile.readBytes())) {
            "plugin UI API ABI dump changed; inspect the public surface and run updatePluginUiApiDump only for an approved ABI change"
        }
    }
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmShared") {
                withJvm()
                withAndroidTarget()
            }
        }
    }

    android {
        namespace = "org.lsposed.lsprivilege.plugin.ui"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 31
        optimization {
            consumerKeepRules.file("src/jvmSharedMain/resources/META-INF/proguard/lsprivilege-plugin-ui-api.pro")
        }
    }
    jvm()
    jvmToolchain(21)

    sourceSets {
        val jvmSharedMain = getByName("jvmSharedMain") {
            dependencies {
                api(project(":plugin-devel:api"))
                api("androidx.compose.runtime:runtime:1.13.0")
            }
        }
        getByName("androidMain").dependsOn(jvmSharedMain)
        getByName("jvmTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(kotlin("reflect"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            }
        }
    }
}

val jvmMain = kotlin.targets.getByName("jvm").compilations.getByName("main")
val jvmTest = kotlin.targets.getByName("jvm").compilations.getByName("test")
val jvmMainClasses = layout.buildDirectory.dir("classes/kotlin/jvm/main")
val generatedApiDump = layout.buildDirectory.file("reports/api/plugin-ui-api.txt")
val committedApiDump = layout.projectDirectory.file("api/plugin-ui-api.txt")

val generatePluginUiApiDump = tasks.register<JavaExec>("generatePluginUiApiDump") {
    dependsOn(tasks.named("jvmTestClasses"))
    classpath = files(jvmTest.output.allOutputs, jvmTest.runtimeDependencyFiles)
    mainClass = "org.lsposed.lsprivilege.plugin.ui.UiApiDumpGeneratorKt"
    args(
        jvmMainClasses.get().asFile.absolutePath,
        generatedApiDump.get().asFile.absolutePath,
    )
    inputs.files(jvmMain.output.classesDirs)
    outputs.file(generatedApiDump)
}

tasks.register<JavaExec>("updatePluginUiApiDump") {
    dependsOn(tasks.named("jvmTestClasses"))
    classpath = files(jvmTest.output.allOutputs, jvmTest.runtimeDependencyFiles)
    mainClass = "org.lsposed.lsprivilege.plugin.ui.UiApiDumpGeneratorKt"
    args(
        jvmMainClasses.get().asFile.absolutePath,
        committedApiDump.asFile.absolutePath,
    )
    inputs.files(jvmMain.output.classesDirs)
    outputs.upToDateWhen { false }
}

val checkPluginUiApiDump = tasks.register<VerifyUiApiDumpTask>("checkPluginUiApiDump") {
    dependsOn(generatePluginUiApiDump)
    expected.set(committedApiDump)
    actual.set(generatedApiDump)
}

tasks.named<Test>("jvmTest") {
    dependsOn(tasks.named("bundleAndroidMainAar"))
    systemProperty("lsprivilege.plugin.ui.api.dump", committedApiDump.asFile.absolutePath)
    systemProperty(
        "lsprivilege.plugin.ui.android.aar",
        layout.buildDirectory.file("outputs/aar/ui-api.aar").get().asFile.absolutePath,
    )
}

tasks.named("check") {
    dependsOn(checkPluginUiApiDump, tasks.named("compileAndroidMain"))
}
