package org.lsposed.lsprivilege.plugin.host.osgi

import org.junit.Assert.*
import org.junit.Test
import org.osgi.framework.Bundle
import org.osgi.framework.namespace.BundleNamespace
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleCapability
import org.osgi.framework.wiring.BundleRequirement
import org.osgi.framework.wiring.BundleWire
import org.osgi.framework.wiring.BundleWiring
import java.lang.reflect.Proxy
import java.net.URL
import java.util.Collections

class AndroidBundleClassSpaceTest {
    @Test fun importedPackageMissDoesNotUsePrivateDuplicate() {
        val provider = WiringFixture("provider", setOf("sample"))
        val consumer = WiringFixture("consumer")
        consumer.importFrom(provider, "sample")
        var localCalls = 0
        val error = runCatching {
            consumer.space().loadClass("sample.Missing") { localCalls++; String::class.java }
        }.exceptionOrNull()
        assertTrue(error is ClassNotFoundException)
        assertEquals(0, localCalls)
    }

    @Test fun requireBundleSearchesExportsInOrderAndThenLocal() {
        val first = WiringFixture("first", setOf("sample"))
        val second = WiringFixture("second", setOf("sample"))
        val consumer = WiringFixture("consumer")
        val visited = mutableListOf<String>()
        first.lookup = { visited += "first"; throw ClassNotFoundException(it) }
        second.lookup = { visited += "second"; String::class.java }
        consumer.require(first)
        consumer.require(second)
        assertSame(String::class.java, consumer.space().loadClass("sample.Type") { error("local duplicate") })
        assertEquals(listOf("first", "second"), visited)
        visited.clear()
        assertSame(Int::class.java, consumer.space().loadClass("private.Type") { Int::class.java })
        assertTrue(visited.isEmpty())
    }

    @Test fun reexportIsVisibleButPrivateRequiredBundleIsNot() {
        val leaf = WiringFixture("leaf", setOf("sample"))
        val facade = WiringFixture("facade")
        val consumer = WiringFixture("consumer")
        facade.lookup = { String::class.java }
        consumer.require(facade)
        facade.require(leaf, reexport = false)
        assertSame(Int::class.java, consumer.space().loadClass("sample.Type") { Int::class.java })
        facade.required.clear()
        facade.require(leaf, reexport = true)
        assertSame(String::class.java, consumer.space().loadClass("sample.Type") { error("private fallback") })
    }

    @Test fun resourcesKeepFrozenOrderWithoutConsultingTheCurrentRevision() {
        val consumer = WiringFixture("consumer")
        val first = URL("file:/provider/resource")
        val second = URL("file:/local/resource")
        consumer.resources = { listOf(first, second) }
        assertEquals(listOf(first, second), consumer.space().getResources("sample/resource") { Collections.enumeration(consumer.resources(it)) }.toList())
        assertEquals(first, consumer.space().getResource("sample/resource") { consumer.resources(it).firstOrNull() })
        val retained = consumer.space()
        consumer.resources = { consumer.current = WiringFixture("replacement").wiring; listOf(second) }
        assertEquals(listOf(second), retained.getResources("sample/resource") { Collections.enumeration(consumer.resources(it)) }.toList())
    }

    private class WiringFixture(val name: String, val exports: Set<String> = emptySet()) {
        val imports = mutableListOf<BundleWire>()
        val required = mutableListOf<BundleWire>()
        private val providers = linkedSetOf<WiringFixture>()
        fun importFrom(provider: WiringFixture, packageName: String) { imports += wire(provider, packageName); providers += provider }
        fun require(provider: WiringFixture, reexport: Boolean = false) { required += wire(provider, reexport = reexport); providers += provider }
        var lookup: (String) -> Class<*> = { throw ClassNotFoundException(it) }
        var resources: (String) -> List<URL> = { emptyList() }
        var current: BundleWiring? = null
        val bundle: Bundle = proxy(Bundle::class.java) { method, arguments ->
            when (method) {
                "adapt" -> current
                "getLocation" -> name
                "loadClass" -> lookup(arguments[0] as String)
                "getResources" -> Collections.enumeration(resources(arguments[0] as String))
                else -> error("Unexpected bundle operation $method")
            }
        }
        private val loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String): Class<*> = lookup(name)
            override fun getResource(name: String): URL? = resources(name).firstOrNull()
            override fun getResources(name: String): java.util.Enumeration<URL> = Collections.enumeration(resources(name))
        }
        val wiring: BundleWiring = proxy(BundleWiring::class.java) { method, arguments ->
            when (method) {
                "getBundle" -> bundle
                "getClassLoader" -> loader
                "getRequiredWires" -> if (arguments[0] == PackageNamespace.PACKAGE_NAMESPACE) imports else required
                "getCapabilities" -> exports.map { capability(it) }
                else -> error("Unexpected wiring operation $method")
            }
        }.also { current = it }
        fun space(): AndroidBundleClassSpace {
            val fixtures = linkedSetOf<WiringFixture>()
            fun collect(fixture: WiringFixture) { if (fixtures.add(fixture)) fixture.providers.forEach(::collect) }
            collect(this)
            val graph = AndroidClassSpaceGraph()
            graph.capture(fixtures.associate { it.wiring to AndroidClassSpaceTarget(it.name, it.loader) })
            return AndroidBundleClassSpace(graph, name, javaClass.classLoader!!)
        }
    }

    companion object {
        private fun capability(packageName: String): BundleCapability = proxy(BundleCapability::class.java) { method, _ ->
            when (method) {
                "getAttributes" -> mapOf(PackageNamespace.PACKAGE_NAMESPACE to packageName)
                "getDirectives" -> emptyMap<String, String>()
                else -> error("Unexpected capability operation $method")
            }
        }
        private fun wire(provider: WiringFixture, packageName: String? = null, reexport: Boolean = false): BundleWire {
            val requirement = proxy(BundleRequirement::class.java) { method, _ ->
                check(method == "getDirectives")
                if (reexport) mapOf(BundleNamespace.REQUIREMENT_VISIBILITY_DIRECTIVE to BundleNamespace.VISIBILITY_REEXPORT) else emptyMap<String, String>()
            }
            return proxy(BundleWire::class.java) { method, _ ->
                when (method) {
                    "getProviderWiring" -> provider.wiring
                    "getCapability" -> capability(requireNotNull(packageName))
                    "getRequirement" -> requirement
                    else -> error("Unexpected wire operation $method")
                }
            }
        }
        private fun <T> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T = type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, arguments ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(instance)
                    "equals" -> instance === arguments?.get(0)
                    "toString" -> type.simpleName
                    else -> call(method.name, arguments ?: emptyArray())
                }
            },
        )
    }
}
