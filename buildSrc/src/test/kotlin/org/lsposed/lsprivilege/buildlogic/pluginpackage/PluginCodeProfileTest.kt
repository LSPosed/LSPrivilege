package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.api.GradleException
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PluginCodeProfileTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `reports unsupported headers including folded and case insensitive names`() {
        listOf(
            "Require-Bundle: dependency",
            "fragment-host: host",
            "DynamicImport-Package: example.\r\n *",
            "Bundle-ActivationPolicy: lazy",
            "Bundle-ClassPath: .,lib/dependency.jar",
        ).forEachIndexed { index, header ->
            val archive = jar("unsupported$index.jar", header)
            val failure = assertThrows(GradleException::class.java) {
                PluginCodeProfile.validate("provider", listOf(archive))
            }
            assertTrue(failure.message!!.contains("module provider:"))
            assertTrue(failure.message!!.contains(archive.name))
            assertTrue(failure.message!!.contains(header.substringBefore(':').lowercase(), ignoreCase = true))
        }
    }

    @Test
    fun `multiple roots have one class owner per module but independent modules may share names`() {
        val first = jar("first.jar", classes = listOf("example/Implementation.class"))
        val second = jar("second.jar", classes = listOf("example/Implementation.class"))
        val failure = assertThrows(GradleException::class.java) {
            PluginCodeProfile.validate("main", listOf(first, second))
        }
        assertTrue(failure.message!!.contains("duplicate class example/Implementation.class"))
        assertTrue(failure.message!!.contains("first.jar and second.jar"))
        assertDoesNotThrow { PluginCodeProfile.validate("v1", listOf(first)) }
        assertDoesNotThrow { PluginCodeProfile.validate("v2", listOf(second)) }
    }

    @Test
    fun `multi release variants share an owner only inside the same root`() {
        val base = "example/Implementation.class"
        val variant = "META-INF/versions/17/$base"
        val sameRoot = jar("same-root.jar", "Multi-Release: true", listOf(base, variant))
        assertDoesNotThrow { PluginCodeProfile.validate("main", listOf(sameRoot)) }

        val first = jar("variant.jar", "Multi-Release: true", listOf(variant))
        val second = jar("base.jar", classes = listOf(base))
        val failure = assertThrows(GradleException::class.java) {
            PluginCodeProfile.validate("main", listOf(first, second))
        }
        assertTrue(failure.message!!.contains("duplicate class $base"))

        val ordinary = jar("ordinary.jar", classes = listOf(variant))
        assertDoesNotThrow { PluginCodeProfile.validate("main", listOf(ordinary, second)) }
    }

    @Test
    fun `ordinary jars and distinct roots retain supported input forms`() {
        val first = jar("first.jar", "Bundle-ClassPath: .", listOf("example/One.class"))
        val second = jar("second.jar", classes = listOf("example/Two.class"))
        assertDoesNotThrow { PluginCodeProfile.validate("main", listOf(first, second)) }
        assertDoesNotThrow { PluginCodeProfile.validate("data-only", emptyList()) }
    }

    private fun jar(name: String, header: String? = null, classes: List<String> = emptyList()) =
        directory.resolve(name).toFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                if (header != null) {
                    zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
                    zip.write("Manifest-Version: 1.0\r\n$header\r\n\r\n".toByteArray())
                    zip.closeEntry()
                }
                classes.forEach { path ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(byteArrayOf(1))
                    zip.closeEntry()
                }
            }
        }
}
