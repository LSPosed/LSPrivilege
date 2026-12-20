package org.lsposed.lsprivilege.data.plugin

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeCloseException

class AndroidPluginHostBootstrapHostTest {
    @Test
    fun `top level Host close attempts every owner after an earlier failure`() {
        val first = AtomicInteger()
        val second = AtomicInteger()
        val third = AtomicInteger()

        val failure = assertFailsWith<PluginRuntimeCloseException> {
            closePluginHostRuntimeOwners(
                AutoCloseable { first.incrementAndGet(); error("attack close failed") },
                AutoCloseable { second.incrementAndGet() },
                AutoCloseable { third.incrementAndGet() },
            )
        }

        assertEquals(1, first.get())
        assertEquals(1, second.get())
        assertEquals(1, third.get())
        assertEquals(1, failure.failures.size)
    }
}
