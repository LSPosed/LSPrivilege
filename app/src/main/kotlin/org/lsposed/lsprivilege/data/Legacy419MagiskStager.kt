package org.lsposed.lsprivilege.data

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.ZipFile

/**
 * Stages the bundled 4.19 Magisk userspace handoff script and extracts the
 * Magisk binary/boot assets from a local Magisk APK into /data/local/tmp.
 * Staged files live on /data (not a tmpfs), but the running daemon and root
 * state are lost on reboot.
 */
class Legacy419MagiskStager(
    private val openAsset: (String) -> InputStream?,
    private val installedApk: () -> File?,
    private val searchDirs: List<File> = DefaultSearchDirs,
    private val scriptTarget: File = File(ScriptPath),
    private val workDir: File = File(WorkDirPath),
) {
    constructor(context: Context) : this(
        openAsset = { path ->
            try {
                context.assets.open(path)
            } catch (_: IOException) {
                null
            }
        },
        installedApk = {
            try {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(MagiskPackage, 0)
                info.applicationInfo?.sourceDir?.let(::File)?.takeIf { it.isFile }
            } catch (_: Exception) {
                null
            }
        },
    )

    fun stage(log: (String) -> Unit) {
        stageScript(log)
        val stagedBinary = File(workDir, "magisk")
        if (stagedBinary.isFile) {
            runCatching {
                Files.setPosixFilePermissions(
                    stagedBinary.toPath(),
                    PosixFilePermissions.fromString("rwxr-xr-x"),
                )
            }
            log("<k> magisk: binary already staged in ${workDir.absolutePath}")
            return
        }
        if (Files.isSymbolicLink(workDir.toPath())) {
            log("<s> warning: refusing symlinked Magisk work dir ${workDir.absolutePath}")
            return
        }
        val apk = findApk()
        if (apk == null) {
            log(
                "<s> warning: Magisk APK not found (put Magisk-v31.1.apk in Downloads " +
                    "or install the Magisk app); exploit will run temporary-root only",
            )
            return
        }
        extractApk(apk, log)
    }

    private fun stageScript(log: (String) -> Unit) {
        val assetPath = "magisk/setup_magisk_devon.sh"
        val bytes = openAsset(assetPath)?.use { it.readBytes() }
        if (bytes == null || bytes.isEmpty()) {
            log("<s> warning: bundled Magisk setup script asset is missing")
            return
        }
        if (scriptTarget.isFile && scriptTarget.length() == bytes.size.toLong() &&
            runCatching { scriptTarget.readBytes().contentEquals(bytes) }.getOrDefault(false)
        ) {
            log("<k> magisk: setup script up to date (${scriptTarget.absolutePath})")
            return
        }
        if (Files.isSymbolicLink(scriptTarget.toPath())) {
            log("<s> warning: refusing symlinked setup script ${scriptTarget.absolutePath}")
            return
        }
        if (!writeAtomically(scriptTarget, bytes, executable = true)) {
            log("<s> warning: cannot stage Magisk setup script at ${scriptTarget.absolutePath}")
            return
        }
        log("<k> magisk: setup script staged -> ${scriptTarget.absolutePath}")
    }

    private fun findApk(): File? {
        installedApk()?.takeIf { it.isFile }?.let { return it }
        val pattern = Regex("(?i)^magisk.*\\.apk$")
        return searchDirs.asSequence()
            .filter { it.isDirectory }
            .flatMap { dir -> (dir.listFiles()?.asSequence() ?: emptySequence()) }
            .filter { it.isFile && pattern.matches(it.name) }
            .sortedByDescending { it.lastModified() }
            .firstOrNull()
    }

    private fun extractApk(apk: File, log: (String) -> Unit) {
        if (!workDir.isDirectory && !workDir.mkdirs() && !workDir.isDirectory) {
            log("<s> warning: cannot create Magisk work dir ${workDir.absolutePath}")
            return
        }
        if (Files.isSymbolicLink(workDir.toPath())) {
            log("<s> warning: refusing symlinked Magisk work dir ${workDir.absolutePath}")
            return
        }
        log("<k> magisk: extracting ${apk.name} -> ${workDir.absolutePath}")
        var extracted = 0
        val missing = mutableListOf<String>()
        try {
            ZipFile(apk).use { zip ->
                for (payload in Payload) {
                    val entry = zip.getEntry(payload.source)
                    if (entry == null) {
                        missing += payload.source
                        continue
                    }
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val target = File(workDir, payload.target)
                    if (!writeAtomically(target, bytes, payload.executable)) {
                        log("<s> warning: cannot write ${target.absolutePath}")
                        continue
                    }
                    extracted++
                }
            }
        } catch (error: Exception) {
            log("<s> warning: cannot extract Magisk APK ${apk.name}: ${error.message}")
            return
        }
        if (missing.isNotEmpty()) {
            log("<s> warning: Magisk APK missing entries: ${missing.joinToString()}")
        }
        if (extracted > 0) {
            log("<k> magisk: extracted $extracted files from ${apk.name}")
        }
        if (!File(workDir, "magisk").isFile) {
            log("<s> warning: Magisk binary was not extracted; temporary-root only")
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray, executable: Boolean): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) return false
        val temp = File(parent, ".${target.name}.tmp")
        return try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            runCatching {
                Files.setPosixFilePermissions(
                    target.toPath(),
                    PosixFilePermissions.fromString(if (executable) "rwxr-xr-x" else "rw-r--r--"),
                )
            }
            true
        } catch (_: Exception) {
            runCatching { temp.delete() }
            false
        }
    }

    private data class PayloadEntry(
        val source: String,
        val target: String,
        val executable: Boolean,
    )

    companion object {
        const val ScriptPath = "/data/local/tmp/setup_magisk_devon.sh"
        const val WorkDirPath = "/data/local/tmp/.magisk-w"
        private const val MagiskPackage = "com.topjohnwu.magisk"
        private val DefaultSearchDirs = listOf(
            File("/data/local/tmp"),
            File("/sdcard/Download"),
            File("/storage/emulated/0/Download"),
            File("/sdcard/Downloads"),
            File("/storage/emulated/0/Downloads"),
        )
        private val Payload = listOf(
            PayloadEntry("lib/arm64-v8a/libmagisk.so", "magisk", true),
            PayloadEntry("lib/arm64-v8a/libmagiskpolicy.so", "magiskpolicy", true),
            PayloadEntry("lib/arm64-v8a/libmagiskinit.so", "magiskinit", true),
            PayloadEntry("lib/arm64-v8a/libmagiskboot.so", "magiskboot", true),
            PayloadEntry("lib/arm64-v8a/libbusybox.so", "busybox", true),
            PayloadEntry("assets/util_functions.sh", "util_functions.sh", false),
            PayloadEntry("assets/boot_patch.sh", "boot_patch.sh", false),
            PayloadEntry("assets/app_functions.sh", "app_functions.sh", false),
            PayloadEntry("assets/addon.d.sh", "addon.d.sh", false),
            PayloadEntry("assets/module_installer.sh", "module_installer.sh", false),
            PayloadEntry("assets/uninstaller.sh", "uninstaller.sh", false),
        )
    }
}
