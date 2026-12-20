plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.lsposed.lsprivilege.plugin-package")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":plugin-devel:api"))
    implementation(project(":plugin-devel:ui-api"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    lsprivilegeOperationProcessor(project(":plugin-devel:operation-ksp"))
}

lsprivilegePluginPackage {
    sourceManifest.set(layout.projectDirectory.file("plugin.conf"))
    operationModuleId.set("diagnose")
    targets {
        register("androidArm64") {
            platform.set("ANDROID")
            architecture.set("ARM64")
            minPlatform.set(31)
            operationOutputs.from(tasks.named("kspKotlin"))
            artifacts {
                register("diagnoseCode") {
                    moduleId.set("diagnose")
                    role.set("CODE")
                    from(tasks.named("jar"))
                }
                register("diagnoseFixture") {
                    moduleId.set("diagnose")
                    role.set("RESOURCE")
                    resourceId.set("diagnose.fixture")
                    from(layout.projectDirectory.file("src/main/pluginResources/diagnose-fixture.txt"))
                }
                register("diagnoseEnglish") {
                    moduleId.set("diagnose")
                    role.set("I18N")
                    i18nNamespace.set("diagnose")
                    i18nLocale.set("en")
                    from(layout.projectDirectory.file("src/main/pluginResources/diagnose-en.json"))
                }
                register("diagnoseChinese") {
                    moduleId.set("diagnose")
                    role.set("I18N")
                    i18nNamespace.set("diagnose")
                    i18nLocale.set("zh-Hans")
                    from(layout.projectDirectory.file("src/main/pluginResources/diagnose-zh-Hans.json"))
                }
            }
        }
    }
}
