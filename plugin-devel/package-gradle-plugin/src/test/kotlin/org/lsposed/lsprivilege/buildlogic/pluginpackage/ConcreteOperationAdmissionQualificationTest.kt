package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Manifest
import java.util.zip.ZipFile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Candidate all-open/admission model only; no production gate or generator is installed. */
class ConcreteOperationAdmissionQualificationTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `SCR publishes original concrete type with one instance and permits survive suspension and close`() {
        val author = AndroidPluginBuildTest().apply { this.directory = this@ConcreteOperationAdmissionQualificationTest.directory }
        author.fixture()
        val build = directory.resolve("owner/build.gradle.kts")
        Files.writeString(build, Files.readString(build).replace(
            "add(\"androidPluginProcessor\", \"org.lsposed.lsprivilege.test:operation-processor:1.0\")", "") + """
            dependencies { compileOnly("org.osgi:org.osgi.service.component.annotations:1.5.1") }
        """.trimIndent())
        author.write("owner/bnd.bnd", "")
        Files.delete(directory.resolve("owner/src/main/resources/OSGI-INF/native.xml"))
        val business = """
            package qualification.operation
            import kotlinx.coroutines.CompletableDeferred
            import org.lsposed.lsprivilege.plugin.api.Operation
            @Operation
            class ConcreteOperation {
                init { CandidateGate.instances++ }
                fun normal(value: Int): Int { CandidateGate.bodyCalls++; return value + 1 }
                suspend fun delayed(started: CompletableDeferred<Unit>, resume: CompletableDeferred<Unit>, fail: Boolean): Int {
                    CandidateGate.bodyCalls++
                    started.complete(Unit)
                    resume.await()
                    check(!fail) { "business failure" }
                    return 42
                }
            }
        """.trimIndent()
        assertFalse(Regex("\\bopen\\b|@Contribution").containsMatchIn(business))
        author.write("owner/src/main/kotlin/example/scan/owner/Owner.kt", business)
        author.write("owner/src/main/kotlin/qualification/operation/GeneratedCandidate.kt", candidate())
        val settings = directory.resolve("settings.gradle.kts")
        Files.writeString(settings, Files.readString(settings) + "\ninclude(\"probe\")\n")
        author.write("probe/build.gradle.kts", """
            plugins { id("org.jetbrains.kotlin.jvm"); application }
            dependencies {
                implementation("org.apache.felix:org.apache.felix.framework:8.1.0")
                implementation("org.lsposed.lsprivilege.test:sdk-api:1.0")
                runtimeOnly("org.apache.felix:org.apache.felix.scr:2.3.0")
                runtimeOnly("org.osgi:org.osgi.service.component:1.5.1")
                runtimeOnly("org.osgi:org.osgi.util.function:1.2.0")
                runtimeOnly("org.osgi:org.osgi.util.promise:1.3.0")
            }
            application { mainClass.set("qualification.ProbeKt") }
            tasks.named<JavaExec>("run") { dependsOn(":owner:jar"); args(rootProject.projectDir.absolutePath) }
        """)
        author.write("probe/src/main/kotlin/qualification/Probe.kt", probe())
        val result = author.run(":owner:androidPluginDistribution", ":probe:run")
        assertTrue(result.output.contains("CONCRETE_OPERATION_ADMISSION_OK"), result.output)
        ZipFile(directory.resolve("owner/build/outputs/android-plugin/owner-1.0.0-android.jar").toFile()).use { jar ->
            assertNotNull(jar.getEntry("classes.dex"))
            val manifest = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
            val paths = manifest.mainAttributes.getValue("Service-Component").split(',').map(String::trim)
            assertEquals(1, paths.size)
            val xml = jar.getInputStream(jar.getEntry(paths.single())).bufferedReader().use { it.readText() }
            assertTrue(xml.contains("qualification.operation.ConcreteOperation"), xml)
            assertFalse(xml.contains("ManagedOperationHolder"))
        }
    }

    private fun candidate() = """
        package qualification.operation
        import kotlinx.coroutines.*
        import org.osgi.service.component.annotations.Component

        // Explicitly hand-written candidate generated output; this is not a KSP claim.
        @Component(service = [ConcreteOperation::class])
        class GeneratedCandidate : ConcreteOperation() {
            override fun normal(value: Int): Int {
                CandidateGate.acquire()
                try { return super.normal(value) } finally { CandidateGate.release() }
            }
            override suspend fun delayed(started: CompletableDeferred<Unit>, resume: CompletableDeferred<Unit>, fail: Boolean): Int {
                CandidateGate.acquire()
                try { return super.delayed(started, resume, fail) } finally { CandidateGate.release() }
            }
        }

        // Candidate owner model only, deliberately independent of production ScopedOperations.
        object CandidateGate {
            var instances = 0
            var bodyCalls = 0
            var inFlight = 0
            var releases = 0
            private var accepting = true
            @Synchronized fun acquire() { check(accepting) { "closing" }; inFlight++ }
            @Synchronized fun release() { check(inFlight > 0); inFlight--; releases++ }
            @Synchronized fun close() { accepting = false }
        }

        object TypedAssertions {
            @JvmStatic fun run(value: Any) = runBlocking {
                // This cast and all calls execute in the installed bundle's actual class space.
                val cached = value as ConcreteOperation
                check(cached.javaClass.superclass === ConcreteOperation::class.java)
                check(!java.lang.reflect.Modifier.isFinal(ConcreteOperation::class.java.modifiers))
                check(CandidateGate.instances == 1)
                check(cached.normal(6) == 7)
                check(CandidateGate.releases == 1 && CandidateGate.inFlight == 0)
                supervisorScope {
                    val started = CompletableDeferred<Unit>()
                    val resume = CompletableDeferred<Unit>()
                    val failure = async(start = CoroutineStart.UNDISPATCHED) { cached.delayed(started, resume, true) }
                    started.await()
                    check(CandidateGate.inFlight == 1 && CandidateGate.releases == 1)
                    resume.complete(Unit)
                    val error = runCatching { failure.await() }.exceptionOrNull()
                    check(error is IllegalStateException && error.message == "business failure")
                }
                check(CandidateGate.releases == 2 && CandidateGate.inFlight == 0)
                val started = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                val pending = async(start = CoroutineStart.UNDISPATCHED) { cached.delayed(started, resume, false) }
                started.await()
                CandidateGate.close()
                check(CandidateGate.inFlight == 1 && CandidateGate.releases == 2)
                resume.complete(Unit)
                check(pending.await() == 42)
                check(CandidateGate.inFlight == 0 && CandidateGate.releases == 3)
                val calls = CandidateGate.bodyCalls
                check(runCatching { cached.normal(0) }.exceptionOrNull()?.message == "closing")
                check(runCatching { cached.delayed(CompletableDeferred(), CompletableDeferred(), false) }.exceptionOrNull()?.message == "closing")
                check(CandidateGate.bodyCalls == calls && CandidateGate.releases == 3 && CandidateGate.instances == 1)
            }
        }
    """

    private fun probe() = """
        package qualification
        import java.io.File
        import java.util.jar.Manifest
        import java.util.zip.ZipFile
        import org.apache.felix.framework.FrameworkFactory
        fun main(args: Array<String>) {
            val root = File(args.single())
            val runtime = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
            check(runtime.none { it.name == "owner-1.0.0.jar" })
            val packages = linkedMapOf<String, String>()
            runtime.filter { it.extension == "jar" }.forEach { file ->
                ZipFile(file).use { jar ->
                    val manifest = jar.getEntry("META-INF/MANIFEST.MF")?.let { jar.getInputStream(it).use(::Manifest) }
                    val version = manifest?.mainAttributes?.getValue("Bundle-Version") ?: "1.0.0"
                    jar.entries().asSequence().map { it.name }
                        .filter { it.endsWith(".class") && '/' in it && !it.startsWith("META-INF/") && !it.startsWith("org/osgi/") && !it.startsWith("org/apache/felix/") }
                        .map { it.substringBeforeLast('/').replace('/', '.') }.forEach { name ->
                            check(!name.startsWith("qualification.operation"))
                            packages[name] = if (name == "kotlin" || name.startsWith("kotlin.")) KotlinVersion.CURRENT.toString() else version
                        }
                }
            }
            val framework = FrameworkFactory().newFramework(mapOf(
                "org.osgi.framework.storage" to File(root, "admission-cache").path,
                "org.osgi.framework.bundle.parent" to "framework",
                "org.osgi.framework.system.packages.extra" to packages.entries.joinToString(",") { "${'$'}{it.key};version=${'$'}{it.value}" },
                // JVM qualification only: not a claim that this process is Android.
                "org.osgi.framework.system.capabilities.extra" to "org.lsposed.lsprivilege.android;sdk:Long=37"
            ))
            try {
                framework.start()
                val context = framework.bundleContext
                listOf("org.osgi.util.function-", "org.osgi.util.promise-", "org.osgi.service.component-", "org.apache.felix.scr-").forEach { prefix ->
                    val file = runtime.single { it.name.startsWith(prefix) }
                    file.inputStream().use { context.installBundle(file.toURI().toString(), it) }.start()
                }
                val jar = File(root, "owner/build/libs/owner-1.0.0.jar")
                val bundle = jar.inputStream().use { context.installBundle(jar.toURI().toString(), it) }
                bundle.start()
                val type = bundle.loadClass("qualification.operation.ConcreteOperation")
                val deadline = System.nanoTime() + 10_000_000_000L
                var reference = context.getServiceReference(type.name)
                while (reference == null) {
                    check(System.nanoTime() < deadline) { "concrete service was not published" }
                    Thread.sleep(10); reference = context.getServiceReference(type.name)
                }
                val service = requireNotNull(context.getService(reference))
                check(type.isInstance(service))
                bundle.loadClass("qualification.operation.TypedAssertions").getMethod("run", Any::class.java).invoke(null, service)
                context.ungetService(reference)
                println("CONCRETE_OPERATION_ADMISSION_OK")
            } finally {
                framework.stop()
                check(framework.waitForStop(5000).type != org.osgi.framework.FrameworkEvent.WAIT_TIMEDOUT)
            }
        }
    """
}
