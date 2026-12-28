package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginDataMigration
import org.lsposed.lsprivilege.plugin.api.PluginMigrationContext
import org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput

@Operation(id = "diagnose.migration", domains = [ExecutionDomain.APP_UID])
class DiagnoseMigration(private val pluginContext: org.lsposed.lsprivilege.plugin.api.PluginContext) : PluginDataMigration, AutoCloseable {
    init { instances.incrementAndGet() }

    override fun close() {
        closes.incrementAndGet()
        onClose?.invoke()
    }

    companion object {
        @JvmField var wrongContract = false
        @JvmField var onClose: (() -> Unit)? = null
        @JvmField val instances = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val prepares = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val payloadOpens = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val closes = java.util.concurrent.atomic.AtomicInteger()
    }

    fun gatePath(): String = pluginContext.storage.resolveData("migration-gate").toString()

    override suspend fun prepare(context: PluginMigrationContext): List<PluginMigrationOutput> {
        prepares.incrementAndGet()
        check(context.descriptor.toVersion != 2L) { "Diagnose intentional migration preparation failure" }
        if (context.descriptor.toVersion == 3L) {
            val gate = java.nio.file.Paths.get(gatePath())
            java.nio.file.Files.write(gate, byteArrayOf(1))
            while (!java.nio.file.Files.exists(gate.resolveSibling("migration-release"))) kotlinx.coroutines.delay(10)
        }
        return context.inputs.map { source ->
            val bytes = source.payload.open().use { reader ->
                val output = java.io.ByteArrayOutputStream()
                if (context.descriptor.sourceContract != context.descriptor.targetContract) output.write("legacy:".encodeToByteArray())
                val buffer = ByteArray(4096)
                while (true) {
                    val count = reader.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val payload = object : org.lsposed.lsprivilege.plugin.api.ReadablePayload {
                override fun open(): org.lsposed.lsprivilege.plugin.api.ArtifactReader {
                    payloadOpens.incrementAndGet()
                    return object : org.lsposed.lsprivilege.plugin.api.ArtifactReader {
                        private val input = bytes.inputStream()
                        override val size = bytes.size.toLong()
                        override fun read(buffer: ByteArray, offset: Int, length: Int) = input.read(buffer, offset, length)
                        override fun close() = input.close()
                    }
                }
            }
            PluginMigrationOutput(source.id, source.mediaType, payload,
                if (wrongContract) org.lsposed.lsprivilege.plugin.api.ResourceContractId("diagnose.invalid.migration")
                else context.descriptor.targetContract)
        }
    }
}
