package org.lsposed.lsprivilege.plugin.host.osgi

import java.io.FilterInputStream
import java.io.InputStream
import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.nio.file.Path

/** Shared reachability, not a business instance cache. Cleanup records never point back here. */
internal class AndroidMaterialLifetime internal constructor() {
    fun retain(url: URL): URL = URL(null, url.toExternalForm(), MaterialURLHandler(url, this))
}

private class MaterialURLHandler(private val original: URL, private val owner: AndroidMaterialLifetime) : URLStreamHandler() {
    override fun openConnection(actual: URL): URLConnection {
        // The original handler parses the actual URL, including relatives resolved against this wrapper.
        val delegate = URL(original, actual.toExternalForm()).openConnection()
        return MaterialURLConnection(actual, delegate, owner)
    }
}
private class MaterialURLConnection(url: URL, private val delegate: URLConnection, private val owner: AndroidMaterialLifetime) : URLConnection(url) {
    override fun connect() { delegate.connect(); connected = true; java.lang.ref.Reference.reachabilityFence(owner) }
    override fun getInputStream(): InputStream = MaterialInputStream(delegate.getInputStream(), owner)
    override fun getOutputStream(): java.io.OutputStream = MaterialOutputStream(delegate.getOutputStream(), owner)
    override fun getContentLength(): Int = delegate.contentLength
    override fun getContentLengthLong(): Long = delegate.contentLengthLong
    override fun getContentType(): String? = delegate.contentType
    override fun getContentEncoding(): String? = delegate.contentEncoding
    override fun getDate(): Long = delegate.date
    override fun getExpiration(): Long = delegate.expiration
    override fun getLastModified(): Long = delegate.lastModified
    override fun getHeaderField(name: String?): String? = delegate.getHeaderField(name)
    override fun getHeaderField(index: Int): String? = delegate.getHeaderField(index)
    override fun getHeaderFieldKey(index: Int): String? = delegate.getHeaderFieldKey(index)
    override fun getHeaderFields(): Map<String?, List<String>> = delegate.headerFields
    override fun getHeaderFieldInt(name: String?, default: Int): Int = delegate.getHeaderFieldInt(name, default)
    override fun getHeaderFieldLong(name: String?, default: Long): Long = delegate.getHeaderFieldLong(name, default)
    override fun getHeaderFieldDate(name: String?, default: Long): Long = delegate.getHeaderFieldDate(name, default)
    override fun getPermission(): java.security.Permission = delegate.permission
    override fun setConnectTimeout(timeout: Int) { delegate.connectTimeout = timeout }
    override fun getConnectTimeout(): Int = delegate.connectTimeout
    override fun setReadTimeout(timeout: Int) { delegate.readTimeout = timeout }
    override fun getReadTimeout(): Int = delegate.readTimeout
    override fun setDoInput(value: Boolean) { delegate.doInput = value }
    override fun getDoInput(): Boolean = delegate.doInput
    override fun setDoOutput(value: Boolean) { delegate.doOutput = value }
    override fun getDoOutput(): Boolean = delegate.doOutput
    override fun setAllowUserInteraction(value: Boolean) { delegate.allowUserInteraction = value }
    override fun getAllowUserInteraction(): Boolean = delegate.allowUserInteraction
    override fun setUseCaches(value: Boolean) { delegate.useCaches = value }
    override fun getUseCaches(): Boolean = delegate.useCaches
    override fun setDefaultUseCaches(value: Boolean) { delegate.defaultUseCaches = value }
    override fun getDefaultUseCaches(): Boolean = delegate.defaultUseCaches
    override fun setIfModifiedSince(value: Long) { delegate.ifModifiedSince = value }
    override fun getIfModifiedSince(): Long = delegate.ifModifiedSince
    override fun setRequestProperty(key: String, value: String) = delegate.setRequestProperty(key, value)
    override fun addRequestProperty(key: String, value: String) = delegate.addRequestProperty(key, value)
    override fun getRequestProperty(key: String): String? = delegate.getRequestProperty(key)
    override fun getRequestProperties(): Map<String, List<String>> = delegate.requestProperties
}
/** Standalone class: no synthetic back-reference to a URL handler or connection. */
private class MaterialInputStream(input: InputStream, owner: AndroidMaterialLifetime) : FilterInputStream(input) {
    @Volatile private var retained: AndroidMaterialLifetime? = owner
    private inline fun <T> access(block: () -> T): T {
        val owner = retained
        return try { block() } finally { java.lang.ref.Reference.reachabilityFence(owner) }
    }
    override fun read(): Int = access { super.read() }
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = access { super.read(bytes, offset, length) }
    override fun skip(count: Long): Long = access { super.skip(count) }
    override fun available(): Int = access { super.available() }
    override fun mark(limit: Int) = access { super.mark(limit) }
    override fun reset() = access { super.reset() }
    override fun close() {
        val owner = retained ?: return
        super.close() // Failure keeps ownership and allows retry.
        retained = null
        java.lang.ref.Reference.reachabilityFence(owner)
    }
}
private class MaterialOutputStream(output: java.io.OutputStream, owner: AndroidMaterialLifetime) : java.io.FilterOutputStream(output) {
    @Volatile private var retained: AndroidMaterialLifetime? = owner
    private inline fun <T> access(block: () -> T): T {
        val owner = retained
        return try { block() } finally { java.lang.ref.Reference.reachabilityFence(owner) }
    }
    override fun write(value: Int) = access { out.write(value) }
    override fun write(bytes: ByteArray, offset: Int, length: Int) = access { out.write(bytes, offset, length) }
    override fun flush() = access { out.flush() }
    override fun close() {
        val owner = retained ?: return
        super.close()
        retained = null
        java.lang.ref.Reference.reachabilityFence(owner)
    }
}

