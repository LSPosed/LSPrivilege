plugins {
    id("org.jetbrains.kotlin.jvm")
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

    testImplementation(gradleTestKit())
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
}

val pluginApiTestRuntime = configurations.create("pluginApiTestRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = true
    attributes {
        attribute(
            org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Usage.JAVA_RUNTIME),
        )
        attribute(
            org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Category.LIBRARY),
        )
        attribute(
            org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.LibraryElements.JAR),
        )
    }
}
dependencies.add(pluginApiTestRuntime.name, project(":plugin-devel:api"))

tasks.test {
    useJUnitPlatform()
    val processorJar = tasks.named<org.gradle.api.tasks.bundling.Jar>("jar")
    val pluginApiJar = project(":plugin-devel:api").tasks.named<org.gradle.api.tasks.bundling.Jar>("jar")
    val pluginApiJarFile = pluginApiJar.flatMap { it.archiveFile }
    inputs.files(pluginApiTestRuntime).withPropertyName("pluginApiRuntimeClasspath")
        .withNormalizer(ClasspathNormalizer::class.java)
    dependsOn(pluginApiTestRuntime)
    inputs.files(processorJar.flatMap { it.archiveFile }, pluginApiJarFile)
    dependsOn(processorJar, pluginApiJar)
    inputs.files(
        rootProject.fileTree("buildSrc") {
            include("build.gradle.kts")
            include("settings.gradle.kts")
            include("src/main/**")
        },
        rootProject.layout.projectDirectory.file(
            "tools/engineering/openspec/changes/plugin-sdk-exact-design/" +
                "schemas/plugin-package.schema.json",
        ),
    ).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("lsprivilege.repository.root", rootDir.absolutePath)
    val testTask = this
    doFirst {
        testTask.systemProperty("lsprivilege.plugin.api.runtime.classpath", pluginApiTestRuntime.asPath)
        testTask.systemProperty("lsprivilege.operation.processor.jar", processorJar.get().archiveFile.get().asFile.absolutePath)
        testTask.systemProperty("lsprivilege.plugin.api.jar", pluginApiJarFile.get().asFile.absolutePath)
    }
}
