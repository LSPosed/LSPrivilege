package org.lsposed.lsprivilege.data

import java.util.Locale

/** Resolves SoC identity across the Android 7–current property layouts. */
internal object SocNameResolver {
    private val mediaTekPlatformPattern = Regex("(?i)^mtk?(\\d{3,5}[a-z0-9._/-]*)$")

    fun resolve(systemProperty: (String) -> String): String {
        val standard = listOf(
            systemProperty("ro.soc.manufacturer"),
            systemProperty("ro.soc.model"),
        ).mapNotNull(::validName).joinToString(" ")
        if (standard.isNotEmpty()) return standard

        val legacyPlatform = listOf(
            "ro.hardware.chipname",
            "ro.chipname",
            "ro.vendor.mediatek.platform",
            "ro.mediatek.platform",
            "ro.board.platform",
            "ro.product.board",
        ).asSequence()
            .mapNotNull { key -> validName(systemProperty(key)) }
            .firstNotNullOfOrNull(::formatMediaTekPlatform)

        return legacyPlatform ?: "unknown"
    }

    private fun formatMediaTekPlatform(value: String): String? {
        val normalized = value.trim().uppercase(Locale.ROOT)
        val match = mediaTekPlatformPattern.matchEntire(normalized) ?: return null
        return "MTK MT${match.groupValues[1]}"
    }

    private fun validName(value: String?): String? =
        value?.trim()?.takeIf {
            it.isNotEmpty() &&
                !it.equals("unknown", true) &&
                !it.equals("null", true)
        }
}
