package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.testkit.PluginPackageFixture
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val ANDROID_ARM64_HOST = HostCompatibility(
    platform = PlatformModel.ANDROID,
    architecture = ArchitectureModel.ARM64,
    platformVersion = 35,
    hostApiMajor = 2,
    hostApiMinor = 0,
)

internal fun PluginPackageFixture.writeTo(path: Path): Path {
    Files.write(path, archiveBytes())
    return path
}

internal fun dataPluginArchive(
    path: Path,
    id: String,
    versionCode: Long = 1,
    mainDependencies: String = "",
    optionalDependency: String? = null,
    mainMinimumPlatformVersion: Int? = null,
    optionalMinimumPlatformVersion: Int? = null,
    groupId: String = "dev.fixture",
    payload: ByteArray? = null,
): Path {
    val dependencyArray = if (mainDependencies.isEmpty()) "[]" else "[$mainDependencies]"
    val content = optionalDependency?.let {
        val target = optionalMinimumPlatformVersion?.let { minimum ->
            "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\",\"minimumPlatformVersion\":$minimum},"
        } ?: ""
        """{"id":"optional","loading":"OPTIONAL",$target"dependencies":[$it],"codeRoots":[],"extensionPoints":[],"extensions":[],"nativeLibraries":[],"resources":[],"i18n":[]}"""
    } ?: ""
    val mainTarget = mainMinimumPlatformVersion?.let { minimum ->
        "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\",\"minimumPlatformVersion\":$minimum},"
    } ?: ""
    val files = payload?.let {
        "\"files\":[{\"path\":\"payload.bin\",\"usage\":\"resource\",\"sha256\":\"${sha256(it)}\"}],"
    } ?: "\"files\":[],"
    val resources = payload?.let { "\"resources\":[{\"id\":\"payload\",\"path\":\"payload.bin\"}]" }
        ?: "\"resources\":[]"
    val manifest = """
        {"format":2,"apiVersion":2,"plugin":{"groupId":"$groupId","pluginId":"$id","versionCode":$versionCode,"versionName":"$versionCode"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},$files"main":{"id":"main","loading":"REQUIRED",$mainTarget"dependencies":$dependencyArray,"codeRoots":[],"extensionPoints":[],"extensions":[],"nativeLibraries":[],$resources,"i18n":[]},"content":[$content]}
    """.trimIndent()
    ZipOutputStream(Files.newOutputStream(path)).use { zip ->
        zip.putNextEntry(ZipEntry("plugin.conf"))
        zip.write(manifest.encodeToByteArray())
        zip.closeEntry()
        payload?.let {
            zip.putNextEntry(ZipEntry("payload.bin"))
            zip.write(it)
            zip.closeEntry()
        }
    }
    return path
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString("") { "%02x".format(it) }

internal fun dependency(pluginId: String, moduleId: String? = null, min: Long = 1, max: Long? = null): String =
    buildString {
        append("{\"groupId\":\"dev.fixture\",\"pluginId\":\"")
        append(pluginId)
        append('"')
        moduleId?.let {
            append(",\"moduleId\":\"")
            append(it)
            append('"')
        }
        append(",\"version\":{\"minVersionCode\":")
        append(min)
        max?.let {
            append(",\"maxVersionCode\":")
            append(it)
        }
        append("}}")
    }

internal fun selection(installed: InstalledPluginPackage, source: PluginSelectionSource = PluginSelectionSource.EXTERNAL) =
    PluginSelection(installed.identity.coordinate, installed.identity, null, source)

internal fun PluginManager.installExternalSelected(archive: Path): InstalledPluginPackage =
    installExternal(archive).also { installed ->
        select(installed.identity, PluginSelectionSource.EXTERNAL)
    }

internal fun runtimeModuleId(pluginId: String, moduleId: String, versionCode: Long = 1) = RuntimeModuleId(
    PluginPackageIdentity(
        PluginCoordinate("dev.fixture", pluginId),
        versionCode,
        TargetModel(PlatformModel.ANDROID, ArchitectureModel.ARM64, 31),
    ),
    moduleId,
)
