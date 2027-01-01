package org.lsposed.lsprivilege.plugin.api.internal

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import org.apache.logging.log4j.Logger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.lsposed.lsprivilege.plugin.api.*

class CallerDefinitionGraphTest {
    @Test
    fun `exact keys reject duplicates and report missing definitions`() {
        val duplicate = CallerDefinition("chosen") { Any() }
        assertThrows(IllegalArgumentException::class.java) {
            CallerDefinitionGraph(listOf(duplicate, duplicate))
        }

        val graph = CallerDefinitionGraph(emptyList())
        assertTrue(assertThrows(IllegalStateException::class.java) { graph.get("missing") }
            .message.orEmpty().contains("No frozen definition for missing"))
    }

    @Test
    fun `generated lookup synchronous reentry reports the complete publication path`() {
        lateinit var graph: CallerDefinitionGraph
        graph = CallerDefinitionGraph(listOf(
            CallerDefinition("A") { lookup -> lookup.get("B") },
            CallerDefinition("B") { graph.get("A") },
        ))

        val cycle = assertThrows(ConstructionCycle::class.java) { graph.get("A") }
        assertEquals(listOf("A", "B", "A"), cycle.publicationPath)
        assertTrue(cycle.message.orEmpty().contains("A -> B -> A"))
    }

    @Test
    fun `operations and extension queries keep the same context construction path`() {
        lateinit var graph: CallerDefinitionGraph
        val context = context { graph }
        val rootKey = ContextRoot::class.java.name
        val helperKey = ContextHelper::class.java.name
        val pointId = "caller-definition-graph.items"
        graph = CallerDefinitionGraph(listOf(
            CallerDefinition(rootKey) { ContextRoot(context) },
            CallerDefinition(helperKey) { ContextHelper(context, pointId) },
            CallerDefinition(pointId) { ContextItem(context) },
        ))

        val cycle = assertThrows(ConstructionCycle::class.java) { graph.get(rootKey) }
        assertEquals(listOf(rootKey, helperKey, pointId, rootKey), cycle.publicationPath)
    }

    @Test
    fun `failed nested creation clears the path so a later request can retry`() {
        val attempts = AtomicInteger()
        val graph = CallerDefinitionGraph(listOf(
            CallerDefinition("A") { lookup -> lookup.get("B") },
            CallerDefinition("B") {
                if (attempts.getAndIncrement() == 0) error("first creation failed")
                "ready"
            },
        ))

        assertThrows(IllegalStateException::class.java) { graph.get("A") }
        assertEquals("ready", graph.get("A"))
        assertEquals(2, attempts.get())
    }

    @Test
    fun `concurrent top level construction paths are independent`() {
        val bothEntered = CountDownLatch(2)
        val created = AtomicInteger()
        val graph = CallerDefinitionGraph(listOf(
            CallerDefinition("root") { lookup ->
                val ordinal = created.incrementAndGet()
                bothEntered.countDown()
                check(bothEntered.await(5, TimeUnit.SECONDS)) { "second construction did not enter" }
                assertEquals("leaf", lookup.get("leaf"))
                ordinal
            },
            CallerDefinition("leaf") { "leaf" },
        ))
        val executor = Executors.newFixedThreadPool(2)

        try {
            val first = executor.submit(Callable { graph.get("root") as Int })
            val second = executor.submit(Callable { graph.get("root") as Int })
            assertTrue(bothEntered.await(5, TimeUnit.SECONDS))
            val results = setOf(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS))
            assertEquals(setOf(1, 2), results)
        } finally {
            executor.shutdownNow()
            assertTrue("executor did not terminate", executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `explicit object definitions preserve identity while ordinary factories are uncached`() {
        val singleton = Any()
        val graph = CallerDefinitionGraph(listOf(
            CallerDefinition("object") { singleton },
            CallerDefinition("ordinary") { Any() },
        ))

        assertSame(singleton, graph.get("object"))
        assertNotSame(graph.get("ordinary"), graph.get("ordinary"))
    }

    private fun context(graph: () -> CallerDefinitionGraph): PluginContext = object : PluginContext {
        override val plugin = PluginIdentity(
            PluginReleaseIdentity("test.fixture", "caller-graph", "1.0.0", "release"), "a".repeat(64),
        )
        override val module = ModuleIdentity(plugin, "main", "b".repeat(64))
        override val manifest = object : PluginManifestView {
            override val plugin = module.plugin
            override val versionName = plugin.release.version
            override val versionCode = 1L
            override val author = "Caller graph test author"
            override val updateUrl: String? = null
            override val presentation = kotlinx.coroutines.flow.MutableStateFlow(
                PluginManifestPresentation("en", "Caller graph fixture", "Caller graph test description", null),
            )
        }
        override val operations = object : Operations {
            override fun <T : Any> resolve(contract: Class<T>): T = contract.cast(graph().get(contract.name))
            override fun <T : Any> resolveOrNull(contract: Class<T>): T? = error("Optional lookup is not used by this graph fixture")
        }
        override val extensions = object : ExtensionArea {
            override fun <T : Any> references(point: ExtensionPointName<T>): List<org.lsposed.lsprivilege.plugin.api.ExactExtensionRef> =
                error("Reference metadata is not used by this graph fixture")
            override fun <T : Any> extensions(point: ExtensionPointName<T>): List<T> =
                listOf(point.type.cast(graph().get(point.name)))
        }
        override val localization: PluginLocalization get() = error("unused")
        override val resourceLibrary: ResourceLibrary get() = error("unused")
        override val artifacts: ArtifactStore get() = error("unused")
        override val storage: PluginStorage get() = error("unused")
        override val files: PluginFiles get() = error("unused")
        override val settings: DataStore<Preferences> get() = error("unused")
        override fun logger(name: String): Logger = error("unused")
    }

    private class ContextRoot(context: PluginContext) {
        val helper = context.operations.resolve<ContextHelper>()
    }

    private class ContextHelper(context: PluginContext, pointId: String) {
        val items = context.extensions.extensions(ExtensionPointName(pointId, Any::class.java))
    }

    private class ContextItem(context: PluginContext) {
        val root = context.operations.resolve<ContextRoot>()
    }
}
