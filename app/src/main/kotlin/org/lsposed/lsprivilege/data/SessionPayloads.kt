package org.lsposed.lsprivilege.data

import android.content.Context
import android.util.Log
import java.io.File
import java.util.zip.ZipFile

/**
 * Prepares the detached session directory before the native exploit runs:
 * the shell dispatcher, the Magisk seed/zygisk helpers and the Magisk runtime
 * files extracted from the installed Magisk APK. The native root child executes
 * `session.sh`; the extraction only reads the public APK and writes the app's
 * work directory, so it does not need root.
 */
internal object SessionPayloads {
    private const val TAG = "LSPrivilegeSession"
    private const val MAGISK_PACKAGE = "com.topjohnwu.magisk"

    private val commonAssets = listOf(
        "post-process.sh" to "post-process.sh",
        "zygisk-detect.sh" to "zygisk-detect.sh",
    )
    private val magiskSessionAssets = listOf(
        "setup.sh" to "session.sh",
        "magisk-seed.sh" to "magisk-seed.sh",
        "magisk-zygisk.sh" to "magisk-zygisk.sh",
    )
    private val magiskLibs = listOf(
        "libmagisk.so",
        "libbusybox.so",
        "libmagiskboot.so",
        "libmagiskinit.so",
        "libmagiskpolicy.so",
    )
    private val magiskAssets = listOf(
        "util_functions.sh",
        "boot_patch.sh",
        "addon.d.sh",
    )

    /** A PATH entry whose `am` drops the manager-start command while keeping
     * the upstream force-stop. KernelSU late-load otherwise steals focus. */
    fun managerNoStartDir(home: File): File {
        val dir = File(home, "no-manager-start")
        if (!dir.isDirectory && !dir.mkdirs()) return dir
        val am = File(dir, "am")
        if (!am.isFile) {
            am.writeText(
                "#!/system/bin/sh\n" +
                    "if [ \"$1\" = start ]; then exit 0; fi\n" +
                    "exec /system/bin/am \"$@\"\n",
            )
            am.setExecutable(true, false)
        }
        return dir
    }

    /**
     * Copies the shared detection/post-process scripts and, only when the run
     * uses Magisk, the session dispatcher and extracted Magisk runtime.
     * A missing/partial Magisk runtime removes `session.sh`, so the native
     * default root/Enforcing script runs instead.
     */
    fun prepare(context: Context, home: File, magiskSession: Boolean): Boolean {
        if (!home.isDirectory && !home.mkdirs()) return false
        /* A status file describes one completed run; never let the previous
         * run's file suppress this run's post-processing prompt. */
        File(home, "session.status").delete()
        managerNoStartDir(home)
        return try {
            for ((source, target) in commonAssets) {
                copyAsset(context, home, source, target)
            }
            if (!magiskSession) {
                File(home, "session.sh").delete()
                File(home, "magisk-seed.sh").delete()
                File(home, "magisk-zygisk.sh").delete()
                return true
            }
            for ((source, target) in magiskSessionAssets) {
                copyAsset(context, home, source, target)
            }
            val magiskReady = extractMagisk(context, home)
            if (!magiskReady) File(home, "session.sh").delete()
            magiskReady
        } catch (error: Throwable) {
            Log.w(TAG, "session payload preparation failed", error)
            File(home, "session.sh").delete()
            false
        }
    }

    /** Session scripts must reach /system/bin/sh with LF endings even when the
     * APK was built from a CRLF checkout. */
    internal fun normalizeLineEndings(bytes: ByteArray): ByteArray {
        var crlf = false
        for (i in 0 until bytes.size - 1) {
            if (bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) {
                crlf = true
                break
            }
        }
        if (!crlf) return bytes
        val out = ByteArray(bytes.size)
        var n = 0
        var i = 0
        while (i < bytes.size) {
            if (bytes[i] == '\r'.code.toByte() && i + 1 < bytes.size &&
                bytes[i + 1] == '\n'.code.toByte()
            ) {
                i++
            }
            out[n++] = bytes[i]
            i++
        }
        return out.copyOf(n)
    }

    private fun copyAsset(context: Context, home: File, source: String, target: String) {
        val output = File(home, target)
        val bytes = context.assets.open("session/$source").use { it.readBytes() }
        output.writeBytes(normalizeLineEndings(bytes))
        output.setExecutable(true, false)
    }

    /* The installed APK is the trusted source by explicit user decision; no
     * signature allowlist is applied. */
    private fun extractMagisk(context: Context, home: File): Boolean {
        val apk = runCatching {
            context.packageManager.getApplicationInfo(MAGISK_PACKAGE, 0).publicSourceDir
        }.getOrNull() ?: return false
        val libsDir = File(home, "magisk-libs").apply { mkdirs() }
        val assetsDir = File(home, "magisk-assets").apply { mkdirs() }
        ZipFile(apk).use { zip ->
            for (name in magiskLibs) {
                val entry = zip.getEntry("lib/arm64-v8a/$name") ?: return false
                zip.getInputStream(entry).use { input ->
                    File(libsDir, name).outputStream().use { input.copyTo(it) }
                }
            }
            for (name in magiskAssets) {
                val entry = zip.getEntry("assets/$name") ?: return false
                zip.getInputStream(entry).use { input ->
                    File(assetsDir, name).outputStream().use { input.copyTo(it) }
                }
            }
        }
        val magisk = File(home, "magisk")
        File(libsDir, "libmagisk.so").copyTo(magisk, overwrite = true)
        magisk.setExecutable(true, false)
        return true
    }
}
