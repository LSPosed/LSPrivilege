package org.lsposed.lsprivilege.plugin.api

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.*
import java.util.regex.Pattern

internal object ApiValidation {
    private val SHA256 = Pattern.compile("[0-9a-f]{64}")
    private val STABLE_CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]*")

    // Canonical manifest identifier grammar: plugin-package.schema.json#/\$defs/id.
    private val MANIFEST_ID = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,127}")
    private val JVM_CLASS_NAME = Pattern.compile(
        "[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+",
    )

    fun <T : Any> nonNull(value: T?, name: String): T = value ?: throw NullPointerException(name)

    fun text(value: String, name: String): String {
        string(value, name)
        require(value.isNotEmpty()) { "$name must not be empty" }
        return value
    }

    fun string(value: String, name: String): String {
        if (!Normalizer.isNormalized(value, Normalizer.Form.NFC)) {
            throw IllegalArgumentException("$name must be NFC")
        }
        validateUnicode(value, name)
        return value
    }

    fun stableCode(value: String, name: String): String {
        text(value, name)
        require(STABLE_CODE.matcher(value).matches()) { "$name is not a stable code" }
        return value
    }

    fun manifestId(value: String, name: String): String {
        text(value, name)
        require(MANIFEST_ID.matcher(value).matches()) { "$name is not a canonical manifest identifier" }
        return value
    }

    fun jvmClassName(value: String, name: String): String {
        text(value, name)
        require(JVM_CLASS_NAME.matcher(value).matches()) { "$name must be a qualified JVM class name" }
        return value
    }

    fun normalizedRelativePath(value: String, name: String): String {
        text(value, name)
        if (value.startsWith("/") || value.endsWith("/") || value.indexOf('\\') >= 0) {
            throw IllegalArgumentException("$name must be a normalized relative path")
        }
        for (segment in value.split("/")) {
            if (segment.isEmpty() || segment == "." || segment == "..") {
                throw IllegalArgumentException("$name must be a normalized relative path")
            }
            for (character in segment) {
                if (Character.isISOControl(character)) {
                    throw IllegalArgumentException("$name contains a control character")
                }
            }
        }
        return value
    }

    fun technicalDetail(value: String): String {
        validateUnicode(value, "technicalDetail")
        for (character in value) {
            val type = Character.getType(character)
            if (Character.isISOControl(character.code)
                || type == Character.LINE_SEPARATOR.toInt()
                || type == Character.PARAGRAPH_SEPARATOR.toInt()
            ) {
                throw IllegalArgumentException("technicalDetail must be single-line printable text")
            }
        }
        if (value.toByteArray(StandardCharsets.UTF_8).size > 4096) {
            throw IllegalArgumentException("technicalDetail exceeds 4096 UTF-8 bytes")
        }
        return value
    }

    fun sha256(value: String): String {
        require(SHA256.matcher(value).matches()) {
            "SHA-256 must be 64 lowercase hexadecimal characters"
        }
        return value
    }

    fun <T : Any> list(value: List<T>?, name: String): List<T> {
        val checked = nonNull(value, name)
        checked.forEachIndexed { index, item -> nonNull(item, "$name[$index]") }
        return Collections.unmodifiableList(ArrayList(checked))
    }

    fun <T : Any> set(value: Set<T>?, name: String): Set<T> {
        val checked = nonNull(value, name)
        checked.forEachIndexed { index, item -> nonNull(item, "$name[$index]") }
        return Collections.unmodifiableSet(LinkedHashSet(checked))
    }

    fun <K : Any, V : Any> map(value: Map<K, V>?, name: String): Map<K, V> {
        val checked = nonNull(value, name)
        checked.entries.forEach { (key, entryValue) ->
            nonNull(key, "$name key")
            nonNull(entryValue, "$name value")
        }
        return Collections.unmodifiableMap(LinkedHashMap(checked))
    }

    fun <T : Any> optional(value: Optional<T>?, name: String): Optional<T> = nonNull(value, name)

    fun unique(values: Collection<String>, name: String) {
        if (LinkedHashSet(values).size != values.size) {
            throw IllegalArgumentException("$name contains duplicate values")
        }
    }

    private fun validateUnicode(value: String, name: String) {
        var offset = 0
        while (offset < value.length) {
            val unit = value[offset]
            if (Character.isSurrogate(unit)
                && (!Character.isHighSurrogate(unit)
                        || offset + 1 >= value.length
                        || !Character.isLowSurrogate(value[offset + 1]))
            ) {
                throw IllegalArgumentException("$name contains an unpaired surrogate")
            }
            offset += Character.charCount(value.codePointAt(offset))
        }
    }
}
