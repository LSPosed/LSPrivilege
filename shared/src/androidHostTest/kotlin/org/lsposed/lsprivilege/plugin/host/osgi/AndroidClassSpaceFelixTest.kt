package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.framework.FrameworkFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.osgi.framework.Bundle
import org.osgi.framework.BundleActivator
import org.osgi.framework.Constants
import org.osgi.framework.connect.ConnectContent
import org.osgi.framework.connect.ConnectModule
import org.osgi.framework.connect.ModuleConnector
import org.osgi.framework.launch.Framework
import org.osgi.framework.wiring.BundleWiring
import org.osgi.framework.wiring.FrameworkWiring
import java.util.jar.JarFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLClassLoader
import java.net.URL
import java.util.Enumeration
import java.util.Optional
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/** Real Felix wiring, with only the device DEX definition replaced by ordinary JVM class bytes. */
class AndroidClassSpaceFelixTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var connector: FixtureConnector
    private val fixturePackage = "org.lsposed.lsprivilege.plugin.host.osgi.fixture"

    @Test fun exportFiltersConstrainImportedAndRequiredConsumersButNotProviderItself() {
        withFramework { framework ->
            val provider = installJar(framework, "provider", providerJar())
            val imported = install(framework, "imported", mapOf(Constants.IMPORT_PACKAGE to fixturePackage))
            val required = install(framework, "required", mapOf(Constants.REQUIRE_BUNDLE to "provider"))
            assertTrue(framework.adapt(FrameworkWiring::class.java).resolveBundles(listOf(provider, imported, required)))
            connector.freeze(framework)
            val allowed = provider.loadClass("$fixturePackage.Allowed")
            assertEquals("$fixturePackage.AllowedHidden", provider.loadClass("$fixturePackage.AllowedHidden").name)
            assertEquals("$fixturePackage.Other", provider.loadClass("$fixturePackage.Other").name)
            for (bundle in listOf(imported, required)) {
                val space = connector.space(bundle.location)
                assertSame(allowed, space.loadClass("$fixturePackage.Allowed") { error("unexpected local lookup") })
                for (hidden in listOf("AllowedHidden", "Other")) {
                    var localCalls = 0
                    val error = runCatching {
                        space.loadClass("$fixturePackage.$hidden") { localCalls++; throw ClassNotFoundException(it) }
                    }.exceptionOrNull()
                    assertTrue(error is ClassNotFoundException)
                    assertEquals(if (bundle === imported) 0 else 1, localCalls)
                }
            }
        }
    }

    @Test fun connectResourcesWorkFromBundleAndLoaderAndKeepImportsAtomic() {
        val packagePath = fixturePackage.replace('.', '/')
        val entries = mapOf(
            "$packagePath/shared.txt" to "consumer duplicate".toByteArray(),
            "$packagePath/missing.txt" to "private duplicate".toByteArray(),
            "own/late.txt" to "late".toByteArray(),
        )
        withConnectedConsumer(mapOf(Constants.IMPORT_PACKAGE to fixturePackage), entries, { framework ->
            installJar(framework, "provider", providerJar())
        }) { framework, consumer, loader ->
            val provider = framework.bundleContext.getBundle("provider")
            assertSame(provider.loadClass("$fixturePackage.Allowed"), consumer.loadClass("$fixturePackage.Allowed"))
            assertEquals("provider", text(consumer.getResource("$packagePath/shared.txt")))
            assertEquals("provider", text(loader.getResource("$packagePath/shared.txt")))
            assertEquals(listOf("provider"), loader.getResources("$packagePath/shared.txt").toList().map(::text))
            assertEquals(listOf("provider"), consumer.getResources("$packagePath/shared.txt").toList().map(::text))
            assertEquals("late", text(consumer.getResource("own/late.txt")))
            assertEquals("late", text(loader.getResource("own/late.txt")))
            assertEquals(listOf("late"), loader.getResources("own/late.txt").toList().map(::text))
            assertNull(loader.getResource("$packagePath/missing.txt"))
            assertNull(consumer.getResource("$packagePath/missing.txt"))
            assertFalse(loader.getResources("$packagePath/missing.txt").hasMoreElements())
        }
    }

    @Test fun requiredBundleResourcesPreserveReexportOrderAndLocalSplitPackage() {
        val path = fixturePackage.replace('.', '/')
        withConnectedConsumer(mapOf(Constants.REQUIRE_BUNDLE to "facade,second"), mapOf(
            "$path/shared.txt" to "local".toByteArray(), "$path/local.txt" to "local only".toByteArray(),
        ), { framework ->
            installJar(framework, "provider", providerJar())
            install(framework, "facade", mapOf(Constants.REQUIRE_BUNDLE to "provider;visibility:=reexport"))
            installJar(framework, "second", jar(
                headers("second") + (Constants.EXPORT_PACKAGE to fixturePackage), mapOf("$path/shared.txt" to "second".toByteArray()),
            ))
        }) { _, consumer, loader ->
            assertEquals("provider", text(consumer.getResource("$path/shared.txt")))
            assertEquals("provider", text(loader.getResource("$path/shared.txt")))
            assertEquals(listOf("provider", "second", "local"), loader.getResources("$path/shared.txt").toList().map(::text))
            assertEquals(listOf("provider", "second", "local"), consumer.getResources("$path/shared.txt").toList().map(::text))
            assertEquals("local only", text(consumer.getResource("$path/local.txt")))
            assertEquals("local only", text(loader.getResource("$path/local.txt")))
        }
    }

    @Test fun privateRequiredBundleDoesNotExposeItsDependenciesResources() {
        val path = fixturePackage.replace('.', '/')
        withConnectedConsumer(mapOf(Constants.REQUIRE_BUNDLE to "privateFacade"), mapOf(
            "$path/shared.txt" to "local".toByteArray(),
        ), { framework ->
            installJar(framework, "provider", providerJar())
            install(framework, "privateFacade", mapOf(Constants.REQUIRE_BUNDLE to "provider"))
        }) { _, consumer, loader ->
            assertEquals("local", text(consumer.getResource("$path/shared.txt")))
            assertEquals("local", text(loader.getResource("$path/shared.txt")))
            assertEquals(listOf("local"), loader.getResources("$path/shared.txt").toList().map(::text))
        }
    }

    private fun text(url: URL?): String = requireNotNull(url).openStream().bufferedReader().use { it.readText() }

    private fun withConnectedConsumer(
        extraHeaders: Map<String, String>,
        entries: Map<String, ByteArray>,
        installProviders: (Framework) -> Unit,
        action: (Framework, Bundle, ClassLoader) -> Unit,
    ) {
        withFramework { framework ->
            installProviders(framework)
            val consumer = installJar(framework, "connected", jar(headers("connected") + extraHeaders, entries))
            assertTrue(framework.adapt(FrameworkWiring::class.java).resolveBundles(framework.bundleContext.bundles.toList()))
            connector.freeze(framework)
            val loader = connector.owned("connected")
            action(framework, consumer, loader)
        }
    }

    private fun withFramework(action: (Framework) -> Unit) {
        connector = FixtureConnector()
        val framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path), connector)
        try { framework.start(); action(framework) } finally {
            framework.stop(); framework.waitForStop(10_000)
            connector.close()
        }
    }

    private fun install(framework: Framework, name: String, extra: Map<String, String>): Bundle =
        installJar(framework, name, jar(headers(name) + extra, emptyMap()))

    private fun installJar(framework: Framework, name: String, bytes: ByteArray): Bundle {
        connector.add(name, bytes)
        return framework.bundleContext.installBundle(name)
    }

    /** JVM byte definition substitutes only DEX; every non-Host target is fixture-connector owned. */
    private inner class FixtureConnector : ModuleConnector, AutoCloseable {
        private val graph = AndroidClassSpaceGraph()
        private val archives = linkedMapOf<String, File>()
        private val loaders = linkedMapOf<String, URLClassLoader>()
        fun add(location: String, bytes: ByteArray) { archives[location] = temporary.newFile().apply { writeBytes(bytes) } }
        fun space(location: String) = AndroidBundleClassSpace(graph, location, javaClass.classLoader!!)
        fun owned(location: String): URLClassLoader = loaders.getOrPut(location) {
            val space = space(location)
            object : URLClassLoader(arrayOf(archives.getValue(location).toURI().toURL()), javaClass.classLoader) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> = space.loadClass(name) {
                    synchronized(this) { findLoadedClass(it) ?: findClass(it) }
                }
                override fun getResource(name: String): URL? = space.getResource(name) { super.findResource(it) }
                override fun getResources(name: String): Enumeration<URL> = space.getResources(name) { super.findResources(it) }
            }
        }
        fun freeze(framework: Framework) {
            archives.keys.forEach(::owned)
            val targets = archives.keys.associate { location ->
                framework.bundleContext.getBundle(location).adapt(BundleWiring::class.java) to AndroidClassSpaceTarget(location, owned(location))
            } + (framework.adapt(BundleWiring::class.java) to AndroidClassSpaceTarget("host", javaClass.classLoader!!))
            graph.capture(targets)
        }
        override fun initialize(storage: File, configuration: Map<String, String>) = Unit
        override fun newBundleActivator(): Optional<BundleActivator> = Optional.empty()
        override fun connect(location: String): Optional<ConnectModule> {
            val archive = archives[location] ?: return Optional.empty()
            val content = object : ConnectContent {
                override fun open() = Unit
                override fun close() = Unit
                override fun getHeaders(): Optional<Map<String, String>> = Optional.of(JarFile(archive).use { jar ->
                    jar.manifest.mainAttributes.entries.associate { it.key.toString() to it.value.toString() }
                })
                override fun getEntries(): Iterable<String> = JarFile(archive).use { jar -> jar.entries().toList().map { it.name } }
                override fun getEntry(path: String): Optional<ConnectContent.ConnectEntry> {
                    val bytes = JarFile(archive).use { jar -> jar.getJarEntry(path)?.let { jar.getInputStream(it).use { input -> input.readBytes() } } }
                        ?: return Optional.empty()
                    return Optional.of(object : ConnectContent.ConnectEntry {
                        override fun getName() = path
                        override fun getContentLength() = bytes.size.toLong()
                        override fun getLastModified() = 0L
                        override fun getInputStream() = ByteArrayInputStream(bytes)
                    })
                }
                override fun getClassLoader(): Optional<ClassLoader> = Optional.of(owned(location))
            }
            return Optional.of(ConnectModule { content })
        }
        override fun close() { loaders.values.forEach { it.close() } }
    }

    private fun providerJar(): ByteArray {
        val entries = listOf("Allowed", "AllowedHidden", "Other").associate { name ->
            val path = "${fixturePackage.replace('.', '/')}/$name.class"
            path to requireNotNull(javaClass.classLoader!!.getResourceAsStream(path)).use { it.readBytes() }
        } + ("${fixturePackage.replace('.', '/')}/shared.txt" to "provider".toByteArray())
        return jar(headers("provider") + (Constants.EXPORT_PACKAGE to "$fixturePackage;include:=\"Allowed*\";exclude:=\"*Hidden\""), entries)
    }

    private fun headers(name: String) = mapOf(
        Constants.BUNDLE_MANIFESTVERSION to "2", Constants.BUNDLE_SYMBOLICNAME to name, Constants.BUNDLE_VERSION to "1.0.0",
    )

    private fun jar(headers: Map<String, String>, entries: Map<String, ByteArray>): ByteArray {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            headers.forEach { (key, value) -> mainAttributes.putValue(key, value) }
        }
        return ByteArrayOutputStream().also { bytes ->
            JarOutputStream(bytes, manifest).use { archive ->
                entries.forEach { (path, content) -> archive.putNextEntry(JarEntry(path)); archive.write(content); archive.closeEntry() }
            }
        }.toByteArray()
    }
}
