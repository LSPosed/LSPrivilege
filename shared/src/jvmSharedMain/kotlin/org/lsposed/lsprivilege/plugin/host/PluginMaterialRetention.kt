package org.lsposed.lsprivilege.plugin.host

import java.io.File
import java.nio.file.Files

/** A loader keeps this token reachable; the cleanup action contains paths only, never a loader. */
internal class PluginMaterialRetention(directory: File) : AutoCloseable {
    private val reference = Reaper.register(this, directory.canonicalFile)
    override fun close() = reference.release()

    private class RetainedDirectory(owner: Any, val directory: File, queue: java.lang.ref.ReferenceQueue<Any>) :
        java.lang.ref.PhantomReference<Any>(owner, queue) {
        private var released = false
        @Synchronized fun release() {
            if (released) return
            deleteMaterializedDirectory(directory)
            released = true
            Reaper.references.remove(this)
            clear()
        }
    }

    private object Reaper {
        val references = java.util.concurrent.ConcurrentHashMap.newKeySet<RetainedDirectory>()
        private val queue = java.lang.ref.ReferenceQueue<Any>()
        init {
            Thread({
                while (true) {
                    val reference = queue.remove() as RetainedDirectory
                    try {
                        reference.release()
                    } catch (failure: Exception) {
                        references.remove(reference)
                        org.apache.logging.log4j.LogManager.getLogger("lsprivilege.plugin.material").warn(
                            "Cannot release unreachable plugin material {}", reference.directory, failure)
                    }
                }
            }, "plugin-material-release").apply {
                isDaemon = true
                contextClassLoader = PluginMaterialRetention::class.java.classLoader
                start()
            }
        }
        fun register(owner: Any, directory: File): RetainedDirectory = RetainedDirectory(owner, directory, queue).also(references::add)
    }
}

internal fun deleteMaterializedDirectory(directory: File) {
    if (!directory.exists()) return
    Files.walk(directory.toPath()).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
    }
}
