package org.lsposed.lsprivilege.plugin.host.osgi

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

class AndroidModuleConnectorTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun connectContentKeepsIdentityAndAnOpenResourceSurvivesContentClose() {
        val archive = temporary.newFile("bundle.jar")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Bundle-SymbolicName", "example.bundle")
        }
        JarOutputStream(archive.outputStream(), manifest).use {
            it.putNextEntry(JarEntry("late/resource.txt"))
            it.write("frozen bytes".toByteArray())
            it.closeEntry()
        }
        val connector = AndroidModuleConnector(listOf(AndroidBundleRevision("frozen:one", archive, listOf(archive))))
        assertFalse(connector.connect("frozen:unknown").isPresent)
        val module = connector.connect("frozen:one").get()
        val content = module.content
        assertSame(content, module.content)
        content.open()
        assertFalse(content.headers.isPresent)
        assertTrue(content.entries.contains("late/resource.txt"))
        val stream = content.getEntry("late/resource.txt").get().inputStream
        content.close()
        assertEquals("frozen bytes", stream.bufferedReader().use { it.readText() })
        assertTrue(runCatching { content.entries }.exceptionOrNull() is IllegalStateException)
        content.open()
        assertEquals("frozen bytes", content.getEntry("late/resource.txt").get().inputStream.bufferedReader().use { it.readText() })
        content.close()
        assertTrue(archive.isFile)
    }

    @Test fun revisionCapturesOrderedCodeAndNativeInputsWithoutTakingTheirDeletionOwnership() {
        val archive = temporary.newFile("bundle.jar")
        val other = temporary.newFile("embedded.jar")
        val nativeDirectory = temporary.newFolder("native")
        val code = mutableListOf(archive, other)
        val native = mutableListOf(nativeDirectory)
        val revision = AndroidBundleRevision("frozen:one", archive, code, native)
        code.clear(); native.clear()
        assertEquals(listOf(archive.canonicalFile, other.canonicalFile), revision.classPathFiles)
        assertEquals(listOf(nativeDirectory.canonicalFile), revision.nativeLibraryDirectories)
        assertTrue(listOf(archive, other).all(File::isFile))
    }
}
