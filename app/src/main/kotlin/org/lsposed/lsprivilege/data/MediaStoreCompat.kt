package org.lsposed.lsprivilege.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi

/** Keeps API-29 Downloads collection references out of legacy code paths. */
@RequiresApi(Build.VERSION_CODES.Q)
internal object MediaStoreCompat {
    @DoNotInline
    fun insertDownload(
        context: Context,
        displayName: String,
        mimeType: String,
        relativePath: String? = null,
    ): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            relativePath?.let { path ->
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (path.isNotEmpty() && !path.endsWith('/')) "$path/" else path,
                )
            }
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }
}
