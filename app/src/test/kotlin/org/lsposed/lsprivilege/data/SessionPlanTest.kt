package org.lsposed.lsprivilege.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionPlanTest {
    @Test
    fun `non-gki ignores a retained kernel su selection`() {
        val plan = SessionPlanner.plan(
            kernelRelease = "4.14.190-perf+",
            selectedPackage = "me.weishu.kernelsu",
            daemon = File("libksud.so"),
        )
        assertEquals(SessionManager.MAGISK, plan.manager)
        assertTrue(plan.magiskSession)
        assertEquals("[mag]", plan.logTag)
        assertEquals("magisk", plan.postProcessMode)
        assertEquals(ManagerScanner.MAGISK_PACKAGE, plan.nativeManagerPackage)
    }

    @Test
    fun `gki follows the resolved daemon`() {
        val plan = SessionPlanner.plan(
            kernelRelease = "6.1.138-android14-11",
            selectedPackage = "me.weishu.kernelsu",
            daemon = File("libksud.so"),
        )
        assertEquals(SessionManager.KERNELSU, plan.manager)
        assertFalse(plan.magiskSession)
        assertEquals("[ksu]", plan.logTag)
        assertEquals("gki", plan.postProcessMode)
        assertEquals("/data/adb/ksud", plan.softRebootCli)
    }

    @Test
    fun `apatch daemon selects the apatch route`() {
        val plan = SessionPlanner.plan(
            kernelRelease = "6.1.138-android14-11",
            selectedPackage = "me.bmax.apatch",
            daemon = File("libapd.so"),
        )
        assertEquals(SessionManager.APATCH, plan.manager)
        assertEquals("[apd]", plan.logTag)
        assertEquals("/data/adb/apd", plan.softRebootCli)
    }

    @Test
    fun `post-process command carries the selected route`() {
        val plan = SessionPlanner.plan(
            kernelRelease = "6.1.138-android14-11",
            selectedPackage = "me.weishu.kernelsu",
            daemon = File("libksud.so"),
        )
        val command = PostProcessCommand.build(
            plan = plan,
            home = File("/data/local/tmp/lsprivilege"),
            script = File("/data/local/tmp/lsprivilege/post-process.sh"),
            force = false,
            apply = true,
        )
        assertTrue(command.contains("MODE=gki"))
        assertTrue(command.contains("FORCE=0"))
        assertTrue(command.contains("APPLY=1"))
        assertTrue(command.contains("MANAGER=kernelsu"))
        assertTrue(command.contains("SOFT_REBOOT='/data/adb/ksud'"))
    }

    @Test
    fun `magisk post-process has no manager environment`() {
        val plan = SessionPlanner.plan("4.14.190-perf+", null, null)
        val command = PostProcessCommand.build(
            plan = plan,
            home = File("/data/user/0/org.lsposed.lsprivilege/files"),
            script = File("/data/user/0/org.lsposed.lsprivilege/files/post-process.sh"),
            force = true,
            apply = false,
        )
        assertTrue(command.contains("MODE=magisk"))
    }
}
