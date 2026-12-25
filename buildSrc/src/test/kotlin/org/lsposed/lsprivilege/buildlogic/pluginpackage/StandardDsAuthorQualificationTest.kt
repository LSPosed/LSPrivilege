package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Manifest
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** JVM SCR execution is language/component qualification, not Android execution evidence. */
class StandardDsAuthorQualificationTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `standard Kotlin DS authors need no SDK declarations or processor to publish and aggregate`() {
        val author = AndroidPluginBuildTest().apply { this.directory = this@StandardDsAuthorQualificationTest.directory }
        author.fixture()
        val settings = directory.resolve("settings.gradle.kts")
        Files.writeString(settings, Files.readString(settings).replace("includeBuild(\"processor-build\")", "") + "\ninclude(\"probe\")\n")
        listOf("scan-api", "trailing", "todo", "owner").forEach { module ->
            val script = directory.resolve("$module/build.gradle.kts")
            Files.writeString(script, Files.readString(script)
                .replace("add(\"androidPluginProcessor\", \"org.lsposed.lsprivilege.test:operation-processor:1.0\")",
                    "compileOnly(\"org.osgi:org.osgi.service.component.annotations:1.5.1\")") +
                "\ntasks.register(\"assertNoProcessor\") { doLast { check(configurations.getByName(\"androidPluginProcessor\").dependencies.isEmpty()) } }\n")
        }
        // Reuse the ordinary author build setup, replacing only this qualification's inputs.
        author.write("owner/bnd.bnd", "")
        Files.delete(directory.resolve("owner/src/main/resources/OSGI-INF/native.xml"))
        author.write("scan-api/src/main/kotlin/example/scan/api/Contracts.kt", """
            package example.scan.api
            interface Check { fun inspect(text: String): List<Finding> }
            data class Finding(val rule: String)
            interface Scan { fun scan(text: String): List<Finding> }
            interface ContextBound { fun bound(): Boolean }
        """)
        listOf("trailing", "todo").forEach { module ->
            val name = module.replaceFirstChar(Char::uppercase)
            author.write("$module/src/main/kotlin/example/scan/$module/$name.kt", """
                package example.scan.$module
                import example.scan.api.*
                import org.osgi.service.component.annotations.Component
                @Component
                class $name : Check {
                    override fun inspect(text: String): List<Finding> = listOf(Finding("$module"))
                }
            """)
        }
        author.write("owner/src/main/kotlin/example/scan/owner/Owner.kt", """
            package example.scan.owner
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.PluginContext
            import org.osgi.service.component.annotations.*
            @Component
            class Owner @Activate constructor(
                @param:Reference(cardinality = ReferenceCardinality.MULTIPLE) private val checks: List<Check>
            ) : Scan {
                override fun scan(text: String): List<Finding> = checks.flatMap { it.inspect(text) }.sortedBy { it.rule }
            }
            @Component
            class ContextConsumer @Activate constructor(
                @param:Reference private val context: PluginContext
            ) : ContextBound {
                override fun bound(): Boolean = context.javaClass != Any::class.java
            }
        """)
        author.write("probe/build.gradle.kts", """
            plugins { id("org.jetbrains.kotlin.jvm"); application }
            dependencies {
                implementation(project(":scan-api"))
                implementation("org.lsposed.lsprivilege.test:sdk-api:1.0")
                implementation("org.apache.felix:org.apache.felix.framework:8.1.0")
                runtimeOnly("org.apache.felix:org.apache.felix.scr:2.3.0")
                runtimeOnly("org.osgi:org.osgi.service.component:1.5.1")
                runtimeOnly("org.osgi:org.osgi.util.function:1.2.0")
                runtimeOnly("org.osgi:org.osgi.util.promise:1.3.0")
            }
            application { mainClass.set("qualification.ProbeKt") }
            tasks.named<JavaExec>("run") {
                dependsOn(":trailing:jar", ":todo:jar", ":owner:jar")
                args(rootProject.projectDir.absolutePath)
            }
        """)
        author.write("probe/src/main/kotlin/qualification/Probe.kt", probe())
        val result = author.run("androidPluginDistribution", "assertNoProcessor", ":probe:run")
        assertTrue(result.output.contains("STANDARD_DS_LOCAL_CALLS_OK"), result.output)
        assertTrue(result.output.contains("LATE_PROVIDER_DOES_NOT_FREEZE_FULL_SET"), result.output)
        listOf("trailing", "todo", "owner").forEach { module ->
            ZipFile(directory.resolve("$module/build/outputs/android-plugin/$module-1.0.0-android.jar").toFile()).use { jar ->
                val manifest = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
                val paths = manifest.mainAttributes.getValue("Service-Component").split(',').map(String::trim)
                assertEquals(if (module == "owner") 2 else 1, paths.size)
                assertFalse(paths.any { it.startsWith("OSGI-INF/lsprivilege/") })
                if (module == "owner") {
                    val xml = paths.map { path -> jar.getInputStream(jar.getEntry(path)).use { stream ->
                        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(stream).documentElement
                    } }
                    val owner = xml.single { it.getAttribute("name") == "example.scan.owner.Owner" }
                    assertEquals("1", owner.getAttribute("init"))
                    val ref = owner.getElementsByTagName("reference").item(0).attributes
                    assertEquals("example.scan.api.Check", ref.getNamedItem("interface").nodeValue)
                    assertEquals("0..n", ref.getNamedItem("cardinality").nodeValue)
                    assertEquals("0", ref.getNamedItem("parameter").nodeValue)
                    val context = xml.single { it.getAttribute("name") == "example.scan.owner.ContextConsumer" }
                    assertEquals("org.lsposed.lsprivilege.plugin.api.PluginContext", context.getElementsByTagName("reference").item(0).attributes.getNamedItem("interface").nodeValue)
                }
            }
        }
    }

    private fun probe() = """
        package qualification
        import java.io.File
        import java.lang.reflect.Proxy
        import java.util.zip.ZipFile
        import example.scan.api.*
        import org.apache.felix.framework.FrameworkFactory
        import org.lsposed.lsprivilege.plugin.api.PluginContext

        fun main(args: Array<String>) {
            val root = File(args.single())
            val runtime = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
            // Expose actual application dependencies for this JVM-only test; no production
            // Android export policy is inferred from this broad qualification harness.
            val packages = runtime.filter { it.extension == "jar" }.flatMap { file ->
                ZipFile(file).use { jar -> jar.entries().asSequence().map { it.name }
                    .filter { it.endsWith(".class") && '/' in it && !it.startsWith("META-INF/") && !it.startsWith("org/osgi/") && !it.startsWith("org/apache/felix/") }
                    .map { it.substringBeforeLast('/').replace('/', '.') }.toList() }
            }.distinct().joinToString(",") {
                "${'$'}it;version=" + if (it == "kotlin" || it.startsWith("kotlin.")) KotlinVersion.CURRENT.toString() else "1.0.0"
            }
            val framework = FrameworkFactory().newFramework(mapOf(
                "org.osgi.framework.storage" to File(root, "probe-cache").path,
                "org.osgi.framework.bundle.parent" to "framework",
                "org.osgi.framework.system.packages.extra" to packages,
                "org.osgi.framework.system.capabilities.extra" to "org.lsposed.lsprivilege.android;sdk:Long=37"
            ))
            fun await(description: String, predicate: () -> Boolean) {
                val deadline = System.nanoTime() + 10_000_000_000L
                while (!predicate()) { check(System.nanoTime() < deadline) { description }; Thread.sleep(10) }
            }
            try {
                framework.start()
                val context = framework.bundleContext
                listOf("org.osgi.util.function-", "org.osgi.util.promise-", "org.osgi.service.component-", "org.apache.felix.scr-").forEach { prefix ->
                    val file = runtime.single { it.name.startsWith(prefix) }
                    file.inputStream().use { context.installBundle(file.toURI().toString(), it) }.start()
                }
                val pluginContext = Proxy.newProxyInstance(PluginContext::class.java.classLoader, arrayOf(PluginContext::class.java)) { proxy, method, arguments ->
                    when (method.name) { "hashCode" -> System.identityHashCode(proxy); "equals" -> proxy === arguments?.get(0); "toString" -> "QualificationContext"; else -> null }
                } as PluginContext
                val registration = context.registerService(PluginContext::class.java, pluginContext, null)
                fun install(name: String) = File(root, "${'$'}name/build/libs/${'$'}name-1.0.0.jar").let { file ->
                    file.inputStream().use { context.installBundle(file.toURI().toString(), it) }
                }
                install("trailing").start()
                await("first provider") { context.getServiceReferences(Check::class.java, null).size == 1 }
                val owner = install("owner").apply { start() }
                await("owner service") { context.getServiceReference(Scan::class.java) != null && context.getServiceReference(ContextBound::class.java) != null }
                val reference = context.getServiceReference(Scan::class.java)
                val scan = context.getService(reference)
                check(scan.scan("TODO ").map { it.rule } == listOf("trailing"))
                check(context.getService(context.getServiceReference(ContextBound::class.java)).bound())
                install("todo").start()
                await("second provider") { context.getServiceReferences(Check::class.java, null).size == 2 }
                check(scan.scan("TODO ").map { it.rule } == listOf("trailing"))
                println("LATE_PROVIDER_DOES_NOT_FREEZE_FULL_SET")
                context.ungetService(reference)
                owner.stop(); owner.start()
                await("restarted owner") { context.getServiceReference(Scan::class.java) != null }
                val completeReference = context.getServiceReference(Scan::class.java)
                check(context.getService(completeReference).scan("TODO ").map { it.rule } == listOf("todo", "trailing"))
                context.ungetService(completeReference)
                registration.unregister()
                println("STANDARD_DS_LOCAL_CALLS_OK")
            } finally {
                framework.stop()
                check(framework.waitForStop(5000).type != org.osgi.framework.FrameworkEvent.WAIT_TIMEDOUT)
            }
        }
    """
}
