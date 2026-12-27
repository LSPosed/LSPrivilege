package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseBoundCodec

@Contribution(id = "diagnose.codec.unknown")
class DiagnoseUnknownCodec : DiagnoseBoundCodec {
    init { error("Unknown codec must not be constructed to discover supported contracts") }
    override val supportedContracts = setOf(ResourceContractId("diagnose.bound.unique"))
}
