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

    private val shellAssets = listOf(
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

    /** Best effort: a missing or partial Magisk app leaves the native default script. */
    fun prepare(context: Context, home: File): Boolean {
        if (!home.isDirectory && !home.mkdirs()) return false
        return try {
            for ((source, target) in shellAssets) {
                val output = File(home, target)
                context.assets.open("session/$source").use { input ->
                    output.outputStream().use { input.copyTo(it) }
                }
                output.setExecutable(true, false)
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
