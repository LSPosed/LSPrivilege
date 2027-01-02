package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.compose.runtime.Composable

enum class DocumentPickerMode {
    File,
    Directory,
}

/** Remembers the native picker used to return one platform URI to shared UI. */
@Composable
expect fun rememberDocumentPicker(
    mode: DocumentPickerMode,
    mimeTypes: List<String> = emptyList(),
    onResult: (String?) -> Unit,
): () -> Unit
