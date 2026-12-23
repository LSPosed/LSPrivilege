package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.jar.Manifest
import java.util.zip.ZipFile
import java.net.URI
import java.security.MessageDigest
import java.util.ServiceLoader
import aQute.bnd.header.Parameters
import aQute.bnd.osgi.repository.XMLResourceParser
import org.osgi.service.feature.FeatureService
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AndroidPluginBuildTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `convention preserves final semantics and publishes an explicitly marked concrete Operation class only`() {
        fixture()
        write("owner/bnd.bnd", "")
        Files.delete(directory.resolve("owner/src/main/resources/OSGI-INF/native.xml"))
        val source = """
            package example.scan.owner
            import org.lsposed.lsprivilege.plugin.api.Operation
            @Operation class ConcreteTask {
                fun value(): Int = Helper().value()
                suspend fun suspended(): Int = 2
            }
            class Helper { fun value(): Int = 1 }
        """
        assertFalse(Regex("\\bopen\\b|@Contribution").containsMatchIn(source))
        write("owner/src/main/kotlin/example/scan/owner/Owner.kt", source)
        run(":owner:androidPluginBundle")
        val jvm = directory.resolve("owner/build/libs/owner-1.0.0.jar").toFile()
        java.net.URLClassLoader(arrayOf(jvm.toURI().toURL()), javaClass.classLoader).use { loader ->
            val type = loader.loadClass("example.scan.owner.ConcreteTask")
            assertTrue(java.lang.reflect.Modifier.isFinal(type.modifiers))
            assertTrue(java.lang.reflect.Modifier.isFinal(type.getMethod("value").modifiers))
        }
        ZipFile(directory.resolve("owner/build/outputs/android-plugin/owner-1.0.0-android.jar").toFile()).use { jar ->
            assertNotNull(jar.getEntry("classes.dex"))
            val manifest = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
            val paths = manifest.mainAttributes.getValue("Service-Component").split(',').map(String::trim)
            assertEquals(listOf("OSGI-INF/lsprivilege/example.scan.owner.ConcreteTask.xml"), paths)
            val xml = jar.getInputStream(jar.getEntry(paths.single())).bufferedReader().use { it.readText() }
            assertTrue(xml.contains("example.scan.owner.ConcreteTask"))
            assertFalse(xml.contains("GeneratedContribution"))
        }
    }

    @Test
    fun `normal four project author build creates distinct bnd and Android bundles without legacy manifest`() {
        fixture()
        run("androidPluginDistribution")
        listOf("scan-api", "trailing", "todo", "owner").forEach { module ->
            ZipFile(directory.resolve("$module/build/libs/$module-1.0.0.jar").toFile()).use { jvm ->
                ZipFile(directory.resolve("$module/build/outputs/android-plugin/$module-1.0.0-android.jar").toFile()).use { android ->
                    val jvmManifest = jvm.getInputStream(jvm.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
                    val androidManifest = android.getInputStream(android.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
                    assertEquals(jvmManifest.mainAttributes, androidManifest.mainAttributes)
                    assertEquals("example.scan.$module", androidManifest.mainAttributes.getValue("Bundle-SymbolicName"))
                    assertEquals("1.0.0", androidManifest.mainAttributes.getValue("Bundle-Version"))
                    val requirements = Parameters(androidManifest.mainAttributes.getValue("Require-Capability"))
                    val platforms = requirements.filterKeys { it.trimEnd('~') == "org.lsposed.lsprivilege.android" }.values
                    assertTrue(platforms.any { it["filter:"] == "(sdk>=31)" })
                    if (module == "owner") {
                        assertEquals(2, platforms.size)
                        assertTrue(platforms.any { it["filter:"] == "(vendor=author)" })
                        assertTrue(requirements.filterKeys { it.trimEnd('~') == "osgi.ee" }.values.any { it["filter:"] == "(osgi.ee=AuthorEnvironment)" })
                        assertTrue(requirements.values.none { it["filter:"].orEmpty().contains("JavaSE") })
                    } else assertFalse(requirements.keys.any { it.trimEnd('~') == "osgi.ee" })
                    assertNotNull(android.getEntry("classes.dex"))
                    val dex = android.getInputStream(android.getEntry("classes.dex")).use { it.readNBytes(4) }
                    assertEquals("dex\n", dex.toString(Charsets.US_ASCII))
                    assertFalse(android.entries().asSequence().any { it.name.endsWith(".class") })
                    assertEquals("ordinary resource: $module\n", android.getInputStream(android.getEntry("fixture/$module.txt")).bufferedReader().use { it.readText() })
                    if (module == "scan-api") {
                        assertTrue(androidManifest.mainAttributes.getValue("Export-Package").contains("example.scan.api"))
                        assertTrue(androidManifest.mainAttributes.getValue("Service-Component").isNullOrBlank())
                        assertFalse(androidManifest.mainAttributes.getValue("Require-Capability").orEmpty().contains("osgi.component"))
                    } else {
                        assertTrue(androidManifest.mainAttributes.getValue("Import-Package").contains("example.scan.api"))
                        assertTrue(androidManifest.mainAttributes.getValue("Export-Package").isNullOrBlank())
                        val descriptors = androidManifest.mainAttributes.getValue("Service-Component").split(',')
                        assertEquals(if (module == "owner") 2 else 1, descriptors.size)
                        descriptors.forEach { assertNotNull(android.getEntry(it.trim())) }
                        assertTrue(androidManifest.mainAttributes.getValue("Require-Capability").contains("osgi.component"))
                        assertFalse(jvm.entries().asSequence().any { it.name.startsWith("example/scan/api/") })
                    }
                }
            }
            verifyDistribution(module)
        }
        Files.delete(directory.resolve("todo/src/main/kotlin/example/scan/todo/Todo.kt"))
        run(":todo:androidPluginDistribution")
        ZipFile(directory.resolve("todo/build/libs/todo-1.0.0.jar").toFile()).use { jar ->
            val manifest = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
            assertTrue(manifest.mainAttributes.getValue("Service-Component").isNullOrBlank())
            assertFalse(manifest.mainAttributes.getValue("Require-Capability").orEmpty().contains("osgi.component"))
            assertFalse(jar.entries().asSequence().any { it.name.endsWith("Todo.xml") })
        }
        verifyDistribution("todo")
        ZipFile(directory.resolve("todo/build/outputs/android-plugin/todo-1.0.0-android.zip").toFile()).use { zip ->
            val entry = requireNotNull(zip.getEntry("example/scan/todo/1.0.0/todo-1.0.0-android.jar"))
            java.util.zip.ZipInputStream(zip.getInputStream(entry)).use { bundle ->
                val names = mutableListOf<String>()
                while (true) {
                    val child = bundle.nextEntry ?: break
                    names += child.name
                    if (child.name == "fixture/todo.txt") assertEquals("ordinary resource: todo\n", bundle.readBytes().toString(Charsets.UTF_8))
                    if (child.name == "META-INF/MANIFEST.MF") {
                        val manifest = Manifest(bundle)
                        assertTrue(manifest.mainAttributes.getValue("Service-Component").isNullOrBlank())
                    }
                    bundle.closeEntry()
                }
                assertTrue("fixture/todo.txt" in names)
                assertFalse(names.any { it.matches(Regex("classes([0-9]+)?\\.dex")) || it.endsWith("Todo.xml") })
            }
        }
    }

    private fun verifyDistribution(module: String) {
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        val prefix = "example/scan/$module/1.0.0/"
        val bundlePath = "$prefix$module-1.0.0-android.jar"
        val featurePath = "$prefix$module-1.0.0-android.osgifeature"
        ZipFile(directory.resolve("$module/build/outputs/android-plugin/$module-1.0.0-android.zip").toFile()).use { zip ->
            val bundle = zip.getInputStream(requireNotNull(zip.getEntry(bundlePath))).use { it.readBytes() }
            val feature = zip.getInputStream(requireNotNull(zip.getEntry(featurePath))).bufferedReader().use { service.readFeature(it) }
            assertEquals(service.getID("example.scan", module, "1.0.0", "osgifeature", "android"), feature.id)
            assertEquals(service.getID("example.scan", module, "1.0.0", "jar", "android"), feature.bundles.single().id)
            val index = zip.getInputStream(requireNotNull(zip.getEntry("repository.xml"))).use { it.readBytes() }
            assertFalse(index.toString(Charsets.UTF_8).contains(directory.toString()))
            assertFalse(index.toString(Charsets.UTF_8).contains("file:"))
            val base = URI("https://fixture.invalid/release/")
            XMLResourceParser(index.inputStream(), "repository.xml", base.resolve("repository.xml")).use { parser ->
                val resources = requireNotNull(parser.parse())
                assertTrue(parser.isOk, parser.errors.joinToString())
                val content = resources.single().getCapabilities("osgi.content").single().attributes
                assertEquals(bundlePath, base.relativize(URI(content.getValue("url").toString())).toString())
                assertEquals(bundle.size.toLong(), content.getValue("size"))
                assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bundle),
                    java.util.HexFormat.of().parseHex(content.getValue("osgi.content").toString()))
            }
        }
    }

    internal fun fixture() {
        val repository = Path.of(requireNotNull(System.getProperty("lsprivilege.repository.root")))
        val kotlinVersion = org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion(
            org.gradle.api.logging.Logging.getLogger(AndroidPluginBuildTest::class.java),
        )
        val apiDirectory = repository.resolve("plugin-devel/api").toString()
            .replace("\\", "\\\\").replace("\"", "\\\"")
        val localSdk = repository.resolve("local.properties").takeIf(Files::isRegularFile)?.let { path ->
            Properties().apply { Files.newInputStream(path).use(::load) }.getProperty("sdk.dir")
        }
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: requireNotNull(localSdk) { "Android SDK needed for the real D8 author build" }
        write("local.properties", "sdk.dir=${sdk.replace("\\", "\\\\")}")
        write("gradle.properties", "org.gradle.jvmargs=-Xmx1024m -XX:MaxMetaspaceSize=1024m -Dfile.encoding=UTF-8")
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google() } }
            dependencyResolutionManagement { repositories { mavenCentral(); google() } }
            rootProject.name = "android-standard-author"
            includeBuild("processor-build")
            includeBuild("sdk-build") {
                dependencySubstitution {
                    substitute(module("org.lsposed.lsprivilege.test:sdk-api")).using(project(":sdk-api"))
                }
            }
            include("scan-api", "trailing", "todo", "owner")
        """)
        write("sdk-build/settings.gradle.kts", """
            pluginManagement {
                plugins {
                    id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                    id("org.jetbrains.kotlin.plugin.serialization") version "$kotlinVersion"
                }
                repositories { gradlePluginPortal(); mavenCentral(); google() }
            }
            dependencyResolutionManagement { repositories { mavenCentral(); google() } }
            rootProject.name = "fixture-sdk"
            include(":sdk-api")
            project(":sdk-api").projectDir = file("$apiDirectory")
        """)
        write("processor-build/settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            dependencyResolutionManagement { repositories { mavenCentral() } }
            rootProject.name = "operation-processor"
        """)
        val processorSources = repository.resolve("plugin-devel/operation-ksp/src/main").toString()
            .replace("\\", "\\\\").replace("\"", "\\\"")
        write("processor-build/build.gradle.kts", """
            plugins { kotlin("jvm") version "$kotlinVersion" }
            group = "org.lsposed.lsprivilege.test"
            version = "1.0"
            dependencies {
                compileOnly("com.google.devtools.ksp:symbol-processing-api:2.3.14")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
            }
            kotlin { jvmToolchain(21) }
            kotlin.sourceSets.named("main") { kotlin.srcDir("$processorSources/kotlin") }
            sourceSets.named("main") { resources.srcDir("$processorSources/resources") }
        """)
        write("build.gradle.kts", "")
        listOf("scan-api", "trailing", "todo", "owner").forEach { module ->
            val api = if (module == "scan-api") "" else "implementation(project(\":scan-api\"))"
            val exports = if (module == "scan-api") "exportedPackages.add(\"example.scan.api;version=1.0.0\")" else ""
            write("$module/build.gradle.kts", """
                plugins { id("org.lsposed.lsprivilege.android-plugin") }
                group = "example.scan"
                version = "1.0.0"
                androidPlugin {
                    compileSdk.set("37.0")
                    buildToolsVersion.set("37.0.0")
                    $exports
                }
                dependencies {
                    implementation("org.lsposed.lsprivilege.test:sdk-api:1.0")
                    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                    $api
                    add("androidPluginProcessor", "org.lsposed.lsprivilege.test:operation-processor:1.0")
                }
            """)
            write("$module/src/main/resources/fixture/$module.txt", "ordinary resource: $module")
        }
        write("scan-api/src/main/kotlin/example/scan/api/Contracts.kt", """
            package example.scan.api
            import org.lsposed.lsprivilege.plugin.api.*
            const val POINT = "example.scan.checks"
            @ExtensionPoint(id = POINT, cardinality = ExtensionCardinality.MULTIPLE)
            interface Check { fun inspect(text: String): List<Finding> }
            data class Finding(val rule: String)
            val CHECKS = ExtensionPointName(POINT, Check::class.java)
            @Operation interface Scan { fun scan(text: String): List<Finding> }
        """)
        listOf("trailing", "todo").forEach { module ->
            val implementation = module.replaceFirstChar(Char::uppercase)
            write("$module/src/main/kotlin/example/scan/$module/$implementation.kt", """
                package example.scan.$module
                import example.scan.api.*
                import org.lsposed.lsprivilege.plugin.api.Contribution
                @Contribution(point = POINT, id = "example.scan.$module")
                class $implementation : Check {
                    override fun inspect(text: String): List<Finding> = listOf(Finding("$module"))
                }
            """)
        }
        write("owner/src/main/kotlin/example/scan/owner/Owner.kt", """
            package example.scan.owner
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            @Contribution class Owner(private val context: PluginContext) : Scan {
                override fun scan(text: String): List<Finding> = context.extensions.extensions(CHECKS).flatMap { it.inspect(text) }
            }
            class NativeService
        """)
        write("owner/bnd.bnd", """
            Require-Capability: osgi.ee;filter:="(osgi.ee=AuthorEnvironment)",org.lsposed.lsprivilege.android;filter:="(vendor=author)"
            Service-Component: OSGI-INF/native.xml
        """)
        write("owner/src/main/resources/OSGI-INF/native.xml", """
            <scr:component xmlns:scr="http://www.osgi.org/xmlns/scr/v1.4.0" name="author.native">
                <implementation class="example.scan.owner.NativeService"/>
            </scr:component>
        """)
    }

    internal fun run(vararg tasks: String) = GradleRunner.create().withProjectDir(directory.toFile()).withPluginClasspath()
        .withArguments(*tasks, "--stacktrace", "--max-workers=1").build()

    internal fun write(path: String, content: String) {
        val target = directory.resolve(path)
        Files.createDirectories(target.parent)
        Files.writeString(target, content.trimIndent() + "\n")
    }
}
