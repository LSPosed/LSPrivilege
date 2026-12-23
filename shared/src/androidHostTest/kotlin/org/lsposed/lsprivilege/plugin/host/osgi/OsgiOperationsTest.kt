package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.framework.FrameworkFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.osgi.framework.Constants
import java.util.Hashtable

class OsgiOperationsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun resolvesSelectedRegistryInstanceWithoutRankingFallbackOrConstruction() {
        val framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path))
        try {
            framework.start()
            val context = framework.bundleContext
            val selected = Runnable { }
            val registration = context.registerService(Runnable::class.java, selected, null)
            val admission = OperationAdmission()
            val operations = OsgiOperations(context, mapOf(Runnable::class.java to registration.reference), admission)
            try {
                context.registerService(Runnable::class.java, Runnable { }, Hashtable<String, Any>().apply {
                    put(Constants.SERVICE_RANKING, Int.MAX_VALUE)
                })
                assertSame(selected, operations.resolve(Runnable::class.java))
                assertSame(selected, operations.resolve(Runnable::class.java))
                registration.unregister()
                assertTrue(runCatching { operations.resolve(Runnable::class.java) }.exceptionOrNull() is IllegalStateException)
                admission.closeAdmission()
                assertTrue(runCatching { operations.resolve(Runnable::class.java) }.exceptionOrNull() is IllegalStateException)
            } finally { operations.close() }
        } finally { framework.stop(); framework.waitForStop(10_000) }
    }
}
