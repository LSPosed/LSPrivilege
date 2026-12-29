package org.lsposed.lsprivilege.plugin.host

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.apache.logging.log4j.ThreadContext
import org.apache.logging.log4j.message.MessageFactory
import org.apache.logging.log4j.message.ParameterizedMessageFactory
import org.apache.logging.log4j.spi.ExtendedLogger
import org.apache.logging.log4j.spi.ExtendedLoggerWrapper

internal data class PluginLogIdentity(
    val module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
    val domainId: String,
    val runId: String? = null,
    val runGeneration: Long? = null,
) {
    init {
        require(domainId.isNotBlank())
        require((runId == null) == (runGeneration == null))
        require(runId == null || runId.isNotBlank())
        require(runGeneration == null || runGeneration >= 0)
    }
    fun reservedContext(): Map<String, String> = buildMap {
        put("lsprivilege.plugin.release", "${module.plugin.release.groupId}:${module.plugin.release.artifactId}:${module.plugin.release.variant}:${module.plugin.release.version}")
        put("lsprivilege.plugin.archiveSha256", module.plugin.archiveSha256)
        put("lsprivilege.module.id", module.moduleId)
        put("lsprivilege.module.contentSha256", module.contentSha256)
        put(DOMAIN_ID, domainId)
        if (runId != null) {
            put(RUN_ID, runId)
            put(RUN_GENERATION, requireNotNull(runGeneration).toString())
        }
    }
    companion object {
        const val DOMAIN_ID = "lsprivilege.domain.id"
        const val RUN_ID = "lsprivilege.run.id"
        const val RUN_GENERATION = "lsprivilege.run.generation"
    }
}

/** Owns contextual Logger wrappers for one UI or RUN_SESSION scope. */
internal class HostLoggerScope(
    private val runIdentity: Pair<String, Long>? = null,
    private val closeWithOwner: Boolean = true,
) : AutoCloseable {
    private val accepting = AtomicBoolean(true)
    private val loggers = ConcurrentHashMap<List<Any>, org.apache.logging.log4j.Logger>()

    fun logger(
        module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        domainId: String,
        name: String,
        delegate: org.apache.logging.log4j.Logger,
    ): org.apache.logging.log4j.Logger {
        check(accepting.get()) { "plugin logger scope is closed" }
        val identity = PluginLogIdentity(module, domainId, runIdentity?.first, runIdentity?.second)
        return loggers.computeIfAbsent(listOf(module, domainId, name)) {
            ContextualLogger(delegate, identity, accepting)
        }
    }

    override fun close() {
        if (closeWithOwner) accepting.set(false)
        loggers.clear()
    }
}

private class ContextualLogger(
    delegate: org.apache.logging.log4j.Logger,
    private val identity: PluginLogIdentity,
    private val accepting: AtomicBoolean,
) : ExtendedLoggerWrapper(
    delegate as? ExtendedLogger ?: error("Host loggerProvider must return an ExtendedLogger"),
    delegate.name,
    ParameterizedMessageFactory.INSTANCE as MessageFactory,
) {
    private fun requireAccepting() {
        check(accepting.get()) { "plugin logger scope is closed" }
    }

    override fun isEnabled(
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: org.apache.logging.log4j.message.Message?,
        throwable: Throwable?,
    ): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, throwable)
    }

    override fun isEnabled(
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: CharSequence?,
        throwable: Throwable?,
    ): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, throwable)
    }

    override fun isEnabled(
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: Any?,
        throwable: Throwable?,
    ): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, throwable)
    }

    override fun isEnabled(
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: String?,
    ): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message)
    }

    override fun isEnabled(
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: String?,
        vararg parameters: Any?,
    ): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, *parameters)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?, p4: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3, p4)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?, p4: Any?, p5: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3, p4, p5)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?, p4: Any?, p5: Any?, p6: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3, p4, p5, p6)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?, p4: Any?, p5: Any?, p6: Any?, p7: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3, p4, p5, p6, p7)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?, p4: Any?, p5: Any?, p6: Any?, p7: Any?, p8: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3, p4, p5, p6, p7, p8)
    }

    override fun isEnabled(level: org.apache.logging.log4j.Level, marker: org.apache.logging.log4j.Marker?, message: String?, p0: Any?, p1: Any?, p2: Any?, p3: Any?, p4: Any?, p5: Any?, p6: Any?, p7: Any?, p8: Any?, p9: Any?): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, p0, p1, p2, p3, p4, p5, p6, p7, p8, p9)
    }

    override fun isEnabled(
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: String?,
        throwable: Throwable?,
    ): Boolean {
        requireAccepting()
        return super.isEnabled(level, marker, message, throwable)
    }

    override fun logMessage(
        fqcn: String,
        level: org.apache.logging.log4j.Level,
        marker: org.apache.logging.log4j.Marker?,
        message: org.apache.logging.log4j.message.Message,
        throwable: Throwable?,
    ) {
        requireAccepting()
        val original = ThreadContext.getImmutableContext()
        try {
            ThreadContext.remove(PluginLogIdentity.RUN_ID)
            ThreadContext.remove(PluginLogIdentity.RUN_GENERATION)
            identity.reservedContext().forEach { (key, value) -> ThreadContext.put(key, value) }
            super.logMessage(fqcn, level, marker, message, throwable)
        } finally {
            ThreadContext.clearMap()
            ThreadContext.putAll(original)
        }
    }
}
