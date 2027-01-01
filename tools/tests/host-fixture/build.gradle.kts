plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":plugin-devel:api"))
    implementation(project(":plugin-devel:ui-api"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    add("ksp", project(":plugin-devel:operation-ksp"))
}

ksp {
    arg("lsprivilege.groupId", "dev.lsprivilege.hostfixture")
    arg("lsprivilege.pluginId", "dev.lsprivilege.hostfixture")
    arg("lsprivilege.moduleId", "main")
    arg("lsprivilege.operationModuleByContract", "attack=main")
}
