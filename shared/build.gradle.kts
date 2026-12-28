import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import org.lsposed.lsprivilege.buildlogic.androidplugin.AndroidReflectionCacheCompatibility

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlinx.rpc.plugin")
    id("kotlin-parcelize")
    id("com.google.devtools.ksp")
}

AndroidReflectionCacheCompatibility.register(project)
extensions.configure<KotlinMultiplatformAndroidComponentsExtension> {
    onVariants { variant ->
        AndroidReflectionCacheCompatibility.useFor(variant.runtimeConfiguration)
        variant.nestedComponents.forEach { AndroidReflectionCacheCompatibility.useFor(it.runtimeConfiguration) }
    }
}

val diagnoseDataOnlyDistribution = configurations.create("diagnoseDataOnlyDistribution") { isCanBeConsumed = false; isTransitive = false }
val diagnosePluginDistribution = configurations.create("diagnosePluginDistribution") { isCanBeConsumed = false; isTransitive = false }
val diagnoseVersionTwoDistribution = configurations.create("diagnoseVersionTwoDistribution") { isCanBeConsumed = false; isTransitive = false }
val diagnoseProviderDistribution = configurations.create("diagnoseProviderDistribution") { isCanBeConsumed = false; isTransitive = false }
val diagnoseProviderVersionTwoDistribution = configurations.create("diagnoseProviderVersionTwoDistribution") { isCanBeConsumed = false; isTransitive = false }
val diagnosePluginRemoteRepository = configurations.create("diagnosePluginRemoteRepository") { isCanBeConsumed = false; isTransitive = false }
dependencies {
    add(diagnoseDataOnlyDistribution.name, project(mapOf("path" to ":bundled-plugins:diagnose", "configuration" to "diagnoseDataOnlyDistributionElements")))
    add(diagnoseProviderDistribution.name, project(mapOf("path" to ":bundled-plugins:diagnose-plan-provider", "configuration" to "androidPluginDistributionElements")))
    add(diagnoseProviderVersionTwoDistribution.name, project(mapOf("path" to ":bundled-plugins:diagnose-plan-provider", "configuration" to "diagnoseProviderVersionTwoDistributionElements")))
    add(diagnoseVersionTwoDistribution.name, project(mapOf("path" to ":bundled-plugins:diagnose", "configuration" to "diagnoseVersionTwoDistributionElements")))
    add(diagnosePluginDistribution.name, project(mapOf("path" to ":bundled-plugins:diagnose", "configuration" to "androidPluginDistributionElements")))
    add(diagnosePluginRemoteRepository.name, project(mapOf("path" to ":bundled-plugins:diagnose", "configuration" to "androidPluginRemoteRepositoryElements")))
}
val diagnoseDistributionTestResources = layout.buildDirectory.dir("generated/diagnose-distribution-test/resources")
val stageDiagnoseDistributionTestResources = tasks.register<Sync>("stageDiagnoseDistributionTestResources") {
    from(diagnoseDataOnlyDistribution, diagnosePluginDistribution, diagnoseVersionTwoDistribution, diagnoseProviderDistribution, diagnoseProviderVersionTwoDistribution)
    if (providers.gradleProperty("diagnoseExternalProvider").getOrElse("false").toBoolean()) {
        val external = rootProject.layout.projectDirectory.file("bundled-plugins/diagnose-plan-provider/build/standalone/outputs/android-plugin/diagnose-plan-provider-1.0.0-android.zip")
        inputs.file(external)
        from(external) { rename { "diagnose-plan-provider-external-1.0.0-android.zip" } }
    }
    into(diagnoseDistributionTestResources.map { it.dir("diagnose-distributions") })
}
val diagnoseRepositoryTestResources = layout.buildDirectory.dir("generated/diagnose-repository-test/resources")
val stageDiagnoseRepositoryTestResources = tasks.register<Sync>("stageDiagnoseRepositoryTestResources") {
    from(diagnosePluginRemoteRepository) { into("remote") }
    into(diagnoseRepositoryTestResources.map { it.dir("diagnose-distributions") })
}

val pluginSchemaSource = rootProject.file(
    "tools/engineering/openspec/changes/plugin-sdk-exact-design/schemas/plugin-package.schema.json",
)

