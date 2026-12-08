package org.lsposed.lsprivilege.shizuku

import android.content.Context
import android.os.Process
import androidx.annotation.Keep
import org.lsposed.lsprivilege.data.CpuAffinity
import org.lsposed.lsprivilege.data.ManagerScanner
import org.lsposed.lsprivilege.data.NativeProfileDocument
import org.lsposed.lsprivilege.data.RootLauncher
import org.lsposed.lsprivilege.data.RunArtifacts
import org.lsposed.lsprivilege.data.SessionLog
import org.lsposed.lsprivilege.data.SessionPayloads
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

@Keep
class LSPrivilegeUserService(private val context: Context) : ILSPrivilegeUserService.Stub() {
    private val running = AtomicBoolean(false)

    private companion object {
        const val StatusMarker = "\u001ePRIV_STATUS"
        const val StatusAck = "\u001ePRIV_STATUS_ACK\n"
        const val StatusDisabled = "\u001ePRIV_STATUS_DISABLED"
    }

    override fun runExploit(
        primaryCpu: Int,
        consumerCpu: Int,
        safeMode: Boolean,
        forceAttack: Boolean,
        profileBlob: ByteArray,
        debugDir: String?,
        callback: ILSPrivilegeCallback,
        statusCallback: ILSPrivilegeStatusCallback,
    ) = runExploitAsManager(primaryCpu, consumerCpu, safeMode, forceAttack, profileBlob, debugDir, null, callback, statusCallback)

