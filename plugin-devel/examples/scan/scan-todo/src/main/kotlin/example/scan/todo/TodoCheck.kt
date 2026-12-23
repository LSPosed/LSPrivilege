package example.scan.todo

import example.scan.api.CHECKS_ID
import example.scan.api.Finding
import example.scan.api.TextCheck
import org.lsposed.lsprivilege.plugin.api.Contribution

@Contribution(point = CHECKS_ID, id = "example.scan.todo")
class TodoCheck : TextCheck {
    override fun inspect(text: String): List<Finding> =
        if ("TODO" in text) listOf(Finding("todo", "包含TODO标记")) else emptyList()
}
