package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginDataMigration
import org.lsposed.lsprivilege.plugin.api.PluginMigrationContext
import org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput

@Operation(id = "diagnose.migration", domains = [ExecutionDomain.APP_UID])
class DiagnoseMigration : PluginDataMigration {
    override suspend fun prepare(context: PluginMigrationContext): List<PluginMigrationOutput> =
        context.inputs.map { PluginMigrationOutput(it.id, it.mediaType, it.payload, context.descriptor.targetContract) }
}
