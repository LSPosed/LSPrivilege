package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.objectweb.asm.ClassReader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A root's logical entries, not all descriptor-bearing classes physically below its prefix. */
internal class AndroidCodeRoot(
    val path: String,
    val prefix: String?,
    val entries: LinkedHashMap<String, ByteArray>,
    selectedClasses: LinkedHashMap<String, ByteArray>? = null,
) {
    val classes = selectedClasses ?: entries.filter { (logicalPath, bytes) ->
        logicalPath.endsWith(".class") && logicalPath == ClassReader(bytes).className + ".class"
    }
}

internal fun defaultAndroidCodeRoots(entries: Map<String, ByteArray>, moduleRoots: Set<String>): List<String> {
    val canonicalModuleRoots = moduleRoots.mapTo(hashSetOf(), ::canonicalAndroidCodeRoot)
    return listOf(".") + entries.keys.asSequence()
        .filter { it.startsWith("libs/") && it.endsWith(".jar") && it.removePrefix("libs/").none { char -> char == '/' } }
        .sorted()
        .filterNot { path -> canonicalAndroidCodeRoot(path) in canonicalModuleRoots }
}

internal fun canonicalAndroidCodeRoot(path: String): String = when {
    path == "/" || path == "." -> "."
    else -> path.trimEnd('/')
}

internal fun androidCodeRoots(entries: LinkedHashMap<String, ByteArray>, selectedRoots: List<String>): List<AndroidCodeRoot> {
    val roots = selectedRoots.map(::canonicalAndroidCodeRoot)
    require(roots.distinct().size == roots.size) { "Code roots must not repeat" }
    roots.forEach { path ->
        val segments = path.trimEnd('/').split('/')
        require(path == "." || (!path.startsWith('/') && segments.none { it.isEmpty() || it == ".." })) {
            "Invalid code root: $path"
        }
    }
    return roots.mapNotNull { path ->
            if (path == ".") AndroidCodeRoot(path, "", LinkedHashMap(entries))
            else {
                val prefix = path.trimEnd('/') + "/"
                val directory = entries.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
                when {
                    directory.isNotEmpty() -> AndroidCodeRoot(path, prefix, LinkedHashMap(directory))
                    entries.containsKey(path) -> AndroidCodeRoot(path, null, readAndroidArchive(entries.getValue(path)))
                    else -> null // Missing declared roots do not substitute the outer root.
                }
            }
        }
}

internal fun readAndroidArchive(bytes: ByteArray): LinkedHashMap<String, ByteArray> = linkedMapOf<String, ByteArray>().apply {
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory) check(put(entry.name, zip.readBytes()) == null) { "Repeated bundle entry: ${entry.name}" }
        }
    }
}

internal fun writeAndroidArchive(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { output ->
    ZipOutputStream(output).use { zip ->
        entries.forEach { (path, bytes) ->
            zip.putNextEntry(ZipEntry(path).apply { time = 0 })
            zip.write(bytes)
            zip.closeEntry()
        }
    }
}.toByteArray()
