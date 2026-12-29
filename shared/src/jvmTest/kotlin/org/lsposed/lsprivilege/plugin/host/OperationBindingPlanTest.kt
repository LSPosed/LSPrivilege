package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import kotlin.test.Test
import kotlin.test.assertFailsWith

class OperationBindingPlanTest {
    private val callerA = extension("dev.lsprivilege.backend", 1, "consumer-a")
    private val implementationV1 = extension("dev.lsprivilege.extractor", 1, "extractor")
    private val implementationV2 = extension("dev.lsprivilege.extractor", 2, "extractor")

    @Test
    fun duplicateCallerContractSelectionIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            OperationBindingPlan(
                listOf(
                    OperationBindingSelection(callerA, CONTRACT, implementationV1),
                    OperationBindingSelection(callerA, CONTRACT, implementationV2),
                ),
            )
        }
    }

    @Test
    fun selectedImplementationMustAlsoBeExplicitlyDomainEnabled() {
        val plan = OperationBindingPlan(
            selections = listOf(OperationBindingSelection(callerA, CONTRACT, implementationV2)),
            domainEnabledInstallations = listOf(callerA.module.plugin.toFeatureInstallation()),
        )

        assertFailsWith<IllegalArgumentException> {
            plan.requireDomainEnabledSelections()
        }
    }

    @Test
    fun explicitDomainMembershipIsTheOnlyEnabledSource() {
        val plan = OperationBindingPlan(
            selections = listOf(OperationBindingSelection(callerA, CONTRACT, implementationV2)),
            domainEnabledInstallations = listOf(callerA.module.plugin.toFeatureInstallation()),
        )

        assertFailsWith<IllegalArgumentException> { plan.requireDomainEnabledSelections() }
        kotlin.test.assertFalse(plan.isEnabled(implementationV2.module.plugin.toFeatureInstallation(), callerA))
    }

    private fun extension(pluginId: String, version: Long, extensionId: String): ExactExtensionRef {
        val plugin = PluginIdentity(
            org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity("dev.fixture", pluginId, "$version.0.0", "release"),
            version.toString().repeat(64),
        )
        return ExactExtensionRef(
            module = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
                plugin, "main", "a".repeat(64),
            ),
            extensionPointId = "lsprivilege.operationSurface",
            extensionId = extensionId,
        )
    }

    private companion object {
        const val CONTRACT = "dev.lsprivilege.contract.extractor"
    }
}
