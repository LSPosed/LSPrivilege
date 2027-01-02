package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.File
import org.objectweb.asm.ClassReader
import org.objectweb.asm.tree.ClassNode

/** The source entry and its archive placement use the same existing module identity. */
object PluginEnvironmentSources {
    private const val MARKER = "Lorg/lsposed/lsprivilege/plugin/api/internal/PluginEnvironmentEntry;"

    fun packageName(authorPackage: String, groupPackage: String, plugin: String, module: String): String {
        fun part(value: String): String {
            val escaped = value.map { char -> when {
                char == '_' -> "__"
                char.isLetterOrDigit() -> char.toString()
                else -> "_x${char.code.toString(16)}_"
            } }.joinToString("")
            return "m_$escaped"
        }
        return "org.lsposed.lsprivilege.generated.author.${authorPackage.split('.').joinToString(".", transform = ::part)}.group.${groupPackage.split('.').joinToString(".", transform = ::part)}.plugin.${part(plugin)}.module.${part(module)}"
    }

    @JvmStatic
    fun generate(authorPackage: String, groupPackage: String, plugin: String, modulesJson: String, output: File) {
        val modules = ObjectMapper().readTree(modulesJson)
        modules.filter { it.path("codeRoots").size() > 0 || it.path("id").asText() == "main" &&
            !it.path("codeRootsExplicit").asBoolean(false) }.forEach { module ->
            val id = module.path("id").asText()
            val name = packageName(authorPackage, groupPackage, plugin, id)
            val file = output.resolve(name.replace('.', '/') + "/PluginEnv.kt")
            file.parentFile.mkdirs()
            file.writeText("""
                package $name

                import org.lsposed.lsprivilege.plugin.api.PluginContext
                import org.lsposed.lsprivilege.plugin.api.PluginModule
                import org.lsposed.lsprivilege.plugin.api.internal.PluginEnvironmentEntry
                import org.lsposed.lsprivilege.plugin.api.internal.PluginEnvironmentRuntime

                @PluginEnvironmentEntry(${ObjectMapper().writeValueAsString(id)})
                object PluginEnv {
                    private val environment: PluginEnvironmentRuntime
                        get() = PluginEnv::class.java.classLoader as? PluginEnvironmentRuntime
                            ?: error("PluginEnvNotReady: the defining module has no captured environment")
                    val context: PluginContext get() = environment.pluginContext
                    val module: PluginModule get() = environment.pluginModule
                }
            """.trimIndent() + "\n")
        }
    }

    internal fun moduleId(node: ClassNode): String? {
        val annotation = (node.visibleAnnotations.orEmpty() + node.invisibleAnnotations.orEmpty())
            .singleOrNull { it.desc == MARKER } ?: return null
        val values = annotation.values.orEmpty().chunked(2).associate { it[0] as String to it[1] }
        return values["moduleId"] as? String ?: error("Generated PluginEnv has no module identity: ${node.name}")
    }

    internal fun relocate(entries: LinkedHashMap<String, ByteArray>, modules: List<PluginModuleInput>): Map<String, String> {
        val selected = entries.filterKeys { it.endsWith(".class") }.mapNotNull { (path, bytes) ->
            val node = ClassNode()
            ClassReader(bytes).accept(node, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
            moduleId(node)?.let { Triple(path, bytes, it) }
        }
        val roots = linkedMapOf<String, String>()
        selected.groupBy { it.third }.forEach { (moduleId, classes) ->
            val module = modules.singleOrNull { it.id == moduleId }
                ?: error("Generated PluginEnv names an absent module: $moduleId")
            require(module.codeRoots.isNotEmpty() || module.id == "main" && !module.codeRootsExplicit) {
                "Generated PluginEnv cannot promote a resource-only module: $moduleId"
            }
            require(classes.size == 1) { "Repeated generated PluginEnv for $moduleId" }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(moduleId.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val root = "libs/lsprivilege-environment-$digest.jar"
            require(root !in entries) { "Generated environment code root already exists: $root" }
            entries[root] = writeAndroidArchive(classes.associate { it.first to it.second })
            classes.forEach { entries.remove(it.first) }
            roots[moduleId] = root
        }
        return roots
    }
}