/** Only owned paths/progress. It cannot keep a token, loader, Context, callback, or business exception alive. */
internal class AndroidMaterialCleanup(root: Path, childRoots: List<Path>) {
    private val remaining = (childRoots.asReversed().flatMap { child -> listOf(child.resolve("derived"), child.resolve("source"), child) } +
        listOf(root.resolve("archives"), root.resolve("platform.zip"), root)).toMutableList()
    @Synchronized fun pendingPaths(): List<Path> = remaining.toList()
    @Synchronized fun reclaim() {
        while (remaining.isNotEmpty()) {
            deleteMaterializedDirectory(remaining.first().toFile())
            remaining.removeAt(0) // Failure leaves the failed stage and all subsequent inputs for retry.
        }
    }
}

/** API 31 uses ReferenceQueue, not Cleaner. Records never retain the referent through their cleanup state. */
internal object AndroidMaterialReclaimer {
    private val queue = ReferenceQueue<AndroidMaterialLifetime>()
    private val records = linkedSetOf<Record>()
    internal class Record(owner: AndroidMaterialLifetime, val files: AndroidMaterialCleanup) : PhantomReference<AndroidMaterialLifetime>(owner, queue) {
        @Volatile var transferred = false
        @Volatile var unreachable = false
        var lastFailure: String? = null
    }
    init {
        Thread({
            while (true) {
                val next = queue.remove(1_000) as? Record
                synchronized(records) {
                    next?.unreachable = true
                    val iterator = records.iterator()
                    while (iterator.hasNext()) {
                        val record = iterator.next()
                        if (record.transferred && record.unreachable) try {
                            record.files.reclaim()
                            record.clear()
                            iterator.remove()
                        } catch (error: Exception) { record.lastFailure = error.toString() }
                    }
                }
            }
        }, "plugin-material-reclaimer").apply {
            isDaemon = true
            contextClassLoader = AndroidMaterialReclaimer::class.java.classLoader
            start()
        }
    }
    fun register(owner: AndroidMaterialLifetime, files: AndroidMaterialCleanup): Record = Record(owner, files).also { synchronized(records) { records += it } }
    fun discard(record: Record) { synchronized(records) { records.remove(record); record.clear() } }
    fun cleanupFailures(): List<Pair<List<Path>, String>> = synchronized(records) {
        records.mapNotNull { record -> record.lastFailure?.let { record.files.pendingPaths() to it } }
    }
}
