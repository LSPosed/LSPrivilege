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
        register("lsprivilegePluginSdk") {
            id = "org.lsposed.lsprivilege.plugin-sdk"
            implementationClass = "org.lsposed.lsprivilege.buildlogic.androidplugin.LSPrivilegePluginSdk"
            displayName = "LSPrivilege Plugin SDK"
            description = "Builds SDK declarations and standard Android DEX bundles."
        }
    }
}
