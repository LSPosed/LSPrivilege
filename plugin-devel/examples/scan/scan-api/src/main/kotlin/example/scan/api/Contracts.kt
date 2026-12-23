package example.scan.api

import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality
import org.lsposed.lsprivilege.plugin.api.ExtensionPoint
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName

const val CHECKS_ID = "example.scan.checks"

data class Finding(val ruleId: String, val message: String)

@ExtensionPoint(id = CHECKS_ID, cardinality = ExtensionCardinality.MULTIPLE)
interface TextCheck {
    fun inspect(text: String): List<Finding>
}

val CHECKS = ExtensionPointName(CHECKS_ID, TextCheck::class.java)
