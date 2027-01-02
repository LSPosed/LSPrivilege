package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import javax.swing.JFileChooser

@Composable
actual fun rememberDocumentPicker(
    mode: DocumentPickerMode,
    mimeTypes: List<String>,
    onResult: (String?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return remember(mode) {
        {
            val chooser = JFileChooser().apply {
                fileSelectionMode = when (mode) {
                    DocumentPickerMode.File -> JFileChooser.FILES_ONLY
                    DocumentPickerMode.Directory -> JFileChooser.DIRECTORIES_ONLY
                }
            }
            val result = chooser.showOpenDialog(null)
            currentOnResult.value(
                chooser.selectedFile?.takeIf { result == JFileChooser.APPROVE_OPTION }?.toURI()?.toString(),
            )
        }
    }
}
