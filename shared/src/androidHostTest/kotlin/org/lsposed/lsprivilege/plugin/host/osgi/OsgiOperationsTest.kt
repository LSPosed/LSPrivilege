package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.framework.FrameworkFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.osgi.framework.Constants
import java.lang.reflect.Proxy
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.internal.*

class OsgiOperationsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun exactFactorySelectionCreatesCallerObjectsWithoutRegistryOwnership() {
        val framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path))
        try {
            framework.start()
            val context = framework.bundleContext
            var calls = 0
            val provider = object : PluginDefinitionProvider {
                override val declaredProductType = Runnable::class.java
                override val serviceType = Runnable::class.java
                override val dependencies = emptyList<ConstructorDependency>()
                override fun definition(input: DefinitionInput) = CallerDefinition(input.exactKey) { Runnable { calls++ } }
            }
            val registration = context.registerService(PluginDefinitionProvider::class.java, provider, null)
            val plugin = Proxy.newProxyInstance(PluginContext::class.java.classLoader, arrayOf(PluginContext::class.java)) { _, _, _ -> null } as PluginContext
            val graph = OsgiCallerDefinitionGraph.create(context, listOf(OsgiDefinitionBinding("selected", registration.reference, { _, _ -> plugin })))
            val operations = OsgiOperations({ graph }, mapOf(Runnable::class.java to "selected"))
            val first = operations.resolve(Runnable::class.java)
            assertNotSame(first, operations.resolve(Runnable::class.java))
            assertNull(context.getServiceReference(Runnable::class.java))
            assertNull(context.getServiceReference(PluginContext::class.java))
            registration.unregister()
            first.run()
            operations.resolve(Runnable::class.java).run()
            assertEquals(2, calls)
        } finally { framework.stop(); framework.waitForStop(10_000) }
    }
}
