package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SocNameResolverTest {
    @Test
    fun `standard SoC properties take precedence`() {
        val values = mapOf(
            "ro.soc.manufacturer" to "Qualcomm",
            "ro.soc.model" to "SM8650",
            "ro.board.platform" to "mt6897",
        )

        assertEquals("Qualcomm SM8650", SocNameResolver.resolve { values[it].orEmpty() })
    }

    @Test
    fun `legacy MediaTek platform property is used on older Android`() {
        val values = mapOf("ro.mediatek.platform" to "MT6897")

        assertEquals("MTK MT6897", SocNameResolver.resolve { values[it].orEmpty() })
    }

    @Test
    fun `vendor namespace and MTK prefix are normalized`() {
        val values = mapOf("ro.vendor.mediatek.platform" to "mtk6885")

        assertEquals("MTK MT6885", SocNameResolver.resolve { values[it].orEmpty() })
    }

    @Test
    fun `board platform is used only when it identifies a MediaTek SoC`() {
        val mtk = mapOf("ro.board.platform" to "mt6765")
        val generic = mapOf("ro.board.platform" to "kona")

        assertEquals("MTK MT6765", SocNameResolver.resolve { mtk[it].orEmpty() })
        assertEquals("unknown", SocNameResolver.resolve { generic[it].orEmpty() })
    }

    @Test
    fun `missing and unknown properties remain unknown`() {
        val values = mapOf(
            "ro.soc.manufacturer" to "unknown",
            "ro.soc.model" to "null",
            "ro.mediatek.platform" to "",
            "ro.board.platform" to "unknown",
        )

        assertEquals("unknown", SocNameResolver.resolve { values[it].orEmpty() })
    }
}
