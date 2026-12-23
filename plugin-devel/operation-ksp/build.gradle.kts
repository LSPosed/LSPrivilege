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

tasks.test {
    useJUnitPlatform()
    val apiRuntimeClasspath = project(":plugin-devel:api").configurations.getByName("runtimeClasspath")
    inputs.files(apiRuntimeClasspath).withPropertyName("pluginApiRuntimeClasspath")
        .withNormalizer(ClasspathNormalizer::class.java)
    dependsOn(apiRuntimeClasspath)
    systemProperty("lsprivilege.plugin.api.runtime.classpath", apiRuntimeClasspath.asPath)
    dependsOn(tasks.jar, project(":plugin-devel:api").tasks.named("jar"))
    inputs.files(
        rootProject.fileTree("plugin-devel/package-gradle-plugin") {
            include("build.gradle.kts")
            include("src/main/**")
        },
        rootProject.layout.projectDirectory.file(
            "tools/engineering/openspec/changes/plugin-sdk-exact-design/" +
                "schemas/plugin-package.schema.json",
        ),
    ).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("lsprivilege.repository.root", rootDir.absolutePath)
    systemProperty("lsprivilege.operation.processor.jar", tasks.jar.get().archiveFile.get().asFile.absolutePath)
    systemProperty(
        "lsprivilege.plugin.api.jar",
        project(":plugin-devel:api").tasks.named<Jar>("jar").get().archiveFile.get().asFile.absolutePath,
    )
}
