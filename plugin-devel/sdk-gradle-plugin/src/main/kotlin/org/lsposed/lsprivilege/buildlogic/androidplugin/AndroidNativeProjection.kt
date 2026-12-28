package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import org.gradle.process.ExecOperations

/** One projection step for native files from either JVM JAR or AGP AAR producers. */
internal object AndroidNativeProjection {
    fun write(entries: MutableMap<String, ByteArray>, inspector: File?, platform: Map<String, List<String>>,
              exec: ExecOperations, temporaryDirectory: File) {
        val libraries = entries.filterKeys { it.startsWith("jni/") && it.endsWith(".so") }
        if (libraries.isEmpty()) return
        val tool = requireNotNull(inspector) { "Native bundle requires the selected NDK ELF inspector" }
        val mapper = ObjectMapper()
        val document = mapper.createObjectNode().put("schemaVersion", 1)
        val facts = document.putArray("libraries")
        libraries.toSortedMap().forEach { (path, bytes) ->
            val parts = path.split('/')
            require(parts.size >= 3 && parts.none { it.isEmpty() || it == ".." }) { "Invalid native archive path: $path" }
            val library = temporaryDirectory.resolve("native-inspect/$path").apply { parentFile.mkdirs(); writeBytes(bytes) }
            val output = ByteArrayOutputStream()
            exec.exec {
                commandLine(tool, "--elf-output-style=JSON", "--file-header", "--dynamic-table", library)
                standardOutput = output
            }.assertNormalExitValue()
            val inspection = mapper.readTree(output.toByteArray()).single()
            val expected = mapOf("armeabi-v7a" to (1 to 40), "arm64-v8a" to (2 to 183),
                "x86" to (1 to 3), "x86_64" to (2 to 62)).getValue(parts[1])
            val header = inspection.path("ElfHeader")
            require(header.path("Ident").path("Class").path("Value").asInt() == expected.first &&
                header.path("Ident").path("DataEncoding").path("Value").asInt() == 1 &&
                header.path("Machine").path("Value").asInt() == expected.second &&
                header.path("Type").asText() == "SharedObject (0x3)") {
                "Native payload does not match Android ABI ${parts[1]}: $path"
            }
            val dynamic = inspection.path("DynamicSection")
            check(dynamic.isArray) { "ELF inspector did not return a dynamic section for $path" }
            val fact = facts.addObject().put("path", path).put("abi", parts[1])
                .put("sha256", MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) })
            val soname = dynamic.singleOrNull { it.path("Type").asText() == "SONAME" }?.path("Name")?.asText()
            if (soname == null) fact.putNull("soname") else fact.put("soname", soname)
            val needed = dynamic.filter { it.path("Type").asText() == "NEEDED" }.map { it.get("Library").textValue() }
            fact.putArray("needed").also { target -> needed.forEach(target::add) }
            fact.putArray("platform").also { target -> needed.filter { it in platform[parts[1]].orEmpty() }.forEach(target::add) }
        }
        entries["META-INF/lsprivilege/native-libraries.json"] = mapper.writeValueAsBytes(document)
    }
}
