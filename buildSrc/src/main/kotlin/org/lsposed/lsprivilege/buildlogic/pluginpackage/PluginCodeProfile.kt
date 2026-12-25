package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.io.File
import java.nio.file.Files
import java.util.jar.Manifest
import java.util.zip.ZipFile
import org.gradle.api.GradleException

/** Checks source JARs before D8 can erase headers and class ownership evidence. */
internal object PluginCodeProfile {
    private val unsupportedHeaders = listOf(
        "Require-Bundle",
        "Fragment-Host",
        "DynamicImport-Package",
        "Bundle-ActivationPolicy",
    )

    fun validate(moduleId: String, codeRoots: List<File>) {
        val classes = linkedMapOf<String, Int>()
        codeRoots.forEachIndexed { rootIndex, root ->
            requireProfile(root.isFile && !Files.isSymbolicLink(root.toPath()), moduleId) {
                "CODE input is not a regular file: ${root.name}"
            }
            try {
                ZipFile(root).use { zip ->
                    val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
                    val manifests = entries.filter { it.name.equals("META-INF/MANIFEST.MF", ignoreCase = true) }
                    requireProfile(manifests.size <= 1, moduleId) { "multiple JAR manifests in ${root.name}" }
                    val attributes = manifests.singleOrNull()?.let { entry ->
                        zip.getInputStream(entry).use { Manifest(it).mainAttributes }
                    }
                    attributes?.let {
                        unsupportedHeaders.forEach { header ->
                            requireProfile(attributes.getValue(header).isNullOrBlank(), moduleId) {
                                "$header is outside the managed plugin profile (${root.name})"
                            }
                        }
                        val classPath = attributes.getValue("Bundle-ClassPath")
                        requireProfile(classPath == null || classPath.trim() == ".", moduleId) {
                            "nested Bundle-ClassPath must be flattened at build time (${root.name})"
                        }
                    }
                    val multiRelease = attributes?.getValue("Multi-Release").equals("true", ignoreCase = true)
                    val entriesInRoot = hashSetOf<String>()
                    entries.forEach { entry ->
                        val classPath = classPath(entry.name, multiRelease) ?: return@forEach
                        requireProfile(entriesInRoot.add(entry.name), moduleId) {
                            "duplicate class entry ${entry.name} in ${root.name}"
                        }
                        val previous = classes.putIfAbsent(classPath, rootIndex)
                        requireProfile(previous == null || previous == rootIndex, moduleId) {
                            "duplicate class $classPath in ${codeRoots[previous!!].name} and ${root.name}"
                        }
                    }
                }
            } catch (failure: GradleException) {
                throw failure
            } catch (failure: Exception) {
                throw GradleException("module $moduleId: unreadable CODE archive ${root.name}", failure)
            }
        }
    }

    private fun classPath(entry: String, multiRelease: Boolean): String? {
        val path = if (entry.startsWith("META-INF/")) {
            if (!multiRelease) return null
            val variant = Regex("META-INF/versions/([1-9][0-9]*)/(.+)").matchEntire(entry) ?: return null
            val version = variant.groupValues[1].toIntOrNull() ?: return null
            if (version < 9) return null
            variant.groupValues[2].takeUnless { it.startsWith("META-INF/") } ?: return null
        } else entry
        return path.takeIf { it.endsWith(".class") && it != "module-info.class" }
    }

    private fun requireProfile(condition: Boolean, moduleId: String, message: () -> String) {
        if (!condition) throw GradleException("module $moduleId: ${message()}")
    }
}
