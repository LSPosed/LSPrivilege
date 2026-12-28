package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginLocaleFallback
import org.lsposed.lsprivilege.plugin.api.PluginReadableSource
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.core.FileModel
import org.lsposed.lsprivilege.plugin.core.FileKindModel
import org.lsposed.lsprivilege.plugin.core.ResourceModel
import org.lsposed.lsprivilege.plugin.core.I18nBundleModel
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PluginContextServicesHostTest {
    @Test
    fun settingsVersionsShareTheSameDomainGenerationButOtherDomainsStaySeparate() = runBlocking {
        val root = createTempDirectory("context-settings")
        var calls = 0
        val owner = PluginSettingsOwner(root) { path, scope ->
            calls++
            PreferenceDataStoreFactory.create(scope = scope) { path.toFile() }
        }
        val first = owner.standardBinding(module("1"), "domain-a")
        val second = owner.standardBinding(module("2"), "domain-a")
        val other = owner.standardBinding(module("2"), "domain-b")
        assertSame(first.store, second.store)
        assertEquals(first.dataFile, second.dataFile)
        assertTrue(first.dataFile != other.dataFile)
        val key = stringPreferencesKey("fixture")
        first.store.edit { it[key] = "domain-a" }
        other.store.edit { it[key] = "domain-b" }
        assertEquals("domain-a", second.store.data.first()[key])
        assertEquals("domain-b", other.store.data.first()[key])
        assertSame(first.store, owner.standardBindingAtCapturedPath(module("1"), "domain-a", first.dataFile).store)
        assertFailsWith<IllegalArgumentException> {
            owner.standardBindingAtCapturedPath(module("1"), "domain-b", first.dataFile)
        }
        assertEquals(2, calls)
    }

    @Test
    fun invalidAuthorityOrMissingActiveGenerationIsNotRewrittenOnOpen() {
        listOf("not-json", """{"schemaVersion":1,"generation":1,"dataFile":"preferences-1.preferences_pb","packageIdentity":"fixture","lastMigrationKey":null}""").forEach { content ->
            val root = createTempDirectory("context-settings-damaged")
            val directory = PluginDataDomainPaths.settingsDirectory(root, PluginDataDomainPaths.scopeId("domain", module("1")))
            Files.createDirectories(directory)
            val authority = Files.writeString(directory.resolve("settings-authority.json"), content)
            val before = Files.readAllBytes(authority)
            var opened = false
            val owner = PluginSettingsOwner(root) { _, _ -> opened = true; error("must not open") }
            assertFailsWith<IllegalArgumentException> { owner.standard(module("1"), "domain") }
            assertTrue(!opened)
            assertContentEquals(before, Files.readAllBytes(authority))
            assertTrue(Files.list(directory).use { files -> files.noneMatch { it.fileName.toString().endsWith(".preferences_pb") } })
        }
    }

    @Test
    fun settingsStoreFactoryFailureCancelsItsAllocatedScope() {
        val root = createTempDirectory("context-settings-factory")
        var capturedJob: Job? = null
        val owner = PluginSettingsOwner(root) { _, scope ->
            capturedJob = scope.coroutineContext[Job]
            error("factory failed")
        }
        assertFailsWith<IllegalStateException> { owner.standard(module("1"), "domain") }
        assertTrue(requireNotNull(capturedJob).isCancelled)
    }

    @Test
    fun storageRejectsReplacedRootsAndPreservesExternalFiles() {
        val root = createTempDirectory("context-storage-roots")
        val outside = Files.createDirectory(root.resolve("outside"))
        val sentinel = Files.writeString(outside.resolve("sentinel"), "keep")
        val storage = storage(root.resolve("storage"), "content-one")
        val cacheRoot = storage.cacheRoot
        Files.delete(cacheRoot)
        Files.createSymbolicLink(cacheRoot, outside)
        assertFailsWith<IllegalArgumentException> { storage.resolveCache("escaped") }
        val temporary = storage.temporaryRoot
        Files.delete(temporary)
        Files.delete(temporary.parent)
        Files.createSymbolicLink(temporary.parent, outside)
        assertFailsWith<IllegalArgumentException> { storage.close() }
        assertEquals("keep", Files.readString(sentinel))
    }

    @Test
    fun cachePathsKeepExactContentIdentity() {
        val root = createTempDirectory("context-cache-identity")
        val first = storage(root, "content-one")
        val second = storage(root, "content-two")
        try {
            assertTrue(first.cacheRoot != second.cacheRoot)
            assertTrue(first.cacheRoot.toString().contains("content-one"))
            assertTrue(second.cacheRoot.toString().contains("content-two"))
        } finally { first.close(); second.close() }
    }

    @Test
    fun ownedScopeCloseRacingRegistrationDoesNotReturnAClosedHandle() {
        val scope = PluginContextScope()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val count = AtomicInteger()
        scope.own(AutoCloseable { count.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) })
        val closer = Thread(scope::close).apply { start() }
        var failure: Throwable? = null
        var registration: Thread? = null
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            registration = Thread { failure = runCatching { scope.own(AutoCloseable {}) }.exceptionOrNull() }.apply { start() }
        } finally { release.countDown(); closer.join(); registration?.join() }
        assertIs<IllegalStateException>(failure)
        assertEquals(1, count.get())
    }

    @Test
    fun packageFilesAndLocalizationKeepFallbackChildrenAndTargetChecks() {
        val root = createTempDirectory("context-package-files")
        val scope = PluginContextScope(closeWithOwner = false)
        val compatibility = HostCompatibility(PlatformModel.ANDROID, ArchitectureModel.ARM64, 35, 2, 0)
        val content = mapOf("fixture.txt" to "fixture-data", "en.json" to "english", "zh.json" to "chinese", "optional.json" to "optional")
        content.forEach { (path, value) -> Files.writeString(root.resolve(path), value) }
        Files.createDirectories(root.resolve("directory/nested"))
        Files.writeString(root.resolve("directory/nested/child.txt"), "directory-child")
        val files = content.keys.map { FileModel(it, "resource", FileKindModel.FILE, null, null) } +
            FileModel("directory", "resource", FileKindModel.DIRECTORY, null, null)
        val resources = listOf(ResourceModel("fixture", "fixture.txt", "text/plain"), ResourceModel("directory", "directory", "text/plain"))
        val bundles = listOf(I18nBundleModel("messages", "en", "en.json", true), I18nBundleModel("messages", "zh-Hans", "zh.json", false),
            I18nBundleModel("optional", "en", "optional.json", false))
        val locale = MutableStateFlow("en-CA")
        val localization = PluginLocalizationImpl(locale, root, files, bundles, compatibility, scope)
        val english = assertIs<PluginBundleOpenResult.Found>(localization.openBundle("messages"))
        assertEquals("en", english.actualLocale)
        assertEquals(PluginLocaleFallback.LANGUAGE, english.fallback)
        assertEquals("english", english.source.use(::readText))
        locale.value = "zh-Hans-CN"
        assertEquals("zh-Hans-CN", localization.locale.value)
        val chinese = assertIs<PluginBundleOpenResult.Found>(localization.openBundle("messages"))
        assertEquals("zh-Hans", chinese.actualLocale)
        assertEquals(PluginLocaleFallback.LANGUAGE_SCRIPT, chinese.fallback)
        assertEquals("chinese", chinese.source.use(::readText))
        assertIs<PluginBundleOpenResult.MissingNamespace>(localization.openBundle("missing"))
        assertIs<PluginBundleOpenResult.MissingLocale>(localization.openBundle("optional", "fr-CA"))
        val packaged = PluginFilesImpl(root, files, resources, compatibility, scope)
        val retained = assertIs<PluginFileOpenResult.Found>(packaged.open("fixture")).source
        scope.close()
        assertEquals("fixture-data", retained.use(::readText))
        assertIs<PluginFileOpenResult.ChildNotAllowed>(packaged.open("fixture", "child.txt"))
        assertIs<PluginFileOpenResult.ChildRequired>(packaged.open("directory"))
        assertEquals("directory-child", assertIs<PluginFileOpenResult.Found>(packaged.open("directory", "nested/child.txt")).source.use(::readText))
        assertIs<PluginFileOpenResult.MissingChild>(packaged.open("directory", "nested/missing.txt"))
        assertIs<PluginFileOpenResult.LoadFailure>(packaged.open("directory", "../fixture.txt"))
        val targeted = files.map { it.copy(target = TargetModel(PlatformModel.ANDROID, ArchitectureModel.X86_64, 31)) }
        assertIs<PluginFileOpenResult.IncompatibleTarget>(PluginFilesImpl(root, targeted, resources, compatibility, scope).open("fixture"))
        assertIs<PluginBundleOpenResult.IncompatibleTarget>(PluginLocalizationImpl(locale, root, targeted, bundles, compatibility, scope).openBundle("messages"))
    }

    private fun module(version: String) = ModuleIdentity(
        PluginIdentity(standardId("dev.fixture:context:osgifeature:android:$version"), "a".repeat(64)),
        standardId("dev.fixture:main:jar:android:$version"), "b".repeat(64),
    )

    private fun storage(root: Path, content: String) = PluginStorageImpl(PluginCoordinate("dev.fixture", "context"),
        "main", content, root, PluginContextScope())

    private fun readText(source: PluginReadableSource): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8)
    }
}
