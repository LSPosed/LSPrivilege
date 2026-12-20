package dev.lsprivilege.hostfixture

import kotlinx.coroutines.flow.Flow
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.RunSessionStopHandler
import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.ProviderDefinition
import org.lsposed.lsprivilege.plugin.api.ResourceProvider
import org.lsposed.lsprivilege.plugin.api.ResourceProviderScope
import org.lsposed.lsprivilege.plugin.api.ResourceType
import org.lsposed.lsprivilege.plugin.api.ResourceCodec
import org.lsposed.lsprivilege.plugin.ui.AttackUiProfile
import org.lsposed.lsprivilege.plugin.ui.AttackUiScope
import androidx.compose.runtime.Composable
import org.lsposed.lsprivilege.generated.LSPrivilegeGeneratedOperationRefs
import org.lsposed.lsprivilege.plugin.api.OperationOutcome.Completed
import java.util.concurrent.CountDownLatch
import java.nio.file.Files
import kotlinx.serialization.Serializable
import kotlinx.coroutines.awaitCancellation
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration

private const val PLUGIN_ID = "dev.lsprivilege.hostfixture"

@Serializable
data class HostFixtureRequest(val value: String)

class HostFixtureSettingsMigration : PluginSettingsMigration {
    override suspend fun migrate(current: Preferences): Preferences = current.toMutablePreferences().apply {
        this[stringPreferencesKey("fixture")] = "migrated:${current[stringPreferencesKey("fixture")]}"
    }
}

@Operation(id = "attack", displayNameKey = "fixture.attack")
interface HostFixtureOperations {
    @Operation(id = "run", displayNameKey = "fixture.run", domains = [ExecutionDomain.APP_UID])
    suspend fun run(request: HostFixtureRequest): OperationOutcome<String>
}

/** Small Attack contribution used by the shared Host runtime fixture. */
class HostFixtureAttackDefinition(private val plugin: PluginContext) : AttackDefinition<HostFixtureRequest, String> {
    override val id: String = "fixture-attack"
    override val operation: OperationRef<HostFixtureRequest, String> = hostFixtureRunOperation()
    override val providerPoints = listOf(
        providerPoint("dev.lsprivilege.hostfixture.provider.primary"),
        providerPoint("dev.lsprivilege.hostfixture.provider.unused"),
    )
    override fun open(context: PluginContext): AttackSession<HostFixtureRequest, String> {
        if (failNextOpenWithContextClose.compareAndSet(true, false)) {
            poisonContextClose(context, "attack-open")
            error("fixture Attack open failed")
        }
        return HostFixtureAttackSession()
    }

