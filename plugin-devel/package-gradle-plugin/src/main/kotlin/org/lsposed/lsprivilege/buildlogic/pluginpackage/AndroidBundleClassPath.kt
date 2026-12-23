package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.classfile.ClassFile
import aQute.bnd.header.Parameters
import aQute.bnd.osgi.Processor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A root's logical entries, not all descriptor-bearing classes physically below its prefix. */
internal class AndroidCodeRoot(
    val path: String,
    val prefix: String?,
    val entries: LinkedHashMap<String, ByteArray>,
) {
    val classes = entries.filter { (logicalPath, bytes) ->
        logicalPath.endsWith(".class") && DataInputStream(ByteArrayInputStream(bytes)).use {
            logicalPath == ClassFile.parseClassFile(it).this_class + ".class"
        }
    }
}

internal fun androidCodeRoots(entries: LinkedHashMap<String, ByteArray>): List<AndroidCodeRoot> {
    val header = entries["META-INF/MANIFEST.MF"]?.let { Manifest(ByteArrayInputStream(it)).mainAttributes.getValue("Bundle-ClassPath") } ?: "."
    return Parameters(header).keys.map { Processor.removeDuplicateMarker(it) }.map { if (it == "/") "." else it }
        .distinct().mapNotNull { path ->
            if (path == ".") AndroidCodeRoot(path, "", LinkedHashMap(entries))
            else {
                val prefix = path.trimEnd('/') + "/"
                val directory = entries.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
                when {
                    directory.isNotEmpty() -> AndroidCodeRoot(path, prefix, LinkedHashMap(directory))
                    entries.containsKey(path) -> AndroidCodeRoot(path, null, readAndroidArchive(entries.getValue(path)))
                    else -> null // Missing BCP entries do not substitute the outer root.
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
