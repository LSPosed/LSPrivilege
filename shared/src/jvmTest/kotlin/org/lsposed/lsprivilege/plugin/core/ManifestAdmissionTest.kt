package org.lsposed.lsprivilege.plugin.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ManifestAdmissionTest {
    @Test
    fun `manifest accepts self contained HOCON syntax and substitution`() {
        val source = """
            # A plugin owns this one self-contained HOCON object.
            apiVersion = 2
            format = 2
            plugin {
              groupId = fixture.sdk
              pluginId = ${'$'}{plugin.groupId}
              versionCode = 1
              versionName = Fixture
            }
            target { platform = ANDROID, architecture = ARM64, minimumPlatformVersion = 31 }
            hostApi { major = 2, minMinor = 0 }
            files = []
            main {
              id = main
              loading = REQUIRED
              dependencies = []
              codeRoots = []
              extensionPoints = []
              extensions = []
              nativeLibraries = []
              resources = []
              i18n = []
            }
            content = []
        """.trimIndent()

        val decoded = PluginMetadataCodec.decodeManifest(source)

        assertEquals("fixture.sdk", decoded.plugin.coordinate.groupId)
        assertEquals("fixture.sdk", decoded.plugin.coordinate.pluginId)
    }

    @Test
    fun `manifest rejects external include and system fallback`() {
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodec.decodeManifest("include \"other.conf\"\n${manifest("""{"point":"fixture.point","id":"fixture","properties":{}}""")}")
        }
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodec.decodeManifest(
                manifest("""{"point":"fixture.point","id":"fixture","properties":{}}""")
                    .replace("\"groupId\":\"fixture.sdk\"", "groupId=${'$'}{user.home}"),
            )
        }
    }

    @Test
    fun `manifest rejects the retired JSON manifest path as payload`() {
        val failure = assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodec.decodeManifest(
                manifest("""{"point":"fixture.point","id":"fixture","properties":{}}""")
                    .replace(
                        "\"files\":[]",
                        "\"files\":[{\"path\":\"manifest.json\",\"usage\":\"data\",\"sha256\":\"${"0".repeat(64)}\"}]",
                    ),
            )
        }

        assertTrue(failure.message.orEmpty().contains("manifest.json"))
    }

    @Test
    fun `file digest is optional and a different target remains admitted`() {
        val source = manifest("")
            .replace(
                "\"files\":[]",
                "\"files\":[{\"path\":\"payload.bin\",\"usage\":\"resource\"," +
                    "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARMV7\",\"minimumPlatformVersion\":31}}]",
            )
            .replace(
                "\"resources\":[]",
                "\"resources\":[{\"id\":\"payload\",\"path\":\"payload.bin\",\"mediaType\":\"application/octet-stream\"}]",
            )

        val decoded = PluginMetadataCodec.decodeManifest(source)

        assertEquals(null, decoded.files.single().sha256)
        assertEquals(ArchitectureModel.ARMV7, decoded.files.single().target?.architecture)
    }

    @Test
    fun `replacement manifest rejects every retired business point`() {
        val retired = listOf(
            "lsprivilege.backend",
            "lsprivilege.preparationTool",
            "lsprivilege.extractor",
            "lsprivilege.customExecutor",
        )

        retired.forEach { point ->
            val source = manifest("""{"point":"$point","id":"legacy","properties":{}}""")
            assertFailsWith<IllegalArgumentException>(point) {
                PluginMetadataCodec.decodeManifest(source)
            }
        }
    }

    private fun manifest(extension: String): String =
        """
        {"format":2,"apiVersion":2,"plugin":{"groupId":"fixture.sdk","pluginId":"fixture.sdk","versionCode":1,"versionName":"Fixture"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[$extension],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
}
