plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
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
        namespace = "org.lsposed.lsprivilege.plugin.testkit"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 31
    }
    jvm()
    jvmToolchain(21)

    sourceSets {
        val jvmSharedMain = getByName("jvmSharedMain") {
            dependencies {
                api(project(":plugin-devel:api"))
                api(project(":plugin-devel:ui-api"))
                api("androidx.compose.runtime:runtime:1.13.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            }
        }
        getByName("androidMain").dependsOn(jvmSharedMain)
        getByName("jvmTest") {
            dependencies {
                implementation(project(":shared"))
                implementation(kotlin("test"))
            }
        }
    }
}

tasks.named("check") {
    dependsOn(tasks.named("compileAndroidMain"))
}
