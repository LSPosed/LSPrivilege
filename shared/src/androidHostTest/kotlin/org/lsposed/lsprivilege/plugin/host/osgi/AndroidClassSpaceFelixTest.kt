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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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
    private val fixturePackage = "org.lsposed.lsprivilege.plugin.host.osgi.fixture"

    @Test fun exportFiltersConstrainImportedAndRequiredConsumersButNotProviderItself() {
        withFramework { framework ->
            val provider = framework.bundleContext.installBundle("provider", ByteArrayInputStream(providerJar()))
            val imported = install(framework, "imported", mapOf(Constants.IMPORT_PACKAGE to fixturePackage))
            val required = install(framework, "required", mapOf(Constants.REQUIRE_BUNDLE to "provider"))
            assertTrue(framework.adapt(FrameworkWiring::class.java).resolveBundles(listOf(provider, imported, required)))
            val allowed = provider.loadClass("$fixturePackage.Allowed")
            assertEquals("$fixturePackage.AllowedHidden", provider.loadClass("$fixturePackage.AllowedHidden").name)
            assertEquals("$fixturePackage.Other", provider.loadClass("$fixturePackage.Other").name)
            for (bundle in listOf(imported, required)) {
                val space = AndroidBundleClassSpace(bundle.adapt(BundleWiring::class.java), javaClass.classLoader!!)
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

    @Test fun connectResourceLookupUsesFelixContentWithoutCallingBackIntoLoader() {
        lateinit var framework: Framework
        var resourceCallbacks = 0
        val packagePath = fixturePackage.replace('.', '/')
        val entries = mapOf("$packagePath/shared.txt" to "consumer duplicate".toByteArray(), "own/late.txt" to "late".toByteArray())
        lateinit var loader: ClassLoader
        val content = object : ConnectContent {
            override fun open() = Unit
            override fun close() = Unit
            override fun getHeaders(): Optional<Map<String, String>> = Optional.of(headers("connected") + (Constants.IMPORT_PACKAGE to fixturePackage))
            override fun getEntries(): Iterable<String> = entries.keys
            override fun getEntry(path: String): Optional<ConnectContent.ConnectEntry> {
                val bytes = entries[path] ?: return Optional.empty()
                return Optional.of(object : ConnectContent.ConnectEntry {
                    override fun getName() = path
                    override fun getContentLength() = bytes.size.toLong()
                    override fun getLastModified() = 0L
                    override fun getInputStream() = ByteArrayInputStream(bytes)
                })
            }
            override fun getClassLoader(): Optional<ClassLoader> {
                return Optional.of(loader)
            }
        }
        val connector = object : ModuleConnector {
            override fun initialize(storage: File, configuration: Map<String, String>) = Unit
            override fun newBundleActivator(): Optional<BundleActivator> = Optional.empty()
            override fun connect(location: String): Optional<ConnectModule> =
                if (location == "connected") Optional.of(ConnectModule { content }) else Optional.empty()
        }
        framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path), connector)
        try {
            framework.start()
            val provider = framework.bundleContext.installBundle("provider", ByteArrayInputStream(providerJar()))
            val consumer = framework.bundleContext.installBundle("connected")
            assertTrue(framework.adapt(FrameworkWiring::class.java).resolveBundles(listOf(provider, consumer)))
            val space = AndroidBundleClassSpace(consumer.adapt(BundleWiring::class.java), javaClass.classLoader!!)
            loader = object : ClassLoader(javaClass.classLoader) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> = space.loadClass(name) { throw ClassNotFoundException(it) }
                override fun getResource(name: String): URL? { resourceCallbacks++; check(resourceCallbacks <= 1); return space.getResource(name) }
                override fun getResources(name: String): Enumeration<URL> { resourceCallbacks++; check(resourceCallbacks <= 1); return space.getResources(name) }
            }
            assertSame(loader, consumer.adapt(BundleWiring::class.java).classLoader)
            assertSame(provider.loadClass("$fixturePackage.Allowed"), consumer.loadClass("$fixturePackage.Allowed"))
            assertEquals(listOf("provider"), loader.getResources("$packagePath/shared.txt").toList().map { it.openStream().bufferedReader().use { reader -> reader.readText() } })
            assertEquals(1, resourceCallbacks)
            resourceCallbacks = 0
            assertEquals("late", loader.getResource("own/late.txt")!!.openStream().bufferedReader().use { it.readText() })
            assertEquals(1, resourceCallbacks)
        } finally {
            framework.stop()
            framework.waitForStop(10_000)
        }
    }

    private fun withFramework(action: (Framework) -> Unit) {
        val framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path))
        try { framework.start(); action(framework) } finally { framework.stop(); framework.waitForStop(10_000) }
    }

    private fun install(framework: Framework, name: String, extra: Map<String, String>): Bundle =
        framework.bundleContext.installBundle(name, ByteArrayInputStream(jar(headers(name) + extra, emptyMap())))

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
