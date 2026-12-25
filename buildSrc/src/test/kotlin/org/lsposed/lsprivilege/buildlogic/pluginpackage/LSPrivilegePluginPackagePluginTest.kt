package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.GradleException
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LSPrivilegePluginPackagePluginTest {
    @TempDir lateinit var temporaryDirectory: Path

    @Test
    fun `unsupported OSGi inputs fail before Android strips headers and before JVM publication`() {
        val targets = targetBlock("androidArm64", "ANDROID", "ARM64", 31) + "; " +
            targetBlock("linuxX64", "DESKTOP_LINUX", "X86_64", null)
        val project = fixture("unsupported-osgi", sourceManifest(), targets)
        val manifest = project.resolve("code-input/META-INF/MANIFEST.MF")
        Files.createDirectories(manifest.parent)
        Files.writeString(manifest, "Manifest-Version: 1.0\r\nDynamicImport-Package: *\r\n\r\n")

        listOf("androidArm64", "linuxX64").forEach { target ->
            val result = runAndFail(project, "package${target.replaceFirstChar(Char::uppercase)}GlPlugin")
            assertTrue(result.output.contains("DynamicImport-Package is outside the managed plugin profile"), result.output)
            assertFalse(Files.exists(project.resolve("build/outputs/glplugin/$target/fixture.glplugin.zip")))
        }
    }

    @Test
    fun `duplicate classes across code roots fail before artifact publication`() {
        val binding = "register(\"classes\") { moduleId.set(\"main\"); role.set(\"CODE\"); " +
            "from(tasks.named(\"produceCode\")); from(layout.projectDirectory.file(\"duplicate.jar\")) }"
        val project = fixture("duplicate-code", sourceManifest(),
            targetBlock("linuxX64", "DESKTOP_LINUX", "X86_64", null, binding))
        ZipOutputStream(Files.newOutputStream(project.resolve("duplicate.jar"))).use { zip ->
            Files.walk(project.resolve("code-input")).use { paths ->
                paths.filter { Files.isRegularFile(it) && it.toString().endsWith(".class") }.forEach { path ->
                    zip.putNextEntry(ZipEntry(project.resolve("code-input").relativize(path).toString().replace('\\', '/')))
                    Files.copy(path, zip)
                    zip.closeEntry()
                }
            }
        }
        val result = runAndFail(project, "packageLinuxX64GlPlugin")
        assertTrue(result.output.contains("module main: duplicate class"), result.output)
        assertFalse(Files.exists(project.resolve("build/outputs/glplugin/linuxX64/fixture.glplugin.zip")))
    }

    @Test
    fun `manifest codec accepts HOCON syntax and rejects includes`() {
        val parsed = HoconManifestCodec.parseObject(
            """
                plugin { groupId = fixture.group, pluginId = fixture.plugin }
                files = []
            """.trimIndent(),
            "source manifest",
        )

        assertEquals("fixture.plugin", parsed.path("plugin").path("pluginId").textValue())
        assertThrows(GradleException::class.java) {
            HoconManifestCodec.parseObject("include \"other.conf\"", "source manifest")
        }
    }

    @Test
    fun `clean provider graph builds target code and derives final manifest and hashes`() {
        val project = fixture("mixed", sourceManifest())
        val result = run(project, "packageAndroidArm64GlPlugin")

        assertEquals(TaskOutcome.SUCCESS, result.task(":produceCode")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageAndroidArm64GlPlugin")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        val manifest = manifest(archive)
        assertEquals("ANDROID", manifest.path("target").path("platform").asText())
        assertEquals("ARM64", manifest.path("target").path("architecture").asText())
        assertEquals(31, manifest.path("target").path("minimumPlatformVersion").asInt())
        assertEquals("modules/main/code/main.jar", manifest.path("main").path("codeRoots").single().asText())
        assertTrue(manifest.path("main").path("resources").isEmpty)
        assertAndroidCodeRoot(archive, "modules/main/code/main.jar")
        assertPayloadHashes(archive, manifest)
        assertFalse(Files.exists(project.resolve("packageDirectory")))
    }

    @Test
    fun `settings authoring semantics are preserved in the derived manifest`() {
        val source = sourceManifest().replace(
            "\"i18n\":[]",
            "\"i18n\":[],\"settings\":{\"schemaVersion\":1,\"defaultPolicy\":\"FAIL_CLOSED\",\"migrations\":[]}",
        )
        val project = fixture("settings-semantics", source)

        val result = run(project, "packageAndroidArm64GlPlugin")

        assertEquals(TaskOutcome.SUCCESS, result.task(":packageAndroidArm64GlPlugin")?.outcome)
        val settings = manifest(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip"))
            .path("main").path("settings")
        assertEquals(1, settings.path("schemaVersion").asLong())
        assertEquals("FAIL_CLOSED", settings.path("defaultPolicy").asText())
        assertTrue(settings.path("migrations").isArray)
    }

    @Test
    fun `two targets package isolated outputs and runtime coordinates`() {
        val project = fixture("two-targets", sourceManifest(), targetBlock("androidArm64", "ANDROID", "ARM64", 31) +
            "; " + targetBlock("linuxX64", "DESKTOP_LINUX", "X86_64", null))
        val result = run(project, "packageAndroidArm64GlPlugin", "packageLinuxX64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageAndroidArm64GlPlugin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageLinuxX64GlPlugin")?.outcome)
        val android = manifest(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip"))
        val linux = manifest(project.resolve("build/outputs/glplugin/linuxX64/fixture.glplugin.zip"))
        assertEquals("ANDROID", android.path("target").path("platform").asText())
        assertEquals("DESKTOP_LINUX", linux.path("target").path("platform").asText())
        assertEquals(android.path("files").single().path("path").asText(), linux.path("files").single().path("path").asText())
    }

    @Test
    fun `same coordinate content update changes file integrity and republishes one package`() {
        val project = fixture("same-coordinate-update", sourceManifest())
        run(project, "packageAndroidArm64GlPlugin")
        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        val first = manifest(archive)
        val firstHash = first.path("files").single().path("sha256").asText()

        Files.writeString(project.resolve("source-code.txt"), "compiled-code-version-two")
        val updated = run(project, "packageAndroidArm64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, updated.task(":produceCode")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, updated.task(":packageAndroidArm64GlPlugin")?.outcome)
        val second = manifest(archive)
        assertEquals(first.path("plugin"), second.path("plugin"))
        assertEquals(first.path("target"), second.path("target"))
        assertNotEquals(firstHash, second.path("files").single().path("sha256").asText())
        assertFalse(second.has("semanticContentRoot"))
        assertFalse(second.has("exactPackageObject"))
    }

    @Test
    fun `prebuilt and data only provider artifacts need no prepared directory`() {
        val source = sourceManifest().replace("\"resources\":[]", "\"resources\":[{\"id\":\"profile\",\"mediaType\":\"application/json\"}]")
        val project = fixture("data-only", source, targetBlock("universal", "UNIVERSAL", "UNIVERSAL", null,
            "register(\"profileData\") { moduleId.set(\"main\"); role.set(\"DATA\"); resourceId.set(\"profile\"); from(tasks.named(\"produceData\")) }"))
        val result = run(project, "packageUniversalGlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":produceData")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/universal/fixture.glplugin.zip")
        val manifest = manifest(archive)
        assertEquals("data/main/profile/profile.json", manifest.path("main").path("resources").single().path("path").asText())
        assertPayloadHashes(archive, manifest)
        assertFalse(Files.exists(project.resolve("packageDirectory")))
    }

    @Test
    fun `direct prebuilt regular file uses target staging and final archive`() {
        val source = sourceManifest().replace("\"resources\":[]", "\"resources\":[{\"id\":\"profile\",\"mediaType\":\"application/json\"}]")
        val binding = "register(\"prebuiltProfile\") { moduleId.set(\"main\"); role.set(\"DATA\"); resourceId.set(\"profile\"); from(layout.projectDirectory.file(\"prebuilt/profile.json\")) }"
        val project = fixture("direct-prebuilt", source, targetBlock("androidArm64", "ANDROID", "ARM64", 31, binding))
        Files.createDirectories(project.resolve("prebuilt"))
        Files.writeString(project.resolve("prebuilt/profile.json"), "prebuilt-profile-bytes")

        val result = run(project, "packageAndroidArm64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageAndroidArm64GlPlugin")?.outcome)
        assertEquals(null, result.task(":produceData")?.outcome)
        assertEquals(null, result.task(":produceCode")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        val manifest = manifest(archive)
        assertEquals("data/main/profile/profile.json", manifest.path("main").path("resources").single().path("path").asText())
        ZipFile(archive.toFile()).use { zip ->
            assertEquals("prebuilt-profile-bytes", zip.getInputStream(zip.getEntry("data/main/profile/profile.json")).readBytes().decodeToString())
        }
        assertTrue(Files.isDirectory(project.resolve("build/intermediates/glplugin/androidArm64/staging")))
        assertPayloadHashes(archive, manifest)
    }

    @Test
    fun `directory resource provider produces one declared tree with constrained children`() {
        val source = sourceManifest().replace(
            "\"resources\":[]",
            "\"resources\":[{\"id\":\"tree\",\"mediaType\":\"application/octet-stream\"}]",
        )
        val binding = "register(\"tree\") { moduleId.set(\"main\"); role.set(\"RESOURCE\"); " +
            "resourceId.set(\"tree\"); from(layout.projectDirectory.dir(\"prebuilt/tree\")) }"
        val project = fixture(
            "directory-resource",
            source,
            targetBlock("androidArm64", "ANDROID", "ARM64", 31, binding),
        )
        Files.createDirectories(project.resolve("prebuilt/tree/nested"))
        Files.writeString(project.resolve("prebuilt/tree/root.txt"), "root")
        Files.writeString(project.resolve("prebuilt/tree/nested/child.txt"), "child")

        val result = run(project, "packageAndroidArm64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageAndroidArm64GlPlugin")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        val manifest = manifest(archive)
        assertEquals("resources/main/tree", manifest.path("main").path("resources").single().path("path").asText())
        val declaration = manifest.path("files").single()
        assertEquals("resources/main/tree", declaration.path("path").asText())
        assertEquals("directory", declaration.path("kind").asText())
        assertFalse(declaration.has("sha256"))
        ZipFile(archive.toFile()).use { zip ->
            assertEquals("root", zip.getInputStream(zip.getEntry("resources/main/tree/root.txt")).readBytes().decodeToString())
            assertEquals("child", zip.getInputStream(zip.getEntry("resources/main/tree/nested/child.txt")).readBytes().decodeToString())
        }
    }

    @Test
    fun `native output facts are derived from current provider bytes and target`() {
        val project = fixture("native", sourceManifest(), targetBlock("nativeArm64", "ANDROID", "ARM64", 31,
            "register(\"privateNative\") { moduleId.set(\"main\"); role.set(\"NATIVE\"); logicalName.set(\"fixture_native\"); from(tasks.named(\"buildNativeFixture\")) }"))
        val result = run(project, "packageNativeArm64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":buildNativeFixture")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/nativeArm64/fixture.glplugin.zip")
        val library = manifest(archive).path("main").path("nativeLibraries").single()
        assertEquals("fixture_native", library.path("logicalName").asText())
        assertEquals("ANDROID", library.path("platform").asText())
        assertEquals("ARM64", library.path("architecture").asText())
        assertEquals(64, library.path("elfClass").asInt())
        assertEquals(183, library.path("elfMachine").asInt())
        assertPayloadHashes(archive, manifest(archive))
    }

    @Test
    fun `failed producer blocks outgoing consumer after a successful package`() {
        val project = fixture("producer-failure", sourceManifest(), includeConsumer = true)
        run(project, ":consumer:consumeAndroidArm64")
        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        assertTrue(Files.isRegularFile(archive))
        val readEvidence = project.resolve("consumer/build/read-evidence.txt")
        assertTrue(Files.isRegularFile(readEvidence))
        assertTrue(Files.readString(readEvidence).contains("modules/main/code/main.jar"))
        Files.deleteIfExists(readEvidence)
        Files.writeString(project.resolve("fail-producer"), "yes")
        val failure = runAndFail(project, ":consumer:consumeAndroidArm64")
        assertTrue(failure.output.contains("Task :produceCode FAILED"))
        assertTrue(failure.output.contains("produceCode"), failure.output)
        assertTrue(Files.isRegularFile(archive))
        assertFalse(Files.exists(readEvidence), failure.output)
    }

    @Test
    fun `operation facts flow from a selected provider output without changing source manifest`() {
        val operationBinding = "operationOutputs.from(tasks.named(\"produceOperations\"))"
        val project = fixture("operations", sourceManifest(), targetBlock("androidArm64", "ANDROID", "ARM64", 31, operationBinding))
        val result = run(project, "packageAndroidArm64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":produceOperations")?.outcome)
        assertTrue(manifest(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip"))
            .path("main").path("extensions").single().path("point").asText() == "lsprivilege.operationSurface")
        assertFalse(Files.readString(project.resolve("manifest-source.conf")).contains("lsprivilege.operationSurface"))
    }

    @Test
    fun `clean Kotlin KSP and jar providers feed a target package`() {
        val project = kspFixture("real-ksp")
        val result = run(project, "packageAndroidArm64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":operationProcessor:jar")?.outcome, result.output)
        assertEquals(TaskOutcome.SUCCESS, result.task(":pluginApi:jar")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":kspKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":jar")?.outcome)
        val manifest = manifest(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip"))
        assertFalse(manifest.path("main").has("services"))
        assertEquals("lsprivilege.operationSurface", manifest.path("main").path("extensions").single().path("point").asText())
        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        ZipFile(archive.toFile()).use { zip ->
            assertTrue(zip.getEntry("META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json") != null)
        }
        assertAndroidCodeRoot(archive, "modules/main/code/fixture.jar")
        ZipFile(archive.toFile()).use { zip ->
            val codeFile = temporaryDirectory.resolve("real-ksp-dexed-code.jar")
            Files.write(codeFile, zip.getInputStream(zip.getEntry("modules/main/code/fixture.jar")).readBytes())
            ZipFile(codeFile.toFile()).use { code ->
                assertTrue(code.getEntry("META-INF/lsprivilege/operations/dev.fixture_main_ops.json") != null)
                assertTrue(code.getEntry("META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json") != null)
                assertManagedOperationResources(code, android = true)
            }
        }
        assertPayloadHashes(archive, manifest)
    }

    @Test
    fun `KSP package verification stores and reuses configuration cache`() {
        val project = kspFixture("ksp-configuration-cache")

        val first = run(project, "verifyAndroidArm64GlPluginPackage", "--configuration-cache")
        assertEquals(TaskOutcome.SUCCESS, first.task(":kspKotlin")?.outcome, first.output)
        assertEquals(TaskOutcome.SUCCESS, first.task(":packageAndroidArm64GlPlugin")?.outcome, first.output)
        assertEquals(TaskOutcome.SUCCESS, first.task(":verifyAndroidArm64GlPluginPackage")?.outcome, first.output)
        assertTrue(first.output.contains("Configuration cache entry stored."), first.output)

        val second = run(project, "verifyAndroidArm64GlPluginPackage", "--configuration-cache")
        assertTrue(second.output.contains("Reusing configuration cache."), second.output)
        assertTrue(
            second.task(":packageAndroidArm64GlPlugin")?.outcome in
                setOf(TaskOutcome.UP_TO_DATE, TaskOutcome.FROM_CACHE),
            second.output,
        )
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":verifyAndroidArm64GlPluginPackage")?.outcome, second.output)
    }

    @Test
    fun `desktop code root remains a JVM class jar`() {
        val project = kspFixture(
            name = "jvm-code-root",
            targetName = "jvmX64",
            targetPlatform = "DESKTOP_LINUX",
            targetArchitecture = "X86_64",
            minPlatform = null,
        )
        val result = run(project, "packageJvmX64GlPlugin")
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageJvmX64GlPlugin")?.outcome, result.output)
        val archive = project.resolve("build/outputs/glplugin/jvmX64/fixture.glplugin.zip")
        val manifest = manifest(archive)
        val codePath = manifest.path("main").path("codeRoots").single().asText()
        ZipFile(archive.toFile()).use { zip ->
            val codeFile = temporaryDirectory.resolve("jvm-code-root.jar")
            Files.write(codeFile, zip.getInputStream(zip.getEntry(codePath)).readBytes())
            ZipFile(codeFile.toFile()).use { code ->
                assertTrue(code.getEntry("classes.dex") == null)
                assertTrue(code.getEntry("fixture/OpsImpl.class") != null)
                assertManagedOperationResources(code, android = false)
            }
        }
        assertPayloadHashes(archive, manifest)
    }

    @Test
    fun `multi-module producer must select its operation module explicitly`() {
        val project = kspFixture("multi-module-ksp", multiModule = true)
        val result = runAndFail(project, "packageAndroidArm64GlPlugin")
        assertTrue(result.output.contains("source manifest declares 2 modules; set lsprivilegePluginPackage.operationModuleId"), result.output)
    }

    @Test
    fun `clean mixed providers resolve through outgoing consumer and read verified archive`() {
        val project = kspFixture("mixed-outgoing-consumer", completeConsumer = true)
        val result = run(project, ":consumer:consumeAndroidArm64")
        listOf(":operationProcessor:jar", ":pluginApi:jar", ":kspKotlin", ":jar", ":buildNativeFixture", ":produceResource", ":produceData")
            .forEach { task -> assertEquals(TaskOutcome.SUCCESS, result.task(task)?.outcome, result.output) }
        assertEquals(TaskOutcome.SUCCESS, result.task(":packageAndroidArm64GlPlugin")?.outcome)

        val archive = project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")
        val manifest = manifest(archive)
        assertFalse(manifest.path("main").has("services"))
        assertEquals("fixture_private", manifest.path("main").path("nativeLibraries").single().path("logicalName").asText())
        assertEquals("resources/main/asset/asset.bin", manifest.path("main").path("resources").first().path("path").asText())
        assertEquals("data/main/profile/profile.json", manifest.path("main").path("resources").last().path("path").asText())
        ZipFile(archive.toFile()).use { zip ->
            assertEquals("resource-provider-bytes", zip.getInputStream(zip.getEntry("resources/main/asset/asset.bin")).readBytes().decodeToString())
            assertEquals("data-provider-bytes", zip.getInputStream(zip.getEntry("data/main/profile/profile.json")).readBytes().decodeToString())
            assertEquals(fakeArm64Elf().toList(), zip.getInputStream(zip.getEntry("native/fixture_private/libfixture.so")).readBytes().toList())
            assertTrue(zip.getInputStream(zip.getEntry("modules/main/code/fixture.jar")).readBytes().take(2) == listOf(0x50.toByte(), 0x4b.toByte()))
            assertTrue(zip.getEntry("META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json") != null)
        }
        val evidence = Files.readString(project.resolve("consumer/build/read-evidence.txt"))
        assertTrue(evidence.contains("resources/main/asset/asset.bin"))
        assertTrue(evidence.contains("data/main/profile/profile.json"))
        assertTrue(evidence.contains("native/fixture_private/libfixture.so"))
        assertPayloadHashes(archive, manifest)
    }

    @Test
    fun `source authoring manifest rejects target and physical fields`() {
        val project = fixture("source-leak", sourceManifest().replace("\"hostApi\"", "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\"},\"hostApi\""))
        val failure = runAndFail(project, "packageAndroidArm64GlPlugin")
        assertTrue(failure.output.contains("source manifest"), failure.output)
        assertFalse(Files.exists(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")))
    }

    @Test
    fun `duplicate main and content module ids fail before publishing package`() {
        val duplicateModule = contentModule("main")
        val duplicate = sourceManifest().replace("\"content\":[]", "\"content\":[$duplicateModule]")
        val project = fixture("duplicate-main-content", duplicate)
        val failure = runAndFail(project, "packageAndroidArm64GlPlugin")
        assertTrue(failure.output.contains("globally unique"), failure.output)
        assertFalse(Files.exists(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")))
    }

    @Test
    fun `duplicate content module ids fail before publishing package`() {
        val duplicateContent = "[${contentModule("shared")},${contentModule("shared")}]"
        val duplicate = sourceManifest().replace("\"content\":[]", "\"content\":$duplicateContent")
        val project = fixture("duplicate-content-content", duplicate)
        val failure = runAndFail(project, "packageAndroidArm64GlPlugin")
        assertTrue(failure.output.contains("globally unique"), failure.output)
        assertFalse(Files.exists(project.resolve("build/outputs/glplugin/androidArm64/fixture.glplugin.zip")))
    }

    private fun fixture(
        name: String,
        source: String,
        target: String = targetBlock("androidArm64", "ANDROID", "ARM64", 31),
        includeConsumer: Boolean = false,
    ): Path {
        val project = temporaryDirectory.resolve(name)
        Files.createDirectories(project)
        val schema = Path.of(requireNotNull(System.getProperty("lsprivilege.repository.root")))
            .resolve("tools/engineering/openspec/changes/plugin-sdk-exact-design/schemas/plugin-package.schema.json")
        Files.writeString(project.resolve("settings.gradle.kts"), "rootProject.name = \"fixture\"\n${if (includeConsumer) "include(\":consumer\")" else ""}")
        Files.writeString(project.resolve("manifest-source.conf"), source)
        Files.writeString(project.resolve("source-code.txt"), "compiled-code")
        writeSdkLocalProperties(project)
        writeCodeClassInput(project)
        Files.writeString(project.resolve("fail-producer"), "")
        if (target.contains("role.set(\"NATIVE\")")) {
            Files.createDirectories(project.resolve("native"))
            Files.write(project.resolve("native/fake-elf.so"), fakeArm64Elf())
            Files.writeString(project.resolve("native/CMakeLists.txt"), """
                cmake_minimum_required(VERSION 3.20)
                project(provider_fixture NONE)
                add_custom_command(
                    OUTPUT "${'$'}{CMAKE_BINARY_DIR}/libfixture.so"
                    COMMAND "${'$'}{CMAKE_COMMAND}" -E copy "${'$'}{CMAKE_SOURCE_DIR}/fake-elf.so" "${'$'}{CMAKE_BINARY_DIR}/libfixture.so"
                    DEPENDS "${'$'}{CMAKE_SOURCE_DIR}/fake-elf.so"
                    VERBATIM
                )
                add_custom_target(native_fixture ALL DEPENDS "${'$'}{CMAKE_BINARY_DIR}/libfixture.so")
            """.trimIndent())
        }
        Files.writeString(project.resolve("build.gradle.kts"), buildScript(schema, target))
        if (includeConsumer) {
            Files.createDirectories(project.resolve("consumer"))
            Files.writeString(project.resolve("consumer/build.gradle.kts"), """
                plugins { base }
                val pluginArtifact = configurations.create("pluginArtifact") {
                    isCanBeResolved = true
                    isCanBeConsumed = false
                }
                dependencies.add(pluginArtifact.name, dependencies.project(mapOf("path" to ":", "configuration" to "glPluginElementsAndroidArm64")))
                tasks.register("consumeAndroidArm64") {
                    inputs.files(pluginArtifact)
                    doLast {
                        val archive = pluginArtifact.singleFile
                        java.util.zip.ZipFile(archive).use { zip ->
                            val manifest = zip.getInputStream(zip.getEntry("plugin.conf")).bufferedReader().readText()
                            check(manifest.contains("modules/main/code/main.jar"))
                            val payload = zip.getInputStream(zip.getEntry("modules/main/code/main.jar")).readBytes()
                            java.io.File.createTempFile("code-root-", ".jar").let { codeFile ->
                                codeFile.writeBytes(payload)
                                java.util.zip.ZipFile(codeFile).use { code ->
                                    check(code.getEntry("classes.dex") != null)
                                    check(code.getInputStream(code.getEntry("META-INF/fixture-code.txt")).bufferedReader().readText() == "compiled-code")
                                }
                                codeFile.delete()
                            }
                            layout.buildDirectory.file("read-evidence.txt").get().asFile.apply {
                                parentFile.mkdirs()
                                writeText("${'$'}{archive.name}:modules/main/code/main.jar:${'$'}{payload.size}")
                            }
                        }
                    }
                }
            """.trimIndent())
        }
        return project
    }

    private fun writeSdkLocalProperties(project: Path) {
        val repositoryRoot = Path.of(requireNotNull(System.getProperty("lsprivilege.repository.root")))
        val localProperties = repositoryRoot.resolve("local.properties")
        if (!Files.isRegularFile(localProperties)) return
        val properties = java.util.Properties().apply { Files.newInputStream(localProperties).use(::load) }
        properties.getProperty("sdk.dir")?.let { sdk ->
            Files.writeString(project.resolve("local.properties"), "sdk.dir=$sdk\n")
        }
    }

    private fun writeCodeClassInput(project: Path) {
        val classEntry = PackageGlPluginTask::class.java.name.replace('.', '/') + ".class"
        val classBytes = requireNotNull(PackageGlPluginTask::class.java.classLoader.getResourceAsStream(classEntry))
            .use { it.readBytes() }
        val classFile = project.resolve("code-input").resolve(classEntry)
        Files.createDirectories(classFile.parent)
        Files.write(classFile, classBytes)
    }

    /** Checks KSP resources after packaging; this does not assert product Service-Component generation. */
    private fun assertManagedOperationResources(code: ZipFile, android: Boolean) {
        val indices = code.entries().asSequence().filter {
            it.name.startsWith("META-INF/lsprivilege/managed-operations/") && it.name.endsWith(".json")
        }.toList()
        assertEquals(1, indices.size)
        val index = HoconManifestCodec.parseObject(
            code.getInputStream(indices.single()).bufferedReader().readText(), "packaged managed operation index",
        )
        assertEquals(1, index.path("schemaVersion").asInt())
        assertEquals("main", index.path("moduleId").asText())
        assertEquals("ops", index.path("contractId").asText())
        assertTrue(index.path("shape").asText().isNotBlank())
        val holder = index.path("holderClass").asText()
        val contribution = index.path("contributionClass").asText()
        assertTrue(holder.startsWith("fixture.") && holder.endsWith("ManagedOperationHolder"))
        assertTrue(contribution.startsWith("fixture.") && contribution.endsWith("GeneratedContribution"))
        val component = index.path("componentResource").asText()
        assertTrue(component.startsWith("OSGI-INF/lsprivilege/") && component.endsWith(".xml"))
        val xmlEntry = requireNotNull(code.getEntry(component)) { "missing packaged DS resource $component" }
        val xml = code.getInputStream(xmlEntry).bufferedReader().readText()
        assertTrue(xml.contains("factory=\"$holder\""))
        assertTrue(xml.contains("<implementation class=\"$holder\""))
        assertTrue(xml.contains("bind=\"bindConstructionContext\""))
        assertTrue(xml.contains("org.lsposed.lsprivilege.plugin.api.internal.ManagedOperationInstance"))
        listOf(holder, contribution).forEach { className ->
            if (android) {
                val descriptor = "L" + className.replace('.', '/') + ";"
                val dexContainsClass = code.entries().asSequence().filter { it.name.matches(Regex("classes[0-9]*\\.dex")) }
                    .any { entry -> code.getInputStream(entry).use { input ->
                        input.readBytes().toString(Charsets.ISO_8859_1).contains(descriptor)
                    } }
                assertTrue(dexContainsClass, "missing generated class in final DEX: $className")
            } else {
                assertTrue(code.getEntry(className.replace('.', '/') + ".class") != null)
            }
        }
    }

    private fun assertAndroidCodeRoot(archive: Path, codePath: String) {
        ZipFile(archive.toFile()).use { packageZip ->
            val codeFile = temporaryDirectory.resolve("${archive.fileName}-$codePath")
            Files.createDirectories(codeFile.parent)
            Files.write(codeFile, packageZip.getInputStream(packageZip.getEntry(codePath)).readBytes())
            ZipFile(codeFile.toFile()).use { code ->
                assertTrue(code.getEntry("classes.dex") != null)
                assertTrue(code.entries().asSequence().none { it.name.endsWith(".class") })
                assertTrue(code.getEntry("META-INF/MANIFEST.MF") == null)
            }
        }
    }

    private fun kspFixture(
        name: String,
        multiModule: Boolean = false,
        completeConsumer: Boolean = false,
        targetName: String = "androidArm64",
        targetPlatform: String = "ANDROID",
        targetArchitecture: String = "ARM64",
        minPlatform: Int? = 31,
    ): Path {
        val project = temporaryDirectory.resolve(name)
        val repo = Path.of(requireNotNull(System.getProperty("lsprivilege.repository.root")))
        Files.createDirectories(project.resolve("operationProcessor"))
        Files.createDirectories(project.resolve("pluginApi"))
        Files.createDirectories(project.resolve("src/main/kotlin/fixture"))
        writeSdkLocalProperties(project)
        Files.writeString(project.resolve("settings.gradle.kts"), """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            dependencyResolutionManagement { repositories { google(); mavenCentral() } }
            rootProject.name = "fixture"
            include(":operationProcessor", ":pluginApi"${if (completeConsumer) ", \":consumer\"" else ""})
        """.trimIndent())
        Files.writeString(project.resolve("operationProcessor/build.gradle.kts"), """
            plugins {
                `java-library`
                id("org.jetbrains.kotlin.jvm")
            }
            dependencies {
                compileOnly("com.google.devtools.ksp:symbol-processing-api:2.3.14")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
            }
            kotlin { jvmToolchain(21) }
            sourceSets.main {
                kotlin.srcDir("${repo.resolve("plugin-devel/operation-ksp/src/main/kotlin")}")
                resources.srcDir("${repo.resolve("plugin-devel/operation-ksp/src/main/resources")}")
            }
        """.trimIndent())
        Files.writeString(project.resolve("pluginApi/build.gradle.kts"), """
            buildscript {
                repositories { mavenCentral() }
                dependencies { classpath("org.jetbrains.kotlin:kotlin-serialization:2.5.0") }
            }
            plugins { id("org.jetbrains.kotlin.jvm") }
            apply(plugin = "org.jetbrains.kotlin.plugin.serialization")
            dependencies {
                implementation("org.apache.logging.log4j:log4j-api:2.26.1")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
                api("androidx.datastore:datastore-preferences-core:1.3.0")
            }
            sourceSets.main {
                kotlin.srcDir("${repo.resolve("plugin-devel/api/src/main/kotlin")}")
            }
        """.trimIndent())
        val manifestWithOperations = if (multiModule) {
            sourceManifest().replace(
                "\"content\":[]",
                "\"content\":[{\"id\":\"content\",\"loading\":\"REQUIRED\",\"dependencies\":[],\"extensionPoints\":[],\"extensions\":[],\"resources\":[],\"i18n\":[]} ]",
            )
        } else sourceManifest()
        val manifestSource = if (completeConsumer) {
            manifestWithOperations.replace("\"resources\":[]", "\"resources\":[{\"id\":\"asset\",\"mediaType\":\"application/octet-stream\"},{\"id\":\"profile\",\"mediaType\":\"application/json\"}]")
        } else manifestWithOperations
        Files.writeString(project.resolve("manifest-source.conf"), manifestSource)
        if (completeConsumer) {
            Files.createDirectories(project.resolve("native"))
            Files.write(project.resolve("native/fake-elf.so"), fakeArm64Elf())
            Files.writeString(project.resolve("native/CMakeLists.txt"), """
                cmake_minimum_required(VERSION 3.20)
                project(mixed_provider_fixture NONE)
                add_custom_command(
                    OUTPUT "${'$'}{CMAKE_BINARY_DIR}/libfixture.so"
                    COMMAND "${'$'}{CMAKE_COMMAND}" -E copy "${'$'}{CMAKE_SOURCE_DIR}/fake-elf.so" "${'$'}{CMAKE_BINARY_DIR}/libfixture.so"
                    DEPENDS "${'$'}{CMAKE_SOURCE_DIR}/fake-elf.so"
                    VERBATIM
                )
                add_custom_target(native_fixture ALL DEPENDS "${'$'}{CMAKE_BINARY_DIR}/libfixture.so")
            """.trimIndent())
        }
        if (!multiModule) {
            Files.writeString(project.resolve("src/main/kotlin/fixture/Ops.kt"), """
                package fixture
                import org.lsposed.lsprivilege.plugin.api.*
                @Operation(id = "ops", displayNameKey = "ops.title")
                interface Ops {
                    @Operation(displayNameKey = "ops.run", domains = [ExecutionDomain.APP_UID])
                    suspend fun run(request: String): OperationOutcome<String>
                }
                @Contribution class OpsImpl : Ops {
                    override suspend fun run(request: String) = OperationOutcome.Completed(request, ExternalEffectState.NONE)
                }
            """.trimIndent())
        }
        if (multiModule) {
            Files.writeString(project.resolve("src/main/kotlin/fixture/MainOps.kt"), """
                package fixture
                import org.lsposed.lsprivilege.plugin.api.*
                @Operation(id = "mainOps", displayNameKey = "main.ops.title")
                interface MainOps {
                    @Operation(displayNameKey = "main.ops.run", domains = [ExecutionDomain.APP_UID])
                    suspend fun run(request: String): OperationOutcome<String>
                }
                @Contribution class MainOpsImpl : MainOps {
                    override suspend fun run(request: String) = OperationOutcome.Completed(request, ExternalEffectState.NONE)
                }
            """.trimIndent())
            Files.writeString(project.resolve("src/main/kotlin/fixture/ContentOps.kt"), """
                package fixture
                import org.lsposed.lsprivilege.plugin.api.*
                @Operation(id = "contentOps", displayNameKey = "content.ops.title")
                interface ContentOps {
                    @Operation(displayNameKey = "content.ops.run", domains = [ExecutionDomain.APP_UID])
                    suspend fun run(request: String): OperationOutcome<String>
                }
                @Contribution class ContentOpsImpl : ContentOps {
                    override suspend fun run(request: String) = OperationOutcome.Completed(request, ExternalEffectState.NONE)
                }
            """.trimIndent())
        }
        val schema = repo.resolve("tools/engineering/openspec/changes/plugin-sdk-exact-design/schemas/plugin-package.schema.json")
        val mixedArtifactBindings = if (completeConsumer) """
            register("privateNative") {
                moduleId.set("main")
                role.set("NATIVE")
                logicalName.set("fixture_private")
                from(tasks.named("buildNativeFixture"))
            }
            register("resource") {
                moduleId.set("main")
                role.set("RESOURCE")
                resourceId.set("asset")
                from(tasks.named("produceResource"))
            }
            register("data") {
                moduleId.set("main")
                role.set("DATA")
                resourceId.set("profile")
                from(tasks.named("produceData"))
            }
        """.trimIndent() else ""
        Files.writeString(project.resolve("build.gradle.kts"), """
            plugins {
                id("org.lsposed.lsprivilege.plugin-package")
            }
            apply(plugin = "org.jetbrains.kotlin.jvm")
            dependencies.add("implementation", project(":pluginApi"))
            dependencies.add("implementation", "org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
            dependencies.add("lsprivilegeOperationProcessor", project(":operationProcessor"))
            val nativeBuildDirectory = layout.buildDirectory.dir("native-cmake")
            val configureNative = tasks.register("configureNative", Exec::class.java) {
                commandLine("cmake", "-S", file("native").absolutePath, "-B", nativeBuildDirectory.get().asFile.absolutePath)
                outputs.file(nativeBuildDirectory.map { it.file("CMakeCache.txt") })
            }
            val nativeOutput = nativeBuildDirectory.map { it.file("libfixture.so") }
            tasks.register("buildNativeFixture", Exec::class.java) {
                dependsOn(configureNative)
                commandLine("cmake", "--build", nativeBuildDirectory.get().asFile.absolutePath)
                outputs.file(nativeOutput)
            }
            val resourceOutput = layout.buildDirectory.file("producers/asset.bin")
            tasks.register("produceResource") {
                outputs.file(resourceOutput)
                doLast { resourceOutput.get().asFile.apply { parentFile.mkdirs(); writeBytes("resource-provider-bytes".toByteArray()) } }
            }
            val dataOutput = layout.buildDirectory.file("producers/profile.json")
            tasks.register("produceData") {
                outputs.file(dataOutput)
                doLast { dataOutput.get().asFile.apply { parentFile.mkdirs(); writeBytes("data-provider-bytes".toByteArray()) } }
            }
            lsprivilegePluginPackage {
                sourceManifest.set(layout.projectDirectory.file("manifest-source.conf"))
                schemaFile.set(file("$schema"))
                targets {
                    register("$targetName") {
                        platform.set("$targetPlatform")
                        architecture.set("$targetArchitecture")
                        ${minPlatform?.let { "minPlatform.set($it)" } ?: ""}
                        operationOutputs.from(tasks.matching { it.name == "kspKotlin" })
                        artifacts {
                            register("mainCode") {
                                moduleId.set("main")
                                role.set("CODE")
                                from(tasks.named("jar"))
                            }
                            ${mixedArtifactBindings}
                            ${if (multiModule) "register(\"contentCode\") { moduleId.set(\"content\"); role.set(\"CODE\"); from(tasks.named(\"jar\")) }" else ""}
                        }
                    }
                }
            }
        """.trimIndent())
        if (completeConsumer) {
            Files.createDirectories(project.resolve("consumer"))
            Files.writeString(project.resolve("consumer/build.gradle.kts"), """
                plugins { base }
                val pluginArtifact = configurations.create("pluginArtifact") {
                    isCanBeResolved = true
                    isCanBeConsumed = false
                }
                dependencies.add(pluginArtifact.name, dependencies.project(mapOf("path" to ":", "configuration" to "glPluginElementsAndroidArm64")))
                tasks.register("consumeAndroidArm64") {
                    inputs.files(pluginArtifact)
                    doLast {
                        val archive = pluginArtifact.singleFile
                        java.util.zip.ZipFile(archive).use { zip ->
                            val manifest = zip.getInputStream(zip.getEntry("plugin.conf")).bufferedReader().readText()
                            check(manifest.contains("fixture_private"))
                            check(manifest.contains("fixture.Ops"))
                            check(zip.getInputStream(zip.getEntry("modules/main/code/fixture.jar")).readBytes().take(2) == listOf(0x50.toByte(), 0x4b.toByte()))
                            check(zip.getInputStream(zip.getEntry("native/fixture_private/libfixture.so")).readBytes()[0] == 0x7f.toByte())
                            check(zip.getInputStream(zip.getEntry("resources/main/asset/asset.bin")).readBytes().decodeToString() == "resource-provider-bytes")
                            check(zip.getInputStream(zip.getEntry("data/main/profile/profile.json")).readBytes().decodeToString() == "data-provider-bytes")
                            check(zip.getEntry("META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json") != null)
                            layout.buildDirectory.file("read-evidence.txt").get().asFile.apply {
                                parentFile.mkdirs()
                                writeText("${'$'}{archive.name}:modules/main/code/fixture.jar:native/fixture_private/libfixture.so:resources/main/asset/asset.bin:data/main/profile/profile.json:META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json")
                            }
                        }
                    }
                }
            """.trimIndent())
        }
        return project
    }

    private fun buildScript(schema: Path, target: String): String {
        val generatedOpsStem = "OpsOperation_${stableSuffix("ops")}"
        return """
        plugins { id("org.lsposed.lsprivilege.plugin-package") }
        val produceCode = tasks.register<Zip>("produceCode") {
            from(layout.projectDirectory.dir("code-input"))
            from(layout.projectDirectory.file("source-code.txt")) {
                into("META-INF")
                rename { "fixture-code.txt" }
            }
            archiveFileName.set("main.jar")
            destinationDirectory.set(layout.buildDirectory.dir("producers"))
            inputs.file(layout.projectDirectory.file("fail-producer"))
            doFirst { if (file("fail-producer").readText() == "yes") throw GradleException("deliberate producer failure") }
        }
        val dataOutput = layout.buildDirectory.file("producers/profile.json")
        val produceData = tasks.register("produceData") {
            outputs.file(dataOutput)
            doLast { dataOutput.get().asFile.apply { parentFile.mkdirs(); writeText("{}") } }
        }
        val nativeBuildDirectory = layout.buildDirectory.dir("native-cmake")
        val configureNative = tasks.register("configureNative", Exec::class.java) {
            commandLine("cmake", "-S", file("native").absolutePath, "-B", nativeBuildDirectory.get().asFile.absolutePath)
            outputs.file(nativeBuildDirectory.map { it.file("CMakeCache.txt") })
        }
        val nativeOutput = nativeBuildDirectory.map { it.file("libfixture.so") }
        tasks.register("buildNativeFixture", Exec::class.java) {
            dependsOn(configureNative)
            commandLine("cmake", "--build", nativeBuildDirectory.get().asFile.absolutePath)
            outputs.file(nativeOutput)
        }
        val operationsDirectory = layout.buildDirectory.dir("producers")
        val fragmentOutput = operationsDirectory.map { it.file("META-INF/lsprivilege/operations/dev.fixture_main_ops.json") }
        val descriptorOutput = operationsDirectory.map { it.file("META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json") }
        val produceOperations = tasks.register("produceOperations") {
            outputs.dir(operationsDirectory)
            doLast {
                fragmentOutput.get().asFile.apply { parentFile.mkdirs(); writeText("{\"moduleId\":\"main\",\"point\":\"lsprivilege.operationSurface\",\"id\":\"ops\",\"properties\":{\"contractId\":\"ops\",\"contributionClass\":\"fixture.${generatedOpsStem}GeneratedContribution\",\"dispatcherClass\":\"fixture.${generatedOpsStem}Dispatcher\",\"requestEncoderClass\":\"fixture.${generatedOpsStem}RequestEncoder\",\"descriptorResource\":\"META-INF/lsprivilege/operation-descriptors/dev.fixture_main_ops.json\"}}") }
                descriptorOutput.get().asFile.apply { parentFile.mkdirs(); writeText("{\"contractId\":\"ops\",\"shape\":\"ops-fixture-shape\",\"contributionClass\":\"fixture.${generatedOpsStem}GeneratedContribution\",\"displayNameKey\":\"ops.title\",\"operations\":[{\"dispatchKey\":\"fixture.run\",\"displayNameKey\":\"ops.title\",\"domains\":[\"APP_UID\"],\"requestType\":{\"kind\":\"BUILTIN\",\"builtin\":\"UNIT\",\"nullable\":false},\"successValueType\":{\"kind\":\"BUILTIN\",\"builtin\":\"UNIT\",\"nullable\":false}}]}") }
            }
        }
        lsprivilegePluginPackage {
            sourceManifest.set(layout.projectDirectory.file("manifest-source.conf"))
            schemaFile.set(file("${schema.toString().replace("\\", "\\\\")}"))
            targets { $target }
        }
    """.trimIndent()
    }

    private fun targetBlock(name: String, platform: String, architecture: String, min: Int?, body: String? = null): String =
        "register(\"$name\") { platform.set(\"$platform\"); architecture.set(\"$architecture\"); " +
            (min?.let { "minPlatform.set($it); " } ?: "") +
            "${if (body?.startsWith("operationOutputs.") == true) "$body; " else ""}artifacts { ${if (body?.startsWith("operationOutputs.") == true) "" else body ?: "register(\"classes\") { moduleId.set(\"main\"); role.set(\"CODE\"); from(tasks.named(\"produceCode\")) }"} } }"

    private fun sourceManifest(): String = """{"format":{"major":2,"minor":0},"plugin":{"groupId":"dev.fixture","pluginId":"dev.fixture","versionCode":1,"versionName":"Fixture"},"hostApi":{"major":2,"minMinor":0},"main":{"id":"main","loading":"REQUIRED","dependencies":[],"extensionPoints":[],"extensions":[],"resources":[],"i18n":[]},"content":[]}"""

    private fun stableSuffix(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

    private fun contentModule(id: String): String =
        """{"id":"$id","loading":"REQUIRED","dependencies":[],"extensionPoints":[],"extensions":[],"resources":[],"i18n":[]}"""

    private fun fakeArm64Elf(): ByteArray = ByteArray(20).apply {
        this[0] = 0x7f.toByte(); this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
        this[4] = 2; this[5] = 1; this[18] = 183.toByte()
    }

    private fun manifest(archive: Path) = ZipFile(archive.toFile()).use { zip ->
        HoconManifestCodec.parseObject(
            zip.getInputStream(zip.getEntry("plugin.conf")).bufferedReader().readText(),
            "produced plugin.conf",
        )
    }

    private fun assertPayloadHashes(archive: Path, manifest: com.fasterxml.jackson.databind.JsonNode) {
        ZipFile(archive.toFile()).use { zip ->
            val declarations = manifest.path("files").toList()
            val declaredPaths = declarations.map { it.path("path").asText() }
            val payloadEntries = zip.entries().asSequence().map { it.name }.filter { it != "plugin.conf" }.toList()
            assertEquals(declaredPaths.size, declaredPaths.toSet().size, "manifest files[] contains duplicate paths")
            assertEquals(declaredPaths.toSet(), payloadEntries.toSet(), "ZIP payload entry set must equal manifest files[] path set")
            assertEquals(payloadEntries.size, payloadEntries.toSet().size, "ZIP contains duplicate payload entries")
            declarations.forEach { declaration ->
                val entry = zip.getEntry(declaration.path("path").asText())
                assertTrue(entry != null)
                val bytes = zip.getInputStream(entry).readBytes()
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                assertEquals(declaration.path("sha256").asText(), hash)
            }
        }
    }

    private fun run(project: Path, vararg tasks: String) = GradleRunner.create()
        .withProjectDir(project.toFile()).withPluginClasspath()
        .withArguments(tasks.toList() + "--stacktrace")
        .build()

    private fun runAndFail(project: Path, vararg tasks: String) = GradleRunner.create()
        .withProjectDir(project.toFile()).withPluginClasspath()
        .withArguments(tasks.toList() + "--stacktrace")
        .buildAndFail()
}
