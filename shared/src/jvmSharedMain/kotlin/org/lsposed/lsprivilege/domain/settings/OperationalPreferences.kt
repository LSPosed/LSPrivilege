package org.lsposed.lsprivilege.domain.settings

import kotlinx.serialization.Serializable

/**
 * Storage-neutral log severity exposed to the settings and run domains.
 *
 * @property token Stable lowercase token rendered by both UI skins.
 */
@Serializable
enum class TerminalLogLevel(val token: String) {
    Verbose("verbose"),
    Debug("debug"),
    Info("info"),
    Warn("warn"),
    Error("error"),
}

/**
 * Operational preferences consumed by settings and snapshotted by the run session adapter.
 *
 * @property logLevel Minimum application log severity.
 * @property terminalFontPath Private copied font path, or null for the system monospace font.
 * @property showLogTimestamp Whether terminal rows include elapsed time.
 * @property autoExportLogs Whether each accepted run creates an automatic run log document.
 * @property logExportLocation Normalized Downloads-relative export directory.
 * @note This value contains no Android, Compose, backend, or logging implementation type.
 */
@Serializable
data class OperationalPreferences(
    val logLevel: TerminalLogLevel = TerminalLogLevel.Info,
    val terminalFontPath: String? = null,
    val showLogTimestamp: Boolean = false,
    val autoExportLogs: Boolean = true,
    val logExportLocation: String = DEFAULT_LOG_EXPORT_LOCATION,
) {
    companion object {
        /** Historical MediaStore Downloads-relative default retained by R4A. */
        const val DEFAULT_LOG_EXPORT_LOCATION: String = "Download/lsprivilege-log"
    }
}
