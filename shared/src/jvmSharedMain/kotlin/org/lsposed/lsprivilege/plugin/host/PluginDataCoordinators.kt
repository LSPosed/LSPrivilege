package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ResourceExportView
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportWriteResult
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportSink
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.Exporter

internal interface PluginDataOperationOwner {
    suspend fun <T> use(block: suspend () -> T): T
}

private object UnownedPluginDataOperation : PluginDataOperationOwner {
    override suspend fun <T> use(block: suspend () -> T): T = block()
}

internal class ResourceImportCoordinator(root: java.nio.file.Path) {
    private val fixedInputs = HostObjectStore(root.toAbsolutePath().normalize())

    init {
        val recovery = fixedInputs.recover(mapOf(RESOURCE_IMPORT_OWNER to emptySet()))
        check(recovery.failures.isEmpty()) {
            "resource import input recovery failed: ${recovery.failures.joinToString()}"
        }
    }

    suspend fun <T : Any> import(
        library: ResourceLibrary,
        type: ResourceType<T>,
        source: ArtifactReader,
        originalName: String?,
        mediaType: String,
        importer: ExactExtensionRef?,
        display: ResourceDisplayMetadata = ResourceDisplayMetadata(originalName),
        sourceContract: ResourceContractId = type.defaultContract,
        targetContract: ResourceContractId = type.defaultContract,
        converter: ResourceContractConverter? = null,
    ): ResourceMutationResult<T> {
        val importContext = currentCoroutineContext()
        val prepared = try {
            val writer = try {
                importContext.ensureActive()
                fixedInputs.begin(RESOURCE_IMPORT_OWNER, MAX_RESOURCE_IMPORT_BYTES)
            } catch (error: Throwable) {
                runCatching(source::close).onFailure(error::addSuppressed)
                throw error
            }
            writer.use { output ->
                source.use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        importContext.ensureActive()
                        val count = input.read(buffer, 0, buffer.size)
                        importContext.ensureActive()
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
                output.finish()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_IMPORT_SOURCE_FAILED")
        }
        return prepared.use {
            importContext.ensureActive()
            val bytes = fixedInputs.open(prepared.ref).use { it.readBytes() }
            val hostLibrary = library as? HostManagedResourceLibrary
                ?: return ResourceMutationResult.ValidationFailed("RESOURCE_LIBRARY_NOT_HOST_OWNED")
            importContext.ensureActive()
            hostLibrary.importEncodedFromHost(
                type,
                HostResourceEncodedImportRequest(
                    bytes,
                    sourceContract,
                    targetContract,
                    converter,
                    ResourceOrigin.ExternalImport(originalName, mediaType, prepared.ref.sha256, importer),
                    display,
                ),
            )
        }
    }

    private companion object {
        const val RESOURCE_IMPORT_OWNER = "resource-import"
        const val MAX_RESOURCE_IMPORT_BYTES = 64L * 1024L * 1024L
    }
}

sealed interface ArtifactImportResult {
    data class Committed(val ref: ArtifactRef) : ArtifactImportResult
    data object Cancelled : ArtifactImportResult
    data class Failed(val code: String) : ArtifactImportResult
}

class ArtifactImportCoordinator internal constructor(
    private val io: PluginDataIo,
    private val operations: PluginDataOperationOwner,
    private val isAdmittedImporter: (ExactExtensionRef) -> Boolean,
    private val store: (PluginDataImportRequest) -> ArtifactStore,
) {
    suspend fun import(
        request: PluginDataImportRequest,
        displayName: String,
        mediaType: String,
    ): ArtifactImportResult = operations.use {
        if (request.importer != null && !isAdmittedImporter(request.importer)) {
            return@use ArtifactImportResult.Failed("ARTIFACT_IMPORTER_NOT_ADMITTED")
        }
        val reader = try {
            io.openImport(request)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ArtifactImportResult.Failed("ARTIFACT_IMPORT_SOURCE_OPEN_FAILED")
        } ?: return@use ArtifactImportResult.Cancelled
        val opened = AtomicBoolean()
        val payload = object : ReadablePayload {
            override fun open(): ArtifactReader {
                check(opened.compareAndSet(false, true)) { "fixed import payload can only be opened once" }
                return reader
            }
        }
        val result = try {
            when (val result = store(request).ingest(request.kind, displayName, mediaType, payload)) {
                is ArtifactIngestResult.Committed -> ArtifactImportResult.Committed(result.ref)
                is ArtifactIngestResult.Failed -> ArtifactImportResult.Failed(result.code)
            }
        } catch (error: CancellationException) {
            if (!opened.get()) runCatching { reader.close() }.onFailure(error::addSuppressed)
            throw error
        } catch (error: Throwable) {
            ArtifactImportResult.Failed("ARTIFACT_IMPORT_FAILED")
        }
        if (!opened.get() && runCatching { reader.close() }.isFailure) {
            return@use ArtifactImportResult.Failed("ARTIFACT_IMPORT_SOURCE_CLOSE_FAILED")
        }
        result
    }
}

enum class ExportStatus { COMPLETED, CANCELLED, FAILED }

data class ExportFact(
    val sourceIdentity: String,
    val exporterIdentity: ExactExtensionRef?,
    val destinationFact: String?,
    val status: ExportStatus,
    val bytesWritten: Long,
    val partial: Boolean,
    val failureCode: String?,
)

internal interface HostResourceExportSnapshots {
    suspend fun freezeForExport(
        ref: ResourceRef<*>,
        suggestedName: String,
        view: ResourceExportView = ResourceExportView.CURRENT_CONTENT,
    ): FrozenExportSource.Resource
}

class ExportCoordinator internal constructor(
    private val artifacts: ArtifactStore,
    private val io: PluginDataIo,
    private val resolveExporter: (ExactExtensionRef) -> Exporter,
    private val operations: PluginDataOperationOwner = UnownedPluginDataOperation,
) {
    suspend fun exportArtifact(
        ref: ArtifactRef,
        exporter: ExactExtensionRef? = null,
        suggestedName: String = ref.id,
    ): ExportFact = operations.use {
        val exporterIdentity = exporter
        val instance = try { exporter?.let(resolveExporter) } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ExportFact(
                "artifact:${ref.id}:${ref.digest}", null, null,
                ExportStatus.FAILED, 0, false, "EXPORTER_NOT_ADMITTED",
            )
        }
        val snapshot = try {
            artifacts.snapshot(ref)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ExportFact(
                "artifact:${ref.id}:${ref.digest}", exporterIdentity, null,
                ExportStatus.FAILED, 0, false, "EXPORT_SOURCE_OPEN_FAILED",
            )
        }
        val source = FrozenArtifactExportSource(snapshot, suggestedName)
        exportAndClose(source, instance, exporterIdentity)
    }

