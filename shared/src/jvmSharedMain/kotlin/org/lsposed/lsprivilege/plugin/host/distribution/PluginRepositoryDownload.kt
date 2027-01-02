package org.lsposed.lsprivilege.plugin.host.distribution

import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID


internal class PluginRepositoryDownloadCoordinator(
    private val catalogs: PluginRepositoryCatalogCoordinator,
    private val maximumConcurrentDownloads: Int = 2,
) {
    private val lock = Any()
    private val jobs = linkedMapOf<String, MutableDownload>()
    private var activeCount = 0

    init {
        require(maximumConcurrentDownloads > 0) { "download concurrency must be positive" }
    }

    fun prepare(request: PluginRepositoryInstallRequest): PluginDownloadTicket {
        val catalog = catalogs.currentCatalog(request.repositoryId)
        if (catalog.generation != request.catalogGeneration) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.CANDIDATE_STALE,
                "repository candidate catalog generation is stale",
            )
        }
        val entry = catalog.entries.singleOrNull { it.identity == request.identity }
            ?: throw PluginRepositoryException(
                PluginRepositoryFailureCode.CANDIDATE_STALE,
                "exact repository candidate is no longer present",
            )
        if (request.archiveUrl !in entry.locations) throw PluginRepositoryException(
            PluginRepositoryFailureCode.CANDIDATE_STALE, "download location is not a member of the verified candidate")
        val ticket = PluginDownloadTicket(UUID.randomUUID().toString(), request.repositoryId, catalog.generation, entry,
            request.archiveUrl, request.replaceFrom)
        synchronized(lock) {
            if (jobs.values.any {
                it.ticket.repositoryId == request.repositoryId &&
                    it.ticket.entry.identity == request.identity &&
                    it.status in ACTIVE_STATUSES
            }) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.DOWNLOAD_OWNED,
                    "exact repository candidate already has an owner download",
                )
            }
            jobs[ticket.downloadId] = MutableDownload(ticket)
        }
        return ticket
    }

    fun releasePrepared(downloadId: String) = synchronized(lock) {
        val job = jobs[downloadId] ?: return@synchronized
        if (job.status == PluginDownloadStatus.PREPARED) jobs.remove(downloadId)
    }

    fun downloadAndInstall(
        ticket: PluginDownloadTicket,
        transport: PluginRepositoryTransport,
        installer: (
            source: PluginArchiveSource,
            maximumLength: Long,
            isCanceled: () -> Boolean,
            onProgress: (Long) -> Unit,
        ) -> InstalledPluginDistribution,
    ): InstalledPluginDistribution {
        val cancellation = start(ticket)
        try {
            val config = catalogs.currentConfig(ticket.repositoryId)
            val catalog = catalogs.currentCatalog(ticket.repositoryId)
            if (catalog.generation != ticket.catalogGeneration || ticket.entry !in catalog.entries) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.CANDIDATE_STALE,
                    "repository candidate is stale",
                )
            }
            val source = RepositoryArchiveSource(
                ticket = ticket,
                config = config,
                verifiedKeyId = catalog.verifiedKeyId,
                transport = transport,
                cancellation = cancellation,
            )
            val installed = installer(
                source,
                ticket.entry.archiveLength,
                cancellation::isCanceled,
                { bytes -> progress(ticket.downloadId, bytes) },
            )
            complete(ticket.downloadId)
            return installed
        } catch (error: Throwable) {
            val canceled = isCanceled(ticket.downloadId)
            finishFailed(ticket.downloadId, canceled, error.message ?: error::class.java.simpleName)
            if (canceled) {
                throw PluginRepositoryException(PluginRepositoryFailureCode.CANCELED, "plugin download was canceled", error)
            }
            if (error is PluginRepositoryException) throw error
            error.causeChain().filterIsInstance<PluginRepositoryException>().firstOrNull()?.let { throw it }
            if (error is PluginArchiveStagingException &&
                error.code in setOf(
                    PluginArchiveStagingFailureCode.LENGTH_LIMIT,
                    PluginArchiveStagingFailureCode.LENGTH_MISMATCH,
                    PluginArchiveStagingFailureCode.DIGEST_MISMATCH,
                )
            ) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.PACKAGE_DIGEST_MISMATCH,
                    "downloaded plugin archive differs from the verified catalog entry",
                    error,
                )
            }
            if (error is PluginArchiveStagingException &&
                error.code == PluginArchiveStagingFailureCode.SOURCE_READ
            ) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.TRANSPORT,
                    "plugin archive transport failed while reading the response body",
                    error,
                )
            }
            throw error
        } finally {
            synchronized(lock) {
                if (activeCount > 0 && jobs[ticket.downloadId]?.started == true) {
                    jobs[ticket.downloadId]?.started = false
                    activeCount--
                }
            }
        }
    }

    fun cancel(downloadId: String): Boolean {
        val cancellation = synchronized(lock) {
            val job = jobs[downloadId] ?: return false
            if (job.status !in ACTIVE_STATUSES) return false
            job.cancelRequested = true
            if (job.status == PluginDownloadStatus.PREPARED) {
                job.status = PluginDownloadStatus.CANCELED
            }
            job.cancellation
        }
        cancellation.cancel()
        return true
    }

    fun snapshots(): List<PluginDownloadSnapshot> = synchronized(lock) {
        jobs.values.map(MutableDownload::snapshot)
    }

    private fun start(ticket: PluginDownloadTicket): PluginRepositoryCancellation = synchronized(lock) {
        val job = jobs[ticket.downloadId]
            ?: throw PluginRepositoryException(PluginRepositoryFailureCode.CANDIDATE_STALE, "unknown plugin download")
        if (job.cancelRequested || job.status == PluginDownloadStatus.CANCELED) {
            throw PluginRepositoryException(PluginRepositoryFailureCode.CANCELED, "plugin download was canceled")
        }
        if (job.ticket != ticket || job.status != PluginDownloadStatus.PREPARED || job.started) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.CANDIDATE_STALE,
                "plugin download ticket is not available for execution",
            )
        }
        if (activeCount >= maximumConcurrentDownloads) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.DOWNLOAD_LIMIT,
                "plugin download concurrency limit is occupied",
            )
        }
        job.status = PluginDownloadStatus.DOWNLOADING
        job.started = true
        activeCount++
        job.cancellation
    }

    private fun progress(downloadId: String, bytes: Long) = synchronized(lock) {
        jobs[downloadId]?.bytesRead = bytes
    }

    private fun complete(downloadId: String) = synchronized(lock) {
        jobs[downloadId]?.apply {
            bytesRead = ticket.entry.archiveLength
            status = PluginDownloadStatus.COMPLETED
            diagnostic = null
        }
    }

    private fun fail(downloadId: String, diagnostic: String) = synchronized(lock) {
        jobs[downloadId]?.apply {
            status = PluginDownloadStatus.FAILED
            this.diagnostic = diagnostic
        }
    }

    private fun finishFailed(downloadId: String, canceled: Boolean, diagnostic: String) = synchronized(lock) {
        jobs[downloadId]?.apply {
            status = if (canceled) PluginDownloadStatus.CANCELED else PluginDownloadStatus.FAILED
            this.diagnostic = diagnostic
        }
    }

    private fun isCanceled(downloadId: String): Boolean = synchronized(lock) {
        jobs[downloadId]?.cancelRequested != false
    }

    private class MutableDownload(val ticket: PluginDownloadTicket) {
        var status = PluginDownloadStatus.PREPARED
        var bytesRead = 0L
        var diagnostic: String? = null
        var cancelRequested = false
        var started = false
        val cancellation = PluginRepositoryCancellation()

        fun snapshot() = PluginDownloadSnapshot(
            downloadId = ticket.downloadId,
            repositoryId = ticket.repositoryId,
            identity = ticket.entry.identity,
            status = status,
            bytesRead = bytesRead,
            totalBytes = ticket.entry.archiveLength,
            diagnostic = diagnostic,
            versionName = ticket.entry.presentation.versionName ?: ticket.entry.identity.release.versionCode.toString(),
            versionCode = ticket.entry.presentation.versionCode,
        )
    }

    private class RepositoryArchiveSource(
        private val ticket: PluginDownloadTicket,
        private val config: PluginRepositoryConfig,
        verifiedKeyId: String,
        private val transport: PluginRepositoryTransport,
        private val cancellation: PluginRepositoryCancellation,
    ) : PluginArchiveSource {
        override val fact = PluginArchiveSourceFact(
            kind = PluginArchiveSourceKind.REPOSITORY,
            repositoryId = ticket.repositoryId,
            catalogGeneration = ticket.catalogGeneration,
            verifiedKeyId = verifiedKeyId,
        )
        override val expectedLength: Long = ticket.entry.archiveLength
        override val expectedSha256: String = ticket.entry.archiveSha256

        override fun openStream(): InputStream {
            val response = try {
                transport.open(
                    PluginRepositoryHttpRequest(
                        url = ticket.archiveUrl,
                        connectTimeoutMillis = config.connectTimeoutMillis,
                        readTimeoutMillis = config.readTimeoutMillis,
                        cancellation = cancellation,
                    ),
                )
            } catch (error: Throwable) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.TRANSPORT,
                    "plugin archive transport failed",
                    error,
                )
            }
            try {
                if (response.statusCode !in 200..299) {
                    throw PluginRepositoryException(
                        PluginRepositoryFailureCode.HTTP_STATUS,
                        "plugin archive returned HTTP ${response.statusCode}",
                    )
                }
                response.contentLength?.let { length ->
                    if (length != expectedLength) {
                        throw PluginRepositoryException(
                            PluginRepositoryFailureCode.PACKAGE_DIGEST_MISMATCH,
                            "plugin archive content length differs from verified catalog",
                        )
                    }
                }
                return object : FilterInputStream(response.body) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            response.close()
                        }
                    }
                }
            } catch (error: Throwable) {
                response.close()
                throw error
            }
        }
    }

    private companion object {
        val ACTIVE_STATUSES = setOf(
            PluginDownloadStatus.PREPARED,
            PluginDownloadStatus.DOWNLOADING,
        )
    }
}

private fun Throwable.causeChain(): Sequence<Throwable> = generateSequence(cause) { it.cause }
