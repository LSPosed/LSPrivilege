plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.android-plugin")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":plugin-devel:api"))
    compileOnly(project(":bundled-plugins:diagnose"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    add(
        "androidPluginBundles",
        project(mapOf(
            "path" to ":bundled-plugins:diagnose",
            "configuration" to "androidPluginBundleElements",
        )),
    )
}
