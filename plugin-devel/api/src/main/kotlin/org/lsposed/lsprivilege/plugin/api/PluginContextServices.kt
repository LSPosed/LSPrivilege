package org.lsposed.lsprivilege.plugin.api

import java.nio.file.Path
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.StateFlow

interface PluginReadableSource : AutoCloseable {
    val size: Long

    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

enum class PluginLocaleFallback {
    EXACT,
    LANGUAGE_SCRIPT,
    LANGUAGE,
    DEFAULT,
}

sealed interface PluginBundleOpenResult {
    data class Found(
        val actualLocale: String,
        val fallback: PluginLocaleFallback,
        val source: PluginReadableSource,
    ) : PluginBundleOpenResult

    data class MissingNamespace(val namespace: String) : PluginBundleOpenResult

    data class MissingLocale(
        val namespace: String,
        val requestedLocale: String,
    ) : PluginBundleOpenResult

    data class IncompatibleTarget(
        val namespace: String,
        val requestedLocale: String,
    ) : PluginBundleOpenResult

    data class LoadFailure(
        val namespace: String,
        val locale: String,
        val detail: String,
    ) : PluginBundleOpenResult
}

interface PluginLocalization {
    val locale: StateFlow<String>

    fun openBundle(namespace: String, requestedLocale: String = locale.value): PluginBundleOpenResult
}

data class PluginFileMetadata(
    val resourceId: String,
    val mediaType: String?,
    val size: Long,
    val sha256: String,
)

sealed interface PluginFileOpenResult {
    data class Found(
        val metadata: PluginFileMetadata,
        val source: PluginReadableSource,
    ) : PluginFileOpenResult

    data class MissingResource(val resourceId: String) : PluginFileOpenResult

    data class IncompatibleTarget(val resourceId: String) : PluginFileOpenResult

    data class ChildRequired(val resourceId: String) : PluginFileOpenResult

    data class ChildNotAllowed(
        val resourceId: String,
        val child: String,
    ) : PluginFileOpenResult

    data class MissingChild(
        val resourceId: String,
        val child: String,
    ) : PluginFileOpenResult

    data class LoadFailure(
        val resourceId: String,
        val detail: String,
    ) : PluginFileOpenResult
}

interface PluginFiles {
    fun open(resourceId: String, child: String? = null): PluginFileOpenResult
}

interface PluginStorage {
    val dataRoot: Path
    val cacheRoot: Path
    val temporaryRoot: Path

    fun resolveData(relative: String): Path

    fun resolveCache(relative: String): Path

    fun resolveTemporary(relative: String): Path
}

/**
 * Explicit, exact-extension-owned settings schema migration. Implementations must expose a
 * public no-argument constructor; the Host resolves the declared point/id in the exact module
 * class loader before a context for the new schema is opened.
 */
fun interface PluginSettingsMigration {
    suspend fun migrate(current: Preferences): Preferences
}