val generatePluginSchema = tasks.register<Copy>("generatePluginSchema") {
    from(pluginSchemaSource)
    into(layout.buildDirectory.dir("generated/plugin-schema/jvmSharedMain/org/lsposed/lsprivilege/plugin/core"))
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
        namespace = "org.lsposed.lsprivilege.shared"
        packaging {
            resources {
                excludes += "META-INF/DEPENDENCIES"
            }
        }
        withHostTest {
            isIncludeAndroidResources = true
        }
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            instrumentationRunnerArguments["diagnoseExternalProvider"] =
                providers.gradleProperty("diagnoseExternalProvider").getOrElse("false")
        }
        optimization {
            minify = providers.gradleProperty("minifyPluginRuntimeTests")
                .map(String::toBooleanStrict).getOrElse(false)
            testKeepRules.file(com.android.build.gradle.ProguardFiles.getDefaultProguardFile(
                "proguard-android-optimize.txt", layout.buildDirectory,
            ))
            testKeepRules.file(rootProject.file("androidApp/proguard-rules.pro"))
            testKeepRules.file("src/androidDeviceTest/proguard-rules.pro")
        }
        androidResources {
            enable = true
        }
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 31
    }
    jvm()
    jvmToolchain(21)
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }

    sourceSets {
        val jvmSharedMain = getByName("jvmSharedMain") {
            resources.srcDir(generatePluginSchema)
            dependencies {
                implementation("androidx.room3:room3-runtime:3.0.3")
                implementation("androidx.sqlite:sqlite-bundled:2.7.1")
                implementation(project.dependencies.platform("com.fasterxml.jackson:jackson-bom:2.21.9"))
                implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
                implementation("com.esotericsoftware:kryo:5.7.1")
                implementation("org.osgi:osgi.core:8.0.0")
                implementation("org.apache.felix:org.apache.felix.utils:1.11.10")
                implementation("org.apache.maven:maven-artifact:3.9.11")
                implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
                implementation("org.osgi:org.osgi.service.feature:1.0.0")
                implementation("org.apache.felix:org.apache.felix.feature:1.0.2")
                implementation("org.apache.felix:org.apache.felix.cm.json:2.0.0")
                implementation("org.osgi:org.osgi.util.converter:1.0.9")
                implementation("jakarta.json:jakarta.json-api:2.0.2")
                implementation("org.apache.johnzon:johnzon-core:1.2.19:jakarta")
                implementation("com.fasterxml.woodstox:woodstox-core:7.3.0")
                implementation("org.codehaus.woodstox:stax2-api:4.3.1")
                implementation("javax.xml.stream:stax-api:1.0-2")
                api(project(":plugin-devel:api")) {
                    exclude(group = "net.java.dev.jna", module = "jna")
                }
                api(project(":plugin-devel:ui-api")) {
                    exclude(group = "net.java.dev.jna", module = "jna")
                }
                implementation("org.apache.logging.log4j:log4j-api:2.26.1")
                api("org.apache.logging.log4j:log4j-core:2.26.1")
                implementation("org.jetbrains.compose.runtime:runtime:1.12.2")
                implementation("org.jetbrains.compose.foundation:foundation:1.12.2")
                implementation("org.jetbrains.compose.material:material:1.12.2")
                implementation("org.jetbrains.compose.material3:material3:1.12.0-alpha03")
                implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
                implementation("org.jetbrains.compose.ui:ui:1.12.2")
                implementation("org.jetbrains.compose.ui:ui-tooling-preview:1.12.2")
                implementation("org.jetbrains.compose.components:components-resources:1.12.2")
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel:2.11.0")
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
                implementation("org.jetbrains.androidx.navigationevent:navigationevent-compose:1.1.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
                implementation("com.typesafe:config:1.4.9")
                implementation("org.jetbrains.kotlinx:kotlinx-rpc-krpc-core:0.10.4")
                implementation("org.jetbrains.kotlinx:kotlinx-rpc-krpc-client:0.10.4")
                implementation("org.jetbrains.kotlinx:kotlinx-rpc-krpc-server:0.10.4")
                implementation("org.jetbrains.kotlinx:kotlinx-rpc-krpc-serialization-json:0.10.4")
                implementation(kotlin("reflect"))
                implementation("com.materialkolor:material-kolor:5.0.1")
                implementation("top.yukonga.miuix.kmp:miuix-blur:0.9.4")
                implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4")
                implementation("top.yukonga.miuix.kmp:miuix-nav:0.9.4")
                implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.4")
                implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.4")
                implementation("org.commonmark:commonmark:0.32.0")
                implementation("org.commonmark:commonmark-ext-gfm-tables:0.32.0")
                implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.32.0")
                implementation("org.commonmark:commonmark-ext-autolink:0.32.0")
                implementation("org.commonmark:commonmark-ext-task-list-items:0.32.0")
            }
        }
        getByName("jvmTest") {
            resources.srcDir(files(diagnoseDistributionTestResources).builtBy(stageDiagnoseDistributionTestResources))
            dependencies {
                implementation("biz.aQute.bnd:biz.aQute.bndlib:7.5.0")
                implementation(project(":tools:tests:testkit"))
                implementation(project(":tools:tests:host-fixture"))
                implementation(kotlin("test"))
                implementation("org.apache.logging.log4j:log4j-core:2.26.1")
                implementation("junit:junit:4.13.2")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
            }
        }
        getByName("jvmMain") {
            dependencies {
                api("net.java.dev.jna:jna:5.19.1")
            }
        }
        getByName("androidHostTest") {
            resources.srcDir(files(diagnoseDistributionTestResources).builtBy(stageDiagnoseDistributionTestResources))
            dependencies {
                implementation(kotlin("test"))
                implementation("junit:junit:4.13.2")
                implementation("org.robolectric:robolectric:4.17")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
                implementation("androidx.compose.ui:ui-test-junit4:1.12.1")
            }
        }
        getByName("androidDeviceTest") {
            resources.srcDir(files(diagnoseDistributionTestResources).builtBy(stageDiagnoseDistributionTestResources))
            resources.srcDir(files(diagnoseRepositoryTestResources).builtBy(stageDiagnoseRepositoryTestResources))
            dependencies {
                implementation("androidx.test:runner:1.7.0")
                implementation("net.java.dev.jna:jna:5.19.1@aar")
                implementation("androidx.test.ext:junit:1.3.0")
                implementation("androidx.compose.ui:ui-test-junit4:1.12.1")
                implementation("org.apache.logging.log4j:log4j-core:2.26.1")
            }
        }
        getByName("androidMain") {
            dependsOn(jvmSharedMain)
            dependencies {
                compileOnly("net.java.dev.jna:jna:5.19.1")
                implementation("androidx.activity:activity-compose:1.13.0")
                implementation("org.luaj:luaj-jse:3.0.1")
                implementation("org.apache.commons:commons-compress:1.28.0")
                implementation("dev.rikka.shizuku:api:13.1.5")
                implementation("dev.rikka.shizuku:provider:13.1.5")
                implementation("androidx.core:core-splashscreen:1.2.0")
                implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
                implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
                implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
                implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
                implementation("androidx.datastore:datastore:1.3.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
                implementation("org.tukaani:xz:1.12")
                implementation("androidx.webkit:webkit:1.18.0")
                implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
                implementation("me.zhanghai.android.appiconloader:appiconloader:1.5.0")
            }
        }
    }
}

dependencies {
    add("kspAndroid", "androidx.room3:room3-compiler:3.0.3")
    add("kspJvm", "androidx.room3:room3-compiler:3.0.3")
}

tasks.named<Test>("jvmTest") {
    systemProperty("lsprivilege.plugin.schema.source", pluginSchemaSource.absolutePath)
}

tasks.withType<Test>().configureEach {
    if (name == "testAndroidHostTest") {
        jvmArgs(
            "--add-opens=java.base/java.lang=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=java.base/java.io=ALL-UNNAMED",
            "--add-opens=java.base/java.net=ALL-UNNAMED",
            "--add-opens=java.base/java.security=ALL-UNNAMED",
            "--add-opens=java.base/java.text=ALL-UNNAMED",
            "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
            "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
            "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
            "--add-opens=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED",
        )
    }
}

evaluationDependsOn(":tools:tests:host-fixture")
val hostFixtureJar = project(":tools:tests:host-fixture").tasks.named<Jar>("jar")

tasks.named<Test>("jvmTest") {
    dependsOn(hostFixtureJar)
    systemProperty("lsprivilege.host.fixture.jar", hostFixtureJar.get().archiveFile.get().asFile.absolutePath)
}

tasks.named("check") {
    dependsOn(tasks.named("compileAndroidMain"))
}

compose.resources {
    packageOfResClass = "org.lsposed.lsprivilege.shared.generated.resources"
    generateResClass = never
}

/*
 * Compose Resources normally owns Res from commonMain. This module intentionally has no
 * commonMain content, so only the Res class and jvmSharedMain accessors are re-enabled and
 * attached to jvmSharedMain; common collectors and leaf actual collectors stay disabled.
 */
val jvmSharedComposeResClass = layout.buildDirectory.dir(
    "generated/compose/resourceGenerator/kotlin/jvmSharedMainResClass",
)
val generateJvmSharedComposeResClass = tasks.named("generateComposeResClass") {
    val codeDirectory = javaClass.methods
        .single { method -> method.name == "getCodeDir" && method.parameterCount == 0 }
        .invoke(this) as org.gradle.api.file.DirectoryProperty
    codeDirectory.set(jvmSharedComposeResClass)
    setOnlyIf("jvmSharedMain owns the generated Compose resource API") { true }
}
val generateJvmSharedResourceAccessors = tasks.named("generateResourceAccessorsForJvmSharedMain") {
    setOnlyIf("jvmSharedMain owns the generated Compose resource accessors") { true }
}

kotlin.sourceSets.named("commonMain") {
    kotlin.setSrcDirs(emptyList<Any>())
}
kotlin.sourceSets.named("jvmSharedMain") {
    kotlin.srcDir(generateJvmSharedComposeResClass)
    kotlin.srcDir(generateJvmSharedResourceAccessors)
}
