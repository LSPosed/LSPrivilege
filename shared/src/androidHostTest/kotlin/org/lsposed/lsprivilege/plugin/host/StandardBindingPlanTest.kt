package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Paths
import org.junit.Assert.*
import org.junit.Test
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.internal.ConstructorDependency
import org.lsposed.lsprivilege.plugin.host.distribution.*

/** Exercises exact caller selection, shape checks, collection completeness, and construction diagnostics. */
class StandardBindingPlanTest {
    private interface Work
    private class Root
    private class Product : Work

    @Test fun businessAmbiguityIsNotHiddenByRequesterClassAndUnusedQueryDoesNotBlockRoot() {
        val declarations = listOf(operation("root", Root::class.java, "root"),
            operation("work", Work::class.java, "v1"), operation("work", Work::class.java, "v2"))
        var workResolutions = 0
        val plan = plan(declarations, resolve = { name ->
            if (name == Work::class.java.name) workResolutions++
            type(name)
        })
        assertEquals("AmbiguousOperation", plan.caller.operationDiagnostics.getValue(Work::class.java.name).code)
        assertTrue(plan.caller.constructionDiagnostics.isEmpty())
        assertFalse(plan.caller.operations.containsKey(Work::class.java))
        assertEquals(0, workResolutions) // Do not pre-filter two exact candidates through the already-resolved wire.
        val required = plan(declarations, dependencies = listOf(ConstructorDependency("work", Work::class.java)))
        assertEquals("AmbiguousOperation", required.caller.constructionDiagnostics.single().code)
        val sameClass = plan(listOf(declarations.first(), operation("first", Work::class.java, "one"),
            operation("second", Work::class.java, "two"), operation("third", Work::class.java, "three")))
        assertEquals("AmbiguousOperation", sameClass.caller.operationDiagnostics.getValue(Work::class.java.name).code)
        assertFalse(sameClass.caller.operations.containsKey(Work::class.java))
        val wrongDomain = plan(declarations.map { if (it.id == "root") it.copy(domains = listOf("SHIZUKU_SHELL")) else it })
        assertEquals("CallerDomainInapplicable", wrongDomain.caller.constructionDiagnostics.single().code)
    }

    @Test fun exactShapeConflictFailsLocallyButUnavailableLocalShapeIsNotASignatureBan() {
        val conflicting = listOf(operation("root", Root::class.java, "root"),
            operation("work", Work::class.java, "v1"), operation("work", Work::class.java, "v2").copy(shape = shape("changed")))
        val conflict = plan(conflicting)
        assertEquals("ContractShapeConflict", conflict.caller.operationDiagnostics.getValue(Work::class.java.name).code)
        assertTrue(conflict.caller.operations.containsKey(Root::class.java))
        val unavailable = operation("work", Work::class.java, "v1").copy(
            shape = DeclarationShape("canonical-callable-v1", "UNAVAILABLE", null, listOf("public-property")))
        val local = plan(listOf(operation("root", Root::class.java, "root"), unavailable))
        assertTrue(local.caller.operations.containsKey(Work::class.java))
        assertTrue(local.caller.diagnostics.any { it.code == "ContractMetadataUnavailable" && it.detail.contains("public-property") })
        assertFalse(local.caller.operationDiagnostics.containsKey(Work::class.java.name))
    }

    @Test fun multipleKeepsEveryMemberAndAnIncompatibleMemberFailsTheWholeCollection() {
        val point = StaticPluginDeclaration("extension-point", "checks", Work::class.java.name, null, emptyList(), "MULTIPLE", null,
            shape("work"), null, emptyList())
        fun contribution(id: String) = operation("checks", Work::class.java, id).copy(kind = "contribution", domains = emptyList(),
            contract = DeclarationContract("extension-point", "checks", Work::class.java.name))
        val declarations = listOf(operation("root", Root::class.java, "root"), point, contribution("one"), contribution("two"))
        val complete = plan(declarations, dependencies = listOf(ConstructorDependency("checks", Work::class.java, "checks")))
        assertEquals(2, complete.caller.extensions.getValue("checks").size)
        assertEquals(complete.caller.extensions.getValue("checks"), complete.caller.collectionKeys.getValue("checks"))
        val incompatible = plan(declarations, incompatibleComponent = "two")
        assertEquals("ClassSpaceMismatch", incompatible.caller.extensionDiagnostics.getValue("checks").code)
        assertFalse(incompatible.caller.extensions.containsKey("checks"))
        val empty = plan(listOf(declarations.first(), point))
        assertEquals(emptyList<String>(), empty.caller.extensions.getValue("checks"))
        val single = plan(listOf(declarations.first(), point.copy(cardinality = "SINGLE"), declarations[2], declarations[3]))
        assertEquals("AmbiguousExtensionSelection", single.caller.extensionDiagnostics.getValue("checks").code)
        val unknown = plan(declarations, unknownCatalog = true)
        assertEquals("ContractMetadataUnavailable", unknown.caller.extensionDiagnostics.getValue("checks").code)
        assertFalse(unknown.caller.extensions.containsKey("checks"))
        assertTrue(unknown.catalogDiagnostics.isNotEmpty())
        assertTrue(unknown.caller.constructionDiagnostics.isEmpty())
    }

