package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Manifest
import java.util.zip.ZipFile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Real SDK/KSP/bnd/D8 inputs; JVM SCR/Koin execution is not Android execution evidence. */
class CallerFactoryInjectionQualificationTest {
    @TempDir lateinit var directory: Path

    @Test fun `selected dynamic providers construct their own contexts and complete ALL without registry retaining the caller graph`() {
        val author = AndroidPluginBuildTest().apply { directory = this@CallerFactoryInjectionQualificationTest.directory }
        author.fixture()
        author.write("owner/bnd.bnd", "")
        Files.delete(directory.resolve("owner/src/main/resources/OSGI-INF/native.xml"))
        val api = directory.resolve("scan-api/src/main/kotlin/example/scan/api/Contracts.kt")
        Files.writeString(api, Files.readString(api) + """

            @Operation interface B { fun value(): String }
            @Operation interface C { fun value(): String }
            object Made { @JvmField val entries = mutableListOf<String>() }
        """.trimIndent())
        author.write("trailing/src/main/kotlin/example/scan/trailing/Trailing.kt", """
            package example.scan.trailing
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            @Contribution class Trailing(private val context: PluginContext) : Check {
                init { Made.entries += "trailing" }
                override fun inspect(text: String) = listOf(Finding(context.module.id))
            }
            @Contribution class Bv1 : B {
                init { error("Unselected Bv1 must never be constructed") }
                override fun value(): String = error("unselected")
            }
            @Contribution class Bv2(private val context: PluginContext, private val c: C) : B {
                init { Made.entries += "Bv2" }
                override fun value(): String = context.module.id + "/" + c.value()
            }
        """)
        author.write("todo/src/main/kotlin/example/scan/todo/Todo.kt", """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            @Contribution class Todo(private val context: PluginContext) : Check {
                init { Made.entries += "todo" }
                override fun inspect(text: String) = listOf(Finding(context.module.id))
            }
            @Contribution class CImpl(private val context: PluginContext? = null) : C {
                init { Made.entries += "C" }
                override fun value(): String = checkNotNull(context) { "Single Context constructor must retain explicit injection" }.module.id
            }
        """)
        author.write("owner/src/main/kotlin/example/scan/owner/Owner.kt", """
            package example.scan.owner
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            data class Options(val marker: String = "source-default")
            @Operation class Owner(private val context: PluginContext, private val b: B, private val checks: List<Check>,
                private val options: Options = Options(), private val ordinaryList: List<String> = emptyList()) {
                init { Made.entries += "A" }
                fun value(): List<String> {
                    check(options.marker == "source-default" && ordinaryList.isEmpty())
                    return listOf(context.module.id, b.value()) + checks.flatMap { it.inspect("") }.map { it.rule }
                }
            }
            object TypedCaller {
                @JvmStatic fun call(value: Any): List<String> = (value as Owner).value()
            }
        """)
        Files.writeString(directory.resolve("settings.gradle.kts"), Files.readString(directory.resolve("settings.gradle.kts")) + "\ninclude(\"probe\")\n")
        val hostSources = Path.of(System.getProperty("lsprivilege.repository.root")).resolve("shared/src/androidMain/kotlin").toString().replace("\\", "\\\\")
        author.write("probe/build.gradle.kts", """
            plugins { id("org.jetbrains.kotlin.jvm"); application }
            dependencies {
                implementation("org.lsposed.lsprivilege.test:sdk-api:1.0")
                implementation("org.apache.felix:org.apache.felix.framework:7.0.5")
                runtimeOnly("org.apache.felix:org.apache.felix.scr:2.3.0")
                runtimeOnly("org.osgi:org.osgi.service.component:1.5.1")
                runtimeOnly("org.osgi:org.osgi.util.function:1.2.0")
                runtimeOnly("org.osgi:org.osgi.util.promise:1.3.0")
            }
            kotlin.sourceSets.named("main") {
                kotlin.srcDir("$hostSources")
                kotlin.include("qualification/**", "**/OsgiOperations.kt", "**/OsgiPluginContext.kt", "**/OsgiCallerDefinitionGraph.kt")
            }
            application { mainClass.set("qualification.ProbeKt") }
            tasks.named<JavaExec>("run") { dependsOn(":scan-api:jar", ":trailing:jar", ":todo:jar", ":owner:jar"); args(rootProject.projectDir.absolutePath) }
        """)
        author.write("probe/src/main/kotlin/qualification/Probe.kt", probe())
        val result = author.run("androidPluginDistribution", ":probe:run")
        assertTrue(result.output.contains("CALLER_FACTORY_INJECTION_OK"), result.output)
        listOf("trailing", "todo", "owner").forEach { name ->
            ZipFile(directory.resolve("$name/build/outputs/android-plugin/$name-1.0.0-android.jar").toFile()).use { jar ->
                assertNotNull(jar.getEntry("classes.dex"))
                val manifest = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
                manifest.mainAttributes.getValue("Service-Component").split(',').forEach { path ->
                    val xml = jar.getInputStream(jar.getEntry(path.trim())).bufferedReader().use { it.readText() }
                    assertTrue(xml.contains("PluginDefinitionProvider"), xml)
                    assertFalse(xml.contains("name=\"pluginContext\""), xml)
                }
            }
        }
    }

