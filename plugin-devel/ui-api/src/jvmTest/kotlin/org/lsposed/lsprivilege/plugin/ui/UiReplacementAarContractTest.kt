package org.lsposed.lsprivilege.plugin.ui

import java.util.jar.JarInputStream
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiReplacementAarContractTest {
    @Test
    fun `android artifact exposes current plugin and provider UI contracts`() {
        val aarPath = requireNotNull(System.getProperty("lsprivilege.plugin.ui.android.aar"))
        val classes = ZipFile(aarPath).use { aar ->
            val entry = requireNotNull(aar.getEntry("classes.jar"))
            JarInputStream(aar.getInputStream(entry)).use { jar ->
                buildSet {
                    while (true) {
                        val name = jar.nextJarEntry?.name ?: break
                        add(name)
                    }
                }
            }
        }

        assertFalse("org/lsposed/lsprivilege/plugin/ui/AttackUiProfile.class" in classes)
        assertFalse("org/lsposed/lsprivilege/plugin/ui/AttackUiScope.class" in classes)
        assertTrue("org/lsposed/lsprivilege/plugin/ui/ResourceProviderScopeUi.class" in classes)
        assertFalse("org/lsposed/lsprivilege/plugin/ui/PluginNavigation.class" in classes)
        assertTrue("org/lsposed/lsprivilege/plugin/ui/component/InputFieldKt.class" in classes)
        assertTrue("org/lsposed/lsprivilege/plugin/ui/kit/LSPrivilegeKit.class" in classes)
        assertTrue("org/lsposed/lsprivilege/plugin/ui/theme/ThemeEnvironmentKt.class" in classes)
        assertTrue("META-INF/LICENSE.KernelSU" in classes)
        assertTrue("META-INF/NOTICE.KernelSU" in classes)
        ZipFile(aarPath).use { aar ->
            assertTrue(aar.getEntry("assets/webview/markdown.js") != null)
            assertTrue(aar.entries().asSequence().any { it.name.startsWith("assets/composeResources/") && it.name.endsWith(".cvr") })
        }
    }
}