    override fun runExploitAsManager(
        primaryCpu: Int,
        consumerCpu: Int,
        safeMode: Boolean,
        forceAttack: Boolean,
        profileBlob: ByteArray,
        debugDir: String?,
        managerPackage: String?,
        callback: ILSPrivilegeCallback,
        statusCallback: ILSPrivilegeStatusCallback,
    ) {
        if (!running.compareAndSet(false, true)) {
            callback.onLog("<s> error: another LSPrivilege process is already running")
            callback.onComplete(1)
            return
        }
        Thread({
            val exitCode = runCatching {
                require(Process.myUid() == Process.SHELL_UID) {
                    "Shizuku UserService uid=${Process.myUid()}, expected ${Process.SHELL_UID}"
                }
                val status = File("/proc/self/status").readText()
                require(Regex("(?m)^Seccomp:\\s*0$").containsMatchIn(status)) {
                    "Shizuku UserService is still seccomp-filtered"
                }
                val release = System.getProperty("os.version", "").orEmpty()
                val allowedCpus = CpuAffinity.allowed()
                callback.onLog("<s> allowed_cpus=${CpuAffinity.describe(allowedCpus)}")
                require(CpuAffinity.contains(allowedCpus, primaryCpu, consumerCpu)) {
                    "CPU pair $primaryCpu,$consumerCpu is outside the allowed cpuset " +
                        "(${CpuAffinity.describe(allowedCpus)}); bring the app to the " +
                        "foreground, unlock the screen, and retry"
                }
                require(profileBlob.size >= 16) { "profile blob is too short" }
                // PROFILE-SUGGEST-01: recommend_shizuku is a suggestion; the
                // blob's meta section carries it, and the app already chose the
                // Shizuku path, so it is logged, never a gate.
                if (NativeProfileDocument.fromBinary(profileBlob)?.recommendShizuku != 1u) {
                    callback.onLog("<s> kernel does not require Shizuku; running on user request")
                }

                val binary = File(context.applicationInfo.nativeLibraryDir, "liblsprivilege.so")
                require(binary.isFile) { "missing LSPrivilege binary: ${binary.absolutePath}" }

                val workDir = File(RunArtifacts.ShizukuWorkDir).apply {
                    require(isDirectory || mkdirs()) { "cannot create $absolutePath" }
                }
                val profileRelease = runCatching {
                    NativeProfileDocument.fromBinary(profileBlob)?.release
                }.getOrNull().orEmpty()
                val nonGki = ManagerScanner.isNonGki(profileRelease)
                /* Magisk is the session manager only on non-GKI kernels; a
                 * GKI run keeps the native KernelSU/APatch handoff. */
                val magiskSession = nonGki &&
                    (managerPackage.isNullOrBlank() || ManagerScanner.isMagisk(managerPackage))
                if (!SessionPayloads.prepare(context, workDir, magiskSession)) {
                    callback.onLog("<s> warning: session payloads unavailable; native default script")
                }
                callback.onLog("<s> Shizuku ready: uid=${Process.myUid()} Seccomp=0")
                callback.onLog("<s> kernel: $release")
                // Same resolution as the direct path: chosen manager first,
                // then the built-ins. Native gets the path via LSPRIVILEGE_KSUD.
                val ksudPath = if (magiskSession) null
                else ManagerScanner.resolveDaemonBinary(context.packageManager, managerPackage)
                val isApatch = ManagerScanner.isApatch(ksudPath)
                val daemonTag = if (magiskSession) "[mag]"
                else ManagerScanner.managerTag(managerPackage, ksudPath, nonGki)
                callback.onLog("<s> manager: ${if (magiskSession) "magisk" else if (isApatch) "apatch" else "kernelsu"}")
                if (ksudPath != null) {
                    callback.onLog("<s> ${if (isApatch) "apd" else "ksud"} resolved: ${ksudPath.absolutePath}")
                } else if (!magiskSession) {
                    callback.onLog("<s> warning: ksud/apd not found")
                }
                val nativeLog = File(workDir, ".lsprivilege_native.log").apply { writeText("") }
                // U01-S14: per-run KernelSU/APatch log so a previous run's markers can
                // never satisfy the handoff probe; the native process receives
                // the resolved path via LSPRIVILEGE_KSU_LOG.
                val ksuLog = File(workDir, "lsprivilege-ksu-${System.currentTimeMillis()}.log")
                // v2: safe_mode lives in the meta section; there is no fixed
                // slot offset, so the blob is rescanned and rewritten.
                val effectiveBlob = if (safeMode) {
                    NativeProfileDocument.patchSafeMode(profileBlob) ?: profileBlob
                } else {
                    profileBlob
                }
                val argv = mutableListOf(
                    binary.absolutePath,
                    "--lsprivilege-app-call",
                    "--enable-status-record",
                )
                if (forceAttack) {
                    argv += "--force-attack"
                }
                if (!debugDir.isNullOrEmpty()) {
                    argv += listOf("--dump-kernel-log", debugDir)
                }
                val effectiveManager = if (magiskSession) ManagerScanner.MAGISK_PACKAGE else managerPackage
                if (!effectiveManager.isNullOrEmpty()) {
                    argv += listOf("--manager-package", effectiveManager)
                }
                callback.onLog("<b> starting native: ${binary.absolutePath}")
                ProcessBuilder(argv)
                    .directory(workDir)
                    .redirectErrorStream(true)
                    .redirectOutput(nativeLog)
                    .apply {
                        environment()["LSPRIVILEGE_HOME"] = workDir.absolutePath
                        environment()["TMPDIR"] = workDir.absolutePath
                        environment()["HOME"] = workDir.absolutePath
                        environment()["LSPRIVILEGE_KSU_LOG"] = ksuLog.absolutePath
                        if (ksudPath != null) {
                            environment()["LSPRIVILEGE_KSUD"] = ksudPath.absolutePath
                        }
                    }
                    .start()
                    .let { process ->
                        val stdinOut = process.outputStream
                        /* Length-prefixed PRIV1; stdin stays open for the ACK. */
                        runCatching {
                            val length = effectiveBlob.size
                            stdinOut.write(
                                byteArrayOf(
                                    (length ushr 24).toByte(),
                                    (length ushr 16).toByte(),
                                    (length ushr 8).toByte(),
                                    length.toByte(),
                                ),
                            )
                            stdinOut.write(effectiveBlob)
                            stdinOut.flush()
                        }
                        // The native process writes its log to a file and this
                        // tailer forwards lines asynchronously. Reading a pipe
                        // here applied backpressure inside the PI race window
                        // (every line also costs a binder round trip), which
                        // stalled the route and ended in a kernel panic.
                        val tailer = Thread({
                            relayLog(nativeLog, ksuLog, daemonTag, callback, statusCallback, stdinOut)
                        }, "lsprivilege-shizuku-tailer").apply {
                            isDaemon = true
                            start()
                        }
                        val exitCode = process.waitFor()
                        callback.onLog("<b> native exited code=$exitCode")
                        Thread.sleep(200)
                        tailer.interrupt()
                        tailer.join(1000)
                        /* The app already archived/streamed the log; keep no
                         * run artifacts in /data/local/tmp. */
                        if (!RunArtifacts.cleanupWorkDir(workDir)) {
                            callback.onLog("<s> warning: cannot remove ${workDir.absolutePath}")
                        }
                        runCatching { File("/data/local/tmp/.lsprivilege_kpatch.ko").delete() }
                        exitCode
                    }
            }.getOrElse { error ->
                runCatching { callback.onLog("<s> error: ${error.message}") }
                1
            }
            running.set(false)
            runCatching { callback.onComplete(exitCode) }
        }, "lsprivilege-shizuku-runner").start()
    }