    companion object {
        @JvmField val failNextOpenWithContextClose = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

class HostFixtureSecondAttackDefinition(private val plugin: PluginContext) : AttackDefinition<HostFixtureRequest, String> {
    override val id: String = "fixture-attack-2"
    override val operation: OperationRef<HostFixtureRequest, String> = hostFixtureRunOperation()
    override val providerPoints = listOf(
        providerPoint("dev.lsprivilege.hostfixture.provider.primary"),
        providerPoint("dev.lsprivilege.hostfixture.provider.unused"),
    )
    override fun open(context: PluginContext): AttackSession<HostFixtureRequest, String> = HostFixtureAttackSession()
}

class HostFixtureAttackSession : AttackSession<HostFixtureRequest, String>, AutoCloseable {
    var received: OperationOutcome<String>? = null
        private set
    val selectedResources = mutableListOf<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>()
    override fun getQ(): HostFixtureRequest = HostFixtureRequest("fixture-request")
    override suspend fun execute(container: Container): OperationOutcome<String> =
        container.execute(hostFixtureRunOperation(), getQ())
    override fun onResourceSelected(ref: org.lsposed.lsprivilege.plugin.api.ResourceRef<*>) {
        selectedResources += ref
    }
    override fun onResult(outcome: OperationOutcome<String>) { received = outcome }

    override fun close() {
        closeCount.incrementAndGet()
        if (failClose.compareAndSet(true, false)) error("fixture AttackSession close failed")
    }

    companion object {
        @JvmField val failClose = java.util.concurrent.atomic.AtomicBoolean(false)
        @JvmField val closeCount = java.util.concurrent.atomic.AtomicInteger()
    }
}

@Suppress("UNCHECKED_CAST")
private fun providerPoint(id: String): ExtensionPointName<ProviderDefinition<*>> =
    ExtensionPointName(id, ProviderDefinition::class.java as Class<ProviderDefinition<*>>)

private object HostFixtureStringCodec : ResourceCodec<String> {
    override fun encode(value: String): ByteArray {
        if (HostFixturePrimaryProviderDefinition.blockNextEncode.compareAndSet(true, false)) {
            HostFixturePrimaryProviderDefinition.encodeEntered.countDown()
            HostFixturePrimaryProviderDefinition.releaseEncode.await()
        }
        return value.encodeToByteArray()
    }
    override fun decode(bytes: ByteArray): String = bytes.decodeToString()
}

class HostFixturePrimaryProviderDefinition(private val plugin: PluginContext) : ProviderDefinition<String> {
    init { constructionCount.incrementAndGet() }
    override val id = "primary-provider"
    override val resourceType = ResourceType("fixture.primary", HostFixtureStringCodec)

    override fun open(context: PluginContext): ResourceProvider<String> {
        openCount.incrementAndGet()
        if (failNextOpenWithContextClose.compareAndSet(true, false)) {
            poisonContextClose(context, "provider-open")
            error("fixture Provider open failed")
        }
        return object : ResourceProvider<String> {
            override suspend fun prepare(scope: ResourceProviderScope<String>) {
                prepareCount.incrementAndGet()
                if (blockNextPrepare.compareAndSet(true, false)) {
                    prepareEntered.countDown()
                    awaitCancellation()
                }
                scope.publish("primary-resource")
            }
        }
    }

    companion object {
        @JvmField val constructionCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val openCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val prepareCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val blockNextEncode = java.util.concurrent.atomic.AtomicBoolean(false)
        @JvmField val encodeEntered = CountDownLatch(1)
        @JvmField val releaseEncode = CountDownLatch(1)
        @JvmField val blockNextPrepare = java.util.concurrent.atomic.AtomicBoolean(false)
        @JvmField val prepareEntered = CountDownLatch(1)
        @JvmField val failNextOpenWithContextClose = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

class HostFixtureUnusedProviderDefinition(private val plugin: PluginContext) : ProviderDefinition<String> {
    init { constructionCount.incrementAndGet() }
    override val id = "unused-provider"
    override val resourceType = ResourceType("fixture.unused", HostFixtureStringCodec)
    override fun open(context: PluginContext): ResourceProvider<String> {
        openCount.incrementAndGet()
        return object : ResourceProvider<String> {
            override suspend fun prepare(scope: ResourceProviderScope<String>) {
                scope.publish("unused-resource")
            }
        }
    }

    companion object {
        @JvmField val constructionCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val openCount = java.util.concurrent.atomic.AtomicInteger()
    }
}

/** Versioned external Provider used to prove that activation selects an exact installation. */
class HostFixtureVersionedProviderDefinition(private val plugin: PluginContext) : ProviderDefinition<String> {
    init { constructionCount.incrementAndGet() }
    override val id = "versioned-provider"
    override val resourceType = ResourceType("fixture.versioned", object : ResourceCodec<String> {
        override fun encode(value: String): ByteArray = value.encodeToByteArray()
        override fun decode(bytes: ByteArray): String = bytes.decodeToString()
    })

    override fun open(context: PluginContext): ResourceProvider<String> {
        openCount.incrementAndGet()
        observedVersionCode.set(plugin.plugin.versionCode)
        return object : ResourceProvider<String> {
            override suspend fun prepare(scope: ResourceProviderScope<String>) {
                prepareCount.incrementAndGet()
                scope.publish("provider-${plugin.plugin.versionCode}")
            }
        }
    }

    companion object {
        @JvmField val constructionCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val openCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val prepareCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val observedVersionCode = java.util.concurrent.atomic.AtomicLong(-1)
    }
}

@Suppress("UNCHECKED_CAST")
private fun hostFixtureRunOperation(): OperationRef<HostFixtureRequest, String> =
    LSPrivilegeGeneratedOperationRefs.byContractId.getValue("attack").single() as OperationRef<HostFixtureRequest, String>

class HostFixtureAttackUiProfile(private val plugin: PluginContext) : AttackUiProfile<HostFixtureRequest, String> {
    init {
        if (failNextConstructionWithContextClose.compareAndSet(true, false)) {
            poisonContextClose(plugin, "extension-construct")
            error("fixture extension construction failed")
        }
    }
    override val attackId: String = "fixture-attack"
    @Composable override fun Preparation(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
    @Composable override fun Runtime(scope: AttackUiScope<HostFixtureRequest, String>) = Unit

    companion object {
        @JvmField val failNextConstructionWithContextClose = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

class HostFixtureAlternateAttackUiProfile(private val plugin: PluginContext) : AttackUiProfile<HostFixtureRequest, String> {
    override val attackId: String = "fixture-attack"
    @Composable override fun Preparation(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
    @Composable override fun Runtime(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
}

class HostFixtureWrongAttackUiProfile(private val plugin: PluginContext) : AttackUiProfile<HostFixtureRequest, String> {
    override val attackId: String = "another-attack"
    @Composable override fun Preparation(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
    @Composable override fun Runtime(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
}

class HostFixtureSecondAttackUiProfile(private val plugin: PluginContext) : AttackUiProfile<HostFixtureRequest, String> {
    override val attackId: String = "fixture-attack-2"
    @Composable override fun Preparation(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
    @Composable override fun Runtime(scope: AttackUiScope<HostFixtureRequest, String>) = Unit
}

@Contribution
class HostFixtureRunService(private val plugin: PluginContext) : HostFixtureOperations, RunSessionStopHandler, AutoCloseable {
    init {
        if (failNextConstructionWithContextClose.compareAndSet(true, false)) {
            poisonContextClose(plugin, "operation-construct")
            error("fixture Operation construction failed")
        }
    }
    private val logger = plugin.logger("$PLUGIN_ID.run")
    @Volatile private var stopGate: CountDownLatch? = null
    @Volatile private var activeRunId = "unknown"

    override suspend fun run(request: HostFixtureRequest): OperationOutcome<String> {
        val mode = request.value.substringBefore(':')
        activeRunId = request.value.substringAfter(':', "unknown")
        if (mode == "cooperative-stop" || mode == "gated-stop-handler") {
            val gate = CountDownLatch(1)
            stopGate = gate
            logger.info("FIXTURE_RUN_WAITING $mode")
            gate.await()
        }
        logger.info("FIXTURE_RUN $mode")
        return Completed("ran:$mode", ExternalEffectState.NONE)
    }

    override fun requestStop() {
        logger.info("STOP_HANDLER_ENTERED $activeRunId")
        stopGate?.countDown()
    }

    override fun close() {
        logger.info("FIXTURE_CLOSED")
    }

    companion object {
        @JvmField val failNextConstructionWithContextClose = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

private fun poisonContextClose(context: PluginContext, marker: String) {
    val temporaryParent = context.storage.temporaryRoot.parent
    val displaced = temporaryParent.resolveSibling("${temporaryParent.fileName}-$marker-displaced")
    Files.move(temporaryParent, displaced)
    Files.createSymbolicLink(temporaryParent, displaced)
}
