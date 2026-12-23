package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.framework.FrameworkFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.osgi.framework.BundleException
import org.osgi.framework.Constants
import org.osgi.framework.Version
import org.osgi.framework.wiring.FrameworkWiring
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.zip.ZipEntry

class AndroidNativeCodeTest {
    @get:Rule val temporary = TemporaryFolder()
    private val environment = AndroidNativeEnvironment(listOf("Linux", "linux"), listOf("aarch64", "arm64"),
        Version("6.1.0"), "en", mapOf("custom.windowing" to "mobile", "release.channel" to "stable"))

    @Test fun clausesKeepAllPathsRepeatedAttributeAlternativesAndStandardPriority() {
        val code = AndroidNativeCode.parse("""
            fallback.so;language=en,
            low.so;osversion="[1,5)";osversion="[5,7)",
            first/libone.so;second/libtwo.so;osname=Other;osname=Linux;processor=x86;processor=arm64;osversion="[6,7)";language=fr;language=en;selection-filter="(other.option=absent)";selection-filter="(&(custom.windowing=mobile)(release.channel=stable))",
            later.so;osversion="[6,7)";language=en
        """.trimIndent().replace("\n", ""))
        assertEquals(setOf("other.option", "custom.windowing", "release.channel"), code.referencedProperties)
        assertEquals(listOf("first/libone.so", "second/libtwo.so"), code.select(environment))
        // A specified zero floor still takes precedence over an unspecified version with language.
        assertEquals(listOf("versioned.so"), AndroidNativeCode.parse("language.so;language=en,versioned.so;osversion=0").select(environment))
        // Felix 7.0.5 firstSortedClause ranks every declared range after clause matching.
        // This preserves that fixed implementation's behavior, not a uniquely specified Core 8 interpretation.
        val repeatedRanges = AndroidNativeCode.parse("A.so;osversion=\"[1,3)\";osversion=\"[10,11)\",B.so;osversion=\"[2,3)\"")
        assertEquals(listOf("A.so"), repeatedRanges.select(environment.copy(osVersion = Version("2.0.0"))))
        assertEquals(emptyList<String>(), AndroidNativeCode.parse("other.so;processor=x86,*").select(environment))
        assertThrows(BundleException::class.java) { AndroidNativeCode.parse("other.so;processor=x86").select(environment) }
    }

    @Test fun selectedMissingFirstBasenameResolvesButNeverFallsBackToLaterPath() {
        val archive = temporary.newFile("native.jar")
        val manifest = Manifest().apply {
            mainAttributes.putValue("Manifest-Version", "1.0")
            mainAttributes.putValue(Constants.BUNDLE_MANIFESTVERSION, "2")
            mainAttributes.putValue(Constants.BUNDLE_SYMBOLICNAME, "native.missing")
            mainAttributes.putValue(Constants.BUNDLE_NATIVECODE, "missing/libmarker.so;later/libmarker.so")
        }
        JarOutputStream(archive.outputStream(), manifest).use { jar ->
            jar.putNextEntry(ZipEntry("later/libmarker.so")); jar.write(byteArrayOf(7)); jar.closeEntry()
        }
        val root = temporary.newFolder("prepared")
        val paths = AndroidNativeCode.parse(manifest.mainAttributes.getValue(Constants.BUNDLE_NATIVECODE)).select(environment)
        val search = AndroidBundleMaterializer.prepareDeclaredNative(archive, paths, root, emptyList())
        assertEquals(root.resolve("missing/libmarker.so").canonicalPath, search.declaredPath("libmarker.so"))
        assertFalse(root.resolve("missing/libmarker.so").exists())
        assertFalse(root.resolve("later/libmarker.so").exists())
        assertNull(search.declaredPath("libundeclared.so"))
        // Fixed framework accepts a real absent entry; no fake Connect content or native load occurs here.
        val framework = FrameworkFactory().newFramework(mapOf(Constants.FRAMEWORK_STORAGE to temporary.newFolder().path))
        try {
            framework.start()
            val bundle = framework.bundleContext.installBundle(archive.toURI().toString())
            assertTrue(framework.adapt(FrameworkWiring::class.java).resolveBundles(listOf(bundle)))
        } finally { framework.stop(); framework.waitForStop(10_000) }
    }
}
