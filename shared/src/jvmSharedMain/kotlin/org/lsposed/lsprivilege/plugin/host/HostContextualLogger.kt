package org.lsposed.lsprivilege.plugin.host

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.apache.logging.log4j.ThreadContext
import org.apache.logging.log4j.message.MessageFactory
import org.apache.logging.log4j.message.ParameterizedMessageFactory
import org.apache.logging.log4j.spi.ExtendedLogger
import org.apache.logging.log4j.spi.ExtendedLoggerWrapper

internal data class PluginLogIdentity(
    val pluginCoordinate: String,
    val pluginVersionCode: Long,
    val moduleId: String,
    val domainId: String,
    val runId: String? = null,
    val runGeneration: Long? = null,
) {
    init {
        require(pluginCoordinate.isNotBlank() && pluginVersionCode >= 0 && moduleId.isNotBlank() && domainId.isNotBlank())
        require((runId == null) == (runGeneration == null)) { "run identity must include both id and generation" }
        require(runId == null || runId.isNotBlank())
        require(runGeneration == null || runGeneration >= 0)
    }

    fun reservedContext(): Map<String, String> = buildMap {
        put(PLUGIN_COORDINATE, pluginCoordinate)
        put(PLUGIN_VERSION_CODE, pluginVersionCode.toString())
        put(MODULE_ID, moduleId)
        put(DOMAIN_ID, domainId)
        if (runId != null) {
            put(RUN_ID, requireNotNull(runId))
            put(RUN_GENERATION, requireNotNull(runGeneration).toString())
        }
    }

    companion object {
        const val PLUGIN_COORDINATE = "lsprivilege.plugin.coordinate"
        const val PLUGIN_ID = PLUGIN_COORDINATE
        const val PLUGIN_VERSION_CODE = "lsprivilege.plugin.versionCode"
        const val MODULE_ID = "lsprivilege.module.id"
        const val DOMAIN_ID = "lsprivilege.domain.id"
        const val RUN_ID = "lsprivilege.run.id"
        const val RUN_GENERATION = "lsprivilege.run.generation"
    }
}

/** Owns contextual Logger wrappers for one UI or RUN_SESSION scope. */
internal class HostLoggerScope(
    private val runIdentity: Pair<String, Long>? = null,
) : AutoCloseable {
    private val accepting = AtomicBoolean(true)
    private val loggers = ConcurrentHashMap<List<Any>, org.apache.logging.log4j.Logger>()

    fun logger(
        pluginCoordinate: String,
        pluginVersionCode: Long,
        moduleId: String,
        domainId: String,
        name: String,
        delegate: org.apache.logging.log4j.Logger,
    ): org.apache.logging.log4j.Logger {
        check(accepting.get()) { "plugin logger scope is closed" }
        val identity = PluginLogIdentity(
            pluginCoordinate,
            pluginVersionCode,
            moduleId,
            domainId,
            runIdentity?.first,
            runIdentity?.second,
        )
        return loggers.computeIfAbsent(listOf(pluginCoordinate, pluginVersionCode, moduleId, domainId, name)) {
            ContextualLogger(delegate, identity, accepting)
        }
    }

    internal fun logger(
        pluginId: String,
        moduleId: String,
        name: String,
        delegate: org.apache.logging.log4j.Logger,
    ): org.apache.logging.log4j.Logger = logger(
        pluginCoordinate = pluginId,
        pluginVersionCode = 0,
        moduleId = moduleId,
        domainId = "host",
        name = name,
        delegate = delegate,
    )

    override fun close() {
        accepting.set(false)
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
