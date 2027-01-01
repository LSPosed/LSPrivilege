package org.lsposed.lsprivilege.plugin.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BundledPluginArchiveIndexTest {
    @Test
    fun acceptsOnlyPathsAndReturnsArchivePathsInDeclaredOrder() {
        val paths = BundledPluginArchiveIndex.parse(
            """{"archives":["lsprivilege-plugins/archives/0000.zip","lsprivilege-plugins/archives/0001.zip"]}""",
        )

        assertEquals(
            listOf(
                "lsprivilege-plugins/archives/0000.zip",
                "lsprivilege-plugins/archives/0001.zip",
            ),
            paths,
        )
    }

    @Test
    fun rejectsIdentityMetadataAndUnsafePaths() {
        assertFailsWith<IllegalArgumentException> {
            BundledPluginArchiveIndex.parse(
                """{"archives":["lsprivilege-plugins/archives/a.glplugin.zip"],"pluginId":"diagnose"}""",
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BundledPluginArchiveIndex.parse("""{"archives":["lsprivilege-plugins/archives/../x.glplugin.zip"]}""")
        }
    }

    @Test
    fun rejectsDuplicateArchivePaths() {
        val duplicateA = "lsprivilege-plugins/archives/a.zip"
        val duplicateB = "lsprivilege-plugins/archives/b.zip"
        val failure = assertFailsWith<IllegalArgumentException> {
            BundledPluginArchiveIndex.parse(
                """{"archives":["$duplicateA","$duplicateB","$duplicateA","$duplicateB"]}""",
            )
        }

        val message = requireNotNull(failure.message)
        assertTrue(message.contains(duplicateA))
        assertTrue(message.contains(duplicateB))
        assertTrue(message.indexOf(duplicateA) < message.indexOf(duplicateB))
    }
}
