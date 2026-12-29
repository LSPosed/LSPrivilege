plugins {
    kotlin("jvm")
    `java-library`
    application
    `maven-publish`
}

group = rootProject.group
version = rootProject.version
kotlin { jvmToolchain(21) }

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.1")
    implementation("org.smali:dexlib2:2.5.2")
    implementation("org.ow2.asm:asm-commons:9.9")
    implementation("org.ow2.asm:asm-tree:9.9")
    implementation("org.ow2.asm:asm-analysis:9.9")
    implementation("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
    compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.5.0")
}

publishing {
    publications { create<MavenPublication>("sdkCore") { from(components["java"]) } }
    providers.gradleProperty("pluginSdkPublishRepository").orNull?.let { destination ->
        repositories { maven { name = "pluginSdkRepository"; url = uri(destination) } }
    }
}
val sdkPublicationVersion = version.toString()
tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
    val versionToPublish = sdkPublicationVersion
    doFirst { require(versionToPublish != "unspecified") { "Set pluginSdkVersion before publishing the SDK" } }
}

application {
    mainClass.set("org.lsposed.lsprivilege.buildlogic.androidplugin.OperationReferenceArtifacts")
    applicationName = "lsprivilege-sdk"
}
