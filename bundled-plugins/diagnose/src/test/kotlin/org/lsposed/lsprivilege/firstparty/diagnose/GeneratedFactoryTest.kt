package org.lsposed.lsprivilege.firstparty.diagnose

import java.lang.reflect.Proxy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph
import org.lsposed.lsprivilege.plugin.api.internal.DefinitionInput
import org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider

class GeneratedFactoryTest {
    @Test fun annotatedOverloadKeepsItsDefaultAndCreatesCallerOwnedProducts() {
        val loader = javaClass.classLoader
        val publications = loader.getResources("META-INF/lsprivilege/declarations.json").toList()
            .flatMap { url ->
                url.openStream().bufferedReader().use { reader ->
                    Json.parseToJsonElement(reader.readText()).jsonObject.getValue("declarations").jsonArray
                }
            }.mapNotNull { it.jsonObject["publication"] as? JsonObject }
        val declaration = publications.single {
            it.getValue("sourceKind").jsonPrimitive.content == "factory" &&
                it.getValue("declaredProductType").jsonPrimitive.content == DiagnosePlanProviderContract::class.java.name
        }
        val provider = loader.loadClass(declaration.getValue("definitionProvider").jsonPrimitive.content)
            .getDeclaredConstructor().newInstance() as PluginDefinitionProvider
        val context = Proxy.newProxyInstance(loader, arrayOf(PluginContext::class.java)) { _, method, _ ->
            error("Factory metadata or construction unexpectedly called Context.${method.name}")
        } as PluginContext
        val graph = CallerDefinitionGraph(listOf(provider.definition(DefinitionInput("selected-plan", context))))
        val first = graph.get("selected-plan") as DiagnosePlanProviderContract
        val second = graph.get("selected-plan") as DiagnosePlanProviderContract
        assertEquals("org.lsposed.lsprivilege.firstparty.diagnose.defaultPlan", first.id)
        assertEquals(first.id, second.id)
        assertNotSame(first, second)
    }
}
