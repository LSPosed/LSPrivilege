plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.lsposed.lsprivilege.plugin-package")
}

group = "org.lsposed.lsprivilege.firstparty"
version = "1.0.0"

kotlin { jvmToolchain(21) }

sourceSets.main {
    resources.srcDir(project(":bundled-plugins:kernel-snitch-native").file("src/main/resources"))
}

val kernelSnitchNative = configurations.create("kernelSnitchNative") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    implementation(project(":plugin-devel:api"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
    testImplementation(kotlin("test"))
    lsprivilegeOperationProcessor(project(":plugin-devel:operation-ksp"))
    kernelSnitchNative(
        project(
            mapOf(
                "path" to ":bundled-plugins:kernel-snitch-native",
                "configuration" to "kernelSnitchAndroidArm64Elements",
            ),
        ),
    )
}

tasks.test {
    useJUnitPlatform()
}

lsprivilegePluginPackage {
    sourceManifest.set(layout.projectDirectory.file("plugin.conf"))
    operationModuleId.set("kernel-snitch")
    targets {
        register("androidArm64") {
            platform.set("ANDROID")
            architecture.set("ARM64")
            minPlatform.set(31)
            operationOutputs.from(tasks.named("kspKotlin"))
            artifacts {
                register("kernelSnitchCode") {
                    moduleId.set("kernel-snitch")
                    role.set("CODE")
                    from(tasks.named("jar"))
                }
                register("kernelSnitchNative") {
                    moduleId.set("kernel-snitch")
                    role.set("NATIVE")
                    logicalName.set("lsprivilege_kernel_snitch")
                    from(kernelSnitchNative)
                }
            }
        }
    }
}
