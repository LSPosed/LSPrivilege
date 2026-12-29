package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PluginActivationStoreTest {
    @Test
    fun recordRoundTripsExactInstallationAndBindings() {
        val root = Files.createTempDirectory("activation-store-")
        val installation = identity()
        val ref = reference(installation)
        val record = PluginActivationRecord(
            hostDomainId = "domain-a",
            executionDomain = ExecutionDomain.APP_UID,
            domainEnabledInstallations = setOf(installation),
            attack = ref,
            operationSelections = listOf(OperationBindingSelection(ref, "contract.attack", ref)),
            extensionSelections = listOf(ExtensionBindingSelection(ref, "lsprivilege.attack", listOf(ref))),
        )
        val store = PluginActivationStore(root)

        store.write(record)

        assertEquals(record, store.read("domain-a"))
        assertNull(store.read("another-domain"))
    }

    @Test
    fun corruptRecordFailsInsteadOfSelectingAnotherAttack() {
        val root = Files.createTempDirectory("activation-store-corrupt-")
        val path = root.resolve("plugin-activations/domain-a.json")
        Files.createDirectories(path.parent)
        Files.writeString(path, "{broken")

        assertFailsWith<IllegalStateException> { PluginActivationStore(root).read("domain-a") }
    }

    @Test
    fun recordCannotSelectAnAttackOutsideItsEnabledInstallations() {
        val identity = identity()
        assertFailsWith<IllegalArgumentException> {
            PluginActivationRecord(
                "domain-a", ExecutionDomain.APP_UID, emptySet(), reference(identity), emptyList(), emptyList(),
            )
        }
    }

    @Test
    fun unavailableExactAttackFailsExplicitly() {
        val record = PluginActivationRecord(
            "domain-a", ExecutionDomain.APP_UID, setOf(identity()), reference(identity()), emptyList(), emptyList(),
        )
        val failure = assertFailsWith<IllegalArgumentException> {
            record.requireAvailableAttack(emptyList())
        }
        kotlin.test.assertTrue(failure.message.orEmpty().contains("missing exact Attack"))
    }

    private fun identity() = InstalledFeatureIdentity("a".repeat(64), PluginReleaseIdentity("example", "backend", "1.0.0", "android"))

    private fun reference(identity: InstalledFeatureIdentity) = ExactExtensionRef(
        projectModuleIdentity(projectIdentity(identity.release, identity.archiveSha256), "main", "b".repeat(64)),
        "lsprivilege.attack", "attack",
    )
}
