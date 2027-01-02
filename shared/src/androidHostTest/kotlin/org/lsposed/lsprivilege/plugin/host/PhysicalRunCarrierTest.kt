package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationShape
import org.lsposed.lsprivilege.plugin.host.distribution.DistributionOriginDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.StaticPluginDeclaration
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PhysicalRunCarrierTest {
    @Test
    fun preparedRunTransfersInputsAndOwnersOnceAndCopiesInvocationBytes() {
        val root = Files.createTempDirectory("physical-inputs")
        try {
            val content = "frozen-resource-bytes".encodeToByteArray()
            val path = Files.write(root.resolve("content"), content)
            val fact = PhysicalPayloadDescriptor("payload:0", content.size.toLong(), runSha256(content))
            val descriptor = PhysicalRunDescriptor(locale = "en-CA", payloads = listOf(fact))
            val closes = AtomicInteger()
            val graph = ContainerObjectGraph(emptyList(), byteArrayOf(1, 2, 3))
            val snapshot = FrozenRunSnapshot(RUN_ID,
                FrozenPhysicalRunPreparation(RUN_ID, descriptor.locale, descriptor, mapOf(fact.id to path),
                    AutoCloseable { closes.incrementAndGet() }), FrozenContainerInvocation(graph))
            val prepared = snapshot.prepareForPhysicalRun()
            prepared.use {
                assertEquals(RUN_ID, prepared.runId)
                assertEquals(mapOf(fact.id to (fact.size to fact.sha256)),
                    PhysicalRunCarrierCodec.decode(prepared.descriptorBytes).inputFacts())
                assertEquals(listOf(fact.id), prepared.inputs.map { it.id })
                val input = prepared.inputs.single()
                assertEquals(fact.size to fact.sha256, input.size to input.sha256)
                val output = ByteArrayOutputStream()
                input.payload.open().use { reader ->
                    val buffer = ByteArray(5)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
                assertContentEquals(content, output.toByteArray())
                graph.bytes[0] = 9
                prepared.invocation.graph.bytes[1] = 9
                assertContentEquals(byteArrayOf(1, 2, 3), prepared.invocation.graph.bytes)
                prepared.descriptorBytes.fill(0)
                assertEquals("en-CA", PhysicalRunCarrierCodec.decode(prepared.descriptorBytes).locale)
                assertFailsWith<IllegalStateException> { snapshot.prepareForPhysicalRun() }
                snapshot.close()
                assertEquals(0, closes.get())
            }
            prepared.close()
            assertEquals(1, closes.get())
            assertFailsWith<IllegalStateException> { prepared.inputs.single().payload.open() }
        } finally { deleteTree(root) }
    }

    @Test
    fun localeFailureOrCancellationPrecedesSnapshotAcquisition() = runBlocking {
        listOf(IllegalStateException("locale failure"), CancellationException("locale cancelled")).forEach { failure ->
            val acquisitions = AtomicInteger()
            val observed = runCatching {
                afterCanonicalFrozenLocale(flow { throw failure }) { acquisitions.incrementAndGet() }
            }.exceptionOrNull()
            assertSame(failure, observed)
            assertEquals(0, acquisitions.get())
        }
    }

    @Test
    fun descriptorRejectsOldInvocationFieldsAndNonCanonicalLocales() {
        val valid = "{\"format\":11,\"locale\":\"en-CA\"}"
        assertEquals("en-CA", PhysicalRunCarrierCodec.decode(compress(valid)).locale)
        listOf("operation", "request", "requestType", "successType").forEach { field ->
            assertFailsWith<IllegalArgumentException> {
                PhysicalRunCarrierCodec.decode(compress(valid.dropLast(1) + ",\"$field\":{}}"))
            }
        }
        listOf("", "en_ca", "EN-ca", "und").forEach { locale ->
            assertFailsWith<IllegalArgumentException> {
                PhysicalRunCarrierCodec.decode(compress("{\"format\":11,\"locale\":\"$locale\"}"))
            }
        }
    }

    @Test
    fun carrierReconstructsExactCallerSelectionAndFrozenManagementState() {
        val caller = publication("caller", "1")
        val selected = publication("provider", "7")
        val other = publication("provider", "8")
        val graph = graph(caller, selected, other)
        val descriptor = PhysicalRunDescriptor(locale = "en-CA", graphs = listOf(graph))
        val root = Files.createTempDirectory("physical-graph")
        val bytes = graph.features.flatMap { feature ->
            listOf(feature.inputId to feature.identity.feature.encodeToByteArray()) +
                feature.bundles.map { it.inputId to it.id.encodeToByteArray() }
        }.toMap()
        val sources = bytes.entries.mapIndexed { index, (id, content) ->
            id to Files.write(root.resolve("input-$index"), content)
        }.toMap()
        val physical = FrozenPhysicalRunPreparation(RUN_ID, descriptor.locale, descriptor, sources, AutoCloseable {})
        try {
            physical.use {
                val decoded = PhysicalRunCarrierCodec.decode(PhysicalRunCarrierCodec.encode(physical))
                val input = decoded.graphs.single().preparationInput(sources)
                assertEquals(4, decoded.graphs.single().id)
                assertEquals(11L, input.domain.revision)
                assertEquals(19L, input.management.revision)
                assertEquals(setOf(other.installation.identity()), input.management.withdrawn)
                assertEquals(setOf(caller.installation.identity(), selected.installation.identity()), input.eligibleFeatures)
                val binding = input.domain.record.selections.single()
                assertEquals(caller.installation.identity(), binding.caller)
                assertEquals(selected.reference(), binding.implementation)
                assertEquals("fixture.operation", binding.contractId)
                assertEquals("domain-original", input.domain.record.hostDomainId)
                val closes = AtomicInteger()
                val reconstructed = physicalPreparationFromCarrier(RUN_ID, decoded, sources,
                    AutoCloseable { closes.incrementAndGet() })
                LocalRunMaterializer(root.resolve("worker")).materialize(reconstructed).use { workspace ->
                    assertEquals(bytes.keys, workspace.sources.keys)
                    workspace.sources.forEach { (id, path) ->
                        assertTrue(path.startsWith(workspace.root))
                        assertFalse(path == sources.getValue(id))
                        assertContentEquals(bytes.getValue(id), Files.readAllBytes(path))
                    }
                    assertEquals(1, closes.get())
                }
                reconstructed.close()
                assertEquals(1, closes.get())
            }
        } finally { deleteTree(root) }
    }

    @Test
    fun hostOnlyGraphMaterializesWithCapturedLocaleAndReleasesOwnerOnce() {
        val root = Files.createTempDirectory("physical-host")
        val closes = AtomicInteger()
        val prior = Locale.getDefault()
        try {
            val descriptor = PhysicalRunDescriptor(locale = "en-CA")
            val preparation = FrozenPhysicalRunPreparation(RUN_ID, descriptor.locale, descriptor, emptyMap(),
                AutoCloseable { closes.incrementAndGet() })
            Locale.setDefault(Locale.JAPAN)
            val workspace = LocalRunMaterializer(root).materialize(preparation)
            val path = workspace.root
            workspace.use {
                assertEquals("en-CA", it.locale)
                assertTrue(Files.isDirectory(path))
                assertEquals(1, closes.get())
                assertFailsWith<IllegalArgumentException> { preparation.transferOwnersToMaterializer() }
            }
            preparation.close()
            assertEquals(1, closes.get())
            assertFalse(Files.exists(path))
        } finally { Locale.setDefault(prior); deleteTree(root) }
    }

    @Test
    fun rejectsDuplicateOrIncompleteGraphsAndPayloads() {
        val caller = publication("caller", "1")
        val selected = publication("provider", "7")
        val other = publication("provider", "8")
        val valid = graph(caller, selected, other)
        listOf(listOf(valid, valid), listOf(valid.copy(callerDeclaration = null)),
            listOf(valid.copy(features = emptyList())), listOf(valid.copy(features = valid.features + valid.features.first())),
            listOf(valid.copy(id = 0))).forEach { graphs ->
            assertFailsWith<IllegalArgumentException> { PhysicalRunDescriptor(locale = "en", graphs = graphs).inputFacts() }
        }
        val fact = PhysicalPayloadDescriptor("payload:0", 1, "d".repeat(64))
        assertFailsWith<IllegalArgumentException> {
            PhysicalRunDescriptor(locale = "en", payloads = listOf(fact, fact)).inputFacts()
        }
    }

    @Test
    fun missingOrUndeclaredInputClosesOwnerBeforeMaterialization() {
        val fact = PhysicalPayloadDescriptor("payload:0", 1, "d".repeat(64))
        val descriptor = PhysicalRunDescriptor(locale = "en", payloads = listOf(fact))
        listOf(emptyMap(), mapOf(fact.id to java.nio.file.Path.of("missing"), "unexpected" to java.nio.file.Path.of("extra"))).forEach { sources ->
            val closes = AtomicInteger()
            assertFailsWith<IllegalArgumentException> {
                FrozenPhysicalRunPreparation(RUN_ID, "en", descriptor, sources, AutoCloseable { closes.incrementAndGet() })
            }
            assertEquals(1, closes.get())
        }
    }

    private fun publication(name: String, version: String): PhysicalPublicationDescriptor {
        val feature = "dev.lsprivilege:$name:zip:$version"
        val bundle = "dev.lsprivilege:$name:jar:$version"
        return PhysicalPublicationDescriptor(
            PhysicalFeatureIdentityDescriptor(feature),
            bundle, "operation", "fixture.operation", "$name-call")
    }

    private fun graph(caller: PhysicalPublicationDescriptor, selected: PhysicalPublicationDescriptor,
        withdrawn: PhysicalPublicationDescriptor): PhysicalGraphDescriptor {
        val eligible = listOf(caller.installation, selected.installation)
        val declaration = StaticPluginDeclaration("operation", "fixture.operation", "fixture.Operation", null,
            listOf("APP_UID"), null, null, DeclarationShape("1", "AVAILABLE", "shape", emptyList()), null, emptyList())
        return PhysicalGraphDescriptor(4,
            PhysicalDomainDescriptor("domain-original", 11, "APP_UID", eligible + withdrawn.installation, caller,
                listOf(PhysicalSelectionDescriptor(caller.installation, "operation", "fixture.operation", selected))),
            managementRevision = 19, enabled = eligible, withdrawn = listOf(withdrawn.installation), eligible = eligible,
            features = listOf(caller, selected).map {
                PhysicalFeatureDescriptor(it.installation, it.installation.feature.encodeToByteArray().size.toLong(), "{}".encodeToByteArray(),
                    listOf(PhysicalBundleDescriptor(it.bundle, runSha256(it.bundle.encodeToByteArray()), it.bundle.encodeToByteArray().size.toLong(), "bundle.jar", DeclarationCatalogState.Available(listOf(declaration)), "module:${it.bundle}:${runSha256(it.bundle.encodeToByteArray())}")),
                    DistributionOriginDiagnostic.Missing, runSha256(it.installation.feature.encodeToByteArray()))
            }, callerDeclaration = declaration)
    }

    private fun compress(json: String): ByteArray = ByteArrayOutputStream().also { output ->
        GZIPOutputStream(output).use { it.write(json.encodeToByteArray()) }
    }.toByteArray()

    private companion object { const val RUN_ID = "99999999999999999999999999999999" }
}
