package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import javax.swing.JFileChooser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
actual fun rememberReportTransferActions(
    createReport: suspend () -> File,
    fileProviderAuthority: String,
    shareTitle: String,
    onWorkingChanged: (Boolean) -> Unit,
    onSaveCancelled: () -> Unit,
    onSaved: () -> Unit,
    onFailure: (Throwable) -> Unit,
): ReportTransferActions {
    val scope = rememberCoroutineScope()
    val currentCreateReport = rememberUpdatedState(createReport)
    val currentWorking = rememberUpdatedState(onWorkingChanged)
    val currentSaveCancelled = rememberUpdatedState(onSaveCancelled)
    val currentSaved = rememberUpdatedState(onSaved)
    val currentFailure = rememberUpdatedState(onFailure)
    return remember(scope) {
        ReportTransferActions(
            save = { suggestedName ->
                val chooser = JFileChooser().apply { selectedFile = File(suggestedName) }
                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                    scope.launch {
                        currentWorking.value(true)
                        runCatching {
                            withContext(Dispatchers.IO) {
                                currentCreateReport.value().copyTo(chooser.selectedFile, overwrite = true)
                            }
                        }.onSuccess { currentSaved.value() }.onFailure(currentFailure.value)
                        currentWorking.value(false)
                    }
                } else {
                    currentSaveCancelled.value()
                }
            },
            share = {
                scope.launch {
                    currentWorking.value(true)
                    runCatching {
                        val report = withContext(Dispatchers.IO) { currentCreateReport.value() }
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(FileListTransferable(report), null)
                    }.onFailure(currentFailure.value)
                    currentWorking.value(false)
                }
            },
        )
    }
}

private class FileListTransferable(file: File) : Transferable {
    private val files = listOf(file)
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any {
        require(isDataFlavorSupported(flavor))
        return files
    }
}
