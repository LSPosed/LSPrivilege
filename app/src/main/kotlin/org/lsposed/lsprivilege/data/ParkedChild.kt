package org.lsposed.lsprivilege.data

import android.os.Process
import java.io.File

/** A 98260 run parks a re-exec'd child (`--ptimer-child`) whose cred points
 *  into reclaimed pages; it lives until the device reboots and is the marker
 *  of a kernel state that must not be attacked twice. */
object ParkedChild {
    const val Arg = "--ptimer-child"

    /** Pid of the parked child this process can see, or null. Only processes
     *  of the same uid are visible (hidepid), so the app finds its own direct
     *  runs and the shell-side UserService finds the Shizuku ones. */
    fun find(): Int? {
        val self = Process.myPid()
        val entries = File("/proc").listFiles()
            ?: error("/proc is not readable, so the previous run cannot be ruled out")
        for (entry in entries) {
            val pid = entry.name.toIntOrNull() ?: continue
            if (pid == self) continue
            val cmdline = runCatching { File(entry, "cmdline").readBytes() }.getOrNull() ?: continue
            if (cmdline.isEmpty()) continue
            val args = String(cmdline, Charsets.UTF_8).split('\u0000')
            if (args.any { it == Arg }) return pid
        }
        return null
    }
}
