plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlinx.rpc.plugin")
    id("kotlin-parcelize")
}

val androidPlatformDistribution = configurations.create("androidPlatformDistribution") { isCanBeConsumed = false; isTransitive = false }
val androidScrBundle = configurations.create("androidScrBundle") { isCanBeConsumed = false; isTransitive = false }
val androidConfigAdminBundle = configurations.create("androidConfigAdminBundle") { isCanBeConsumed = false; isTransitive = false }
dependencies {
    add(androidPlatformDistribution.name, project(mapOf("path" to ":plugin-devel:android-runtime", "configuration" to "androidPlatformDistributionElements")))
    add(androidScrBundle.name, project(mapOf("path" to ":plugin-devel:android-runtime", "configuration" to "androidScrBundleElements")))
    add(androidConfigAdminBundle.name, project(mapOf("path" to ":plugin-devel:android-runtime", "configuration" to "androidConfigAdminBundleElements")))
}
val androidPlatformRuntimeResources = layout.buildDirectory.dir("generated/android-platform-runtime/resources")
val stageAndroidPlatformRuntime = tasks.register<Sync>("stageAndroidPlatformRuntime") {
    from(androidPlatformDistribution) { rename { "platform-runtime-android.zip" } }
    into(androidPlatformRuntimeResources.map { it.dir("osgi-runtime") })
}
val androidComponentTestResources = layout.buildDirectory.dir("generated/android-component-test-bundles/resources")
val stageAndroidComponentTestBundles = tasks.register<Sync>("stageAndroidComponentTestBundles") {
    from(androidScrBundle) { rename { "scr.jar" } }
    from(androidConfigAdminBundle) { rename { "configadmin.jar" } }
    into(androidComponentTestResources.map { it.dir("osgi-runtime") })
}

val androidScanDistributions = configurations.create("androidScanDistributions") {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE, objects.named(org.gradle.api.attributes.Category.LIBRARY))
        attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE, objects.named(org.gradle.api.attributes.Usage.JAVA_RUNTIME))
        attribute(org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("zip"))
        attribute(org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment.ANDROID))
    }
}
dependencies {
    listOf("scan-api", "scan-trailing", "scan-todo", "scan-owner", "scan-caller").forEach {
        add(androidScanDistributions.name, "example.scan:$it:1.0.0")
    }
}
val androidScanRemoteRepository = configurations.create("androidScanRemoteRepository") {
    isCanBeConsumed = false
    isTransitive = false
    attributes.attribute(org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
        objects.named("lsprivilege-repository"))
}
dependencies { add(androidScanRemoteRepository.name, "example.scan:scan-owner:1.0.0") }
val androidScanTestResources = layout.buildDirectory.dir("generated/android-scan-test-bundles/resources")
val stageAndroidScanTestBundles = tasks.register<Sync>("stageAndroidScanTestBundles") {
    from(androidScanDistributions)
    from(androidScanRemoteRepository) { into("remote") }
    into(androidScanTestResources.map { it.dir("scan-distributions") })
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
                compileOnly("org.osgi:osgi.core:8.0.0")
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
            resources.srcDir(files(androidScanTestResources).builtBy(stageAndroidScanTestBundles))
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
                runtimeOnly("org.osgi:osgi.core:8.0.0")
                api("net.java.dev.jna:jna:5.19.1")
            }
        }
        getByName("androidHostTest") {
            resources.srcDir(files(androidScanTestResources).builtBy(stageAndroidScanTestBundles))
            dependencies {
                implementation(kotlin("test"))
                implementation("junit:junit:4.13.2")
                implementation("org.robolectric:robolectric:4.17")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
                implementation("androidx.compose.ui:ui-test-junit4:1.12.1")
            }
        }
        getByName("androidDeviceTest") {
            resources.srcDir(files(androidScanTestResources).builtBy(stageAndroidScanTestBundles))
            resources.srcDir(files(androidComponentTestResources).builtBy(stageAndroidComponentTestBundles))
            dependencies {
                implementation("androidx.test:runner:1.7.0")
                implementation("androidx.test.ext:junit:1.3.0")
                implementation("androidx.compose.ui:ui-test-junit4:1.12.1")
                implementation("org.apache.logging.log4j:log4j-core:2.26.1")
            }
        }
        getByName("androidMain") {
            resources.srcDir(files(androidPlatformRuntimeResources).builtBy(stageAndroidPlatformRuntime))
            dependsOn(jvmSharedMain)
            dependencies {
                implementation("org.apache.felix:org.apache.felix.framework:7.0.5")
                implementation("org.osgi:org.osgi.service.cm:1.6.1")
                implementation("org.osgi:org.osgi.service.component:1.5.1")
                implementation("org.osgi:org.osgi.util.function:1.2.0")
                implementation("org.osgi:org.osgi.util.promise:1.3.0")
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