    suspend fun exportResource(
        library: ResourceLibrary,
        ref: ResourceRef<*>,
        exporter: ExactExtensionRef? = null,
        suggestedName: String = ref.id,
        view: ResourceExportView = ResourceExportView.CURRENT_CONTENT,
    ): ExportFact = operations.use {
        val exporterIdentity = exporter
        val instance = try { exporter?.let(resolveExporter) } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ExportFact(
                "resource:${ref.id}:${ref.revision}", null, null,
                ExportStatus.FAILED, 0, false, "EXPORTER_NOT_ADMITTED",
            )
        }
        val snapshots = library as? HostResourceExportSnapshots ?: return@use ExportFact(
            "resource:${ref.id}:${ref.revision}", exporterIdentity, null,
            ExportStatus.FAILED, 0, false, "EXPORT_SOURCE_NOT_HOST_OWNED",
        )
        val source = try {
            snapshots.freezeForExport(ref, suggestedName, view)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ExportFact(
                "resource:${ref.id}:${ref.revision}", exporterIdentity, null,
                ExportStatus.FAILED, 0, false, "EXPORT_SOURCE_OPEN_FAILED",
            )
        }
        exportAndClose(source, instance, exporterIdentity)
    }

    /** A run result is exported through the ArtifactStore ref that froze its immutable payload. */
    suspend fun exportRunResult(
        runId: String,
        descriptor: String,
        payloadRef: ArtifactRef,
        exporter: ExactExtensionRef? = null,
        suggestedName: String = payloadRef.id,
    ): ExportFact = operations.use {
        require(runId.isNotBlank() && descriptor.isNotBlank()) { "run result identity must not be blank" }
        val exporterIdentity = exporter
        val instance = try { exporter?.let(resolveExporter) } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ExportFact(
                "run:$runId:$descriptor", null, null,
                ExportStatus.FAILED, 0, false, "EXPORTER_NOT_ADMITTED",
            )
        }
        val snapshot = try {
            artifacts.snapshot(payloadRef)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@use ExportFact(
                "run:$runId:$descriptor", exporterIdentity, null,
                ExportStatus.FAILED, 0, false, "EXPORT_SOURCE_OPEN_FAILED",
            )
        }
        exportAndClose(
            FrozenRunResultExportSource(snapshot, runId, descriptor, suggestedName),
            instance,
            exporterIdentity,
        )
    }

    private suspend fun exportAndClose(
        source: FrozenExportSource,
        exporter: Exporter?,
        exporterIdentity: ExactExtensionRef?,
    ): ExportFact {
        val fact = try {
            exportFrozen(source, exporter, exporterIdentity)
        } catch (error: CancellationException) {
            runCatching { source.close() }.onFailure(error::addSuppressed)
            throw error
        } catch (error: Throwable) {
            ExportFact(
                sourceIdentity(source), exporterIdentity, null,
                ExportStatus.FAILED, 0, false, "EXPORT_INFRASTRUCTURE_FAILED",
            )
        }
        return try {
            source.close()
            fact
        } catch (error: Throwable) {
            fact.withCleanupFailure("EXPORT_SOURCE_CLOSE_FAILED")
        }
    }

    private suspend fun exportFrozen(
        source: FrozenExportSource,
        exporter: Exporter?,
        exporterIdentity: ExactExtensionRef?,
    ): ExportFact {
        val request = PluginDataExportRequest(source.suggestedName, source.mediaType, exporterIdentity)
        val target = try {
            io.openExport(request)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return ExportFact(
                sourceIdentity(source), exporterIdentity, null,
                ExportStatus.FAILED, 0, false, "EXPORT_DESTINATION_OPEN_FAILED",
            )
        } ?: return ExportFact(
            sourceIdentity(source), exporterIdentity, null, ExportStatus.CANCELLED, 0, false, null,
        )
        val sink = CountingExportSink(target.destinationFact, target.writer)
        val fact = try {
            val result = if (exporter == null) copy(source, sink) else exporter.export(source, sink)
            when (result) {
                is ExportWriteResult.Completed -> {
                    val finished = sink.finishedLength
                    if (finished == null) {
                        ExportFact(
                            sourceIdentity(source), exporterIdentity, sink.destinationFact,
                            ExportStatus.FAILED, sink.bytesWritten, sink.mayHavePartial,
                            "EXPORT_SINK_NOT_FINISHED",
                        )
                    } else if (result.bytesWritten != finished || finished != sink.bytesWritten) {
                        ExportFact(
                            sourceIdentity(source), exporterIdentity, sink.destinationFact,
                            ExportStatus.FAILED, sink.bytesWritten, sink.mayHavePartial,
                            "EXPORT_LENGTH_MISMATCH",
                        )
                    } else {
                        ExportFact(
                            sourceIdentity(source), exporterIdentity, sink.destinationFact,
                            ExportStatus.COMPLETED, finished, false, null,
                        )
                    }
                }
                is ExportWriteResult.Failed -> ExportFact(
                    sourceIdentity(source), exporterIdentity, sink.destinationFact,
                    ExportStatus.FAILED, sink.bytesWritten, result.partial || sink.mayHavePartial, result.code,
                )
            }
        } catch (error: CancellationException) {
            runCatching { sink.close() }.onFailure(error::addSuppressed)
            throw error
        } catch (error: Throwable) {
            ExportFact(
                sourceIdentity(source), exporterIdentity, sink.destinationFact,
                ExportStatus.FAILED, sink.bytesWritten, sink.mayHavePartial,
                "EXPORT_INFRASTRUCTURE_FAILED",
            )
        }
        return try {
            sink.close()
            fact
        } catch (error: Throwable) {
            fact.withCleanupFailure("EXPORT_SINK_CLOSE_FAILED")
        }
    }

    private suspend fun copy(source: FrozenExportSource, sink: CountingExportSink): ExportWriteResult {
        val exportContext = currentCoroutineContext()
        exportContext.ensureActive()
        val output = sink.writer()
        source.payload.open().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                exportContext.ensureActive()
                val count = input.read(buffer, 0, buffer.size)
                exportContext.ensureActive()
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
        exportContext.ensureActive()
        val finished = output.finish()
        return ExportWriteResult.Completed(finished)
    }

    private fun sourceIdentity(source: FrozenExportSource): String = when (source) {
        is FrozenExportSource.Artifact -> "artifact:${source.ref.id}:${source.ref.digest}"
        is FrozenExportSource.Resource ->
            "resource:${source.ref.id}:${source.ref.revision}:${source.view}:${source.contract}:${source.digest}"
        is FrozenExportSource.RunResult -> "run:${source.runId}:${source.descriptor}"
    }
}

