pluginManagement {
    includeBuild("../../package-gradle-plugin")
    repositories { gradlePluginPortal(); mavenCentral(); google() }
}

dependencyResolutionManagement {
    repositories { mavenCentral(); google() }
}

includeBuild("sdk") {
    dependencySubstitution {
        substitute(module("org.lsposed.lsprivilege.local:lsprivilege-plugin-api"))
            .using(project(":plugin-devel:api"))
        substitute(module("org.lsposed.lsprivilege.local:operation-ksp"))
            .using(project(":plugin-devel:operation-ksp"))
    }
}

rootProject.name = "scan-android-plugins"
include("scan-api", "scan-trailing", "scan-todo", "scan-owner", "scan-caller", "scan-helper")
