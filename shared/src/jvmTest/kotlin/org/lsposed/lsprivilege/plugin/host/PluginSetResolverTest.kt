package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNotEquals

class PluginSetResolverTest {
    @Test
    fun `required dependencies order providers before consumers and expose reverse dependents`() {
        val root = createTempDirectory("plugin-host-order")
        val provider = install(root, "dev.fixture.provider")
        val consumer = install(
            root,
            "dev.fixture.consumer",
            mainDependencies = dependency("dev.fixture.provider"),
        )
        val result = build(root, provider, consumer)

        assertEquals(
            listOf("dev.fixture.provider", "dev.fixture.consumer"),
            result.pluginSet.plugins.map { it.installed.identity.coordinate.pluginId },
        )
        assertEquals(setOf(consumer.identity), result.pluginSet.reverseDependents[provider.identity])
        result.pluginSet.close()
    }

    @Test
    fun `missing required dependency rejects plugin while missing optional dependency skips whole fragment`() {
        val root = createTempDirectory("plugin-host-fragments")
        val requiredFailure = install(
            root,
            "dev.fixture.required",
            mainDependencies = dependency("dev.fixture.missing"),
        )
        val optionalFailure = install(
            root,
            "dev.fixture.optional",
            optionalDependency = dependency("dev.fixture.missing"),
        )
        val result = build(root, requiredFailure, optionalFailure)

        assertTrue(coordinate("dev.fixture.required") in result.unavailable)
        assertEquals(
            listOf("main"),
            result.pluginSet.plugins.single { it.installed.identity.coordinate.pluginId == "dev.fixture.optional" }
                .modules.map { it.id },
        )
        result.pluginSet.close()
    }

    @Test
    fun `cross-plugin required cycle makes both plugins unavailable`() {
        val root = createTempDirectory("plugin-host-cycle")
        val a = install(root, "dev.fixture.a", mainDependencies = dependency("dev.fixture.b"))
        val b = install(root, "dev.fixture.b", mainDependencies = dependency("dev.fixture.a"))
        val result = build(root, a, b)

        assertTrue(result.pluginSet.plugins.isEmpty())
        assertEquals(setOf(coordinate("dev.fixture.a"), coordinate("dev.fixture.b")), result.unavailable.keys)
        result.pluginSet.close()
    }

    @Test
    fun `dependency versionCode range is inclusive and rejects values above maximum`() {
        val root = createTempDirectory("plugin-host-version")
        val provider = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(root.resolve("provider.glplugin.zip"), "dev.fixture.provider", versionCode = 2),
        )
        val exact = install(
            root,
            "dev.fixture.exact",
            mainDependencies = dependency("dev.fixture.provider", min = 2, max = 2),
        )
        val tooNew = install(
            root,
            "dev.fixture.too-new",
            mainDependencies = dependency("dev.fixture.provider", min = 1, max = 1),
        )
        val result = build(root, provider, exact, tooNew)

