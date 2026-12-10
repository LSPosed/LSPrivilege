package org.lsposed.lsprivilege.data

import org.lsposed.lsprivilege.data.ManagerScanner.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerScannerTest {
    private fun candidate(
        pkg: String,
        hasKsud: Boolean = true,
        builtin: Boolean = pkg in ManagerScanner.BUILTIN,
        label: String = pkg,
    ) = Candidate(pkg, label, hasKsud, builtin)

    @Test
    fun `resolvePackages keeps builtin order when nothing chosen`() {
        assertEquals(ManagerScanner.BUILTIN, ManagerScanner.resolvePackages(null))
        assertEquals(ManagerScanner.BUILTIN, ManagerScanner.resolvePackages(""))
        assertEquals(ManagerScanner.BUILTIN, ManagerScanner.resolvePackages("  "))
    }

    @Test
    fun `resolvePackages puts chosen builtin first`() {
        assertEquals(
            listOf(
                "me.weishu.kernelsu",
                "me.weishu.kernelsu.pr",
                "com.sukisu.ultra.pr",
                "com.sukisu.ultra",
                "com.sukisu.nova.pr",
                "com.sukisu.nova",
                "com.resukisu.resukisu",
                "org.bakasu.bakasu",
                "com.kowx712.supermanager",
                "me.bmax.apatch",
            ),
            ManagerScanner.resolvePackages("me.weishu.kernelsu"),
        )
    }

    @Test
    fun `builtin list covers SukiSU Ultra, its PR build, Nova, and APatch`() {
        assertTrue("com.sukisu.ultra" in ManagerScanner.BUILTIN)
        assertTrue("com.sukisu.ultra.pr" in ManagerScanner.BUILTIN)
        assertTrue("com.sukisu.nova" in ManagerScanner.BUILTIN)
        assertTrue("com.sukisu.nova.pr" in ManagerScanner.BUILTIN)
        assertTrue("me.bmax.apatch" in ManagerScanner.BUILTIN)
    }

    @Test
    fun `resolvePackages puts chosen custom package first`() {
        assertEquals(
            listOf("custom.pkg") + ManagerScanner.BUILTIN,
            ManagerScanner.resolvePackages("custom.pkg"),
        )
    }

    @Test
    fun `sort puts compatible builtins first then compatible then label order`() {
        val sorted = listOf(
            candidate("z.app", hasKsud = false, label = "Zeta"),
            candidate("me.weishu.kernelsu"),
            candidate("a.app", hasKsud = false, label = "Alpha"),
            candidate("m.app", hasKsud = true, label = "Mid"),
        ).sortedWith(ManagerScanner.sortComparator())
        assertEquals(
            listOf("me.weishu.kernelsu", "m.app", "a.app", "z.app"),
            sorted.map { it.packageName },
        )
    }

    @Test
    fun `non-gki classification starts at the 5_10 GKI branch`() {
        assertTrue(ManagerScanner.isNonGki("4.14.190-perf+"))
        assertTrue(ManagerScanner.isNonGki("5.4.210-android11"))
        assertTrue(!ManagerScanner.isNonGki("5.10.236-android12-9"))
        assertTrue(!ManagerScanner.isNonGki("6.1.138-android14-11"))
    }

    @Test
    fun `selection stays inside the kernel family`() {
        val magisk = Candidate(ManagerScanner.MAGISK_PACKAGE, "Magisk", false, false, ManagerScanner.Kind.MAGISK)
        val ksu = Candidate("me.weishu.kernelsu", "KernelSU", true, true, ManagerScanner.Kind.KERNELSU)
        assertTrue(ManagerScanner.isSelectable(magisk, nonGki = true))
        assertFalse(ManagerScanner.isSelectable(ksu, nonGki = true))
        assertTrue(ManagerScanner.isSelectable(ksu, nonGki = false))
        assertFalse(ManagerScanner.isSelectable(magisk, nonGki = false))
    }

    @Test
    fun `picker exposes only Magisk on non-gki until show-all and never on gki`() {
        val magisk = Candidate(ManagerScanner.MAGISK_PACKAGE, "Magisk", false, false, ManagerScanner.Kind.MAGISK)
        val ksu = Candidate("me.weishu.kernelsu", "KernelSU", true, true, ManagerScanner.Kind.KERNELSU)
        assertTrue(ManagerScanner.isVisibleInPicker(magisk, nonGki = true, showAll = false))
        assertTrue(!ManagerScanner.isVisibleInPicker(ksu, nonGki = true, showAll = false))
        assertTrue(ManagerScanner.isVisibleInPicker(ksu, nonGki = true, showAll = true))
        assertTrue(ManagerScanner.isVisibleInPicker(magisk, nonGki = false, showAll = true))
        assertTrue(ManagerScanner.isVisibleInPicker(ksu, nonGki = false, showAll = false))
    }
}
