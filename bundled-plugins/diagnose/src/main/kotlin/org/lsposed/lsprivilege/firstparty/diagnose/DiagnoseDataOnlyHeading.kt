package org.lsposed.lsprivilege.firstparty.diagnose

import java.math.BigDecimal

data class DiagnoseDataOnlyHeading(val dataOnlyName: String, val count: Int, val ratio: Float, val exactNumber: BigDecimal, val detail: Detail) {
    data class Detail(val label: String)
}
