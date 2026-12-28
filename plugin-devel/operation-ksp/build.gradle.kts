plugins {
    id("org.jetbrains.kotlin.jvm")
    `maven-publish`
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

dependencies {
    implementation(kotlin("stdlib"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    compileOnly("com.google.devtools.ksp:symbol-processing-api:2.3.14")

}

publishing {
    publications {
        create<MavenPublication>("operationKsp") {
            from(components["java"])
            groupId = providers.gradleProperty("pluginSdkGroup").getOrElse("org.lsposed.lsprivilege")
            artifactId = "lsprivilege-operation-ksp"
            version = providers.gradleProperty("pluginSdkVersion").getOrElse("unspecified")
        }
    }
    providers.gradleProperty("pluginSdkPublishRepository").orNull?.let { destination ->
        repositories { maven { name = "pluginSdkRepository"; url = uri(destination) } }
    }
}

val sdkPublicationVersion = providers.gradleProperty("pluginSdkVersion").getOrElse("unspecified")
tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
    val versionToPublish = sdkPublicationVersion
    doFirst { require(versionToPublish != "unspecified") { "Set pluginSdkVersion before publishing KSP" } }
}
