package org.lsposed.lsprivilege.plugin.host.distribution

import java.io.InputStream
import java.io.FilterInputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

internal object UrlConnectionPluginRepositoryTransport : PluginRepositoryTransport {
    override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse {
        if (request.cancellation.isCanceled()) throw InterruptedIOException("repository request was canceled")
        val uri = URI(request.url)
        require(uri.scheme == "http" || uri.scheme == "https") { "repository URL must use HTTP or HTTPS" }
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = request.connectTimeoutMillis
        connection.readTimeout = request.readTimeoutMillis
        connection.instanceFollowRedirects = true
        connection.useCaches = false
        val cancellationRegistration = request.cancellation.invokeOnCancel(connection::disconnect)
        try {
            connection.connect()
            if (request.cancellation.isCanceled()) throw InterruptedIOException("repository request was canceled")
            return UrlConnectionResponse(connection, request.cancellation, cancellationRegistration)
        } catch (error: Throwable) {
            cancellationRegistration.close()
            connection.disconnect()
            throw error
        }
    }

    private class UrlConnectionResponse(
        private val connection: HttpURLConnection,
        private val cancellation: PluginRepositoryCancellation,
        private val cancellationRegistration: AutoCloseable,
    ) : PluginRepositoryHttpResponse {
        private val closed = AtomicBoolean()
        override val statusCode: Int = connection.responseCode
        override val contentLength: Long? = connection.contentLengthLong.takeIf { it >= 0 }
        private var openedBody: InputStream? = null
        override val body: InputStream
            get() = openedBody ?: CancellableInputStream(connection.inputStream, cancellation::isCanceled)
                .also { openedBody = it }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                openedBody?.close()
            } finally {
                try {
                    cancellationRegistration.close()
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private class CancellableInputStream(
        source: InputStream,
        private val isCanceled: () -> Boolean,
    ) : FilterInputStream(source) {
        override fun read(): Int {
            requireActive()
            return super.read().also { requireActive() }
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            requireActive()
            return super.read(bytes, offset, length).also { requireActive() }
        }

        private fun requireActive() {
            if (isCanceled()) throw InterruptedIOException("repository request was canceled")
        }
    }
}
