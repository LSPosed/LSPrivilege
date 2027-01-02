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
    fun providerIsASeparatePackageDependingOnCoreAndCoreDoesNotShipItsImplementation() {
        val assetsDirectory = Path.of(requireNotNull(System.getProperty("lsprivilege.bundledPluginAssets")))
        val indexPath = assetsDirectory.resolve("lsprivilege-plugins/index.json")
        assertTrue("staged bundled-plugin index must exist: $indexPath", Files.isRegularFile(indexPath))

        val index = Json.parseToJsonElement(Files.readString(indexPath)).jsonObject
        assertEquals(setOf("archives"), index.keys)
        val archivePaths = index.getValue("archives").jsonArray.map { it.jsonPrimitive.content }
        assertTrue("bundled-plugin index must list archives", archivePaths.isNotEmpty())
        val archives = archivePaths.map { archivePath ->
            val archive = assetsDirectory.resolve(archivePath).normalize()
            assertTrue("indexed archive must exist: $archivePath", archive.startsWith(assetsDirectory) && Files.isRegularFile(archive))
            archive
        }
        val packages = archives.flatMap(::readPackage).distinctBy { it.coordinate }

        val core = packages.single { it.coordinate == Coordinate(AUTHOR_PACKAGE, CORE_GROUP, CORE_PLUGIN) }
        val provider = packages.single { it.coordinate == Coordinate(AUTHOR_PACKAGE, CORE_GROUP, PROVIDER_PLUGIN) }
        assertTrue(core.conf.getValue("declarations").jsonArray.any { it.jsonObject["kind"]?.jsonPrimitive?.content == "extension-point" &&
            it.jsonObject["id"]?.jsonPrimitive?.content == "diagnose.planProviders" })
        assertTrue(core.conf.getValue("declarations").jsonArray.none { it.jsonObject["publication"]?.toString()?.contains(PROVIDER_CLASS) == true })

        val coreClasses = core.classDefinitions
        val providerClasses = provider.classDefinitions
        assertTrue("core DEX must define DiagnoseAttackDefinition", ATTACK_CLASS in coreClasses)
        assertFalse("core DEX must not define DiagnosePlanProviderDefinition", PROVIDER_CLASS in coreClasses)
        assertTrue("provider DEX must define DiagnosePlanProviderDefinition", PROVIDER_CLASS in providerClasses)
        assertFalse("provider DEX must not define DiagnoseAttackDefinition", ATTACK_CLASS in providerClasses)

        assertTrue(
            "provider must declare the core module as a required dependency",
            provider.conf.getValue("dependencies").jsonArray.any { element ->
                val dependency = element.jsonObject
                val identity = dependency.getValue("identity").jsonObject
                identity.getValue("authorPackage").jsonPrimitive.content == AUTHOR_PACKAGE &&
                    identity.getValue("groupPackage").jsonPrimitive.content == CORE_GROUP &&
                    identity.getValue("id").jsonPrimitive.content == CORE_PLUGIN &&
                    dependency.getValue("modules").jsonArray.any { it.jsonObject.getValue("id").jsonPrimitive.content == CORE_MODULE }
            },
        )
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
        const val CORE_MODULE = "main"
        const val PROVIDER_PLUGIN = "diagnose-plan-provider"
        const val ATTACK_CLASS = "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition"
        const val PROVIDER_CLASS = "org.lsposed.lsprivilege.firstparty.diagnose.planprovider.DiagnosePlanProviderDefinition"
        val DEX_ENTRY = Regex("classes(?:[0-9]+)?\\.dex")
        val CLASS_DESCRIPTOR = Regex("Class descriptor\\s*:\\s*'L([^;]+);'")
    }
}