private fun ExportFact.withCleanupFailure(code: String): ExportFact = copy(
    status = ExportStatus.FAILED,
    partial = partial || bytesWritten > 0 || status == ExportStatus.COMPLETED,
    failureCode = failureCode ?: code,
)

internal class FrozenArtifactExportSource(
    private val snapshot: ArtifactSnapshot,
    override val suggestedName: String,
) : FrozenExportSource.Artifact {
    override val ref: ArtifactRef = snapshot.ref
    override val mediaType: String = snapshot.mediaType
    override val payload: ReadablePayload = snapshot.source
    override fun close() = snapshot.close()
}

internal class FrozenRunResultExportSource(
    private val snapshot: ArtifactSnapshot,
    override val runId: String,
    override val descriptor: String,
    override val suggestedName: String,
) : FrozenExportSource.RunResult {
    override val mediaType: String = snapshot.mediaType
    override val payload: ReadablePayload = snapshot.source
    override fun close() = snapshot.close()
}

private class CountingExportSink(
    override val destinationFact: String,
    private val delegate: ArtifactWriter,
) : ExportSink {
    var bytesWritten: Long = 0
        private set
    var mayHavePartial: Boolean = false
        private set
    var finishedLength: Long? = null
        private set
    private var opened = false
    private var closed = false
    private val writer = object : ArtifactWriter {
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            check(!closed) { "export sink is closed" }
            if (length > 0) mayHavePartial = true
            delegate.write(buffer, offset, length)
            bytesWritten += length
        }

        override fun finish(): Long {
            check(!closed && finishedLength == null) { "export sink is closed or already finished" }
            return delegate.finish().also { finishedLength = it }
        }

        override fun close() = this@CountingExportSink.close()
    }

    override fun writer(): ArtifactWriter {
        check(!opened && !closed) { "export sink writer is already opened or closed" }
        opened = true
        return writer
    }

    override fun close() {
        if (closed) return
        closed = true
        delegate.close()
    }
}
