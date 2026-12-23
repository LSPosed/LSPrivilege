plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

group = "org.lsposed.lsprivilege.buildlogic"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    implementation("com.google.devtools.ksp:symbol-processing-gradle-plugin:2.3.14")
    implementation("com.networknt:json-schema-validator:3.0.9")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.1")
    implementation("com.typesafe:config:1.4.9")
    implementation("biz.aQute.bnd:biz.aQute.bnd.gradle:7.5.0")

    testImplementation(gradleTestKit())
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
}

gradlePlugin {
    plugins {
        register("lsprivilegeAndroidPlugin") {
            id = "org.lsposed.lsprivilege.android-plugin"
            implementationClass = "org.lsposed.lsprivilege.buildlogic.pluginpackage.LSPrivilegeAndroidPlugin"
            displayName = "LSPrivilege Android standard bundle"
            description = "Builds SDK declarations with bnd and emits a platform Android DEX bundle."
        }
        register("lsprivilegePluginPackage") {
            id = "org.lsposed.lsprivilege.plugin-package"
            implementationClass = "org.lsposed.lsprivilege.buildlogic.pluginpackage.LSPrivilegePluginPackagePlugin"
            displayName = "LSPrivilege plugin package convention"
            description = "Validates schema, file-table and archive bytes, then assembles one thin .glplugin.zip."
        }
    }
}

tasks.test {
    useJUnitPlatform()
    systemProperty("lsprivilege.repository.root", rootDir.parentFile.parentFile.absolutePath)
    val apiJar = project(":plugin-api").tasks.named<Jar>("jar")
    dependsOn(apiJar)
    systemProperty("lsprivilege.test.api.jar", apiJar.get().archiveFile.get().asFile.absolutePath)
    inputs.files(rootDir.resolve("../operation-ksp/src/main").walkTopDown().filter { it.isFile }.toList())
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
