package example.scan.owner

import example.scan.api.CHECKS
import example.scan.api.Finding
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation(id = "example.scan.local")
class ScanOperations(private val context: PluginContext) {
    suspend fun scan(text: String, includeTodo: Boolean): List<Finding> =
        context.extensions.extensions(CHECKS)
            .flatMap { it.inspect(text) }
            .filter { includeTodo || it.ruleId != "todo" }
            .sortedBy { it.ruleId }
}

@Operation(id = "example.scan.describe")
fun describeFindings(findings: List<Finding>): List<String> = findings.map { example.scan.helper.FindingFormatter.format(it.ruleId, it.message) }
