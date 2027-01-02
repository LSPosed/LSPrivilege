package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScriptMaterial
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptExecutionPlan

internal class PreparedAttackScripts(
    override val payload: String,
    override val finish: String,
    override val plan: RootScriptExecutionPlan,
    override val materials: List<AttackScriptMaterial>,
    private val workerDirectory: Path? = null,
    private val sourceOwner: AutoCloseable? = null,
) : AttackScripts, AutoCloseable {
    override val directory: Path get() = checkNotNull(workerDirectory) { "Attack scripts are not bound to a Container worker" }
    override fun close() {
        val failures = arrayListOf<Throwable>()
        materials.asReversed().forEach { material ->
            runCatching { (material.source as ContainerFrozenPayload).close() }.onFailure(failures::add)
        }
        sourceOwner?.let { runCatching(it::close).onFailure(failures::add) }
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Attack script materials failed to close", failures)
    }
}

/** A sealed file uses the existing material retention and Container payload transfer. */
internal class CapturedAttackMaterial(private val path: Path, private val materialOwner: PluginMaterialRetention) : ContainerFrozenPayload {
    private var closed = false
    override val length = Files.size(path)
    override val digest = runSha256(path)
    @Synchronized override fun open(): ArtifactReader {
        check(!closed) { "Attack material is closed" }
        val input = Files.newInputStream(path)
        return object : ArtifactReader {
            override val size = length
            override fun read(buffer: ByteArray, offset: Int, length: Int) = try {
                input.read(buffer, offset, length)
            } finally { java.lang.ref.Reference.reachabilityFence(materialOwner) }
            override fun close() = input.close()
        }
    }
    @Synchronized override fun retainForContainer(): ContainerFrozenPayload {
        check(!closed) { "Attack material is closed" }
        return CapturedAttackMaterial(path, materialOwner)
    }
    @Synchronized override fun close() { closed = true }
}