        assertTrue(result.pluginSet.plugins.any { it.installed.identity.coordinate.pluginId == "dev.fixture.exact" })
        assertTrue(coordinate("dev.fixture.too-new") in result.unavailable)
        result.pluginSet.close()
    }

    @Test
    fun `same plugin versions remain distinct through PluginSet`() {
        val root = createTempDirectory("plugin-host-multi-version")
        val installer = PluginPackageInstaller(root, ANDROID_ARM64_HOST)
        val v1 = installer.install(
            dataPluginArchive(root.resolve("same-v1.glplugin.zip"), "dev.fixture.same", versionCode = 1),
        )
        val v2 = installer.install(
            dataPluginArchive(root.resolve("same-v2.glplugin.zip"), "dev.fixture.same", versionCode = 2),
        )
        val result = build(root, v1, v2)
        val identities = result.pluginSet.plugins.map { it.installed.identity }

        assertEquals(setOf(v1.identity, v2.identity), identities.toSet())
        assertNotEquals(identities[0], identities[1])
        result.pluginSet.close()
    }

    @Test
    fun `installed but globally disabled version is not admitted`() {
        val root = createTempDirectory("plugin-host-disabled-version")
        val installer = PluginPackageInstaller(root, ANDROID_ARM64_HOST)
        val v1 = installer.install(
            dataPluginArchive(root.resolve("disabled-v1.glplugin.zip"), "dev.fixture.versioned", versionCode = 1),
        )
        val v2 = installer.install(
            dataPluginArchive(root.resolve("enabled-v2.glplugin.zip"), "dev.fixture.versioned", versionCode = 2),
        )
        val selections = PluginSelectionStore(root).also { it.write(selection(v2)) }
        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            selections.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )

        assertEquals(listOf(v2.identity), result.pluginSet.plugins.map { it.installed.identity })
        assertTrue(v1.identity !in result.pluginSet.plugins.map { it.installed.identity })
        result.pluginSet.close()
    }

    @Test
    fun `dependency matching multiple enabled versions fails as ambiguous`() {
        val root = createTempDirectory("plugin-host-ambiguous-version")
        val providerV1 = install(root, "dev.fixture.multi-provider", versionCode = 1)
        val providerV2 = install(root, "dev.fixture.multi-provider", versionCode = 2)
        val consumer = install(
            root,
            "dev.fixture.multi-consumer",
            mainDependencies = dependency("dev.fixture.multi-provider", min = 1, max = 2),
        )

        val result = build(root, providerV1, providerV2, consumer)

        assertTrue(coordinate("dev.fixture.multi-consumer") in result.unavailable)
        assertTrue(result.unavailable.getValue(coordinate("dev.fixture.multi-consumer")).contains("ambiguous"))
        assertEquals(2, result.pluginSet.plugins.count { it.installed.identity.coordinate == providerV1.identity.coordinate })
        result.pluginSet.close()
    }

    @Test
    fun `required target mismatch rejects plugin while optional target mismatch skips fragment`() {
        val root = createTempDirectory("plugin-host-target")
        val required = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(
                root.resolve("required-target.glplugin.zip"),
                "dev.fixture.required-target",
                mainMinimumPlatformVersion = 99,
            ),
        )
        val optional = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(
                root.resolve("optional-target.glplugin.zip"),
                "dev.fixture.optional-target",
                optionalDependency = dependency("dev.fixture.optional-target", moduleId = "main"),
                optionalMinimumPlatformVersion = 99,
            ),
        )
        val result = build(root, required, optional)

        assertTrue(coordinate("dev.fixture.required-target") in result.unavailable)
        assertEquals(
            listOf("main"),
            result.pluginSet.plugins.single { it.installed.identity.coordinate.pluginId == "dev.fixture.optional-target" }
                .modules.map { it.id },
        )
        result.pluginSet.close()
    }

    @Test
    fun `PluginSet retention defers uninstall until close`() {
        val root = createTempDirectory("plugin-host-retain")
        val installed = install(root, "dev.fixture.retained")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val store = PluginSelectionStore(root).also { it.write(selection(installed)) }
        val result = PluginSetResolver(ANDROID_ARM64_HOST, retention).build(
            PluginInventoryScanner(root).scan(),
            store.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )

        assertFalse(retention.requestDeletion(installed.directory, installed.identity))
        assertTrue(Files.exists(installed.directory))
        result.pluginSet.close()
        assertFalse(Files.exists(installed.directory))
    }

    @Test
    fun `fixed PluginSet recursively rejects caller mutation`() {
        val root = createTempDirectory("plugin-host-immutable")
        val installed = install(root, "dev.fixture.immutable")
        val result = build(root, installed)

        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> {
            (result.pluginSet.plugins.single().modules as MutableList).clear()
        }
        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> {
            (result.unavailable as MutableMap<org.lsposed.lsprivilege.plugin.api.PluginCoordinate, String>)[coordinate("other")] = "changed"
        }
        assertEquals(listOf("main"), result.pluginSet.plugins.single().modules.map { it.id })
        result.pluginSet.close()
    }

    private fun install(
        root: java.nio.file.Path,
        id: String,
        versionCode: Long = 1,
        mainDependencies: String = "",
        optionalDependency: String? = null,
    ): InstalledPluginPackage = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
        dataPluginArchive(
            root.resolve("$id.glplugin.zip"),
            id,
            versionCode = versionCode,
            mainDependencies = mainDependencies,
            optionalDependency = optionalDependency,
        ),
    )

    private fun build(root: java.nio.file.Path, vararg installed: InstalledPluginPackage): PluginSetBuildResult {
        val selections = PluginSelectionStore(root)
        installed.forEach { selections.write(selection(it)) }
        return PluginSetResolver(ANDROID_ARM64_HOST, InstalledDirectoryRetention(root.resolve("plugins"))).build(
            PluginInventoryScanner(root).scan(),
            selections.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )
    }

    private fun coordinate(pluginId: String) = org.lsposed.lsprivilege.plugin.api.PluginCoordinate("dev.fixture", pluginId)
}
