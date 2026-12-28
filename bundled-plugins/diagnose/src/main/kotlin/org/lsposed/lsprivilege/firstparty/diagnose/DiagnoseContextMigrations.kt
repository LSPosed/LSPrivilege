package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.file.Files
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginDataMigration
import org.lsposed.lsprivilege.plugin.api.PluginMigrationContext
import org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
import org.lsposed.lsprivilege.plugin.api.ReadablePayload

@Operation(id = "diagnose.settings-migration", domains = [ExecutionDomain.APP_UID])
class DiagnoseSettingsMigration(private val context: PluginContext) : PluginSettingsMigration {
    private val markerKey = stringPreferencesKey("diagnose.domain.marker")

    override suspend fun migrate(current: Preferences): Preferences {
        val gate = context.storage.resolveData("settings-migration-gate")
        Files.write(gate, byteArrayOf(1))
        while (!Files.exists(gate.resolveSibling("settings-migration-release"))) delay(10)
        val storageMarker = Files.readAllBytes(context.storage.resolveData("domain-marker.txt")).decodeToString()
        val previous = current[markerKey] ?: error("Diagnose settings marker was absent from the captured input")
        check(previous == storageMarker) { "Diagnose settings and storage markers came from different Host domains" }
        return current.toMutablePreferences().also { it[markerKey] = "migrated:$storageMarker" }
    }
}

@Operation(id = "diagnose.storage-migration", domains = [ExecutionDomain.APP_UID])
class DiagnoseStorageMigration(private val context: PluginContext) : PluginDataMigration, AutoCloseable {
    companion object {
        @JvmField var beforeOutputRead: ((Int) -> Unit)? = null
    }

    fun gatePath(): String = context.storage.resolveData("storage-migration-gate").toString()

    override fun close() {
        Files.write(context.storage.resolveData("storage-migration-closed"), byteArrayOf(1),
            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
    }

    override suspend fun prepare(context: PluginMigrationContext): List<PluginMigrationOutput> {
        check(context.descriptor.toVersion != 2L) { "Diagnose intentional storage migration preparation failure" }
        if (context.descriptor.toVersion == 1L) {
            val gate = java.nio.file.Paths.get(gatePath())
            Files.write(gate, byteArrayOf(1))
            try {
                while (!Files.exists(gate.resolveSibling("storage-migration-release"))) delay(10)
            } finally {
                Files.write(gate.resolveSibling("storage-migration-finished"), byteArrayOf(1),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
        return context.inputs.mapIndexed { index, input ->
            val bytes = input.payload.open().use { reader ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = reader.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val result = if (input.id == "domain-marker.txt") "migrated:${bytes.decodeToString()}".encodeToByteArray() else bytes
            PluginMigrationOutput(input.id, input.mediaType, Payload(result, index))
        }
    }

    private class Payload(private val bytes: ByteArray, private val index: Int) : ReadablePayload {
        override fun open(): ArtifactReader = object : ArtifactReader {
            private var offset = 0
            private var entered = false
            override val size: Long = bytes.size.toLong()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                require(offset >= 0 && length >= 0 && offset + length <= buffer.size)
                if (!entered) {
                    entered = true
                    beforeOutputRead?.invoke(index)
                }
                if (this.offset == bytes.size) return -1
                val count = minOf(length, bytes.size - this.offset)
                bytes.copyInto(buffer, offset, this.offset, this.offset + count)
                this.offset += count
                return count
            }
            override fun close() = Unit
        }
    }
}

@Operation(id = "diagnose.empty-settings-migration", domains = [ExecutionDomain.APP_UID])
object DiagnoseEmptySettingsMigration : PluginSettingsMigration {
    override suspend fun migrate(current: Preferences): Preferences =
        androidx.datastore.preferences.core.emptyPreferences()
}