    /** Forward complete native log lines without ever blocking the native
     * process; the file is the transport, binder is only the display path. */
    /** Forwards status events to the app (persist) and ACKs the native process;
     *  returns true when the line was a status event. */
    private fun handleStatusLine(
        line: String,
        statusCallback: ILSPrivilegeStatusCallback,
        stdinOut: java.io.OutputStream,
    ): Boolean {
        if (!line.startsWith(StatusMarker)) return false
        if (line.contains(StatusDisabled)) {
            runCatching { statusCallback.onStatus("", "disabled") }
            return true
        }
        val parts = line.removePrefix(StatusMarker).trim().split(' ')
        if (parts.size >= 2) {
            runCatching { statusCallback.onStatus(parts[0], parts[1]) }
            runCatching {
                stdinOut.write(StatusAck.toByteArray(Charsets.UTF_8))
                stdinOut.flush()
            }
        }
        return true
    }

    private fun drainCompleteLines(
        file: File,
        offset: Long,
        pending: StringBuilder,
        onLine: (String) -> Unit,
    ): Long {
        if (!file.isFile) return offset
        var cur = offset
        RandomAccessFile(file, "r").use { handle ->
            if (cur > handle.length()) {
                cur = 0
                pending.clear()
            }
            handle.seek(cur)
            while (true) {
                val byte = handle.read()
                if (byte == -1) break
                if (byte == '\n'.code) {
                    val line = pending.toString()
                    pending.clear()
                    cur = handle.filePointer
                    if (line.isNotEmpty()) onLine(line)
                } else {
                    pending.append(byte.toChar())
                }
            }
        }
        return cur
    }

    private fun relayLog(
        logFile: File,
        ksuLogFile: File,
        daemonTag: String,
        callback: ILSPrivilegeCallback,
        statusCallback: ILSPrivilegeStatusCallback,
        stdinOut: java.io.OutputStream,
    ) {
        var offset = 0L
        val pending = StringBuilder()
        var ksuOffset = 0L
        val ksuPending = StringBuilder()
        while (!Thread.currentThread().isInterrupted) {
            try {
                offset = drainCompleteLines(logFile, offset, pending) { line ->
                    if (!handleStatusLine(line, statusCallback, stdinOut)) {
                        runCatching {
                            callback.onLog(
                                SessionLog.rewriteNativeLine(line, daemonTag == "[mag]"),
                            )
                        }
                    }
                }
                ksuOffset = drainCompleteLines(ksuLogFile, ksuOffset, ksuPending) { line ->
                    runCatching { callback.onLog("$daemonTag $line") }
                }
                Thread.sleep(100)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            } catch (_: Exception) {
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    override fun runPostProcess(
        force: Boolean,
        apply: Boolean,
        softReboot: Boolean,
        managerPackage: String?,
        callback: ILSPrivilegeCallback,
    ) {
        val workDir = File(RunArtifacts.ShizukuWorkDir)
        val script = File(workDir, "post-process.sh")
        if (!script.isFile) {
            callback.onLog("<k> error: post-process script missing")
            callback.onComplete(1)
            return
        }
        if (!running.compareAndSet(false, true)) {
            callback.onLog("<s> error: another LSPrivilege process is already running")
            callback.onComplete(1)
            return
        }
        val mode = if (softReboot) "gki" else "magisk"
        /* Non-GKI is the Magisk route; GKI picks the selected KSU/APatch CLI.
         * Both manager CLIs ship the same "soft-reboot" subcommand; leaving
         * SOFT_REBOOT empty keeps the old generic setprop fallback. */
        val daemon = if (softReboot) {
            ManagerScanner.resolveDaemonBinary(context.packageManager, managerPackage)
        } else {
            null
        }
        val manager = when {
            !softReboot -> null
            ManagerScanner.isApatch(daemon) -> "apatch"
            else -> "kernelsu"
        }
        val softRebootPath = when (manager) {
            "apatch" -> "/data/adb/apd"
            "kernelsu" -> "/data/adb/ksud"
            else -> ""
        }
        val managerEnv = if (manager != null) {
            "MANAGER=$manager SOFT_REBOOT='$softRebootPath' "
        } else {
            ""
        }
        val command = "LSPRIVILEGE_HOME='${workDir.absolutePath}' MODE=$mode " +
            managerEnv +
            "FORCE=${if (force) 1 else 0} APPLY=${if (apply) 1 else 0} " +
            "sh '${script.absolutePath}'"
        Thread({
            val exitCode = runCatching {
                val process = ProcessBuilder(RootLauncher.command(command, softReboot))
                    .redirectErrorStream(true)
                    .start()
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { callback.onLog("<k> $it") }
                }
                process.waitFor()
            }.getOrElse { error ->
                runCatching { callback.onLog("<k> error: post-process failed: ${error.message}") }
                1
            }
            running.set(false)
            runCatching { callback.onComplete(exitCode) }
        }, "lsprivilege-postprocess").start()
    }

    override fun destroy() {
        if (!running.get()) kotlin.system.exitProcess(0)
    }
}
