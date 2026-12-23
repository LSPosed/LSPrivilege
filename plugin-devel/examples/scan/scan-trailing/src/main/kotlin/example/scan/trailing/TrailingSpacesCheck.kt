package example.scan.trailing

import example.scan.api.CHECKS_ID
import example.scan.api.Finding
import example.scan.api.TextCheck
import org.lsposed.lsprivilege.plugin.api.Contribution

@Contribution(point = CHECKS_ID, id = "example.scan.trailing")
class TrailingSpacesCheck : TextCheck {
    override fun inspect(text: String): List<Finding> =
        if (text.endsWith(" ")) listOf(Finding("trailing", "存在尾空格")) else emptyList()
}
