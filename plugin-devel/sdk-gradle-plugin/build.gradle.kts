plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

group = "org.lsposed.lsprivilege.buildlogic"

// Gradle keeps the special buildSrc project directory and output tree. Only its
// source and build definition live with the plugin SDK in plugin-devel.
val sdkPluginRoot = buildFile.parentFile
sourceSets.configureEach {
    java.setSrcDirs(listOf(sdkPluginRoot.resolve("src/$name/java")))
    kotlin.setSrcDirs(listOf(sdkPluginRoot.resolve("src/$name/kotlin")))
    resources.setSrcDirs(listOf(sdkPluginRoot.resolve("src/$name/resources")))
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

dependencies {
    implementation("com.android.tools.build:gradle:9.5.3")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.5.0")
    implementation("com.google.devtools.ksp:symbol-processing-gradle-plugin:2.3.14")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.1")
    implementation("org.smali:dexlib2:2.5.2")
    implementation("org.ow2.asm:asm-commons:9.9")
    implementation("org.ow2.asm:asm-tree:9.9")
    implementation("biz.aQute.bnd:biz.aQute.bndlib:7.5.0")
    implementation("biz.aQute.bnd:biz.aQute.bnd.gradle:7.5.0")
    implementation("org.osgi:org.osgi.service.feature:1.0.0")
    implementation("org.apache.felix:org.apache.felix.feature:1.0.2")
    // Feature's JSON writer declares these codecs as provided dependencies.
    runtimeOnly("jakarta.json:jakarta.json-api:2.0.2")
    runtimeOnly("org.apache.felix:org.apache.felix.cm.json:2.0.0")
    runtimeOnly("org.osgi:org.osgi.util.converter:1.0.9")
    runtimeOnly("org.apache.johnzon:johnzon-core:1.2.19:jakarta")
}

gradlePlugin {
    plugins {
        register("lsprivilegeAndroidPlugin") {
            id = "org.lsposed.lsprivilege.android-plugin"
            implementationClass = "org.lsposed.lsprivilege.buildlogic.androidplugin.LSPrivilegeAndroidPlugin"
            displayName = "LSPrivilege Android standard bundle"
            description = "Builds SDK declarations and standard Android DEX bundles."
        }
    }
}
