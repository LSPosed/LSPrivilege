package org.lsposed.lsprivilege.plugin.host.osgi

import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.osgi.framework.BundleContext
import org.osgi.framework.ServiceReference
import org.osgi.framework.ServiceRegistration
import org.osgi.service.cm.Configuration
import org.osgi.service.cm.ConfigurationAdmin

class OsgiContextBindingTest {
    @Test fun failedUpdateDeletesOnlyOwnedFactoryConfigurationAndPreservesOriginalFailure() {
        val updateFailure = IllegalStateException("update failed")
        val deleteFailure = IllegalStateException("delete failed")
        var deleted = 0
        var unregistered = 0
        val configuration = proxy(Configuration::class.java) { name, _ ->
            when (name) {
                "update" -> throw updateFailure
                "delete" -> { deleted++; throw deleteFailure }
                else -> error("Unexpected configuration call $name")
            }
        }
        val admin = proxy(ConfigurationAdmin::class.java) { name, args ->
            assertEquals("createFactoryConfiguration", name)
            assertEquals(listOf("example.Owner", "exact:owner"), args.toList())
            configuration
        }
        val reference = proxy(ServiceReference::class.java) { name, _ ->
            assertEquals("getProperty", name); 42L
        }
        val registration = proxy(ServiceRegistration::class.java) { name, _ ->
            when (name) {
                "getReference" -> reference
                "unregister" -> { unregistered++; null }
                else -> error("Unexpected registration call $name")
            }
        }
        val context = proxy(BundleContext::class.java) { name, _ ->
            assertEquals("registerService", name); registration
        }
        val plugin = proxy(PluginContext::class.java) { _, _ -> error("Context must not be invoked during binding") }
        val failure = runCatching { OsgiContextBinding.prepare(context, admin, "example.Owner", "exact:owner", plugin) }.exceptionOrNull()
        assertSame(updateFailure, failure)
        assertEquals(listOf(deleteFailure), failure!!.suppressed.toList())
        assertEquals(1, deleted)
        assertEquals(1, unregistered)
    }

    private fun <T> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T = type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments -> call(method.name, arguments ?: emptyArray()) },
    )
}
