package org.lsposed.lsprivilege.plugin.host

import java.io.File
import java.nio.file.Path
import org.lsposed.lsprivilege.plugin.api.PluginArchitecture
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginPlatform
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidNativeLibrarySearchPathTest {
    @Test
    fun androidFactoryInputPreservesOwnerThenDependencyDirectoriesOnly() {
        val owner = Path.of("/frozen/owner/lib")
        val dependency = Path.of("/frozen/dependency/lib")
        val source = ModuleCodeSource(
            RuntimeModuleId(
                PluginIdentity(
                    PluginReleaseIdentity("dev.lsprivilege.fixture", "owner", "1.0.0", "android"),
                    "a".repeat(64),
                ),
                "main",
            ),
            listOf(Path.of("/frozen/owner/classes.jar")),
            listOf(owner, dependency),
        )

        assertEquals(listOf(owner, dependency).joinToString(File.pathSeparator), androidNativeLibrarySearchPath(source))
    }
}
