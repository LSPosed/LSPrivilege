package org.lsposed.lsprivilege.plugin.host.osgi

import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.osgi.service.cm.Configuration
import org.osgi.service.cm.ConfigurationAdmin

class OsgiContextBindingTest {
    @Test fun failedUpdateDeletesOnlyOwnedFactoryConfigurationAndPreservesOriginalFailure() {
        val updateFailure = IllegalStateException("update failed")
        val deleteFailure = IllegalStateException("delete failed")
        var deleted = 0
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
        val failure = runCatching { OsgiContextBinding.prepare(admin, "example.Owner", "exact:owner") }.exceptionOrNull()
        assertSame(updateFailure, failure)
        assertEquals(listOf(deleteFailure), failure!!.suppressed.toList())
        assertEquals(1, deleted)
    }

    private fun <T> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T = type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments -> call(method.name, arguments ?: emptyArray()) },
    )
}
