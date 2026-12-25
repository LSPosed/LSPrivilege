package org.lsposed.lsprivilege.buildlogic.pluginpackage

import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.json.JsonMapper
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigIncludeContext
import com.typesafe.config.ConfigIncluder
import com.typesafe.config.ConfigIncluderClasspath
import com.typesafe.config.ConfigIncluderFile
import com.typesafe.config.ConfigIncluderURL
import com.typesafe.config.ConfigObject
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigResolveOptions
import com.typesafe.config.ConfigSyntax
import java.io.File
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import org.gradle.api.GradleException

internal object HoconManifestCodec {
    fun parseObject(source: ByteArray, label: String): ObjectNode = parseObject(
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(source))
            .toString(),
        label,
    )

    fun parseObject(source: String, label: String): ObjectNode = try {
        val json = ConfigFactory.parseString(source, PARSE_OPTIONS)
            .resolve(RESOLVE_OPTIONS)
            .root()
            .render(JSON_RENDER_OPTIONS)
        MAPPER.readTree(json)?.takeIf(JsonNode::isObject) as? ObjectNode
            ?: fail("$label must contain one HOCON object")
    } catch (failure: GradleException) {
        throw failure
    } catch (failure: Exception) {
        fail("$label is not self-contained HOCON: ${failure.message}", failure)
    }

    fun renderObject(value: ObjectNode): ByteArray {
        val json = MAPPER.writeValueAsString(value)
        val rendered = ConfigFactory.parseString(json, PARSE_OPTIONS)
            .resolve(RESOLVE_OPTIONS)
            .root()
            .render(HOCON_RENDER_OPTIONS)
        return "$rendered\n".encodeToByteArray()
    }

    private fun fail(message: String, cause: Throwable? = null): Nothing =
        throw GradleException(message, cause)

    private val PARSE_OPTIONS = ConfigParseOptions.defaults()
        .setSyntax(ConfigSyntax.CONF)
        .setAllowMissing(false)
        .setIncluder(RejectingIncluder)
    private val RESOLVE_OPTIONS = ConfigResolveOptions.noSystem().setAllowUnresolved(false)
    private val JSON_RENDER_OPTIONS = ConfigRenderOptions.concise()
        .setComments(false)
        .setOriginComments(false)
        .setJson(true)
        .setShowEnvVariableValues(false)
    private val HOCON_RENDER_OPTIONS = ConfigRenderOptions.defaults()
        .setComments(false)
        .setOriginComments(false)
        .setFormatted(true)
        .setJson(false)
        .setShowEnvVariableValues(false)
    private val MAPPER = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()
}

private object RejectingIncluder : ConfigIncluder, ConfigIncluderFile, ConfigIncluderURL, ConfigIncluderClasspath {
    override fun withFallback(fallback: ConfigIncluder): ConfigIncluder = this

    override fun include(context: ConfigIncludeContext, what: String): ConfigObject = reject()

    override fun includeFile(context: ConfigIncludeContext, what: File): ConfigObject = reject()

    override fun includeURL(context: ConfigIncludeContext, what: URL): ConfigObject = reject()

    override fun includeResources(context: ConfigIncludeContext, what: String): ConfigObject = reject()

    private fun reject(): Nothing = throw ConfigException.Generic("plugin.conf must not include external content")
}
