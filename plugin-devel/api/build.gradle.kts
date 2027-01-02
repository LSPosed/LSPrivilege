import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository

plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    `maven-publish`
}

abstract class VerifyApiDumpTask : DefaultTask() {
    @get:InputFile
    abstract val expected: RegularFileProperty

    @get:InputFile
    abstract val actual: RegularFileProperty

    @TaskAction
    fun verify() {
        val expectedBytes = expected.get().asFile.readBytes()
        val actualBytes = actual.get().asFile.readBytes()
        check(expectedBytes.contentEquals(actualBytes)) {
            "plugin API ABI dump changed; inspect the public surface and run updatePluginApiDump only for an approved ABI change"
        }
    }
}

abstract class VerifyPluginSdkPublicationCoordinatesTask : DefaultTask() {
    @get:Input
    abstract val coordinateGroup: Property<String>

    @get:Input
    abstract val coordinateVersion: Property<String>

    @TaskAction
    fun verifyCoordinates() {
        check(coordinateGroup.get() != "unspecified" && coordinateVersion.get() != "unspecified") {
            "publishing plugin API requires pluginSdkGroup and pluginSdkVersion Gradle properties or configured project group/version"
        }
    }
}

java {
    sourceSets.main { java.srcDir("../sdk-core/src/main/java") }
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        javaParameters = true
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

dependencies {
    api("org.jetbrains.compose.runtime:runtime:1.13.0")
    api("org.apache.logging.log4j:log4j-api:2.26.1")
    api(kotlin("stdlib"))
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    api("androidx.datastore:datastore-preferences-core:1.3.0")
    api("net.java.dev.jna:jna:5.19.1")
    testImplementation(kotlin("reflect"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.apache.logging.log4j:log4j-core:2.26.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
}

val generatedApiDump = layout.buildDirectory.file("reports/api/plugin-api.txt")
val committedApiDump = layout.projectDirectory.file("api/plugin-api.txt")

val generatePluginApiDump = tasks.register<JavaExec>("generatePluginApiDump") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "org.lsposed.lsprivilege.plugin.api.ApiDumpGenerator"
    args(
        sourceSets.main.get().output.classesDirs.files.joinToString(File.pathSeparator) { it.absolutePath },
        generatedApiDump.get().asFile.absolutePath,
    )
    inputs.files(sourceSets.main.get().output.classesDirs)
    outputs.file(generatedApiDump)
}

val updatePluginApiDump = tasks.register<JavaExec>("updatePluginApiDump") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "org.lsposed.lsprivilege.plugin.api.ApiDumpGenerator"
    args(
        sourceSets.main.get().output.classesDirs.files.joinToString(File.pathSeparator) { it.absolutePath },
        committedApiDump.asFile.absolutePath,
    )
    inputs.files(sourceSets.main.get().output.classesDirs)
    outputs.upToDateWhen { false }
}

val checkPluginApiDump = tasks.register<VerifyApiDumpTask>("checkPluginApiDump") {
    dependsOn(generatePluginApiDump)
    expected.set(committedApiDump)
    actual.set(generatedApiDump)
}

tasks.check {
    dependsOn(checkPluginApiDump)
}

val pluginSdkGroupId = providers.gradleProperty("pluginSdkGroup")
    .orElse("org.lsposed.lsprivilege").get()
val pluginSdkVersion = providers.gradleProperty("pluginSdkVersion")
    .orElse(project.version.toString()).get()
val generateHostApiIdentity = tasks.register<WriteProperties>("generateHostApiIdentity") {
    destinationFile.set(layout.buildDirectory.file("generated/host-api/host-api.properties"))
    property("contract", "$pluginSdkGroupId:lsprivilege-plugin-api:$pluginSdkVersion")
}
tasks.processResources {
    from(generateHostApiIdentity) { into("META-INF/lsprivilege") }
}
val verifyPluginSdkPublicationCoordinates = tasks.register<VerifyPluginSdkPublicationCoordinatesTask>(
    "verifyPluginSdkPublicationCoordinates",
) {
    coordinateGroup.set(pluginSdkGroupId)
    coordinateVersion.set(pluginSdkVersion)
}

publishing {
    publications {
        create<MavenPublication>("pluginApi") {
            from(components["java"])
            groupId = pluginSdkGroupId
            artifactId = "lsprivilege-plugin-api"
            version = pluginSdkVersion
            pom { name.set("LSPrivilege Plugin API") }
        }
    }
    providers.gradleProperty("pluginSdkPublishRepository").orNull?.let { repositoryPath ->
        repositories {
            maven {
                name = "pluginSdkRepository"
                url = uri(repositoryPath)
            }
        }
    }
}

tasks.withType<PublishToMavenRepository>().configureEach {
    dependsOn(verifyPluginSdkPublicationCoordinates)
}

tasks.named("publishToMavenLocal").configure {
    dependsOn(verifyPluginSdkPublicationCoordinates)
}
