package example.scan.caller

import example.scan.owner.ScanOperations
import example.scan.owner.describeFindings
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.resolve

@Operation(id = "example.scan.caller")
class ScanCaller(private val context: PluginContext) : suspend (String, Boolean) -> List<String> {
    private val scanner by lazy { context.operations.resolve<ScanOperations>() }

    override suspend fun invoke(text: String, includeTodo: Boolean): List<String> =
        context.operations.describeFindings(scanner.scan(text, includeTodo))
}