    private fun probe() = """
        package qualification
        import java.io.File
        import java.lang.ref.WeakReference
        import java.lang.reflect.Proxy
        import java.util.jar.Manifest
        import java.util.zip.ZipFile
        import org.apache.felix.framework.FrameworkFactory
        import org.lsposed.lsprivilege.plugin.api.*
        import org.lsposed.lsprivilege.plugin.api.internal.*
        import org.lsposed.lsprivilege.plugin.host.osgi.*

        fun main(args: Array<String>) {
            val root = File(args.single())
            val runtime = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
            val packages = linkedMapOf<String, String>()
            runtime.filter { it.extension == "jar" }.forEach { file -> ZipFile(file).use { jar ->
                val version = jar.getEntry("META-INF/MANIFEST.MF")?.let { jar.getInputStream(it).use(::Manifest).mainAttributes.getValue("Bundle-Version") } ?: "1.0.0"
                jar.entries().asSequence().map { it.name }.filter { it.endsWith(".class") && '/' in it && !it.startsWith("META-INF/") && !it.startsWith("org/osgi/") && !it.startsWith("org/apache/felix/") }
                    .map { it.substringBeforeLast('/').replace('/', '.') }.forEach { name ->
                        check(!name.startsWith("example.scan"))
                        packages[name] = if (name == "kotlin" || name.startsWith("kotlin.")) KotlinVersion.CURRENT.toString() else if (name.startsWith("org.koin.")) "4.2.2" else version
                    }
            } }
            val framework = FrameworkFactory().newFramework(mapOf(
                "org.osgi.framework.storage" to File(root, "factory-cache").path,
                "org.osgi.framework.bundle.parent" to "framework",
                "org.osgi.framework.system.packages.extra" to packages.entries.joinToString(",") { "${'$'}{it.key};version=${'$'}{it.value}" },
                "org.osgi.framework.system.capabilities.extra" to "org.lsposed.lsprivilege.android;sdk:Long=37"
            ))
            try {
                framework.start()
                val registry = framework.bundleContext
                listOf("org.osgi.util.function-", "org.osgi.util.promise-", "org.osgi.service.component-", "org.apache.felix.scr-").forEach { prefix ->
                    val file = runtime.single { it.name.startsWith(prefix) }
                    file.inputStream().use { registry.installBundle(file.toURI().toString(), it) }.start()
                }
                val bundles = listOf("scan-api", "trailing", "todo", "owner").associateWith { name ->
                    val file = File(root, "${'$'}name/build/libs/${'$'}name-1.0.0.jar")
                    file.inputStream().use { registry.installBundle(file.toURI().toString(), it) }.also { it.start() }
                }
                val deadline = System.nanoTime() + 10_000_000_000L
                while (registry.getServiceReferences(PluginDefinitionProvider::class.java, null).size != 6) {
                    check(System.nanoTime() < deadline) { "Definition providers did not publish" }; Thread.sleep(10)
                }
                val refs = registry.getServiceReferences(PluginDefinitionProvider::class.java, null).associateBy {
                    it.getProperty("lsprivilege.implementation.type") as String
                }
                val api = bundles.getValue("scan-api")
                val made = api.loadClass("example.scan.api.Made").getField("entries").get(null) as List<*>
                fun callerGraph(): Pair<WeakReference<Any>, WeakReference<CallerDefinitionGraph>> {
                    fun binding(key: String, type: String, dependencies: Map<String, String> = emptyMap(), collections: Map<String, List<String>> = emptyMap()): OsgiDefinitionBinding =
                        OsgiDefinitionBinding(key, refs.getValue(type), { operations, extensions ->
                            val identity = PluginIdentity(PluginCoordinate("example.scan", key), 1, PluginRuntimeTarget(PluginPlatform.ANDROID, PluginArchitecture.UNIVERSAL, 31))
                            val module = ModuleIdentity(identity, key)
                            Proxy.newProxyInstance(PluginContext::class.java.classLoader, arrayOf(PluginContext::class.java)) { proxy, method, arguments -> when (method.name) {
                                "getPlugin" -> identity; "getModule" -> module; "getOperations" -> operations; "getExtensions" -> extensions
                                "hashCode" -> System.identityHashCode(proxy); "equals" -> proxy === arguments?.get(0); "toString" -> key
                                else -> error("Unused context capability ${'$'}{method.name}")
                            } } as PluginContext
                        }, dependencies, collections)
                    val graph = OsgiCallerDefinitionGraph.create(registry, listOf(
                        binding("a-provider", "example.scan.owner.Owner", mapOf("b" to "b-v2-provider"), mapOf("checks" to listOf("trailing-provider", "todo-provider"))),
                        binding("b-v2-provider", "example.scan.trailing.Bv2", mapOf("c" to "c-provider")),
                        binding("c-provider", "example.scan.todo.CImpl"),
                        binding("trailing-provider", "example.scan.trailing.Trailing"),
                        binding("todo-provider", "example.scan.todo.Todo")))
                    check(made.isEmpty()) { "Host preconstructed dependencies: ${'$'}made" }
                    val type = bundles.getValue("owner").loadClass("example.scan.owner.Owner")
                    val operation = OsgiOperations({ graph }, mapOf(type to "a-provider")).resolve(type)
                    val result = bundles.getValue("owner").loadClass("example.scan.owner.TypedCaller").getMethod("call", Any::class.java).invoke(null, operation)
                    check(result == listOf("a-provider", "b-v2-provider/c-provider", "trailing-provider", "todo-provider")) { result.toString() }
                    check(made == listOf("C", "Bv2", "trailing", "todo", "A")) { made.toString() }
                    check(registry.getServiceReference(PluginContext::class.java) == null)
                    check(registry.getServiceReferences(type.name, null).orEmpty().isEmpty())
                    return WeakReference(operation) to WeakReference(graph)
                }
                val references = callerGraph()
                var attempts = 0
                while ((references.first.get() != null || references.second.get() != null) && attempts++ < 100) {
                    System.gc(); ByteArray(1024 * 1024); Thread.sleep(25)
                }
                check(references.first.get() == null && references.second.get() == null) { "Caller graph collection was not observed while registry remained live" }
                check(registry.getServiceReferences(PluginDefinitionProvider::class.java, null).size == 6)
                println("CALLER_FACTORY_INJECTION_OK")
            } finally { framework.stop(); check(framework.waitForStop(5000).type != org.osgi.framework.FrameworkEvent.WAIT_TIMEDOUT) }
        }
    """
}
