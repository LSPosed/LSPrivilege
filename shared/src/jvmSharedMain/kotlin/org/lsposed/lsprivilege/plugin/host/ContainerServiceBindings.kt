package org.lsposed.lsprivilege.plugin.host

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

internal data class FrozenContextServicePaths(
    val settingsFile: String,
    val dataRoot: String,
    val cacheRoot: String,
    val temporaryRoot: String,
    val resourceRoot: String,
)

internal data class FrozenContextServiceIdentity(
    val contextId: Int,
    val exactKey: String,
    val paths: FrozenContextServicePaths,
)

class ContainerCapturedServiceOwner internal constructor(
    private var runtime: PluginRuntimeSet?,
    servicesById: Map<Int, Any>,
    bindings: Map<Int, ContainerGraphServiceBinding>,
    references: List<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>,
) : AutoCloseable {
    @Volatile private var retained = servicesById.toMap()
    private var authorities: Map<Int, FileResourceLibrary> = bindings.values.mapNotNull { binding ->
        val library = when (val value = retained[binding.id]) {
            is org.lsposed.lsprivilege.plugin.api.PluginContext -> value.resourceLibrary
            is org.lsposed.lsprivilege.plugin.api.ResourceLibrary -> value
            else -> null
        }
        library?.let { binding.contextId to resourceStorageAuthority(it) }
    }.toMap()
    private var revisions: Map<Int, Map<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>, ContainerResourceRevision>> =
        kotlinx.coroutines.runBlocking {
            val captured = authorities.mapValues { (_, authority) -> references.distinct().mapNotNull { ref ->
                authority.captureContainerReference(ref)?.let { ref to it }
            }.toMap() }
            captured
        }

    internal suspend fun storage(contextId: Int, operation: String, arguments: ContainerObjectGraph): ContainerObjectGraph {
        require(arguments.services.isEmpty() && arguments.types.all { it.source == "host" }) {
            "Resource storage requests may contain only storage facts"
        }
        val codec = ContainerGraphCodec(checkNotNull(runtime) { "Container service owner has ended" })
        val authority = authorities[contextId] ?: error("Captured Resource authority is missing or closed")
        @Suppress("UNCHECKED_CAST")
        val args = codec.decode(arguments) as List<Any?>
        val captures = revisions[contextId].orEmpty()
        val result = when {
            operation == "exact" -> captures.values.firstOrNull { it.record.id == args[0] &&
                it.record.revision == args[1] && it.record.typeId == args[2] }?.record
                ?: authority.storageRequest(operation, args)
            operation == "freeze" && args[0] in captures -> captures.getValue(args[0] as org.lsposed.lsprivilege.plugin.api.ResourceRef<*>).frozen
            operation == "documents" && args[0] in captures -> listOf(authority.projectContainerReference(
                captures.getValue(args[0] as org.lsposed.lsprivilege.plugin.api.ResourceRef<*>), args[2] as String, args[3] as String))
            else -> authority.storageRequest(operation, args)
        }
        return codec.encode(result)
    }

    override fun close() { retained = emptyMap(); authorities = emptyMap(); revisions = emptyMap(); runtime = null }
}

/** Weak, identity based lookup. Values contain paths and keys, never plugin objects. */
internal class ContainerServiceIdentityIndex {
    private data class Value(val contextId: Int, val kind: String, val argument: String?)
    private class Key(value: Any, queue: ReferenceQueue<Any>) : WeakReference<Any>(value, queue) {
        private val hash = System.identityHashCode(value)
        override fun hashCode() = hash
        override fun equals(other: Any?): Boolean =
            this === other || (other is Key && get() != null && get() === other.get())
    }

    private val queue = ReferenceQueue<Any>()
    private val values = HashMap<Key, Value>()
    private val contexts = HashMap<Int, FrozenContextServiceIdentity>()
    private var nextContextId = 1

    @Synchronized
    fun registerContext(exactKey: String, context: ScopedPluginContext): FrozenContextServiceIdentity {
        clean()
        val paths = context.containerServicePaths
        val identity = FrozenContextServiceIdentity(nextContextId++, exactKey,
            FrozenContextServicePaths(paths.settingsFile.toString(), paths.storage.dataRoot.toString(),
                paths.storage.cacheRoot.toString(), paths.storage.temporaryRoot.toString(), paths.resourceRoot.toString()))
        bindContext(identity, context)
        return identity
    }

    @Synchronized
    fun registerRestoredContext(identity: FrozenContextServiceIdentity, context: ScopedPluginContext) {
        clean()
        val existing = contexts[identity.contextId]
        require(existing == null || existing == identity) { "Container context id was rebound to different frozen data" }
        nextContextId = maxOf(nextContextId, identity.contextId + 1)
        bindContext(identity, context)
    }

    private fun bindContext(identity: FrozenContextServiceIdentity, context: ScopedPluginContext) {
        contexts[identity.contextId] = identity
        put(context, identity.contextId, "context", null)
        put(context.operations, identity.contextId, "operations", null)
        put(context.extensions, identity.contextId, "extensions", null)
        put(context.localization, identity.contextId, "localization", null)
        put(context.storage, identity.contextId, "storage", null)
        put(context.files, identity.contextId, "files", null)
        put(context.settings, identity.contextId, "settings", null)
        context.onContainerServicePublished = { kind, service, argument ->
            registerService(identity.contextId, kind, service, argument)
        }
    }

    @Synchronized
    fun registerService(contextId: Int, kind: String, service: Any, argument: String? = null) {
        clean()
        check(contextId in contexts) { "Container service context is not registered" }
        put(service, contextId, kind, argument)
    }

    @Synchronized
    fun lookup(service: Any): ContainerGraphServiceBinding? {
        clean()
        val entry = values.entries.firstOrNull { it.key.get() === service }?.value ?: return null
        val context = contexts[entry.contextId] ?: return null
        return ContainerGraphServiceBinding(0, context.contextId, context.exactKey, entry.kind, entry.argument,
            context.paths.settingsFile, context.paths.dataRoot, context.paths.cacheRoot, context.paths.temporaryRoot,
            context.paths.resourceRoot)
    }

    private fun put(value: Any, contextId: Int, kind: String, argument: String?) {
        values[Key(value, queue)] = Value(contextId, kind, argument)
    }

    private fun clean() {
        while (true) {
            @Suppress("UNCHECKED_CAST")
            val key = queue.poll() as? Key ?: break
            values.remove(key)
        }
    }
}
