package org.lsposed.lsprivilege.plugin.host

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.osgi.framework.Constants
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.jar.Attributes
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.zip.ZipEntry

class AndroidBundleMaterializerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun classPathPreservesDeclaredRootOrderDirectoryRootsAndMultidex() {
        // Marker bytes exercise file preparation only; actual DEX execution belongs to Android device tests.
        val nested = jar(entries = mapOf("classes.dex" to bytes("nested"), "late.txt" to bytes("nested resource")))
        val bundle = archive("bundle.jar", jar("lib/embedded.jar,code,.,missing.jar", mapOf(
            "classes.dex" to bytes("outer"), "lib/embedded.jar" to nested,
            "code/classes.dex" to bytes("directory"), "code/classes2.dex" to bytes("second dex"),
            "code/late.txt" to bytes("directory resource"), "late.txt" to bytes("outer resource"),
        )))
        val workspace = temporary.newFolder()
        var releases = 0
        val prepared = AndroidBundleMaterializer.materialize("exact", bundle, workspace, "arm64-v8a", retainedInputs = AutoCloseable { releases++ })
        val roots = prepared.revision.classPathFiles
        assertEquals(listOf("nested", "directory", "outer"), roots.map { read(it, "classes.dex") })
        assertEquals("second dex", read(roots[1], "classes2.dex"))
        assertEquals("directory resource", read(roots[1], "late.txt"))
        assertEquals(bundle.canonicalFile, roots[2])
        assertEquals(0, releases)
        prepared.close()
        prepared.close()
        assertEquals(1, releases)
        assertTrue(bundle.isFile)
        assertTrue(roots.take(2).none(File::exists))
        assertTrue(workspace.listFiles()!!.isEmpty())
    }

    @Test fun nativeMaterializationSelectsAbiAndRetainsWholeDependencySetUntilOwnerClose() {
        val bundle = archive("native-bundle.jar", jar(entries = mapOf(
            "native/arm64/libentry.so" to bytes("entry"), "native/arm64/libdependency.so" to bytes("dependency"),
            "native/x86/libentry.so" to bytes("other ABI"),
        )))
        val raw = archive("libextra.so", bytes("raw"))
        val selected = listOf(
            AndroidNativeLibrary("arm64-v8a", bundle, "libentry.so", "native/arm64/libentry.so"),
            AndroidNativeLibrary("arm64-v8a", bundle, "libdependency.so", "native/arm64/libdependency.so"),
            AndroidNativeLibrary("x86", bundle, "libentry.so", "native/x86/libentry.so"),
            AndroidNativeLibrary("arm64-v8a", raw, "libextra.so"),
        )
        var releases = 0
        val prepared = AndroidBundleMaterializer.materialize("native", bundle, temporary.newFolder(), "arm64-v8a", nativeLibraries = selected, retainedInputs = AutoCloseable { releases++ })
        assertEquals(listOf(bundle.canonicalFile), prepared.revision.classPathFiles)
        val directory = prepared.revision.nativeLibraryDirectories.single()
        assertEquals("entry", directory.resolve("libentry.so").readText())
        assertEquals("dependency", directory.resolve("libdependency.so").readText())
        assertEquals("raw", directory.resolve("libextra.so").readText())
        assertEquals(0, releases)
        prepared.close()
        assertFalse(directory.exists())
        assertEquals(1, releases)
        assertTrue(bundle.isFile)
        assertTrue(raw.isFile)
    }

    @Test fun resourceOnlyNestedDirectoryAndOuterRootsPreserveOrder() {
        val nested = jar(entries = mapOf("value.txt" to bytes("nested")))
        // Deliberately no explicit directory ZIP entries: production D8 packaging also omits them.
        val bundle = archive("resources.jar", jar("lib/resources.jar,resources,.", mapOf(
            "lib/resources.jar" to nested, "resources/value.txt" to bytes("directory"), "value.txt" to bytes("outer"),
        )))
        var releases = 0
        val prepared = AndroidBundleMaterializer.materialize("resource-only", bundle, temporary.newFolder(), "arm64-v8a", retainedInputs = AutoCloseable { releases++ })
        val roots = prepared.revision.classPathFiles
        assertEquals(3, roots.size)
        assertEquals(listOf("nested", "directory", "outer"), roots.map { read(it, "value.txt") })
        assertEquals(0, releases)
        assertEquals("outer", read(prepared.revision.archive, "value.txt"))
        prepared.close()
        assertEquals(1, releases)
    }

    @Test fun preparationFailureReleasesInputsAndRemovesOnlyDerivedFiles() {
        val bundle = archive("failure.jar", jar(entries = emptyMap()))
        val workspace = temporary.newFolder()
        var releases = 0
        val failure = runCatching {
            AndroidBundleMaterializer.materialize("failure", bundle, workspace, "arm64-v8a",
                nativeLibraries = listOf(AndroidNativeLibrary("arm64-v8a", bundle, "libmissing.so", "missing")), retainedInputs = AutoCloseable { releases++ })
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(1, releases)
        assertTrue(workspace.listFiles()!!.isEmpty())
        assertTrue(bundle.isFile)
    }

    @Test fun unconvertedNestedJvmClassesProduceAnArtifactPreparationDiagnostic() {
        val nested = jar(entries = mapOf("sample/Type.class" to bytes("unconverted JVM class")))
        val bundle = archive("unconverted.jar", jar("lib/code.jar", mapOf("lib/code.jar" to nested)))
        var releases = 0
        val failure = runCatching {
            AndroidBundleMaterializer.materialize("unconverted", bundle, temporary.newFolder(), "arm64-v8a", retainedInputs = AutoCloseable { releases++ })
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains("lib/code.jar"))
        assertTrue(failure.message!!.contains("classes.dex"))
        assertEquals(1, releases)
    }

    private fun archive(name: String, bytes: ByteArray): File = temporary.newFile(name).apply { writeBytes(bytes) }
    private fun bytes(text: String) = text.toByteArray()
    private fun read(file: File, entry: String): String = JarFile(file).use { archive ->
        archive.getInputStream(archive.getJarEntry(entry)).bufferedReader().use { it.readText() }
    }
    private fun jar(classPath: String? = null, entries: Map<String, ByteArray>): ByteArray {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue(Constants.BUNDLE_MANIFESTVERSION, "2")
            mainAttributes.putValue(Constants.BUNDLE_SYMBOLICNAME, "materializer.test")
            classPath?.let { mainAttributes.putValue(Constants.BUNDLE_CLASSPATH, it) }
        }
        return ByteArrayOutputStream().also { bytes ->
            JarOutputStream(bytes, manifest).use { output ->
                entries.forEach { (name, content) ->
                    output.putNextEntry(ZipEntry(name)); output.write(content); output.closeEntry()
                }
            }
        }.toByteArray()
    }
}
