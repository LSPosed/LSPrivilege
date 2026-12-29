plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
    `maven-publish`
}

group = providers.gradleProperty("pluginSdkGroup").getOrElse("org.lsposed.lsprivilege")
version = providers.gradleProperty("pluginSdkVersion").getOrElse("unspecified")

val sdkCoordinates = tasks.register<WriteProperties>("writeSdkCoordinates") {
    destinationFile = layout.buildDirectory.file("generated/sdk-coordinates/META-INF/lsprivilege-sdk.properties").get().asFile
    property("group", project.group.toString())
    property("version", project.version.toString())
}
tasks.processResources { from(sdkCoordinates) { into("META-INF") } }

publishing {
    providers.gradleProperty("pluginSdkPublishRepository").orNull?.let { destination ->
        repositories { maven { name = "pluginSdkRepository"; url = uri(destination) } }
    }
}
val sdkPublicationVersion = version.toString()
tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
    val versionToPublish = sdkPublicationVersion
    doFirst { require(versionToPublish != "unspecified") { "Set pluginSdkVersion before publishing the SDK" } }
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
}

gradlePlugin {
    plugins {
        register("lsprivilegePluginSdk") {
            id = "org.lsposed.lsprivilege.plugin-sdk"
            implementationClass = "org.lsposed.lsprivilege.buildlogic.androidplugin.LSPrivilegePluginSdk"
            displayName = "LSPrivilege Plugin SDK"
            description = "Builds SDK declarations and standard Android DEX bundles."
        }
    }
}
