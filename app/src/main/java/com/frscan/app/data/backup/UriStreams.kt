package com.frscan.app.data.backup

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.io.OutputStream

/** Opens files the user picked through the system file picker (keeps Context out of ViewModels). */
class UriStreams(private val context: Context) {
    fun openOutput(uri: Uri): OutputStream? =
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(uri, "w")
    fun openInput(uri: Uri): InputStream? = context.contentResolver.openInputStream(uri)
    fun delete(uri: Uri) {
        runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }
}
