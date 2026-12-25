plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

group = "org.lsposed.lsprivilege.buildlogic"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

dependencies {
    implementation("com.android.tools.build:gradle:9.1.0")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    implementation("com.google.devtools.ksp:symbol-processing-gradle-plugin:2.3.14")
    implementation("com.networknt:json-schema-validator:3.0.9")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.1")
    implementation("com.typesafe:config:1.4.9")
    implementation("biz.aQute.bnd:biz.aQute.bndlib:7.5.0")
    implementation("biz.aQute.bnd:biz.aQute.bnd.gradle:7.5.0")
    implementation("org.osgi:org.osgi.service.feature:1.0.0")
    implementation("org.apache.felix:org.apache.felix.feature:1.0.2")
    implementation("org.apache.felix:org.apache.felix.cm.json:2.0.0")
    implementation("org.osgi:org.osgi.util.converter:1.0.9")
    implementation("jakarta.json:jakarta.json-api:2.0.2")
    runtimeOnly("org.apache.johnzon:johnzon-core:1.2.19:jakarta")

    testImplementation(gradleTestKit())
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
}

gradlePlugin {
    plugins {
        register("lsprivilegeAndroidPlatformRuntime") {
            id = "org.lsposed.lsprivilege.android-platform-runtime"
            implementationClass = "org.lsposed.lsprivilege.buildlogic.pluginpackage.AndroidPlatformRuntimePlugin"
        }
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
    systemProperty("lsprivilege.repository.root", rootDir.parentFile.absolutePath)
    inputs.files(fileTree(rootDir.resolve("../plugin-devel/operation-ksp/src/main")),
        fileTree(rootDir.resolve("../plugin-devel/api/src/main")), rootDir.resolve("../plugin-devel/api/build.gradle.kts"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(fileTree(rootDir.resolve("../shared/src/androidMain/kotlin/org/lsposed/lsprivilege/plugin/host/osgi")) {
        include("OsgiOperations.kt", "OsgiPluginContext.kt", "OsgiCallerDefinitionGraph.kt")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
}
