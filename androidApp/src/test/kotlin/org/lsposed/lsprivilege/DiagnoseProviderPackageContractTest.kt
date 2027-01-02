package org.lsposed.lsprivilege

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarInputStream
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnoseProviderPackageContractTest {
    @Test
    fun diagnosePublishesOneBusinessBackendAndUsesTheHostUiRuntime() {
        val assetsDirectory = Path.of(requireNotNull(System.getProperty("lsprivilege.bundledPluginAssets")))
        val index = Json.parseToJsonElement(Files.readString(assetsDirectory.resolve("lsprivilege-plugins/index.json"))).jsonObject
        assertEquals(setOf("archives"), index.keys)
        val packages = index.getValue("archives").jsonArray.flatMap { entry ->
            readPackage(assetsDirectory.resolve(entry.jsonPrimitive.content))
        }
        assertTrue(packages.none { it.coordinate.id == "diagnose-plan-provider" })
        val core = packages.single { it.coordinate == Coordinate(AUTHOR_PACKAGE, CORE_GROUP, CORE_PLUGIN) }
        val publications = core.conf.getValue("declarations").jsonArray.filter {
            it.jsonObject["publication"] is kotlinx.serialization.json.JsonObject
        }
        assertEquals(1, publications.size)
        assertEquals(ATTACK_CLASS, publications.single().jsonObject.getValue("publication").jsonObject.getValue("source").jsonPrimitive.content)
        assertTrue(ATTACK_CLASS in core.classDefinitions)
        assertFalse(core.classDefinitions.any { it.startsWith("top.yukonga.miuix.") ||
            it.startsWith("androidx.compose.") || it.startsWith("org.lsposed.lsprivilege.plugin.ui.") })
        assertFalse(core.classDefinitions.any { it.contains("DiagnosePlanProvider") || it.contains("DiagnoseVersion") || it.contains("DiagnoseContainer") })
    }

    private fun readPackage(path: Path): List<PackageArchive> = ZipFile(path.toFile()).use { zip ->
        zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".jar") }.map { entry ->
            val contents = linkedMapOf<String, ByteArray>()
            JarInputStream(zip.getInputStream(entry)).use { jar ->
                while (true) { val item = jar.nextJarEntry ?: break; if (!item.isDirectory) contents[item.name] = jar.readBytes() }
            }
            val conf = Json.parseToJsonElement(requireNotNull(contents["META-INF/lsprivilege/plugin.conf"]) {
                "${path.fileName}/${entry.name} must contain its own plugin.conf"
            }.decodeToString()).jsonObject
            val identity = conf.getValue("identity").jsonObject
            val coordinate = Coordinate(identity.getValue("authorPackage").jsonPrimitive.content,
                identity.getValue("groupPackage").jsonPrimitive.content, identity.getValue("id").jsonPrimitive.content)
            val dexEntries = contents.filterKeys(DEX_ENTRY::matches)
            assertTrue("${coordinate.id} must contain classes*.dex", dexEntries.isNotEmpty())
            val definitions = dexEntries.flatMap { (dexName, bytes) -> dexdumpDefinitions(coordinate.id, dexName, bytes) }.toSet()
            PackageArchive(coordinate, conf, definitions)
        }.toList()
    }

    private fun dexdumpDefinitions(pluginId: String, dexName: String, dexBytes: ByteArray): Set<String> {
        val sdkDirectory = Path.of(requireNotNull(System.getProperty("android.sdkDirectory")))
        val buildToolsVersion = requireNotNull(System.getProperty("android.buildToolsVersion"))
        val executableName = if (requireNotNull(System.getProperty("os.name")).startsWith("Windows", ignoreCase = true)) {
            "dexdump.exe"
        } else {
            "dexdump"
        }
        val dexdump = sdkDirectory.resolve("build-tools").resolve(buildToolsVersion).resolve(executableName)
        assertTrue("Android SDK dexdump must exist: $dexdump", Files.isExecutable(dexdump))

        val temporaryDirectory = Files.createTempDirectory("diagnose-package-dex-")
        try {
            val dexFile = temporaryDirectory.resolve("$pluginId-$dexName")
            Files.write(dexFile, dexBytes)
            val process = ProcessBuilder(dexdump.toString(), dexFile.toString())
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals("dexdump failed for $pluginId/$dexName:\n$output", 0, process.waitFor())
            return CLASS_DESCRIPTOR.findAll(output)
                .map { it.groupValues[1].replace('/', '.') }
                .toSet()
        } finally {
            temporaryDirectory.toFile().deleteRecursively()
        }
    }

    private data class Coordinate(val authorPackage: String, val groupPackage: String, val id: String)

    private data class PackageArchive(
        val coordinate: Coordinate,
        val conf: kotlinx.serialization.json.JsonObject,
        val classDefinitions: Set<String>,
    )

    private companion object {
        const val AUTHOR_PACKAGE = "org.lsposed"
        const val CORE_GROUP = "org.lsposed.lsprivilege.firstparty"
        const val CORE_PLUGIN = "diagnose"
        const val ATTACK_CLASS = "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition"
        val DEX_ENTRY = Regex("classes(?:[0-9]+)?\\.dex")
        val CLASS_DESCRIPTOR = Regex("Class descriptor\\s*:\\s*'L([^;]+);'")
    }
}
