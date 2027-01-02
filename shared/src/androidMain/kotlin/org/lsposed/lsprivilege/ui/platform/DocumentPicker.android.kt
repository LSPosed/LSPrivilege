package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@Composable
actual fun rememberDocumentPicker(
    mode: DocumentPickerMode,
    mimeTypes: List<String>,
    onResult: (String?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        currentOnResult.value(uri?.toString())
    }
    val directoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        currentOnResult.value(uri?.toString())
    }
    return remember(mode, mimeTypes, fileLauncher, directoryLauncher) {
        when (mode) {
            DocumentPickerMode.File -> {
                { fileLauncher.launch(mimeTypes.ifEmpty { listOf("*/*") }.toTypedArray()) }
            }
            DocumentPickerMode.Directory -> {
                { directoryLauncher.launch(null) }
            }
        }
    }
}
