package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationRoute
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginLocaleFallback
import org.lsposed.lsprivilege.plugin.api.PluginReadableSource
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
import org.lsposed.lsprivilege.plugin.core.SettingsDefaultPolicyModel
import org.lsposed.lsprivilege.plugin.core.SettingsMigrationModel
import org.lsposed.lsprivilege.plugin.core.SettingsModel
import org.lsposed.lsprivilege.plugin.core.ExtensionModel
import kotlinx.serialization.json.JsonObject
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PluginContextServicesHostTest {
    @Test
    fun `context services remain exact scoped and reject Host calls after close`() = runBlocking {
        val root = createTempDirectory("plugin-context-services")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(contextPackage(root.resolve("context.zip")))
        val locale = MutableStateFlow("en-CA")
        val runtime = requireNotNull(
            manager.buildRuntime(
                JvmModuleClassLoaderFactory(),
                PluginRuntimeEnvironment(locale, org.apache.logging.log4j.LogManager::getLogger),
            ).runtime,
        )
        val module = runtime.pluginSet.moduleOrder.single().runtimeId()
        val caller = ExactExtensionRef(
            installed.toApiIdentity(),
            "main",
            "fixture.point",
            "fixture.extension",
        )
        val activation = OperationActivationScope(
            caller,
            OperationActivationDomain(caller, "context-test"),
            emptyList(),
            object : GeneratedOperationRoute {
                override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                    error("operation route must not be used")

                override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                    error("operation route must not be used")
            },
        )
        val context = runtime.contextForAttack(module, activation)

        val english = assertIs<PluginBundleOpenResult.Found>(context.localization.openBundle("messages"))
        assertEquals("en", english.actualLocale)
        assertEquals(PluginLocaleFallback.LANGUAGE, english.fallback)
        assertEquals("english", english.source.use(::readText))
        locale.value = "zh-Hans-CN"
        assertEquals("zh-Hans-CN", context.localization.locale.value)
        val chinese = assertIs<PluginBundleOpenResult.Found>(context.localization.openBundle("messages"))
        assertEquals("zh-Hans", chinese.actualLocale)
        assertEquals(PluginLocaleFallback.LANGUAGE_SCRIPT, chinese.fallback)
        assertEquals("chinese", chinese.source.use(::readText))
        assertIs<PluginBundleOpenResult.MissingNamespace>(context.localization.openBundle("missing"))
        assertIs<PluginBundleOpenResult.MissingLocale>(context.localization.openBundle("optional", "fr-CA"))

        val packageFile = assertIs<PluginFileOpenResult.Found>(context.files.open("fixture"))
        assertEquals("fixture-data", packageFile.source.use(::readText))
        assertIs<PluginFileOpenResult.ChildNotAllowed>(context.files.open("fixture", "child.txt"))
        assertIs<PluginFileOpenResult.ChildRequired>(context.files.open("fixture-directory"))
        val directoryChild = assertIs<PluginFileOpenResult.Found>(
            context.files.open("fixture-directory", "nested/child.txt"),
        )
        assertEquals("directory-child", directoryChild.source.use(::readText))
        assertIs<PluginFileOpenResult.MissingChild>(
            context.files.open("fixture-directory", "nested/missing.txt"),
        )
        assertIs<PluginFileOpenResult.LoadFailure>(
            context.files.open("fixture-directory", "../fixture.txt"),
        )
        val rawDataPath = context.storage.resolveData("persistent.txt")
        Files.writeString(rawDataPath, "persistent")
        val cachePath = context.storage.resolveCache("cache.txt")
        Files.writeString(cachePath, "cache")
        val temporaryRoot = context.storage.temporaryRoot
        assertTrue(rawDataPath.startsWith(context.storage.dataRoot))
        assertTrue(cachePath.startsWith(context.storage.cacheRoot))
        val outside = Files.createDirectory(root.resolve("outside"))
        Files.createSymbolicLink(context.storage.dataRoot.resolve("escape-link"), outside)
        assertFailsWith<IllegalArgumentException> {
            context.storage.resolveData("escape-link/escaped.txt")
        }
        val key = stringPreferencesKey("fixture")
        context.settings.edit { it[key] = "value" }
        assertEquals("value", context.settings.data.first()[key])
        val retainedReader = assertIs<PluginFileOpenResult.Found>(context.files.open("fixture")).source
        val retainedLogger = context.logger("fixture.context")

        context.stopAccepting()
        context.close()
        assertFailsWith<IllegalStateException> { context.files.open("fixture") }
        assertFailsWith<IllegalStateException> { context.localization.locale.value }
        assertFailsWith<IllegalStateException> { retainedReader.read(ByteArray(1), 0, 1) }
        assertFailsWith<IllegalStateException> { retainedLogger.info("after close") }
        assertFailsWith<IllegalStateException> { retainedLogger.info("after {}", "close") }
        assertFailsWith<IllegalStateException> { context.settings.data }
        assertFailsWith<IllegalStateException> { context.settings.edit { it[key] = "closed" } }
        assertEquals("persistent", Files.readString(rawDataPath))
        assertTrue(!Files.exists(temporaryRoot), "context close must delete its scope temporary directory")
        retainedReader.close()
        runtime.close()
    }

    @Test
    fun `same coordinate and module versions reuse one physical DataStore owner`() = runBlocking {
        val root = createTempDirectory("plugin-settings-shared-owner")
        val v1 = installedModule(root, versionCode = 1)
        val v2 = installedModule(root, versionCode = 2)
        var factoryCalls = 0
        val owner = PluginSettingsOwner(
            root.resolve("settings"),
            { path, scope ->
                factoryCalls++
                PreferenceDataStoreFactory.create(scope = scope) { path.toFile() }
            },
        )
        val firstScope = PluginContextScope()
        val secondScope = PluginContextScope()
        owner.scoped(v1, firstScope).data.first()
        owner.scoped(v2, secondScope).data.first()

        assertEquals(1, factoryCalls)
        firstScope.close()
        secondScope.close()
        owner.close()
    }

    @Test
    fun `settings migration failure preserves old bytes and records a named diagnostic`() = runBlocking {
        val root = createTempDirectory("plugin-settings-migration-failure")
        val settingsRoot = root.resolve("settings")
        val v1 = installedModule(root, versionCode = 1).withSettings(schemaVersion = 1)
        val key = stringPreferencesKey("fixture")
        val first = PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore)
        first.scoped(v1, PluginContextScope()).edit { it[key] = "old" }
        first.close()
        val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
        val oldAuthority = Files.readAllBytes(scopeDirectory.resolve("settings-authority.json"))
        val oldData = Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))
        val v2 = installedModule(root, versionCode = 2).withSettings(
            schemaVersion = 2,
            migrations = listOf(SettingsMigrationModel(1, 2, "fixture.settings.1-2", "lsprivilege.settingsMigration", "fixture-migration")),
        )
        val second = PluginSettingsOwner(
            settingsRoot,
            ::jvmPreferencesStore,
            migrationFactory = { _, _ -> PluginSettingsMigration { error("fixture migration failed") } },
        )

        val failure = assertFailsWith<PluginSettingsFailure> {
            second.scoped(v2, PluginContextScope()).data.first()
        }

        assertEquals(PluginSettingsFailureCode.MIGRATION_FAILED, failure.code)
        assertTrue(oldAuthority.contentEquals(Files.readAllBytes(scopeDirectory.resolve("settings-authority.json"))))
        assertTrue(oldData.contentEquals(Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))))
        assertTrue(Files.readString(scopeDirectory.resolve("settings-failure.json")).contains("MIGRATION_FAILED"))
        second.close()
    }

    @Test
    fun `settings migration publishes new bytes and schema authority atomically`() = runBlocking {
        val root = createTempDirectory("plugin-settings-migration-success")
        val settingsRoot = root.resolve("settings")
        val v1 = installedModule(root, versionCode = 1).withSettings(schemaVersion = 1)
        val key = stringPreferencesKey("fixture")
        val first = PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore)
        first.scoped(v1, PluginContextScope()).edit { it[key] = "old" }
        first.close()
        val v2 = installedModule(root, versionCode = 2).withSettings(
            schemaVersion = 2,
            migrations = listOf(SettingsMigrationModel(1, 2, "fixture.settings.1-2", "lsprivilege.settingsMigration", "fixture-migration")),
        )
        val second = PluginSettingsOwner(
            settingsRoot,
            ::jvmPreferencesStore,
            migrationFactory = { _, _ -> PluginSettingsMigration { current ->
                current.toMutablePreferences().apply { this[key] = "migrated" }
            } },
        )
        val migrated = second.scoped(v2, PluginContextScope())

        assertEquals("migrated", migrated.data.first()[key])
        val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
        val authority = Files.readString(scopeDirectory.resolve("settings-authority.json"))
        assertTrue(authority.contains("\"schemaVersion\":2"))
        assertTrue(authority.contains("preferences-2.preferences_pb"))
        assertTrue(Files.exists(scopeDirectory.resolve("preferences-1.preferences_pb")))
        assertTrue(Files.exists(scopeDirectory.resolve("preferences-2.preferences_pb")))
        second.close()
    }

    @Test
    fun `real manifest migration builds runtime and opens migrated settings`() = runBlocking {
        val root = createTempDirectory("plugin-settings-runtime-migration")
        val fixtureJar = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val firstInstalled = manager.installExternalSelected(
            contextPackage(root.resolve("context-v1.zip"), versionCode = 1, hostFixtureJar = fixtureJar),
        )
        val environment = PluginRuntimeEnvironment(
            MutableStateFlow("en"),
            org.apache.logging.log4j.LogManager::getLogger,
            preferencesStoreFactory = ::jvmPreferencesStore,
        )
        val firstRuntime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), environment).runtime)
        val key = stringPreferencesKey("fixture")
        firstRuntime.testContext(firstInstalled).also { context ->
            context.settings.edit { it[key] = "old" }
            context.close()
        }
        manager.markReady(firstRuntime.pluginSet)
        firstRuntime.close()

        val secondInstalled = manager.installExternalSelected(
            contextPackage(
                root.resolve("context-v2.zip"),
                versionCode = 2,
                hostFixtureJar = fixtureJar,
                settingsSchemaVersion = 2,
                settingsMigration = true,
            ),
        )
        val secondBuild = manager.buildRuntime(JvmModuleClassLoaderFactory(), environment)
        val secondRuntime = requireNotNull(secondBuild.runtime) {
            "${secondBuild.minimalHostReason}; unavailable=${secondBuild.unavailable}"
        }
        secondRuntime.testContext(secondInstalled).also { context ->
            assertEquals("migrated:old", context.settings.data.first()[key])
            context.close()
        }
        secondRuntime.close()
    }

    @Test
    fun `missing and corrupt active settings fail closed before same schema or upgrade`() = runBlocking {
        data class Case(val missing: Boolean, val upgrade: Boolean)
        listOf(
            Case(missing = true, upgrade = false),
            Case(missing = false, upgrade = false),
            Case(missing = true, upgrade = true),
            Case(missing = false, upgrade = true),
        ).forEachIndexed { index, case ->
            val root = createTempDirectory("plugin-settings-corrupt-$index")
            val settingsRoot = root.resolve("settings")
            val v1 = installedModule(root, versionCode = 1).withSettings(schemaVersion = 1)
            val key = stringPreferencesKey("fixture")
            PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore).also { owner ->
                owner.scoped(v1, PluginContextScope()).edit { it[key] = "old" }
                owner.close()
            }
            val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
            val authorityPath = scopeDirectory.resolve("settings-authority.json")
            val dataPath = scopeDirectory.resolve("preferences-1.preferences_pb")
            val authorityBytes = Files.readAllBytes(authorityPath)
            if (case.missing) Files.delete(dataPath) else Files.writeString(dataPath, "not-preferences")
            val damagedBytes = if (case.missing) null else Files.readAllBytes(dataPath)
            val requested = if (case.upgrade) {
                installedModule(root.resolve("upgrade"), versionCode = 2).withSettings(
                    schemaVersion = 2,
                    migrations = listOf(SettingsMigrationModel(1, 2, "fixture.settings.1-2", "lsprivilege.settingsMigration", "fixture-migration")),
                )
            } else {
                v1
            }
            val owner = PluginSettingsOwner(
                settingsRoot,
                ::jvmPreferencesStore,
                migrationFactory = { _, _ -> error("migration must not run for damaged active data") },
            )

            val failure = assertFailsWith<PluginSettingsFailure> {
                owner.scoped(requested, PluginContextScope()).data.first()
            }

            assertEquals(PluginSettingsFailureCode.CORRUPT_DATA, failure.code)
            assertTrue(authorityBytes.contentEquals(Files.readAllBytes(authorityPath)))
            if (damagedBytes == null) assertFalse(Files.exists(dataPath))
            else assertTrue(damagedBytes.contentEquals(Files.readAllBytes(dataPath)))
            assertTrue(Files.readString(scopeDirectory.resolve("settings-failure.json")).contains("CORRUPT_DATA"))
            owner.close()
        }
    }

    @Test
    fun `settings USE_DEFAULTS falls back to a fresh empty generation when migration throws`() = runBlocking {
        val root = createTempDirectory("plugin-settings-migration-defaults")
        val settingsRoot = root.resolve("settings")
        val v1 = installedModule(root, versionCode = 1).withSettings(schemaVersion = 1)
        val key = stringPreferencesKey("fixture")
        PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore).also { owner ->
            owner.scoped(v1, PluginContextScope()).edit { it[key] = "old" }
            owner.close()
        }
        val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
        val oldBytes = Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))
        val v2 = installedModule(root.resolve("v2"), versionCode = 2).withSettings(
            schemaVersion = 2,
            migrations = listOf(SettingsMigrationModel(1, 2, "fixture.settings.1-2", "lsprivilege.settingsMigration", "fixture-migration")),
            defaultPolicy = SettingsDefaultPolicyModel.USE_DEFAULTS,
        )
        val owner = PluginSettingsOwner(
            settingsRoot,
            ::jvmPreferencesStore,
            migrationFactory = { _, _ -> PluginSettingsMigration { error("fixture migration failed") } },
        )

        assertEquals(null, owner.scoped(v2, PluginContextScope()).data.first()[key])
        assertTrue(oldBytes.contentEquals(Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))))
        assertTrue(Files.exists(scopeDirectory.resolve("preferences-2.preferences_pb")))
        val authority = Files.readString(scopeDirectory.resolve("settings-authority.json"))
        assertTrue(authority.contains("preferences-2.preferences_pb"))
        assertTrue(authority.contains("\"lastMigrationKey\":null"))
        assertTrue(Files.readString(scopeDirectory.resolve("settings-failure.json")).contains("MIGRATION_FAILED"))
        owner.close()
    }

    @Test
    fun `corrupt authority USE_DEFAULTS never reuses an existing generation`() = runBlocking {
        val root = createTempDirectory("plugin-settings-authority-defaults")
        val settingsRoot = root.resolve("settings")
        val module = installedModule(root, versionCode = 1).withSettings(
            schemaVersion = 1,
            defaultPolicy = SettingsDefaultPolicyModel.USE_DEFAULTS,
        )
        val key = stringPreferencesKey("fixture")
        PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore).also { owner ->
            owner.scoped(module, PluginContextScope()).edit { it[key] = "old" }
            owner.close()
        }
        val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
        val oldData = Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))
        Files.writeString(scopeDirectory.resolve("settings-authority.json"), "corrupt")
        val owner = PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore)

        assertEquals(null, owner.scoped(module, PluginContextScope()).data.first()[key])
        assertTrue(oldData.contentEquals(Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))))
        assertTrue(Files.exists(scopeDirectory.resolve("preferences-2.preferences_pb")))
        assertTrue(Files.readString(scopeDirectory.resolve("settings-authority.json")).contains("preferences-2.preferences_pb"))
        owner.close()
    }

    @Test
    fun `settings USE_DEFAULTS publishes an empty generation without reinterpreting old bytes`() = runBlocking {
        val root = createTempDirectory("plugin-settings-use-defaults")
        val settingsRoot = root.resolve("settings")
        val v1 = installedModule(root, versionCode = 1).withSettings(schemaVersion = 1)
        val key = stringPreferencesKey("fixture")
        PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore).also { first ->
            first.scoped(v1, PluginContextScope()).edit { it[key] = "old" }
            first.close()
        }
        val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
        val oldData = Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))
        val v2 = installedModule(root, versionCode = 2).withSettings(
            schemaVersion = 2,
            defaultPolicy = SettingsDefaultPolicyModel.USE_DEFAULTS,
        )
        val second = PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore)

        val current = second.scoped(v2, PluginContextScope()).data.first()

        assertEquals(null, current[key])
        assertTrue(oldData.contentEquals(Files.readAllBytes(scopeDirectory.resolve("preferences-1.preferences_pb"))))
        assertTrue(Files.readString(scopeDirectory.resolve("settings-authority.json")).contains("\"schemaVersion\":2"))
        second.close()
    }

    @Test
    fun `settings startup recovery removes unpublished prepared and published generations`() = runBlocking {
        val root = createTempDirectory("plugin-settings-recovery")
        val settingsRoot = root.resolve("settings")
        val v1 = installedModule(root, versionCode = 1).withSettings(schemaVersion = 1)
        PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore).also { first ->
            first.scoped(v1, PluginContextScope()).data.first()
            first.close()
        }
        val scopeDirectory = settingsRoot.resolve("dev.fixture/context/main")
        val prepared = ".preparing-00000000-0000-0000-0000-000000000000.preferences_pb"
        val published = "preferences-2.preferences_pb"
        Files.writeString(scopeDirectory.resolve(prepared), "prepared")
        Files.writeString(scopeDirectory.resolve(published), "published")
        Files.writeString(
            scopeDirectory.resolve("settings-migration-preparing.json"),
            """{"preparedDataFile":"$prepared","publishedDataFile":"$published"}""",
        )
        val reopened = PluginSettingsOwner(settingsRoot, ::jvmPreferencesStore)

        reopened.scoped(v1, PluginContextScope()).data.first()

        assertFalse(Files.exists(scopeDirectory.resolve(prepared)))
        assertFalse(Files.exists(scopeDirectory.resolve(published)))
        assertFalse(Files.exists(scopeDirectory.resolve("settings-migration-preparing.json")))
        reopened.close()
    }

    @Test
    fun `storage rejects replaced base roots and cleanup preserves external files`() {
        val root = createTempDirectory("plugin-storage-base-link")
        val loaded = installedModule(root, versionCode = 1)
        val outside = Files.createDirectories(root.resolve("outside"))
        val sentinel = Files.writeString(outside.resolve("sentinel"), "keep")
        val scope = PluginContextScope()
        val storage = PluginStorageImpl(loaded.plugin.identity.coordinate, loaded.module.id, loaded.plugin.identity.directoryName, root.resolve("storage"), scope)
        val cacheRoot = storage.cacheRoot
        Files.delete(cacheRoot)
        Files.createSymbolicLink(cacheRoot, outside)
        assertFailsWith<IllegalArgumentException> { storage.resolveCache("escaped") }

        val temporaryRoot = storage.temporaryRoot
        val temporaryParent = temporaryRoot.parent
        Files.delete(temporaryRoot)
        Files.delete(temporaryParent)
        Files.createSymbolicLink(temporaryParent, outside)
        assertFailsWith<IllegalArgumentException> { storage.close() }
        assertEquals("keep", Files.readString(sentinel))
    }

    @Test
    fun `cache path includes the complete exact installation target`() {
        val root = createTempDirectory("plugin-cache-exact-target")
        val min31 = installedModule(root.resolve("min31"), versionCode = 1, minimumPlatformVersion = 31)
        val min35 = installedModule(root.resolve("min35"), versionCode = 1, minimumPlatformVersion = 35)
        val first = PluginStorageImpl(min31.plugin.identity.coordinate, min31.module.id, min31.plugin.identity.directoryName, root.resolve("storage"), PluginContextScope())
        val second = PluginStorageImpl(min35.plugin.identity.coordinate, min35.module.id, min35.plugin.identity.directoryName, root.resolve("storage"), PluginContextScope())
        assertTrue(first.cacheRoot != second.cacheRoot)
        assertTrue(first.cacheRoot.toString().contains("1-android-arm64-31"))
        assertTrue(second.cacheRoot.toString().contains("1-android-arm64-35"))
        first.close()
        second.close()
    }

    @Test
    fun `settings store factory failure cancels its newly allocated scope`() {
        val root = createTempDirectory("plugin-settings-factory-failure")
        val module = installedModule(root, versionCode = 1)
        var capturedJob: Job? = null
        val owner = PluginSettingsOwner(
            root.resolve("settings"),
            { _, scope ->
                capturedJob = scope.coroutineContext[Job]
                error("factory failed")
            },
        )

        assertFailsWith<IllegalStateException> {
            runBlocking { owner.scoped(module, PluginContextScope()).data.first() }
        }
        assertTrue(requireNotNull(capturedJob).isCancelled)
        owner.close()
    }

    @Test
    fun `targeted package files and localization are not consumed on another architecture`() {
        val root = createTempDirectory("plugin-context-target")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(
            contextPackage(
                root.resolve("context-target.zip"),
                packageTarget = """{"platform":"UNIVERSAL","architecture":"UNIVERSAL"}""",
                targetedFiles = setOf("fixture.txt", "messages-en.json", "messages-zh.json"),
            ),
        )
        val runtime = requireNotNull(
            manager.buildRuntime(
                JvmModuleClassLoaderFactory(),
                PluginRuntimeEnvironment(MutableStateFlow("en"), org.apache.logging.log4j.LogManager::getLogger),
            ).runtime,
        )
        val module = runtime.pluginSet.moduleOrder.single().runtimeId()
        val caller = ExactExtensionRef(installed.toApiIdentity(), "main", "fixture.point", "fixture.extension")
        val activation = OperationActivationScope(
            caller,
            OperationActivationDomain(caller, "target-test"),
            emptyList(),
            object : GeneratedOperationRoute {
                override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
                override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
            },
        )
        val context = runtime.contextForAttack(module, activation)

        assertIs<PluginFileOpenResult.IncompatibleTarget>(context.files.open("fixture"))
        assertIs<PluginBundleOpenResult.IncompatibleTarget>(context.localization.openBundle("messages"))
        context.close()
        runtime.close()
    }

    @Test
    fun `scope close racing handle registration never returns a closed handle`() {
        val scope = PluginContextScope()
        val closeEntered = CountDownLatch(1)
        val releaseClose = CountDownLatch(1)
        val closeCount = AtomicInteger()
        scope.own(AutoCloseable {
            closeCount.incrementAndGet()
            closeEntered.countDown()
            releaseClose.await()
        })
        val closer = Thread(scope::close).apply { start() }
        closeEntered.await()
        var registrationFailure: Throwable? = null
        val registration = Thread {
            try {
                scope.own(AutoCloseable { })
            } catch (error: Throwable) {
                registrationFailure = error
            }
        }.apply { start() }
        releaseClose.countDown()
        closer.join()
        registration.join()

        assertIs<IllegalStateException>(registrationFailure)
        assertEquals(1, closeCount.get())
    }

    @Test
    fun `Host handle close failure is attributed to the exact plugin context`() {
        val root = createTempDirectory("plugin-context-close-failure")
        val loaded = installedModule(root, versionCode = 1)
        val moduleId = loaded.runtimeId()
        val factory = PluginRuntimeContextFactory(
            modules = mapOf(moduleId to loaded),
            environment = PluginRuntimeEnvironment(
                locale = MutableStateFlow("en"),
                loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
            ),
            compatibility = ANDROID_ARM64_HOST,
            contextRoot = root.resolve("context"),
        )
        factory.extensions = { _, _ ->
            object : org.lsposed.lsprivilege.plugin.api.ExtensionArea {
                override fun <T : Any> extensions(
                    point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>,
                ): List<T> = emptyList()
            }
        }
        val caller = ExactExtensionRef(
            loaded.plugin.toApiIdentity(),
            loaded.module.id,
            "fixture.point",
            "fixture.extension",
        )
        val activation = OperationActivationScope(
            caller,
            OperationActivationDomain(caller, "close-failure"),
            emptyList(),
            object : GeneratedOperationRoute {
                override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
                override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
            },
        )
        val context = factory.context(moduleId, activation)
        val scopeField = ScopedPluginContext::class.java.getDeclaredField("scope").apply { isAccessible = true }
        val scope = scopeField.get(context) as PluginContextScope
        scope.own(AutoCloseable { error("fixture Host handle close failed") })
        val failures = ArrayList<Throwable>()

        factory.closeContext(context, "fixture.context/host-handles", failures)

        val failure = assertIs<org.lsposed.lsprivilege.plugin.api.PluginFailure>(failures.single())
        assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, failure.phase)
        assertEquals(loaded.plugin.toApiIdentity(), failure.plugin)
        assertEquals("fixture.context/host-handles", failure.subject)
        factory.close()
    }

    @Test
    fun `factory fallback attributes residual context close failure`() {
        val root = createTempDirectory("plugin-context-factory-close-failure")
        val loaded = installedModule(root, versionCode = 1)
        val moduleId = loaded.runtimeId()
        val factory = PluginRuntimeContextFactory(
            modules = mapOf(moduleId to loaded),
            environment = PluginRuntimeEnvironment(MutableStateFlow("en"), org.apache.logging.log4j.LogManager::getLogger),
            compatibility = ANDROID_ARM64_HOST,
            contextRoot = root.resolve("context"),
        )
        factory.extensions = { _, _ -> object : org.lsposed.lsprivilege.plugin.api.ExtensionArea {
            override fun <T : Any> extensions(point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>) = emptyList<T>()
        } }
        val caller = ExactExtensionRef(loaded.plugin.toApiIdentity(), "main", "fixture.point", "fixture.extension")
        val context = factory.context(
            moduleId,
            OperationActivationScope(
                caller,
                OperationActivationDomain(caller, "factory-close-failure"),
                emptyList(),
                object : GeneratedOperationRoute {
                    override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
                    override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
                },
            ),
        )
        val scopeField = ScopedPluginContext::class.java.getDeclaredField("scope").apply { isAccessible = true }
        (scopeField.get(context) as PluginContextScope).own(AutoCloseable { error("residual close failed") })

        val close = assertFailsWith<PluginRuntimeCloseException> { factory.close() }
        val failure = assertIs<org.lsposed.lsprivilege.plugin.api.PluginFailure>(close.failures.single())
        assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, failure.phase)
        assertEquals("context-factory/residual-context", failure.subject)
    }

    private fun installedModule(
        root: Path,
        versionCode: Long,
        minimumPlatformVersion: Int = 31,
    ): LoadedPluginModule {
        Files.createDirectories(root)
        val archive = contextPackage(
            root.resolve("context-v$versionCode.zip"),
            versionCode,
            packageTarget = """{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":$minimumPlatformVersion}""",
        )
        val installed = PluginPackageInstaller(root.resolve("plugins"), ANDROID_ARM64_HOST).install(archive)
        return LoadedPluginModule(installed, installed.admitted.manifest.modules.single { it.id == "main" })
    }

    private fun LoadedPluginModule.withSettings(
        schemaVersion: Long,
        migrations: List<SettingsMigrationModel> = emptyList(),
        defaultPolicy: SettingsDefaultPolicyModel = SettingsDefaultPolicyModel.FAIL_CLOSED,
    ): LoadedPluginModule = copy(
        module = module.copy(
            settings = SettingsModel(schemaVersion, defaultPolicy, migrations),
            extensions = module.extensions + if (migrations.isEmpty()) emptyList() else listOf(
                ExtensionModel(
                    point = "lsprivilege.settingsMigration",
                    id = "fixture-migration",
                    implementationClass = "dev.fixture.SettingsMigration",
                    properties = JsonObject(emptyMap()),
                    order = null,
                    coreProperties = null,
                ),
            ),
        ),
    )

    private fun jvmPreferencesStore(path: Path, scope: CoroutineScope) =
        PreferenceDataStoreFactory.create(scope = scope) { path.toFile() }

    private fun PluginRuntimeSet.testContext(installed: InstalledPluginPackage): ScopedPluginContext {
        val module = pluginSet.moduleOrder.single { it.plugin.identity == installed.identity }.runtimeId()
        val caller = ExactExtensionRef(installed.toApiIdentity(), "main", "fixture.point", "fixture.extension")
        return contextForAttack(
            module,
            OperationActivationScope(
                caller,
                OperationActivationDomain(caller, "settings-runtime-test"),
                emptyList(),
                object : GeneratedOperationRoute {
                    override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
                    override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = error("unused")
                },
            ),
        )
    }

    private fun contextPackage(
        path: Path,
        versionCode: Long = 1,
        packageTarget: String = """{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31}""",
        targetedFiles: Set<String> = emptySet(),
        hostFixtureJar: Path? = null,
        settingsSchemaVersion: Long = 1,
        settingsMigration: Boolean = false,
    ): Path {
        val regularFiles = linkedMapOf(
            "fixture.txt" to "fixture-data",
            "messages-en.json" to "english",
            "messages-zh.json" to "chinese",
            "optional-en.json" to "optional",
        )
        val directoryFiles = linkedMapOf(
            "fixture-directory/root.txt" to "directory-root",
            "fixture-directory/nested/child.txt" to "directory-child",
        )
        val regularFileModels = regularFiles.entries.joinToString(",") { (name, value) ->
            val target = if (name in targetedFiles) {
                ""","target":{"platform":"ANDROID","architecture":"X86_64","minimumPlatformVersion":31}"""
            } else {
                ""
            }
            """{"path":"$name","usage":"resource","sha256":"${sha256(value.encodeToByteArray())}"$target}"""
        }
        val codeFileModel = hostFixtureJar?.let { jar ->
            "," + """{"path":"fixture.jar","usage":"code","sha256":"${sha256(Files.readAllBytes(jar))}"}"""
        }.orEmpty()
        val fileModels = regularFileModels + "," + """{"path":"fixture-directory","usage":"resource","kind":"directory"}""" + codeFileModel
        val codeRoots = if (hostFixtureJar == null) "[]" else "[\"fixture.jar\"]"
        val extensions = if (!settingsMigration) "[]" else """[{"point":"lsprivilege.settingsMigration","id":"fixture-migration","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureSettingsMigration","properties":{}}]"""
        val migrations = if (!settingsMigration) "[]" else """[{"fromVersion":1,"toVersion":2,"idempotencyKey":"fixture.settings.1-2","implementationPoint":"lsprivilege.settingsMigration","implementationId":"fixture-migration"}]"""
        val manifest = """
            {"format":2,"apiVersion":2,"plugin":{"groupId":"dev.fixture","pluginId":"context","versionCode":$versionCode,"versionName":"$versionCode"},"target":$packageTarget,"hostApi":{"major":2,"minMinor":0},"files":[$fileModels],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":$codeRoots,"extensionPoints":[],"extensions":$extensions,"nativeLibraries":[],"resources":[{"id":"fixture","path":"fixture.txt","mediaType":"text/plain"},{"id":"fixture-directory","path":"fixture-directory","mediaType":"text/plain"}],"i18n":[{"namespace":"messages","locale":"en","path":"messages-en.json","default":true},{"namespace":"messages","locale":"zh-Hans","path":"messages-zh.json"},{"namespace":"optional","locale":"en","path":"optional-en.json"}],"settings":{"schemaVersion":$settingsSchemaVersion,"defaultPolicy":"FAIL_CLOSED","migrations":$migrations}},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf"))
            zip.write(manifest.encodeToByteArray())
            zip.closeEntry()
            (regularFiles + directoryFiles).forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.encodeToByteArray())
                zip.closeEntry()
            }
            hostFixtureJar?.let { jar ->
                zip.putNextEntry(ZipEntry("fixture.jar"))
                Files.newInputStream(jar).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return path
    }

    private fun readText(source: PluginReadableSource): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
