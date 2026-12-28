package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactWriter
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.OperationValue
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AttackRuntimeHostTest {
    @Test
    fun genericAttackFromInstalledPluginUsesGeneratedOperationAndFrozenAttackRootSnapshot() = runBlocking {
        val root = createTempDirectory("generic-attack-runtime-host")
        val archive = packageArchive(root.resolve("fixture.glplugin.zip"))
        val uiArchive = packageUiArchive(root.resolve("fixture-ui.glplugin.zip"))
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(archive)
        val installedUi = manager.installExternalSelected(uiArchive)
        val build = manager.buildRuntime(
            JvmModuleClassLoaderFactory(),
            PluginRuntimeEnvironment(
                locale = MutableStateFlow("en-CA"),
                loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
            ),
        )
        val runtime = assertNotNull(build.runtime, build.minimalHostReason)
        val snapshots = mutableListOf<FrozenRunSnapshot>()
        val snapshotStarted = CompletableDeferred<Unit>()
        val allowRunComplete = CompletableDeferred<Unit>()
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(data, root.resolve("runs"), PluginRunLauncher { snapshot ->
            snapshots += snapshot
            snapshotStarted.complete(Unit)
            TestPluginRunHandle(
                PluginRunTerminal(
                    snapshot.runId,
                    OperationOutcome.Completed(
                        OperationValue.StringValue("fixture-result"),
                        ExternalEffectState.NONE,
                    ),
                    emptyList(),
                    null,
                ),
            ) { allowRunComplete.await() }.also { snapshot.close() }
        })
        val identity = installed.identity
        val plugin = identity.toApiIdentity()
        val uiPlugin = installedUi.identity.toApiIdentity()
        val caller = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            plugin, "main", "lsprivilege.operationSurface", "attack",
        )
        val attackRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            plugin, "main", "lsprivilege.attack", "fixture-attack",
        )
        val uiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            plugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-attack",
        )
        val alternateUiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            uiPlugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-alternate",
        )
        val discoveryHost = runtime.openAttackHost(
            data,
            coordinator,
            "fixture-host",
            ExecutionDomain.APP_UID,
            OperationBindingPlan(domainEnabledInstallations = setOf(identity, installedUi.identity)),
        )
        val discoveryEntry = discoveryHost.entries().single()
        assertEquals(attackRef, discoveryEntry.exactRef)
        val activationRecord = discoveryHost.defaultActivationRecord(
            discoveryEntry.exactRef,
            "fixture-host",
            ExecutionDomain.APP_UID,
        )
        discoveryHost.close()
        val uiSelection = activationRecord.extensionSelections.single {
            it.caller == caller && it.extensionPointId == "dev.lsprivilege.hostfixture.attackUiProfile"
        }
        assertEquals(listOf(uiRef, alternateUiRef, alternateUiRef.copy(extensionId = "fixture-attack")), uiSelection.contributions)
        val bindings = activationRecord.bindingPlan()
        val host = runtime.openAttackHost(data, coordinator, "fixture-host", ExecutionDomain.APP_UID, bindings)
        try {
            val entry = host.entries().singleOrNull() ?: error(
                "no Attack entry; modules=${runtime.pluginSet.moduleOrder.map { it.runtimeId() to it.module.extensions.map { e -> e.point to e.id } }}",
            )
            assertEquals(attackRef, entry.exactRef)
            val handle = host.open(entry.exactRef)
            assertEquals(
                listOf(uiRef, alternateUiRef, alternateUiRef.copy(extensionId = "fixture-attack")),
                handle.uiProfiles.map { it.exactRef },
            )
            assertEquals(null, handle.selectedProfile)
            val session = handle.session
            handle.selectProfile(alternateUiRef)
            assertEquals("fixture-attack", handle.profile.attackId)
            assertEquals(session, handle.session, "changing UI profile must preserve the core AttackSession")
            assertFailsWith<IllegalArgumentException> {
                handle.selectProfile(org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
                    uiPlugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "not-selected",
                ))
            }
            val primaryProviderClass = runtime.modules.loader(RuntimeModuleId(identity, "main"))
                .loadClass("dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition")
            val unusedProviderClass = runtime.modules.loader(RuntimeModuleId(identity, "main"))
                .loadClass("dev.lsprivilege.hostfixture.HostFixtureUnusedProviderDefinition")
            fun counter(type: Class<*>, name: String) =
                (type.getField(name).get(null) as java.util.concurrent.atomic.AtomicInteger).get()
            assertEquals(0, counter(primaryProviderClass, "constructionCount"), "opening an Attack must not construct providers")
            assertEquals(0, counter(primaryProviderClass, "openCount"))
            assertEquals(0, counter(unusedProviderClass, "constructionCount"), "an unused point must stay unconstructed")

            listOf(
                async(Dispatchers.Default) { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") },
                async(Dispatchers.Default) { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") },
            ).awaitAll()
            assertEquals(1, counter(primaryProviderClass, "constructionCount"))
            assertEquals(1, counter(primaryProviderClass, "openCount"))
            assertEquals(2, counter(primaryProviderClass, "prepareCount"))
            assertEquals(0, counter(unusedProviderClass, "constructionCount"))
            handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary")
            assertEquals(1, counter(primaryProviderClass, "constructionCount"))
            assertEquals(1, counter(primaryProviderClass, "openCount"), "the opened provider is cached per Attack handle and point")
            assertEquals(3, counter(primaryProviderClass, "prepareCount"))
            assertEquals(0, counter(unusedProviderClass, "constructionCount"), "an untouched point stays opt-in")
            assertEquals(3, (session.javaClass.getMethod("getSelectedResources").invoke(session) as List<*>).size)

            val execution = async { handle.execute() }
            snapshotStarted.await()
            assertFailsWith<IllegalStateException> { handle.selectProfile(uiRef) }
            assertFailsWith<IllegalStateException> { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") }
            allowRunComplete.complete(Unit)
            execution.await()

            assertEquals(null, handle.infrastructureFailure, handle.infrastructureFailure?.message)
            val outcomeBeforeProfileChange = handle.outcome
            handle.selectProfile(uiRef)
            assertEquals(session, handle.session, "completed runs may switch UI without replacing their AttackSession")
            assertEquals(outcomeBeforeProfileChange, handle.outcome)
            assertEquals(1, snapshots.size)
            val snapshot = snapshots.single()
            assertEquals(PluginRunKind.ATTACK_ROOT, snapshot.kind)
            assertEquals(caller, snapshot.caller)
            assertEquals("attack", snapshot.operation.contractId)
            assertTrue(snapshot.operation.dispatchKey.startsWith("op."))
            assertEquals(ExecutionDomain.APP_UID, snapshot.executionDomain)
            assertEquals(OperationValue.ObjectValue(mapOf("value" to OperationValue.StringValue("fixture-request"))), snapshot.request)
            assertEquals("en-CA", snapshot.locale)
            val outcome = assertIs<OperationOutcome.Completed<*>>(handle.outcome)
            assertEquals("fixture-result", outcome.value)
            val received = assertIs<OperationOutcome.Completed<*>>(
                handle.session.javaClass.getMethod("getReceived").invoke(handle.session),
            )
            assertEquals("fixture-result", received.value)

            val wrongUiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
                uiPlugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-wrong",
            )
            val wrongBindings = OperationBindingPlan(
                selections = listOf(OperationBindingSelection(caller, "attack", caller)),
                domainEnabledInstallations = setOf(identity, installedUi.identity),
                extensionSelections = listOf(
                    ExtensionBindingSelection(caller, "lsprivilege.attack", listOf(attackRef)),
                    ExtensionBindingSelection(caller, "dev.lsprivilege.hostfixture.attackUiProfile", listOf(wrongUiRef)),
                ),
            )
            val wrongHost = runtime.openAttackHost(
                data, coordinator, "wrong-ui-host", ExecutionDomain.APP_UID, wrongBindings,
            )
            try {
                assertFailsWith<IllegalArgumentException> { wrongHost.open(attackRef) }
            } finally {
                wrongHost.close()
            }

            host.close()
            handle.close()
            val prepareCountAfterClose = counter(primaryProviderClass, "prepareCount")
            assertFailsWith<IllegalStateException> { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") }
            assertEquals(prepareCountAfterClose, counter(primaryProviderClass, "prepareCount"))
            data.close()
            runtime.close()
            assertTrue(runCatching { handle.execute() }.isFailure)
        } finally {
            runCatching { host.close() }
            runCatching { data.close() }
            runCatching { runtime.close() }
        }
    }

    private fun packageArchive(path: Path): Path {
        val source = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val codeRoot = path.resolveSibling("fixture-core.jar")
        val codeBytes = writeCoreFixtureJar(source, codeRoot)
        val operationFragment = resourceText("META-INF/lsprivilege/operations/dev.lsprivilege.hostfixture_main_attack.json")
            .trim().replaceFirst("{\"moduleId\":\"main\",", "{")
        val descriptorPath = "META-INF/lsprivilege/operation-descriptors/dev.lsprivilege.hostfixture_main_attack.json"
        val descriptorBytes = resourceBytes(descriptorPath)
        val manifest = """
            {"format":2,"apiVersion":2,
             "plugin":{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture","versionCode":1,"versionName":"Host fixture"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[{"path":"fixture.jar","usage":"code","sha256":"${sha256(codeBytes)}"},{"path":"$descriptorPath","usage":"module-registration","sha256":"${sha256(descriptorBytes)}"}],
             "main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["fixture.jar"],
               "extensionPoints":[
                 {"id":"lsprivilege.attack","interfaceClass":"org.lsposed.lsprivilege.plugin.api.AttackDefinition","cardinality":"MANY"},
                 {"id":"dev.lsprivilege.hostfixture.attackUiProfile","interfaceClass":"org.lsposed.lsprivilege.plugin.ui.AttackUiProfile","cardinality":"MANY"},
                 {"id":"dev.lsprivilege.hostfixture.provider.primary","interfaceClass":"org.lsposed.lsprivilege.plugin.api.ProviderDefinition","cardinality":"ONE"},
                 {"id":"dev.lsprivilege.hostfixture.provider.unused","interfaceClass":"org.lsposed.lsprivilege.plugin.api.ProviderDefinition","cardinality":"ONE"}],
               "extensions":[
                 {"point":"lsprivilege.attack","id":"fixture-attack","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAttackDefinition","properties":{"operationContractId":"attack"}},
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-attack","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAttackUiProfile","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.provider.primary","id":"primary-provider","implementationClass":"dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.provider.unused","id":"unused-provider","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureUnusedProviderDefinition","properties":{}},
                 $operationFragment
               ],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf")); zip.write(manifest.encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("fixture.jar")); zip.write(codeBytes); zip.closeEntry()
            zip.putNextEntry(ZipEntry(descriptorPath)); zip.write(descriptorBytes); zip.closeEntry()
        }
        return path
    }

    private fun resourceText(name: String): String = resourceBytes(name).decodeToString()

    private fun resourceBytes(name: String): ByteArray =
        requireNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(name)) { "missing KSP resource $name" }
            .use { it.readBytes() }

    private fun packageUiArchive(path: Path): Path {
        val source = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val uiCodePath = path.resolveSibling("fixture-ui.jar")
        val uiCode = writeAlternateUiJar(source, uiCodePath)
        val manifest = """
            {"format":2,"apiVersion":2,
             "plugin":{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture-ui","versionCode":1,"versionName":"Host fixture UI"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[{"path":"fixture-ui.jar","usage":"code","sha256":"${sha256(uiCode)}"}],
             "main":{"id":"main","loading":"REQUIRED",
               "dependencies":[{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture","moduleId":"main","version":{"minVersionCode":1}}],
               "codeRoots":["fixture-ui.jar"],"extensionPoints":[],"extensions":[
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-alternate","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAlternateAttackUiProfile","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-attack","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAlternateAttackUiProfile","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-wrong","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureWrongAttackUiProfile","properties":{}}
               ],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf")); zip.write(manifest.encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("fixture-ui.jar")); zip.write(uiCode); zip.closeEntry()
        }
        return path
    }

    private fun writeAlternateUiJar(source: Path, destination: Path): ByteArray {
        val classEntries = listOf(
            "dev/lsprivilege/hostfixture/HostFixtureAlternateAttackUiProfile.class",
            "dev/lsprivilege/hostfixture/HostFixtureWrongAttackUiProfile.class",
        )
        JarFile(source.toFile()).use { input ->
            JarOutputStream(Files.newOutputStream(destination)).use { output ->
                classEntries.forEach { name ->
                    val entry = requireNotNull(input.getJarEntry(name)) { "missing fixture class $name" }
                    output.putNextEntry(JarEntry(name))
                    input.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        return Files.readAllBytes(destination)
    }

    private fun writeCoreFixtureJar(source: Path, destination: Path): ByteArray {
        val excluded = setOf(
            "dev/lsprivilege/hostfixture/HostFixtureAlternateAttackUiProfile.class",
            "dev/lsprivilege/hostfixture/HostFixtureWrongAttackUiProfile.class",
        )
        JarFile(source.toFile()).use { input ->
            JarOutputStream(Files.newOutputStream(destination)).use { output ->
                input.entries().asSequence().filterNot {
                    it.isDirectory || it.name in excluded ||
                        it.name.startsWith("dev/lsprivilege/hostfixture/HostFixtureVersionedProviderDefinition")
                }.forEach { entry ->
                    output.putNextEntry(JarEntry(entry.name))
                    input.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        return Files.readAllBytes(destination)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}

private class TestPluginRunHandle(
    private val terminal: PluginRunTerminal,
    private val beforeReturn: suspend () -> Unit = {},
) : PluginRunHandle {
    override suspend fun await(): PluginRunTerminal {
        beforeReturn()
        return terminal
    }
    override fun requestStop() = Unit
    override fun close() = Unit
}
