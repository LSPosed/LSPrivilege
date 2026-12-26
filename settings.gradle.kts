@file:Suppress("UnstableApiUsage")

pluginManagement {
    includeBuild("plugin-devel/sdk-gradle-plugin") {
        name = "LSPrivilege.plugin-devel.sdk-gradle-plugin"
    }
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        /* libsu（KernelSU 的 shell 层）只发在 JitPack。 */
        maven("https://jitpack.io")
    }
}

rootProject.name = "LSPrivilege"
include(":androidApp")
include(":shared")
include(":plugin-devel:api")
include(":plugin-devel:operation-ksp")
include(":plugin-devel:ui-api")
include(":bundled-plugins:diagnose")
include(":bundled-plugins:diagnose-plan-provider")
include(":bundled-plugins:kernel-snitch")
include(":tools:tests:host-fixture")
include(":tools:tests:testkit")
