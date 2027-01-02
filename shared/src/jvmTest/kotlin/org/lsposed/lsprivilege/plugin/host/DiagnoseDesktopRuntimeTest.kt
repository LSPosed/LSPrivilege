package org.lsposed.lsprivilege.plugin.host

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.distribution.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertSame
import kotlin.test.assertNotSame
import kotlin.test.assertFailsWith
import kotlin.reflect.full.primaryConstructor

class DiagnoseDesktopRuntimeTest {
    @Test
    fun generatedEnvironmentSharesPluginInstancesAndColdJvmAccessSurvivesWithdrawal() {
        val root = Files.createTempDirectory("diagnose-environment-")
        val legacyState = root.resolve("store/selections/feature-state.json")
        Files.createDirectories(legacyState.parent)
        Files.writeString(legacyState, """{"schemaVersion":2,"revision":1,"enabled":[{"release":"dev.old:old:1:release"}],"withdrawn":[]}""")
        val legacyDomain = root.resolve("store/plugin-activations/standard/default-app-uid.json")
        Files.createDirectories(legacyDomain.parent)
        Files.writeString(legacyDomain, """{"schemaVersion":3,"revision":1,"hostDomainId":"default-app-uid","executionDomain":"APP_UID","visibleFeatures":[{"featureId":"dev.old:old:1:release"}],"caller":null,"selections":[],"configurations":{"retained":"original"}}""")
        val manager = PluginManager(root.resolve("store"))
        val archive = root.resolve("provider.zip")
        // One transport may carry both target materials for the same logical provider identity.
        java.util.zip.ZipOutputStream(Files.newOutputStream(archive)).use { output ->
            fun include(resource: String, providerOnly: Boolean) {
                java.util.zip.ZipInputStream(requireNotNull(javaClass.getResourceAsStream(resource))).use { input ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        val bytes = input.readBytes()
                        val keep = !providerOnly || entry.name.endsWith(".jar") && java.util.jar.JarInputStream(bytes.inputStream()).use { jar ->
                            var provider = false
                            while (true) {
                                val item = jar.nextJarEntry ?: break
                                if (item.name == "META-INF/lsprivilege/plugin.conf") provider = com.fasterxml.jackson.databind.ObjectMapper()
                                    .readTree(jar.readBytes()).path("identity").path("id").asText() == "diagnose-plan-provider"
                            }
                            provider
                        }
                        if (keep) { output.putNextEntry(java.util.zip.ZipEntry(entry.name)); output.write(bytes); output.closeEntry() }
                    }
                }
            }
            include("/desktop-distributions/diagnose-plan-provider-1.0.0-jvm.zip", false)
            include("/diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip", true)
        }
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val visible = installed.releases.mapTo(linkedSetOf()) { InstalledFeatureIdentity( it.identity) }
        visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
        val catalog = installed.declarationCatalog.single { it.release.id == "diagnose" }
        val installation = visible.single { it.release == catalog.release }
        fun publication(id: String): StandardPublicationRef {
            val module = catalog.modules.single { module ->
                (module.state as? DeclarationCatalogState.Available)?.declarations?.any { it.id == id && it.publication != null } == true
            }
            val declaration = (module.state as DeclarationCatalogState.Available).declarations.single { it.id == id }
            return StandardPublicationRef(installation, module.moduleId, declaration.kind, declaration.id,
                requireNotNull(declaration.publication).publicationId)
        }
        val releasePath = installed.bundleFor(installation.release, "main").path
        val originalJar = java.util.zip.ZipFile(archive.toFile()).use { zip -> zip.getInputStream(zip.getEntry(releasePath)).use { it.readBytes() } }
        fun transport(name: String, jar: ByteArray, path: String = releasePath): java.nio.file.Path = root.resolve(name).also { target ->
            java.util.zip.ZipOutputStream(Files.newOutputStream(target)).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry(path)); zip.write(jar); zip.closeEntry()
            }
        }
        val duplicate = manager.installDistribution(PathPluginArchiveSource(transport("standalone.zip", originalJar),
            PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        assertEquals(installation, duplicate.installation(installation.release))
        assertEquals(visible, manager.managementSnapshot().standardPlugins.keys)
        val originalIdentity = installation.release
        val namedIdentities = listOf(
            originalIdentity.copy(authorPackage = "org"),
            originalIdentity.copy(groupPackage = originalIdentity.groupPackage + ".other"),
            originalIdentity.copy(id = "diagnose-other"),
            // Without a field boundary this collides with org.lsposed + org.lsposed.lsprivilege.firstparty.
            originalIdentity.copy(authorPackage = "org", groupPackage = "lsposed." + originalIdentity.groupPackage),
        )
        namedIdentities.forEachIndexed { index, identity ->
            val renamed = java.io.ByteArrayOutputStream().also { output -> java.util.zip.ZipOutputStream(output).use { target ->
                java.util.zip.ZipInputStream(originalJar.inputStream()).use { source -> while (true) {
                    val entry = source.nextEntry ?: break
                    val bytes = source.readBytes()
                    target.putNextEntry(java.util.zip.ZipEntry(entry.name))
                    if (entry.name == "META-INF/lsprivilege/plugin.conf") {
                        val json = com.fasterxml.jackson.databind.ObjectMapper()
                        val conf = json.readTree(bytes) as com.fasterxml.jackson.databind.node.ObjectNode
                        (conf.get("identity") as com.fasterxml.jackson.databind.node.ObjectNode).apply {
                            put("authorPackage", identity.authorPackage); put("groupPackage", identity.groupPackage); put("id", identity.id)
                        }
                        target.write(json.writeValueAsBytes(conf))
                    } else target.write(bytes)
                    target.closeEntry()
                } }
            } }.toByteArray()
            val path = "${identity.authorPackage.replace('.', '/')}/@group/${identity.groupPackage.replace('.', '/')}/@plugin/${identity.id}/${identity.versionCode}/${identity.contractHash}/${identity.id}-jvm.jar"
            manager.installDistribution(PathPluginArchiveSource(transport("namespace-$index.zip", renamed, path),
                PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        }
        assertEquals(visible + namedIdentities.map(::InstalledFeatureIdentity), manager.managementSnapshot().standardPlugins.keys)
        val action = manager.managementSnapshot().actions.first { it.exactOwner.module.plugin.release == installation.release }
        val oldOwner = action.exactOwner
        val oldActionId = dataSha256(kotlinx.serialization.json.JsonArray(listOf(oldOwner.module.plugin.storedReleaseKey(),
            installed.archiveSha256, oldOwner.module.storedModuleKey(), installed.materialSource(installation.release).sha256,
            oldOwner.extensionPointId, oldOwner.extensionId, action.kind.name, action.dispatchKey.orEmpty())
            .map { kotlinx.serialization.json.JsonPrimitive(it) }).toString().encodeToByteArray())
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val saved = mapper.createArrayNode().addObject().apply {
            put("shortcutId", "legacy-conf"); put("actionId", oldActionId); put("kind", action.kind.name)
            if (action.dispatchKey == null) putNull("dispatchKey") else put("dispatchKey", action.dispatchKey)
            putObject("owner").apply {
                put("feature", oldOwner.module.plugin.storedReleaseKey()); put("archiveSha256", installed.archiveSha256)
                put("artifact", oldOwner.module.storedModuleKey()); put("contentSha256", installed.materialSource(installation.release).sha256)
                put("extensionPointId", oldOwner.extensionPointId); put("extensionId", oldOwner.extensionId)
            }
        }
        Files.writeString(root.resolve("store/plugin-shortcuts.json"), mapper.createArrayNode().add(saved).toString())
        assertEquals(action.exactOwner, requireNotNull(manager.resolveShortcut("legacy-conf")?.descriptor).exactOwner)
        fun readFixture(context: org.lsposed.lsprivilege.plugin.api.PluginContext): String {
            val found = context.files.open("diagnose.fixture") as org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult.Found
            return found.source.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(256)
                while (true) { val count = input.read(buffer, 0, buffer.size); if (count < 0) break; output.write(buffer, 0, count) }
                output.toString(Charsets.UTF_8).trim()
            }
        }
        val providerCatalog = installed.declarationCatalog.single { it.release.id == "diagnose-plan-provider" }
        val providerInstallation = visible.single { it.release == providerCatalog.release }
        val providerModule = providerCatalog.modules.single { module -> (module.state as? DeclarationCatalogState.Available)
            ?.declarations?.any { it.id == "diagnose.independentCallable" } == true }
        val providerDeclaration = (providerModule.state as DeclarationCatalogState.Available).declarations.single { it.id == "diagnose.independentCallable" }
        val independent = StandardPublicationRef(providerInstallation, providerModule.moduleId, providerDeclaration.kind,
            providerDeclaration.id, requireNotNull(providerDeclaration.publication).publicationId)
        val entry = publication("diagnose.entry")
        val version = publication("diagnose.version")
        val environment = PluginRuntimeEnvironment(MutableStateFlow("en"),
            { org.apache.logging.log4j.LogManager.getLogger(it) }, root.resolve("context"))
        val compatibility = HostCompatibility(PlatformModel.UNIVERSAL, ArchitectureModel.UNIVERSAL, null, 1, 0)
        fun prepare(domain: String): PluginRuntimeSet {
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, entry), 0)
            return manager.prepareJvmCaller(domain, environment, compatibility).runtime
        }
        val shared = prepare("shared")
        fun create(runtime: PluginRuntimeSet, ref: StandardPublicationRef): Any =
            runtime.create(ref, runtime.provider(ref).metadata.serviceType)
        val first = create(shared, entry)
        val second = create(shared, version)
        val context = first.javaClass.getMethod("environmentContext").invoke(first) as org.lsposed.lsprivilege.plugin.api.PluginContext
        assertSame(context, second.javaClass.getMethod("environmentContext").invoke(second))
        assertEquals("independent", first.javaClass.getMethod("independent").invoke(first))
        val secondary = shared.input.features.single { it.installation == installation }.bundles.single { it.id == "diagnose.environment" }
        val secondaryLoader = shared.modules.loader(secondary.location)
        val probe = secondaryLoader.loadClass("dev.lsprivilege.diagnose.moduleprobe.ModuleProbe")
        assertEquals("diagnose.environment", probe.getMethod("marker").invoke(null))
        val envName = "org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_diagnose_x2e_environment.PluginEnv"
        val entryType = secondaryLoader.loadClass(envName)
        assertSame(secondaryLoader, entryType.classLoader)
        val environmentEntry = entryType.getField("INSTANCE").get(null)
        val secondaryContext = entryType.getMethod("getContext").invoke(environmentEntry) as org.lsposed.lsprivilege.plugin.api.PluginContext
        assertSame(context, secondaryContext)
        assertSame(context.files, secondaryContext.files)
        assertSame(context.localization, secondaryContext.localization)
        val mainModule = first.javaClass.getMethod("environmentModule").invoke(first) as org.lsposed.lsprivilege.plugin.api.PluginModule
        val secondaryModule = entryType.getMethod("getModule").invoke(environmentEntry) as org.lsposed.lsprivilege.plugin.api.PluginModule
        assertEquals("main", mainModule.identity.moduleId)
        assertEquals("diagnose.environment", secondaryModule.identity.moduleId)
        assertTrue(mainModule.storage.dataRoot != secondaryModule.storage.dataRoot)
        runBlocking {
            val marker = stringPreferencesKey("plugin-env.module")
            mainModule.settings.edit { it[marker] = "main" }
            secondaryModule.settings.edit { it[marker] = "secondary" }
            assertEquals("main", mainModule.settings.data.first()[marker])
            assertEquals("secondary", secondaryModule.settings.data.first()[marker])
        }
        assertFailsWith<ClassNotFoundException> { first.javaClass.classLoader.loadClass(envName) }
        val callableRoute = shared.plan.providers.single { it.publication.installation == installation &&
            it.publication.declarationId == "diagnose.versionCallable" }
        val callableOwner = shared.create(callableRoute.publication, callableRoute.metadata.serviceType)
        val block = callableOwner.javaClass.getMethod("capture").invoke(callableOwner)
        ContainerGraphCodec(shared).use { codec ->
            val graph = codec.encode(block, captureReferences = true)
            val expected = capturedMaterialFeatures(shared.input).flatMap { it.bundles }
                .filter { it.module.codeRoots.isNotEmpty() || it.module.nativePaths.isNotEmpty() }.map { it.location }.toSet()
            assertEquals(expected, graph.services.filter { it.kind == "module" }.mapNotNull { it.moduleLocation }.toSet())
            assertTrue(graph.services.none { it.moduleLocation?.startsWith("api:") == true })
        }
        val cold = prepare("cold")
        val retained = create(cold, version)
        // Replace the same conf release through the real install entry; only package bytes differ.
        val changed = java.io.ByteArrayOutputStream().also { output ->
            java.util.zip.ZipOutputStream(output).use { target ->
                java.util.zip.ZipInputStream(originalJar.inputStream()).use { source ->
                    while (true) {
                        val item = source.nextEntry ?: break
                        target.putNextEntry(java.util.zip.ZipEntry(item.name))
                        if (!item.isDirectory) target.write(when (item.name) {
                            "diagnose-fixture.txt" -> "replacement-material".encodeToByteArray()
                            "org/lsposed/lsprivilege/firstparty/diagnose/DiagnosePlatform.class" -> {
                                // Change a private implementation helper while the public contracts and five-field identity stay fixed.
                                val node = org.objectweb.asm.tree.ClassNode()
                                org.objectweb.asm.ClassReader(source.readBytes()).accept(node, 0)
                                val method = node.methods.single { it.name == "myPid" && it.desc == "()I" }
                                method.instructions.clear(); method.tryCatchBlocks.clear(); method.localVariables?.clear()
                                method.instructions.add(org.objectweb.asm.tree.LdcInsnNode(54321))
                                method.instructions.add(org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.IRETURN))
                                method.maxStack = 1
                                org.objectweb.asm.ClassWriter(0).also(node::accept).toByteArray()
                            }
                            else -> source.readBytes()
                        })
                        target.closeEntry()
                    }
                }
            }
        }.toByteArray()
        val replacementSource = PathPluginArchiveSource(transport("replacement.zip", changed), PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER))
        listOf("shared", "cold").forEach { domain ->
            val prior = (manager.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), version), prior.revision)
        }
        val inspected = arrayListOf<String>()
        PreparedPluginInstallation(listOf(manager.prepareInstallation(replacementSource))).use { proposed ->
            val checked = manager.checkInstallation(proposed, listOf(FeatureInstallationChoice(installation, null, false)),
                validateMaterials = { }, inspect = { input ->
                    val directory = Files.createTempDirectory(root, "inspect-")
                    val retention = PluginMaterialRetention(directory.toFile())
                    try {
                        val copies = arrayListOf<StandardBundleCopy>()
                        copyCapturedPreparationInputs(input, directory, copies::add)
                        openJvmCapturedModules(copies, JvmModuleClassLoaderFactory(retention)).use { modules ->
                            val plan = PluginRuntimeSet.prepareBindingPlan(input, modules)
                            inspected += input.features.single { it.installation == installation }.bundles.single { it.module.id == "main" }.sha256
                            assertTrue(plan.providers.any { it.publication.declarationId == "diagnose.entry" })
                            inspectInstallationEntries(plan, input.domain.record.selections)
                        }
                    } finally { retention.close() }
                })
            assertTrue(checked.materialFailures.isEmpty())
            assertEquals(setOf(installation), checked.choices.mapNotNull { it.replace }.toSet())
            assertEquals(2, inspected.toSet().size)
            val result = manager.commitInstallation(checked).single()
            assertTrue(result.completed, result.diagnostic)
            assertTrue(result.enabled)
            assertTrue(!result.inDefaultDomain)

        }
        assertEquals(installation, manager.managementSnapshot().standardPlugins.keys.single { it == installation })
        val stateAfter = manager.managementSnapshot().standardFeatureManagement as FeatureManagementDiagnostic.Valid
        assertTrue(stateAfter.state.unavailableEntries.any { it.raw.toString().contains("dev.old:old") })
        val retainedDefault = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored.record
        assertTrue(retainedDefault.unavailableEntries.any { it.section == "configurations" && it.raw.toString().contains("original") })
        val defaultStored = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored
        manager.putStandardDomain(defaultStored.record, defaultStored.revision)
        assertTrue(Files.readString(legacyDomain).contains("original"))
        // A was compiled against B1; the unchanged five-field dependency now resolves the installed B2.
        manager.putStandardDomain(StandardDomainRecord("dependency-new", ExecutionDomain.APP_UID, setOf(providerInstallation), independent), 0)
        val dependencyRuntime = manager.prepareJvmCaller("dependency-new", environment, compatibility).runtime
        @Suppress("UNCHECKED_CAST")
        fun dependencyValue(runtime: PluginRuntimeSet): String {
            val owner = create(runtime, independent)
            val callable = owner.javaClass.getMethod("captureOrdinary").invoke(owner) as () -> List<String>
            return callable()[3]
        }
        assertEquals("54321", dependencyValue(dependencyRuntime))
        assertEquals(ProcessHandle.current().pid().toString(), dependencyValue(shared))
        dependencyRuntime.close()

        manager.putStandardDomain(StandardDomainRecord("replacement", ExecutionDomain.APP_UID, setOf(installation), version), 0)
        val replacementRuntime = manager.prepareJvmCaller("replacement", environment, compatibility).runtime
        val replacementOwner = create(replacementRuntime, version)
        val replacementContext = replacementOwner.javaClass.getMethod("environmentContext").invoke(replacementOwner) as org.lsposed.lsprivilege.plugin.api.PluginContext
        assertEquals(context.plugin, replacementContext.plugin)
        assertEquals("replacement-material", readFixture(replacementContext))
        val io = object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest): org.lsposed.lsprivilege.plugin.api.ArtifactReader? = null
            override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget? = null
        }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val barrier = java.util.concurrent.CyclicBarrier(2)
            val oldData = pool.submit<PluginDataRuntime> { barrier.await(); cold.openDataRuntime(io) }
            val newData = pool.submit<PluginDataRuntime> { barrier.await(); replacementRuntime.openDataRuntime(io) }
            val oldRecord = runBlocking { oldData.get(30, java.util.concurrent.TimeUnit.SECONDS).artifacts.observe("diagnose.packaged").first()
                .single { it.availability == org.lsposed.lsprivilege.plugin.api.ArtifactAvailability.Available } }
            val newRecord = runBlocking { newData.get(30, java.util.concurrent.TimeUnit.SECONDS).artifacts.observe("diagnose.packaged").first()
                .single { it.availability == org.lsposed.lsprivilege.plugin.api.ArtifactAvailability.Available } }
            assertTrue(oldRecord.ref != newRecord.ref)
            assertTrue(oldRecord.ref.digest != newRecord.ref.digest)
        } finally { pool.shutdownNow() }
        replacementRuntime.close()
        shared.close()
        cold.close()
        visible.forEach { manager.requestFeatureUninstall(it) }
        // No PluginEnv getter from this captured loader ran before withdrawal.
        val lateContext = retained.javaClass.getMethod("environmentContext").invoke(retained) as org.lsposed.lsprivilege.plugin.api.PluginContext
        assertNotSame(context, lateContext)
        val module = retained.javaClass.getMethod("environmentModule").invoke(retained) as org.lsposed.lsprivilege.plugin.api.PluginModule
        assertEquals(installation.release, module.identity.plugin.release)
        assertEquals("main", module.identity.moduleId)
        assertEquals(mainModule.identity, module.identity)
        assertEquals("diagnose-context-services", readFixture(lateContext))
        val file = lateContext.files.open("diagnose.packaged-plan") as org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult.Found
        file.source.use { assertTrue(it.size > 0) }
    }

    @Test
    fun realBundledJvmFactoriesAndNativeSurviveManagementClose() {
        val root = Files.createTempDirectory("diagnose-desktop-")
        val manager = PluginManager(root.resolve("store"))
        val archive = root.resolve("provider.zip")
        requireNotNull(javaClass.getResourceAsStream("/desktop-distributions/diagnose-plan-provider-1.0.0-jvm.zip"))
            .use { Files.copy(it, archive) }
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val visible = installed.releases.mapTo(linkedSetOf()) { InstalledFeatureIdentity( it.identity) }
        visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
        val environment = PluginRuntimeEnvironment(MutableStateFlow("en"), { org.apache.logging.log4j.LogManager.getLogger(it) }, root.resolve("context"))
        val compatibility = HostCompatibility(PlatformModel.UNIVERSAL, ArchitectureModel.UNIVERSAL, null, 1, 0)
        fun prepare(id: String): PluginRuntimeSet.Companion.PreparedCaller {
            val release = installed.declarationCatalog.single { catalog -> catalog.modules.any { module ->
                (module.state as? DeclarationCatalogState.Available)?.declarations?.any { it.id == id } == true
            } }
            val module = release.modules.single { module -> (module.state as? DeclarationCatalogState.Available)?.declarations?.any { it.id == id } == true }
            val declaration = (module.state as DeclarationCatalogState.Available).declarations.single { it.id == id }
            val installation = visible.single { it.release == release.release }
            val entry = StandardPublicationRef(installation, module.moduleId, declaration.kind, declaration.id,
                requireNotNull(declaration.publication).publicationId)
            manager.putStandardDomain(StandardDomainRecord(id, ExecutionDomain.APP_UID, visible, entry), 0)
            return manager.prepareJvmCaller(id, environment, compatibility)
        }
        val custom = prepare("diagnose.custom-local")
        val caller = custom.create(custom.plan.caller.metadata.serviceType)
        assertEquals("${ProcessHandle.current().pid()}|1.0.0|${ProcessHandle.current().pid()}|desktop",
            caller.javaClass.getMethod("run", String::class.java).invoke(caller, " desktop "))
        val version = prepare("diagnose.version")
        val operation = version.create(version.plan.caller.metadata.serviceType)
        assertTrue(operation.javaClass !== version.plan.caller.metadata.serviceType)
        custom.runtime.close()
        version.runtime.close()
        visible.forEach { manager.requestFeatureUninstall(it) }
        val providerNative = caller.javaClass.classLoader.loadClass("org.lsposed.lsprivilege.firstparty.diagnose.planprovider.DiagnoseProviderNative")
        val providerObject = providerNative.getField("INSTANCE").get(null)
        assertEquals(1, providerNative.getMethod("next").invoke(providerObject))
        assertEquals(2, providerNative.getMethod("privateJnaRead").invoke(providerObject))
        // First native/resource use happens only after both management handles and installation disappear.
        assertEquals("one:1", operation.javaClass.getMethod("nativeSnapshot").invoke(operation))
        assertEquals("one:2", operation.javaClass.getMethod("jnaSnapshot").invoke(operation))
        assertEquals("${ProcessHandle.current().pid()}|1.0.0|${ProcessHandle.current().pid()}|late",
            caller.javaClass.getMethod("run", String::class.java).invoke(caller, "late"))

        val kernelArchive = root.resolve("kernel.zip")
        requireNotNull(javaClass.getResourceAsStream("/desktop-distributions/kernel-snitch-1.0.0-jvm.zip"))
            .use { Files.copy(it, kernelArchive) }
        val kernel = manager.installDistribution(PathPluginArchiveSource(kernelArchive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val identity = InstalledFeatureIdentity( kernel.releases.single().identity)
        manager.setFeatureGloballyEnabled(identity, true)
        val module = kernel.declarationCatalog.single().modules.single()
        val declaration = (module.state as DeclarationCatalogState.Available).declarations.single()
        val entry = StandardPublicationRef(identity, module.moduleId, declaration.kind, declaration.id,
            requireNotNull(declaration.publication).publicationId)
        manager.putStandardDomain(StandardDomainRecord("kernel", ExecutionDomain.APP_UID, setOf(identity), entry), 0)
        val prepared = manager.prepareJvmCaller("kernel", environment, compatibility)
        val functions = prepared.create(prepared.plan.caller.metadata.serviceType)
        if (System.getProperty("os.name") != "Linux") {
            val method = functions.javaClass.methods.single { it.name == "findMmStruct" }
            val requestType = method.parameterTypes.single().kotlin
            val constructor = requireNotNull(requestType.primaryConstructor)
            val configType = constructor.parameters.single { it.name == "config" }.type.classifier as kotlin.reflect.KClass<*>
            val configConstructor = requireNotNull(configType.primaryConstructor)
            val config = configConstructor.callBy(configConstructor.parameters.associateWith {
                when (it.type.classifier) { Int::class -> 0; ULong::class -> 0UL; Boolean::class -> false; else -> error("Unexpected config input") }
            })
            val values = mapOf("mmStructSlabSize" to 1UL, "config" to config, "deadlineMillis" to 1L, "runtimeIdentityLabel" to "desktop")
            val request = constructor.callBy(constructor.parameters.associateWith { values.getValue(requireNotNull(it.name)) })
            val result = requireNotNull(method.invoke(functions, request))
            assertEquals("Refused", result.javaClass.simpleName)
            assertEquals("kernel-snitch.platform.unsupported", result.javaClass.getMethod("getCode").invoke(result))
        }
        prepared.runtime.close()
    }
}
