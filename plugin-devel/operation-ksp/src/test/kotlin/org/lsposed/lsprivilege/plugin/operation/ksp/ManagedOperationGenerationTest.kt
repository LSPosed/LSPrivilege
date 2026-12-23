package org.lsposed.lsprivilege.plugin.operation.ksp

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Exercises generated SDK components in SCR; the test bundle wrapper is not the product packager. */
class ManagedOperationGenerationTest {
    @TempDir lateinit var project: Path

    @Test
    fun `KSP holder is constructed only by exact SCR context and preserves local calls and cleanup`() {
        Files.copy(Path.of(requireNotNull(System.getProperty("lsprivilege.plugin.api.jar"))), project.resolve("plugin-api.jar"))
        Files.copy(Path.of(requireNotNull(System.getProperty("lsprivilege.operation.processor.jar"))), project.resolve("operation-ksp.jar"))
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            rootProject.name = "managed-operation-scr"
            include(":plugin")
        """)
        write("build.gradle.kts", """
            plugins {
                application
                id("org.jetbrains.kotlin.jvm") version "2.5.0"
            }
            repositories { mavenCentral() }
            application { mainClass.set("checker.CheckKt") }
            val dsBundles by configurations.creating
            dependencies {
                implementation(files("plugin-api.jar"))
                implementation("org.apache.felix:org.apache.felix.framework:8.1.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                dsBundles("org.osgi:org.osgi.util.function:1.2.0") { isTransitive = false }
                dsBundles("org.osgi:org.osgi.util.promise:1.3.0") { isTransitive = false }
                dsBundles("org.osgi:org.osgi.service.component:1.5.1") { isTransitive = false }
                dsBundles("org.apache.felix:org.apache.felix.scr:2.3.0") { isTransitive = false }
            }
            tasks.named<JavaExec>("run") {
                dependsOn(":plugin:jar")
                args(project(":plugin").layout.buildDirectory.file("libs/plugin.jar").get().asFile.absolutePath)
                doFirst {
                    args(dsBundles.files.sortedBy { file -> when {
                        file.name.startsWith("org.osgi.util.function-") -> 0
                        file.name.startsWith("org.osgi.util.promise-") -> 1
                        file.name.startsWith("org.osgi.service.component-") -> 2
                        else -> 3
                    } }.map { it.absolutePath })
                }
            }
        """)
        write("plugin/build.gradle.kts", """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "2.5.0"
                id("com.google.devtools.ksp") version "2.3.14"
            }
            repositories { mavenCentral() }
            dependencies {
                implementation(files(rootProject.file("plugin-api.jar")))
                ksp(files(rootProject.file("operation-ksp.jar")))
            }
            ksp {
                arg("lsprivilege.pluginId", "fixture.sdk")
                arg("lsprivilege.groupId", "dev.fixture")
                arg("lsprivilege.moduleId", "main")
            }
            tasks.jar { archiveFileName.set("plugin.jar") }
        """)
        write("plugin/src/main/kotlin/fixture/Managed.kt", """
            package fixture
            import org.lsposed.lsprivilege.plugin.api.*
            object State {
                @JvmField var factories = 0
                @JvmField var constructors = 0
            }
            @Operation interface Managed {
                fun ordinary(value: Int): Int
                suspend fun suspended(value: String): String
            }
            class Target(val context: PluginContext) : Managed {
                init { State.constructors++ }
                override fun ordinary(value: Int) = value + 1
                override suspend fun suspended(value: String) = "suspend:" + value
            }
            @Contribution fun createManaged(context: PluginContext): Managed {
                State.factories++
                return Target(context)
            }
        """)
        write("src/main/kotlin/checker/Check.kt", checker)
        val result = GradleRunner.create().withProjectDir(project.toFile())
            .withArguments("run", "--stacktrace", "--no-configuration-cache").build()
        assertTrue(result.output.contains("MANAGED_SCR_OK"), result.output)

        // Remove the only contribution source without clean: KSP must remove generated resources too.
        Files.delete(project.resolve("plugin/src/main/kotlin/fixture/Managed.kt"))
        val afterDeletion = GradleRunner.create().withProjectDir(project.toFile())
            .withArguments(":plugin:jar", "--stacktrace", "--no-configuration-cache").build()
        assertTrue(afterDeletion.output.contains("BUILD SUCCESSFUL"), afterDeletion.output)
        JarFile(project.resolve("plugin/build/libs/plugin.jar").toFile()).use { jar ->
            val stale = jar.entries().asSequence().filter { !it.isDirectory && (
                it.name.startsWith("OSGI-INF/lsprivilege/") ||
                    it.name.startsWith("META-INF/lsprivilege/managed-operations/")
                ) }.map { it.name }.toList()
            assertTrue(stale.isEmpty(), "deleted contribution retained generated metadata: $stale")
        }
    }

    private fun write(relative: String, content: String) {
        val path = project.resolve(relative)
        Files.createDirectories(path.parent)
        Files.writeString(path, content.trimIndent())
    }

    private val checker = """
        package checker
        import java.nio.file.Files
        import java.nio.file.Path
        import java.util.Hashtable
        import java.util.jar.Attributes
        import java.util.jar.JarEntry
        import java.util.jar.JarFile
        import java.util.jar.JarOutputStream
        import java.util.jar.Manifest
        import kotlinx.coroutines.runBlocking
        import org.apache.felix.framework.FrameworkFactory
        import org.osgi.framework.Constants
        import org.lsposed.lsprivilege.plugin.api.*
        import org.lsposed.lsprivilege.plugin.api.internal.*

        fun main(args: Array<String>) {
            // Only SDK/Kotlin packages are shared. fixture.* is defined exclusively by its bundle.
            val shared = System.getProperty("java.class.path").split(java.io.File.pathSeparator)
                .map { java.io.File(it) }.filter { it.name == "plugin-api.jar" ||
                    it.name.startsWith("kotlin-stdlib") || it.name.startsWith("kotlinx-coroutines-core") }
                .flatMap { file -> JarFile(file).use { jar -> jar.entries().asSequence()
                    .map { it.name }.filter { it.endsWith(".class") && !it.startsWith("META-INF/") && it.contains('/') }
                    .map { it.substringBeforeLast('/').replace('/', '.') }.toList() } }.toSortedSet()
            check(shared.contains("org.lsposed.lsprivilege.plugin.api.internal"))
            check(shared.none { it.startsWith("fixture") || it.startsWith("org.osgi") })
            val raw = Path.of(args[0])
            val xmls = JarFile(raw.toFile()).use { jar -> jar.entries().asSequence()
                .filter { it.name.startsWith("OSGI-INF/lsprivilege/") && it.name.endsWith(".xml") }
                .map { it.name }.toList() }
            check(xmls.size == 1) { xmls }
            val bundlePath = raw.resolveSibling("managed-test-bundle.jar")
            val manifest = Manifest().apply { mainAttributes.apply {
                put(Attributes.Name.MANIFEST_VERSION, "1.0")
                putValue("Bundle-ManifestVersion", "2")
                putValue("Bundle-SymbolicName", "fixture.managed")
                putValue("Bundle-Version", "1.0.0")
                putValue("Import-Package", shared.joinToString(","))
                putValue("Service-Component", xmls.joinToString(","))
            } }
            JarOutputStream(Files.newOutputStream(bundlePath), manifest).use { out ->
                JarFile(raw.toFile()).use { jar -> jar.entries().asSequence()
                    .filter { !it.isDirectory && !it.name.equals("META-INF/MANIFEST.MF", true) }.forEach { entry ->
                        out.putNextEntry(JarEntry(entry.name))
                        jar.getInputStream(entry).use { it.copyTo(out) }
                        out.closeEntry()
                    } }
            }
            try {
                Class.forName("fixture.Managed")
                error("fixture leaked onto checker classpath")
            } catch (_: ClassNotFoundException) { }
            val framework = FrameworkFactory().newFramework(mapOf(
                Constants.FRAMEWORK_STORAGE to raw.resolveSibling("felix-storage").toString(),
                Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA to shared.joinToString(","),
                "felix.service.urlhandlers" to "false",
            ))
            framework.start()
            try {
                val bc = framework.bundleContext
                val dependencies = args.drop(1).map { bc.installBundle(Path.of(it).toUri().toString()).also { it.start() } }
                val component = dependencies.single { it.symbolicName == "org.osgi.service.component" }
                val factoryType = component.loadClass("org.osgi.service.component.ComponentFactory")
                val instanceType = component.loadClass("org.osgi.service.component.ComponentInstance")
                val bundle = bc.installBundle(bundlePath.toUri().toString()).also { it.start() }
                val state = bundle.loadClass("fixture.State")
                fun count(name: String) = state.getField(name).getInt(null)
                fun noConstruction() { check(count("factories") == 0 && count("constructors") == 0) }
                var generatedIndex = ""
                val holder = JarFile(raw.toFile()).use { jar ->
                    val indexEntry = jar.entries().asSequence().single {
                        !it.isDirectory && it.name.startsWith("META-INF/lsprivilege/managed-operations/") && it.name.endsWith(".json")
                    }
                    val index = jar.getInputStream(indexEntry).bufferedReader().readText()
                    generatedIndex = index
                    // Metadata checks are structural here; product packager admission is separate.
                    check(index.contains("\"schemaVersion\":1"))
                    check(index.contains("\"moduleId\":\"main\""))
                    val name = Regex("\"holderClass\":\"([^\"]+)\"").find(index)!!.groupValues[1]
                    check(index.contains("\"componentResource\":\"" + xmls.single() + "\""))
                    check(jar.getJarEntry(name.replace('.', '/') + ".class") != null)
                    val xml = jar.getInputStream(jar.getJarEntry(xmls.single())).bufferedReader().readText()
                    check(xml.contains("factory=\"" + name + "\""))
                    name
                }
                bundle.loadClass(holder)
                noConstruction()
                fun factories() = bc.getServiceReferences(factoryType.name, "(component.factory=" + holder + ")")?.toList().orEmpty()
                check(factories().isEmpty()) { "mandatory context must gate factory registration" }
                val hostContext = object : PluginContext {
                    override val plugin get() = error("unused")
                    override val module get() = error("unused")
                    override val operations get() = error("unused")
                    override val extensions get() = error("unused")
                    override val localization get() = error("unused")
                    override val resourceLibrary get() = error("unused")
                    override val artifacts get() = error("unused")
                    override val storage get() = error("unused")
                    override val files get() = error("unused")
                    override val settings get() = error("unused")
                    override fun logger(name: String) = error("unused")
                }
                var released = 0
                val cleanup = mutableListOf<Throwable>()
                val releaseFailure = IllegalStateException("release failure fixture")
                fun context(id: String) = object : ManagedOperationContext {
                    override val bindingId = id
                    override val pluginContext = hostContext
                    override fun release(contribution: GeneratedOperationContribution<*>, target: Any) {
                        released++
                        check(target.javaClass.getMethod("getContext").invoke(target) === hostContext)
                        throw releaseFailure
                    }
                    override fun reportCleanupFailure(error: Throwable) { cleanup += error }
                }
                val good = bc.registerService(ManagedOperationContext::class.java, context("expected"),
                    Hashtable<String, Any>().apply { put("lsprivilege.context.id", "expected") })
                val decoy = bc.registerService(ManagedOperationContext::class.java, context("decoy"),
                    Hashtable<String, Any>().apply { put("lsprivilege.context.id", "decoy") })
                val deadline = System.nanoTime() + 10_000_000_000L
                while (factories().isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
                val reference = factories().single()
                val factory = bc.getService(reference)
                val newInstance = factoryType.getMethod("newInstance", java.util.Dictionary::class.java)
                fun properties(id: String?, selected: String) = Hashtable<String, Any>().apply {
                    put("constructionContext.target", "(lsprivilege.context.id=" + selected + ")")
                    if (id != null) put("lsprivilege.context.id", id)
                }
                for (bad in listOf(properties(null, "expected"), properties("wrong", "expected"), properties("expected", "decoy"))) {
                    try {
                        val unexpected = newInstance.invoke(factory, bad)
                        instanceType.getMethod("dispose").invoke(unexpected)
                        error("mismatched context activated")
                    } catch (failure: java.lang.reflect.InvocationTargetException) {
                        check(failure.targetException.javaClass.name == "org.osgi.service.component.ComponentException")
                    }
                    noConstruction()
                }
                val instance = newInstance.invoke(factory, properties("expected", "expected"))
                val managed = instanceType.getMethod("getInstance").invoke(instance) as ManagedOperationInstance
                check(count("factories") == 1 && count("constructors") == 1)
                val target = managed.target
                check(target.javaClass.getMethod("getContext").invoke(target) === hostContext)
                val contribution = managed.contribution
                check(generatedIndex.contains("\"contractId\":\"" + contribution.contractId + "\""))
                check(generatedIndex.contains("\"shape\":\"" + contribution.shape + "\""))
                check(generatedIndex.contains("\"contributionClass\":\"" + contribution.javaClass.name + "\""))
                check(contribution.contractClass.classLoader !== PluginContext::class.java.classLoader)
                val proxy = contribution.createProxy(object : GeneratedOperationRoute {
                    override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                        contribution.localDispatcher.invokeBlocking(ref, target, arguments)
                    override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                        contribution.localDispatcher.invoke(ref, target, arguments)
                })
                val contract = contribution.contractClass
                check(contract.getMethod("ordinary", Int::class.javaPrimitiveType).invoke(proxy, 8) == 9)
                val suspendMethod = contract.methods.single { it.name == "suspended" }
                val value = runBlocking {
                    kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                        suspendMethod.invoke(proxy, "value", continuation)
                    }
                }
                check(value == "suspend:value")
                instanceType.getMethod("dispose").invoke(instance)
                check(released == 1 && cleanup.single() === releaseFailure)
                try { managed.target; error("disposed target remained available") }
                catch (expected: IllegalStateException) { check(expected.message!!.contains("not active")) }
                instanceType.getMethod("dispose").invoke(instance)
                check(released == 1)
                bc.ungetService(reference)
                decoy.unregister()
                good.unregister()
                println("MANAGED_SCR_OK")
            } finally {
                framework.stop()
                check(framework.waitForStop(10_000).type != org.osgi.framework.FrameworkEvent.WAIT_TIMEDOUT)
            }
        }
    """
}
