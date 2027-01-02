package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentCreateReport = rememberUpdatedState(createReport)
    val currentWorking = rememberUpdatedState(onWorkingChanged)
    val currentSaveCancelled = rememberUpdatedState(onSaveCancelled)
    val currentSaved = rememberUpdatedState(onSaved)
    val currentFailure = rememberUpdatedState(onFailure)
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri: Uri? ->
        if (uri == null) {
            currentSaveCancelled.value()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            currentWorking.value(true)
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        currentCreateReport.value().inputStream().use { input -> input.copyTo(output) }
                    } ?: error("cannot open selected report destination")
                }
            }.onSuccess {
                currentSaved.value()
            }.onFailure(currentFailure.value)
            currentWorking.value(false)
        }
    }
    return remember(context, fileProviderAuthority, shareTitle, saveLauncher, scope) {
        ReportTransferActions(
            save = saveLauncher::launch,
            share = {
                scope.launch {
                    currentWorking.value(true)
                    runCatching {
                        val report = withContext(Dispatchers.IO) { currentCreateReport.value() }
                        val uri = FileProvider.getUriForFile(context, fileProviderAuthority, report)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            putExtra(Intent.EXTRA_STREAM, uri)
                            setDataAndType(uri, "application/gzip")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, shareTitle))
                    }.onFailure(currentFailure.value)
                    currentWorking.value(false)
                }
            },
        )
    }
}
