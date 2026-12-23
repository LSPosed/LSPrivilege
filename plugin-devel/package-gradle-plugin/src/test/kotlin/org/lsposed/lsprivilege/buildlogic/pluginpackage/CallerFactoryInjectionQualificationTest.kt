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
        val display = "comma, semicolon; quote\" backslash\\ macro=\${declaration.literal}; builtin=\${sum;1;2}"
        author.write("owner/bnd.bnd", "declaration.literal=EXPANSION_MUST_NOT_REPLACE_TEXT")
        val ownerBuild = directory.resolve("owner/build.gradle.kts")
        Files.writeString(ownerBuild, Files.readString(ownerBuild) + "\ndependencies { add(\"androidPluginBundles\", project(mapOf(\"path\" to \":scan-api\", \"configuration\" to \"androidPluginBundleElements\"))) }\n")
        Files.delete(directory.resolve("owner/src/main/resources/OSGI-INF/native.xml"))
        author.write("scan-api/src/main/kotlin/example/scan/api/CatalogOnly.kt", """
            package example.scan.api
            import org.lsposed.lsprivilege.plugin.api.*
            @ExtensionPoint(id = "fixture.empty", cardinality = ExtensionCardinality.MULTIPLE) interface EmptyPoint
            @Operation(id = "fixture.contract-only", displayNameKey = "contract.only.title", domains = [ExecutionDomain.SHIZUKU_SHELL])
            interface ContractOnly { fun value(): String }
        """)
        val api = directory.resolve("scan-api/src/main/kotlin/example/scan/api/Contracts.kt")
        Files.writeString(api, Files.readString(api) + """

            @Operation interface B { fun value(): String }
            @Operation interface C { fun value(): String }
            object Made { @JvmField val entries = mutableListOf<String>() }
            @ExtensionPoint(id = "example.scan.factory-checks", cardinality = ExtensionCardinality.MULTIPLE)
            interface FactoryCheck { fun value(): String }
            object FactoryEvents { @JvmField val counts = IntArray(5) }
            object FunctionEvents { @JvmField val entries = mutableListOf<String>() }
        """.trimIndent())
        author.write("trailing/src/main/kotlin/example/scan/trailing/Trailing.kt", """
            package example.scan.trailing
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            @Contribution class Trailing(private val context: PluginContext) : Check {
                init { Made.entries += "trailing" }
                override fun inspect(text: String) = listOf(Finding(context.module.artifact.artifactId))
            }
            @Contribution class Bv1 : B {
                init { error("Unselected Bv1 must never be constructed") }
                override fun value(): String = error("unselected")
            }
            @Contribution class Bv2(private val context: PluginContext, private val c: C) : B {
                init { Made.entries += "Bv2" }
                override fun value(): String = context.module.artifact.artifactId + "/" + c.value()
            }
        """)
        author.write("todo/src/main/kotlin/example/scan/todo/Todo.kt", """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            @Contribution class Todo(private val context: PluginContext) : Check {
                init { Made.entries += "todo" }
                override fun inspect(text: String) = listOf(Finding(context.module.artifact.artifactId))
            }
            @Contribution class CImpl(private val context: PluginContext? = null) : C {
                init { Made.entries += "C" }
                override fun value(): String = checkNotNull(context) { "Single Context constructor must retain explicit injection" }.module.artifact.artifactId
            }
            @Contribution(id = "shared-check") object SharedCheck : FactoryCheck {
                init { FactoryEvents.counts[1]++ }
                override fun value(): String = "shared-check"
            }
        """)
        author.write("owner/src/main/kotlin/example/scan/owner/Owner.kt", """
            package example.scan.owner
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            data class Options(val marker: String = "source-default")
            @Operation object SharedOperation {
                init { FactoryEvents.counts[0]++ }
                fun value(): String = "shared-operation"
            }
            class BuiltFactoryCheck(private val context: PluginContext, private val dependency: String) : FactoryCheck {
                override fun value(): String = context.module.artifact.artifactId + "/" + dependency
            }
            @Contribution(id = "top-factory")
            fun topFactory(context: PluginContext, c: C, options: Options = Options(), labels: List<String> = emptyList()): FactoryCheck {
                check(options.marker == "source-default" && labels.isEmpty())
                FactoryEvents.counts[2]++
                return BuiltFactoryCheck(context, c.value())
            }
            class MarkerCheck(private val marker: String) : FactoryCheck {
                override fun value(): String = marker
            }
            @Contribution(id = "zero") fun make(): FactoryCheck = MarkerCheck("zero")
            @Contribution(id = "defaulted") fun make(options: Options = Options()): FactoryCheck = MarkerCheck("defaulted/" + options.marker)
            object ObjectFactories {
                init { FactoryEvents.counts[3]++ }
                @Contribution(id = "object-factory") fun make(context: PluginContext, c: C): FactoryCheck {
                    FactoryEvents.counts[2]++
                    return BuiltFactoryCheck(context, c.value())
                }
                @Contribution(id = "object-overload") fun make(context: PluginContext): FactoryCheck {
                    FactoryEvents.counts[2]++
                    return BuiltFactoryCheck(context, "no-dependency")
                }
            }
            class CompanionFactories {
                companion object {
                    init { FactoryEvents.counts[4]++ }
                    @Contribution(id = "companion-factory") fun make(context: PluginContext, c: C): BuiltFactoryCheck {
                        FactoryEvents.counts[2]++
                        return BuiltFactoryCheck(context, c.value())
                    }
                    @JvmStatic @Contribution(id = "static-factory") fun makeStatic(context: PluginContext, c: C): FactoryCheck {
                        FactoryEvents.counts[2]++
                        return BuiltFactoryCheck(context, c.value())
                    }
                }
            }
            @Operation(displayNameKey = ${literal(display)}, domains = [ExecutionDomain.APP_UID]) class Owner(private val context: PluginContext, private val b: B, private val checks: List<Check>,
                private val options: Options = Options(), private val ordinaryList: List<String> = emptyList()) {
                init { Made.entries += "A" }
                @Operation fun value(): List<String> {
                    check(options.marker == "source-default" && ordinaryList.isEmpty())
                    return listOf(context.module.artifact.artifactId, b.value()) + checks.flatMap { it.inspect("") }.map { it.rule }
                }
                fun defaultValues(a: Int = 1, b: Int = 2): String = "${'$'}a/${'$'}b"
            }
            object TypedCaller {
                @JvmStatic fun call(value: Any): List<String> = (value as Owner).value()
                @JvmStatic fun checkNativeDefaults(value: Any): List<String> {
                    val owner = value as Owner
                    return listOf(owner.defaultValues(), owner.defaultValues(7), owner.defaultValues(b = 9), owner.defaultValues(b = 8, a = 7))
                }
                @JvmStatic fun checkFactory(value: Any): String = (value as FactoryCheck).value()
                @JvmStatic fun checkShared(value: Any): String = (value as SharedOperation).value()
            }

            @Operation fun addValues(left: Int, right: Int): Int = left + right
            @Operation(id = "explicit-defaults") fun explicitDefaults(a: Int = 1, b: Int = 2): String = "${'$'}a/${'$'}b"
            @Operation suspend fun pauseValues(value: Int): Int { kotlinx.coroutines.delay(10); return value + 1 }
            @Operation fun classify(value: Int): String = "number:" + value
            @Operation fun classify(value: String): String = "text:" + value
            @Operation(id = "vararg-functions") fun sumVarargs(vararg values: Int): Int = values.sum()
            @Operation(id = "vararg-functions") fun wordsVarargs(vararg values: String): String = values.joinToString("|")
            @Operation(id = "generic-functions")
            fun <T> genericValue(value: T): T where T : CharSequence, T : Comparable<T> = value
            @Operation(id = "extension-functions")
            fun String.decorate(receiver: String, __function0: String): String = this + receiver + __function0
            data class Prefix(val text: String)
            context(prefix: Prefix)
            @Operation(id = "context-functions") fun contextValue(value: String): String = prefix.text + value
            object ObjectFunctions {
                init { FunctionEvents.entries += "object" }
                @Operation fun triple(value: Int): Int = value * 3
                @Operation suspend fun pauseTriple(value: Int): Int { kotlinx.coroutines.delay(10); return value * 3 }
            }
            class CompanionFunctions {
                companion object {
                    init { FunctionEvents.entries += "companion" }
                    @Operation fun cube(value: Int): Int = value * value * value
                    @Operation suspend fun pauseCube(value: Int): Int { kotlinx.coroutines.delay(10); return value * value * value }
                    @JvmStatic @Operation fun square(value: Int): Int = value * value
                    @JvmStatic @Operation suspend fun pauseSquare(value: Int): Int { kotlinx.coroutines.delay(10); return value * value }
                }
            }
            class FunctionReceiver(private val context: PluginContext, private val c: C) {
                init { FunctionEvents.entries += "receiver" }
                @Operation(id = "member-functions", displayNameKey = "member.normal", domains = [ExecutionDomain.SHIZUKU_SHELL]) fun memberValue(value: String): String = context.module.artifact.artifactId + "/" + c.value() + "/" + value
                @Operation(id = "member-functions", displayNameKey = "member.suspend", domains = [ExecutionDomain.APP_UID]) suspend fun pauseMember(value: String): String {
                    kotlinx.coroutines.delay(10); return memberValue(value)
                }
                @Operation(id = "member-extension")
                fun String.memberDecoration(receiver: String, __operationReceiver: String): String =
                    context.module.artifact.artifactId + "/" + c.value() + "/" + this + receiver + __operationReceiver
            }
            class FactoryReceiver(private val context: PluginContext, private val c: C) {
                @Operation(id = "factory-member") fun factoryMember(value: String): String = context.module.artifact.artifactId + "/" + c.value() + "/" + value
            }
            @Contribution fun createFunctionReceiver(context: PluginContext, c: C, options: Options = Options()): FactoryReceiver {
                check(options.marker == "source-default")
                FunctionEvents.entries += "receiver-factory"
                return FactoryReceiver(context, c)
            }
        """)
        author.write("owner/src/main/kotlin/example/scan/consumer/FunctionConsumer.kt", """
            package example.scan.consumer
            import org.lsposed.lsprivilege.plugin.api.Operations
            import example.scan.owner.addValues
            import example.scan.owner.explicitDefaults
            import example.scan.owner.pauseValues
            import example.scan.owner.classify
            import example.scan.owner.sumVarargs
            import example.scan.owner.wordsVarargs
            import example.scan.owner.genericValue
            import example.scan.owner.decorate
            import example.scan.owner.contextValue
            import example.scan.owner.Prefix
            import example.scan.owner.memberDecoration
            import example.scan.owner.triple
            import example.scan.owner.pauseTriple
            import example.scan.owner.cube
            import example.scan.owner.pauseCube
            import example.scan.owner.square
            import example.scan.owner.pauseSquare
            import example.scan.owner.memberValue
            import example.scan.owner.pauseMember
            import example.scan.owner.factoryMember
            object FunctionConsumer {
                @JvmStatic fun call(operations: Operations): List<String> = kotlinx.coroutines.runBlocking {
                    listOf(operations.addValues(4, 5).toString(), operations.pauseValues(5).toString(),
                        operations.classify(8), operations.classify("x"), operations.triple(4).toString(),
                        operations.pauseTriple(5).toString(), operations.cube(3).toString(), operations.pauseCube(2).toString(),
                        operations.square(5).toString(), operations.pauseSquare(6).toString(),
                        operations.memberValue("normal"), operations.pauseMember("suspended"), operations.factoryMember("factory"),
                        operations.sumVarargs(values = intArrayOf(1, 2, 3)).toString(), operations.wordsVarargs(values = arrayOf("a", "b")),
                        operations.genericValue<String>("generic"), operations.decorate("text", receiver = "!", __function0 = "?"),
                        with(Prefix("prefix/")) { operations.contextValue("body") },
                        operations.memberDecoration("text", receiver = "!", __operationReceiver = "?"), operations.explicitDefaults(b = 8, a = 7))
                }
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
                runtimeOnly("org.apache.felix:org.apache.felix.feature:1.0.2")
                runtimeOnly("org.apache.felix:org.apache.felix.cm.json:2.0.0")
                runtimeOnly("org.osgi:org.osgi.util.converter:1.0.9")
                runtimeOnly("jakarta.json:jakarta.json-api:2.0.2")
                runtimeOnly("org.apache.johnzon:johnzon-core:1.2.19:jakarta")
                runtimeOnly("org.osgi:org.osgi.service.component:1.5.1")
                runtimeOnly("org.osgi:org.osgi.util.function:1.2.0")
                runtimeOnly("org.osgi:org.osgi.util.promise:1.3.0")
            }
            kotlin.sourceSets.named("main") {
                kotlin.srcDir("$hostSources")
                kotlin.srcDir("${hostSources.replace("/androidMain/", "/jvmSharedMain/")}")
                kotlin.include("qualification/**", "**/OsgiOperations.kt", "**/OsgiPluginContext.kt", "**/OsgiCallerDefinitionGraph.kt", "**/StandardBindingDiagnostic.kt")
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
        val projections = featureProjections()
        val apiProjection = projections.getValue("example.scan:scan-api:jar:android:1.0.0").get("declarations").toList()
        val emptyPoint = apiProjection.single { it.get("id").asText() == "fixture.empty" }
        assertEquals("MULTIPLE", emptyPoint.get("cardinality").asText())
        assertTrue(emptyPoint.get("publication").isNull)
        val contractOnly = apiProjection.single { it.get("id").asText() == "fixture.contract-only" }
        assertEquals(listOf("SHIZUKU_SHELL"), contractOnly.get("domains").map { it.asText() })
        assertTrue(contractOnly.get("publication").isNull)
        val ownerProjection = projections.getValue("example.scan:owner:jar:android:1.0.0").get("declarations").toList()
        assertFalse(ownerProjection.any { it.get("kind").asText() == "extension-point" || it.get("id").asText() == "fixture.contract-only" })
        val operation = ownerProjection.single { it.get("id").asText() == "example.scan.owner.Owner" }
        assertEquals(display, operation.get("displayNameKey").asText())
        val members = ownerProjection.single { it.get("id").asText() == "member-functions" }
        assertTrue(members.get("domains").isEmpty)
        assertEquals(listOf("SHIZUKU_SHELL"), members.get("callables").single { it.get("name").asText() == "memberValue" }.get("domains").map { it.asText() })
        assertEquals("member.suspend", members.get("callables").single { it.get("name").asText() == "pauseMember" }.get("displayNameKey").asText())
        assertEquals("example.scan.api.FactoryCheck", ownerProjection.single { it.get("id").asText() == "top-factory" }.get("publication").get("declaredProductType").asText())
        Files.delete(directory.resolve("scan-api/src/main/kotlin/example/scan/api/CatalogOnly.kt"))
        author.run(":owner:androidPluginDistribution")
        val rebuilt = featureProjections().getValue("example.scan:scan-api:jar:android:1.0.0").get("declarations")
        assertFalse(rebuilt.any { it.get("id").asText() in setOf("fixture.empty", "fixture.contract-only") })
    }

    private fun literal(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

    private fun featureProjections(): Map<String, com.fasterxml.jackson.databind.JsonNode> {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val service = java.util.ServiceLoader.load(org.osgi.service.feature.FeatureService::class.java, org.osgi.service.feature.FeatureService::class.java.classLoader).single()
        ZipFile(directory.resolve("owner/build/outputs/android-plugin/owner-1.0.0-android.zip").toFile()).use { zip ->
            val feature = zip.getInputStream(zip.getEntry("example/scan/owner/1.0.0/owner-1.0.0-android.osgifeature")).reader().use(service::readFeature)
            val extension = feature.extensions.getValue("lsprivilege.declarations")
            assertEquals(org.osgi.service.feature.FeatureExtension.Kind.OPTIONAL, extension.kind)
            val entries = mapper.readTree(extension.json).get("bundles")
            assertEquals(feature.bundles.map { it.id.toString() }.toSet(), entries.map { it.get("id").asText() }.toSet())
            return entries.associate { entry ->
                val id = service.getIDfromMavenCoordinates(entry.get("id").asText())
                val path = "${id.groupId.replace('.', '/')}/${id.artifactId}/${id.version}/${id.artifactId}-${id.version}-${id.classifier.get()}.${id.type.get()}"
                val actual = java.util.zip.ZipInputStream(zip.getInputStream(zip.getEntry(path))).use { jar ->
                    var tree: com.fasterxml.jackson.databind.JsonNode? = null
                    while (true) {
                        val resource = jar.nextEntry ?: break
                        if (resource.name == "META-INF/lsprivilege/declarations.json") { tree = mapper.readTree(jar.readBytes()); break }
                    }
                    requireNotNull(tree)
                }
                assertEquals(actual, entry.get("projection"))
                id.toString() to actual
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
                "org.osgi.framework.system.packages.extra" to (packages + ("org.osgi.service.feature" to "1.0.0")).entries.joinToString(",") { "${'$'}{it.key};version=${'$'}{it.value}" },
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
                while (registry.getServiceReferences(PluginDefinitionProvider::class.java, null).size != 32) {
                    check(System.nanoTime() < deadline) { "Definition providers did not publish" }; Thread.sleep(10)
                }
                val refs = registry.getServiceReferences(PluginDefinitionProvider::class.java, null).associateBy {
                    it.getProperty("lsprivilege.contribution.id") as String
                }
                val api = bundles.getValue("scan-api")
                val made = api.loadClass("example.scan.api.Made").getField("entries").get(null) as List<*>
                val factoryEvents = api.loadClass("example.scan.api.FactoryEvents").getField("counts").get(null) as IntArray
                val functionEvents = api.loadClass("example.scan.api.FunctionEvents").getField("entries").get(null) as List<*>
                refs.values.forEach { reference ->
                    val provider = checkNotNull(registry.getService(reference))
                    check(provider.serviceType.isAssignableFrom(provider.declaredProductType))
                    provider.dependencies
                    registry.ungetService(reference)
                }
                check(factoryEvents.all { it == 0 } && made.isEmpty() && functionEvents.isEmpty()) { "Static discovery initialized business code" }
                check(refs.getValue("object-factory").getProperty("component.name") != refs.getValue("object-overload").getProperty("component.name"))
                fun callerGraph(): List<WeakReference<Any>> {
                    val functionIds = listOf("example.scan.owner.addValues", "example.scan.owner.pauseValues", "example.scan.owner.classify",
                        "example.scan.owner.ObjectFunctions.triple", "example.scan.owner.ObjectFunctions.pauseTriple",
                        "example.scan.owner.CompanionFunctions.Companion.cube", "example.scan.owner.CompanionFunctions.Companion.pauseCube",
                        "example.scan.owner.CompanionFunctions.square", "example.scan.owner.CompanionFunctions.pauseSquare",
                        "member-functions", "factory-member", "vararg-functions", "generic-functions", "extension-functions", "context-functions", "member-extension", "explicit-defaults")
                    fun binding(key: String, type: String, dependencies: Map<String, String> = emptyMap(), collections: Map<String, List<String>> = emptyMap()): OsgiDefinitionBinding =
                        OsgiDefinitionBinding(key, refs.getValue(type), { operations, extensions ->
                            val ids = java.util.ServiceLoader.load(org.osgi.service.feature.FeatureService::class.java).single()
                            val identity = PluginIdentity(ids.getID("example.scan", key, "1.0.0", "osgifeature", "android"), "a".repeat(64))
                            val module = ModuleIdentity(identity, ids.getID("example.scan", key, "1.0.0", "jar", "android"), "b".repeat(64))
                            Proxy.newProxyInstance(PluginContext::class.java.classLoader, arrayOf(PluginContext::class.java)) { proxy, method, arguments -> when (method.name) {
                                "getPlugin" -> identity; "getModule" -> module; "getConfiguration" -> kotlinx.serialization.json.JsonObject(emptyMap()); "getOperations" -> operations; "getExtensions" -> extensions
                                "hashCode" -> System.identityHashCode(proxy); "equals" -> proxy === arguments?.get(0); "toString" -> key
                                else -> error("Unused context capability ${'$'}{method.name}")
                            } } as PluginContext
                        }, dependencies, collections)
                    val graph = OsgiCallerDefinitionGraph.create(registry, listOf(
                        binding("a-provider", "example.scan.owner.Owner", mapOf("b" to "b-v2-provider"), mapOf("checks" to listOf("trailing-provider", "todo-provider"))),
                        binding("b-v2-provider", "example.scan.trailing.Bv2", mapOf("c" to "c-provider")),
                        binding("c-provider", "example.scan.todo.CImpl"),
                        binding("trailing-provider", "example.scan.trailing.Trailing"),
                        binding("todo-provider", "example.scan.todo.Todo"),
                        binding("shared-operation", "example.scan.owner.SharedOperation"),
                        binding("shared-check", "shared-check"),
                        binding("top-factory", "top-factory", mapOf("c" to "c-provider")),
                        binding("object-factory", "object-factory", mapOf("c" to "c-provider")),
                        binding("object-overload", "object-overload"),
                        binding("companion-factory", "companion-factory", mapOf("c" to "c-provider")),
                        binding("static-factory", "static-factory", mapOf("c" to "c-provider")),
                        binding("zero", "zero"),
                        binding("defaulted", "defaulted")) + functionIds.map { id ->
                            binding(id, id, if (id in setOf("member-functions", "factory-member", "member-extension")) mapOf("c" to "c-provider") else emptyMap())
                        })
                    check(made.isEmpty()) { "Host preconstructed dependencies: ${'$'}made" }
                    check(factoryEvents.all { it == 0 } && functionEvents.isEmpty()) { "Creating definitions initialized objects/factories" }
                    val type = bundles.getValue("owner").loadClass("example.scan.owner.Owner")
                    val operation = OsgiOperations({ graph }, mapOf(type to "a-provider")).resolve(type)
                    val result = bundles.getValue("owner").loadClass("example.scan.owner.TypedCaller").getMethod("call", Any::class.java).invoke(null, operation)
                    check(result == listOf("a-provider", "b-v2-provider/c-provider", "trailing-provider", "todo-provider")) { result.toString() }
                    check(made == listOf("C", "Bv2", "trailing", "todo", "A")) { made.toString() }
                    val typedCaller = bundles.getValue("owner").loadClass("example.scan.owner.TypedCaller")
                    check(typedCaller.getMethod("checkNativeDefaults", Any::class.java).invoke(null, operation) == listOf("1/2", "7/2", "1/9", "7/8"))
                    val shared = graph.get("shared-operation")
                    check(shared === graph.get("shared-operation"))
                    check(typedCaller.getMethod("checkShared", Any::class.java).invoke(null, shared) == "shared-operation")
                    val sharedCheck = graph.get("shared-check")
                    check(sharedCheck === graph.get("shared-check"))
                    check(typedCaller.getMethod("checkFactory", Any::class.java).invoke(null, sharedCheck) == "shared-check")
                    val collectable = mutableListOf(WeakReference<Any>(operation), WeakReference<Any>(graph))
                    for (key in listOf("top-factory", "object-factory", "object-overload", "companion-factory", "static-factory", "zero", "defaulted")) {
                        val first = graph.get(key)
                        val second = graph.get(key)
                        check(first !== second) { "Factory cached its product: ${'$'}key" }
                        val expected = when (key) {
                            "zero" -> "zero"
                            "defaulted" -> "defaulted/source-default"
                            else -> key + "/" + if (key == "object-overload") "no-dependency" else "c-provider"
                        }
                        check(typedCaller.getMethod("checkFactory", Any::class.java).invoke(null, first) == expected)
                        collectable += WeakReference(first)
                        collectable += WeakReference(second)
                    }
                    check(factoryEvents.toList() == listOf(1, 1, 10, 1, 1)) { factoryEvents.toList().toString() }
                    val selectedFunctions = functionIds.associate { id ->
                        val reference = refs.getValue(id)
                        val provider = checkNotNull(registry.getService(reference))
                        val type = provider.serviceType
                        val parameters = provider.dependencies.map { it.parameter }
                        check(parameters == if (id in setOf("member-functions", "factory-member", "member-extension")) listOf("c") else emptyList<String>())
                        val gap = when (id) {
                            "generic-functions" -> "generic parameters/bounds"
                            "extension-functions", "member-extension" -> "extension receiver"
                            "context-functions" -> "context parameter"
                            else -> null
                        }
                        if (gap == null) check(reference.getProperty("lsprivilege.contract.shape.status") == "AVAILABLE")
                        else {
                            check(reference.getProperty("lsprivilege.contract.shape.status") == "UNAVAILABLE")
                            check(reference.getProperty("lsprivilege.operation.shape") == null)
                            check((reference.getProperty("lsprivilege.contract.shape.gaps") as String).contains(gap))
                        }
                        registry.ungetService(reference)
                        type to id
                    }
                    val functions = OsgiOperations({ graph }, selectedFunctions)
                    val functionResult = bundles.getValue("owner").loadClass("example.scan.consumer.FunctionConsumer")
                        .getMethod("call", Operations::class.java).invoke(null, functions)
                    check(functionResult == listOf("9", "6", "number:8", "text:x", "12", "15", "27", "8", "25", "36",
                        "member-functions/c-provider/normal", "member-functions/c-provider/suspended", "factory-member/c-provider/factory", "6", "a|b",
                        "generic", "text!?", "prefix/body", "member-extension/c-provider/text!?", "7/8")) { functionResult.toString() }
                    check(functionEvents == listOf("object", "companion", "receiver", "receiver", "receiver-factory", "receiver")) { functionEvents.toString() }
                    selectedFunctions.forEach { (type, _) -> collectable += WeakReference<Any>(functions.resolve(type)) }
                    check(registry.getServiceReference(PluginContext::class.java) == null)
                    check(registry.getServiceReferences(type.name, null).orEmpty().isEmpty())
                    return collectable
                }
                val references = callerGraph()
                var attempts = 0
                while (references.any { it.get() != null } && attempts++ < 100) {
                    System.gc(); ByteArray(1024 * 1024); Thread.sleep(25)
                }
                check(references.all { it.get() == null }) { "Caller graph/factory product collection was not observed while registry remained live" }
                check(registry.getServiceReferences(PluginDefinitionProvider::class.java, null).size == 32)
                println("CALLER_FACTORY_INJECTION_OK")
            } finally { framework.stop(); check(framework.waitForStop(5000).type != org.osgi.framework.FrameworkEvent.WAIT_TIMEDOUT) }
        }
    """
}