    private fun plan(declarations: List<StaticPluginDeclaration>, dependencies: List<ConstructorDependency> = emptyList(),
        incompatibleComponent: String? = null, unknownCatalog: Boolean = false, resolve: (String) -> Class<*>? = ::type): StandardBindingPlan {
        val installation = InstalledFeatureIdentity("a".repeat(64), org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity("example", "fixture", "1", "android"))
        val bundles = declarations.mapIndexed { index, declaration ->
            val module = PluginModuleDescription("main", emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet())
            val description = PluginDescription(kotlinx.serialization.json.JsonObject(emptyMap()),
                PluginReleaseDescription(installation.release.groupId, "bundle-$index", installation.release.version,
                    installation.release.variant), PluginTargetDescription("android", 31), listOf(module), emptyList(), null, null,
                kotlinx.serialization.json.JsonObject(emptyMap()), kotlinx.serialization.json.JsonArray(emptyList()),
                PluginPresentationDescription(1L, "Fixture author", "Binding fixture"))
            StandardPreparationBundle("bundle-$index", index.toString(16).padStart(64, '0'), 1,
                "bundle-$index.jar", Paths.get("unused-$index.jar"), DeclarationCatalogState.Available(listOf(declaration)),
                description, module, installation.archiveSha256)
        }
        val first = bundles.first()
        val caller = StandardPublicationRef(installation, first.id, first.sha256, "operation", "root", "root")
        val input = StandardPreparationInput(StoredStandardDomain(StandardDomainRecord("fixture", ExecutionDomain.APP_UID,
            setOf(installation), caller), 1), FeatureManagementState(enabled = setOf(installation)),
            listOf(StandardPreparationFeature(installation, 1, Paths.get("unused.zip"), byteArrayOf(), bundles,
                DistributionOriginDiagnostic.Missing).let { feature ->
                    if (!unknownCatalog) feature else StandardPreparationFeature(installation, 1, Paths.get("unused.zip"), byteArrayOf(),
                        bundles + StandardPreparationBundle("unknown", "f".repeat(64), 1,
                            "unknown.jar", Paths.get("unknown.jar"), DeclarationCatalogState.MissingProjection("No readable projection"),
                            PluginDescription(kotlinx.serialization.json.JsonObject(emptyMap()),
                                PluginReleaseDescription(installation.release.groupId, "unknown", installation.release.version,
                                    installation.release.variant), PluginTargetDescription("android", 31),
                                listOf(PluginModuleDescription("main", emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet())),
                                emptyList(), null, null, kotlinx.serialization.json.JsonObject(emptyMap()),
                                kotlinx.serialization.json.JsonArray(emptyList()),
                                PluginPresentationDescription(1L, "Fixture author", "Binding fixture")),
                            PluginModuleDescription("main", emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet()),
                            installation.archiveSha256),
                        DistributionOriginDiagnostic.Missing)
                }), setOf(installation), emptyList(), declarations.first())
        val metadata = declarations.zip(bundles).mapNotNull { (declaration, bundle) -> declaration.publication?.let { publication ->
            val service = if (publication.publicationId == incompatibleComponent) String::class.java else requireNotNull(type(declaration.type))
            val product = if (service == Work::class.java) Product::class.java else service
            val provider = object : org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider {
                override val publicationId = publication.publicationId
                override val serviceType = service
                override val declaredProductType = product
                override val dependencies = if (publication.publicationId == "root") dependencies else emptyList()
                override fun definition(input: org.lsposed.lsprivilege.plugin.api.internal.DefinitionInput) =
                    org.lsposed.lsprivilege.plugin.api.internal.CallerDefinition(input.exactKey) { Any() }
            }
            PreparedProviderMetadata(bundle.location, publication.publicationId, provider, service,
                product, provider.dependencies,
                declaration.takeIf { it.kind == "contribution" }?.contract?.takeIf { it.kind == "extension-point" }?.id)
        } }
        return StandardBindingPlan.create(input, metadata) { _, name -> resolve(name) }
    }

    private fun operation(id: String, type: Class<*>, component: String) = StaticPluginDeclaration("operation", id, type.name,
        id, listOf("APP_UID"), null, null, shape(if (id == "root") "root" else "work"),
        DeclarationPublication("class", component, type.name, "$component.Definition", component), emptyList())
    private fun shape(value: String) = DeclarationShape("canonical-callable-v1", "AVAILABLE", value, emptyList())
    private fun type(name: String): Class<*>? = when (name) { Root::class.java.name -> Root::class.java; Work::class.java.name -> Work::class.java; else -> null }
}
