package org.lsposed.lsprivilege.plugin.host

import kotlinx.coroutines.flow.MutableStateFlow
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.distribution.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.reflect.full.primaryConstructor

class DiagnoseDesktopRuntimeTest {
    @Test
    fun realBundledJvmFactoriesAndNativeSurviveManagementClose() {
        val root = Files.createTempDirectory("diagnose-desktop-")
        val manager = PluginManager(root.resolve("store"))
        val archive = root.resolve("provider.zip")
        requireNotNull(javaClass.getResourceAsStream("/desktop-distributions/diagnose-plan-provider-1.0.0-jvm.zip"))
            .use { Files.copy(it, archive) }
        val installed = manager.installDistribution(PathPluginArchiveSource(archive, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val visible = installed.releases.mapTo(linkedSetOf()) { InstalledFeatureIdentity(installed.archiveSha256, it.identity) }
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
            val entry = StandardPublicationRef(installation, module.moduleId, module.bundle.sha256, declaration.kind, declaration.id,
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
        val identity = InstalledFeatureIdentity(kernel.archiveSha256, kernel.releases.single().identity)
        manager.setFeatureGloballyEnabled(identity, true)
        val module = kernel.declarationCatalog.single().modules.single()
        val declaration = (module.state as DeclarationCatalogState.Available).declarations.single()
        val entry = StandardPublicationRef(identity, module.moduleId, module.bundle.sha256, declaration.kind, declaration.id,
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
