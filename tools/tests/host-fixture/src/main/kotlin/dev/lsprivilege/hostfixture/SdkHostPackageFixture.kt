package dev.lsprivilege.hostfixture

import kotlinx.coroutines.flow.Flow
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.RunSessionStopHandler
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.resolve
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ProviderDefinition
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ResourceProvider
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ResourceProviderScope
import org.lsposed.lsprivilege.plugin.api.ResourceType
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import java.util.concurrent.CountDownLatch
import java.nio.file.Files
import kotlinx.serialization.Serializable
import kotlinx.coroutines.awaitCancellation
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey

private const val PLUGIN_ID = "dev.lsprivilege.hostfixture"

@Serializable
data class HostFixtureRequest(val value: String)

@Operation(id = "attack", displayNameKey = "fixture.attack")
interface HostFixtureOperations {
    @Operation(id = "run", displayNameKey = "fixture.run", domains = [ExecutionDomain.APP_UID])
    suspend fun run(request: HostFixtureRequest): String
}

/** Small Attack contribution used by the shared Host runtime fixture. */
class HostFixtureAttackDefinition(private val plugin: PluginContext) : AttackDefinition<HostFixtureRequest, String> {
    override val id = "fixture-attack"
    override val name: String
        @androidx.compose.runtime.Composable get() = "Host fixture"
    override val description: String
        @androidx.compose.runtime.Composable get() = "Existing Host runtime fixture."
    override val status = kotlinx.coroutines.flow.MutableStateFlow(org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus())
    override val executeParam get() = HostFixtureRequest("fixture-request")
    override suspend fun execute(param: HostFixtureRequest): String =
        plugin.operations.resolve<HostFixtureOperations>().run(param)
}

class HostFixtureSecondAttackDefinition(private val plugin: PluginContext) : AttackDefinition<HostFixtureRequest, String> {
    override val id = "fixture-attack-2"
    override val name: String
        @androidx.compose.runtime.Composable get() = "Second Host fixture"
    override val description: String
        @androidx.compose.runtime.Composable get() = "Existing alternate Host runtime fixture."
    override val status = kotlinx.coroutines.flow.MutableStateFlow(org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus())
    override val executeParam get() = HostFixtureRequest("fixture-request")
    override suspend fun execute(param: HostFixtureRequest): String =
        plugin.operations.resolve<HostFixtureOperations>().run(param)
}

private val PRIMARY_RESOURCE_CONTRACT = ResourceContractId("fixture.primary.v1")
private val UNUSED_RESOURCE_CONTRACT = ResourceContractId("fixture.unused.v1")
private val VERSIONED_RESOURCE_CONTRACT = ResourceContractId("fixture.versioned.v1")

class HostFixturePrimaryProviderDefinition(private val plugin: PluginContext) : ProviderDefinition<String> {
    init { constructionCount.incrementAndGet() }
    override val id = "primary-provider"
    override val resourceType = ResourceType.of<String>("fixture.primary", PRIMARY_RESOURCE_CONTRACT)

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
        @JvmField val blockNextPrepare = java.util.concurrent.atomic.AtomicBoolean(false)
        @JvmField val prepareEntered = CountDownLatch(1)
        @JvmField val failNextOpenWithContextClose = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

class HostFixtureUnusedProviderDefinition(private val plugin: PluginContext) : ProviderDefinition<String> {
    init { constructionCount.incrementAndGet() }
    override val id = "unused-provider"
    override val resourceType = ResourceType.of<String>("fixture.unused", UNUSED_RESOURCE_CONTRACT)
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
    override val resourceType = ResourceType.of<String>("fixture.versioned", VERSIONED_RESOURCE_CONTRACT)

    override fun open(context: PluginContext): ResourceProvider<String> {
        openCount.incrementAndGet()
        observedVersionCode.set(plugin.plugin.release.version.substringBefore('.').toLong())
        return object : ResourceProvider<String> {
            override suspend fun prepare(scope: ResourceProviderScope<String>) {
                prepareCount.incrementAndGet()
                scope.publish("provider-${plugin.plugin.release.version}")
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

    override suspend fun run(request: HostFixtureRequest): String {
        val mode = request.value.substringBefore(':')
        activeRunId = request.value.substringAfter(':', "unknown")
        if (mode == "cooperative-stop" || mode == "gated-stop-handler") {
            val gate = CountDownLatch(1)
            stopGate = gate
            logger.info("FIXTURE_RUN_WAITING $mode")
            gate.await()
        }
        logger.info("FIXTURE_RUN $mode")
        return "ran:$mode"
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
