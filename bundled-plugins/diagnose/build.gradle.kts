plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.lsposed.lsprivilege.android-plugin")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

kotlin { jvmToolchain(21) }

dependencies {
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
    content {
        file("diagnose.fixture", "diagnose-fixture.txt", "text/plain")
        localization("diagnose", "en", "diagnose-en.json", default = true)
        localization("diagnose", "zh-Hans", "diagnose-zh-Hans.json")
    }
}

tasks.named<Jar>("jar") {
    from(layout.projectDirectory.dir("src/main/pluginResources"))
}
