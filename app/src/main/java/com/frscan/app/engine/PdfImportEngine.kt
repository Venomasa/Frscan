package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.frscan.app.data.storage.ScanFileStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class ImportedPdfData(
    val title: String,
    val pageFiles: List<File>
)

class PdfImportEngine(
    private val context: Context,
    private val storage: ScanFileStorage
) {

    /**
     * Renders up to 50 pages of an existing PDF URI into temporary JPEGs one page at a time
     * using Android's built-in PdfRenderer (0 MB extra dependencies).
     */
    suspend fun renderPdfPages(pdfUri: Uri): ImportedPdfData? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayTitle = resolveDisplayTitle(pdfUri)

        val pfd = runCatching { resolver.openFileDescriptor(pdfUri, "r") }.getOrNull()
            ?: return@withContext null

        val outFiles = mutableListOf<File>()
        try {
            val renderer = PdfRenderer(pfd)
            try {
                val pageCount = renderer.pageCount.coerceAtMost(50)
                if (pageCount <= 0) return@withContext null

                val maxTargetDim = 1800f
                for (i in 0 until pageCount) {
                    val page = renderer.openPage(i)
                    try {
                        val scale = (maxTargetDim / max(page.width, page.height).toFloat())
                            .coerceIn(1.0f, 3.0f)
                        val w = (page.width * scale).roundToInt().coerceAtLeast(100)
                        val h = (page.height * scale).roundToInt().coerceAtLeast(100)

                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                            val tempFile = File(
                                storage.cameraTempDir,
                                "pdf_p${i}_${UUID.randomUUID().toString().take(8)}.jpg"
                            )
                            FileOutputStream(tempFile).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                            }
                            outFiles += tempFile
                        } finally {
                            bmp.recycle()
                        }
                    } finally {
                        page.close()
                    }
                }
            } finally {
                renderer.close()
            }
        } catch (_: Throwable) {
            outFiles.forEach { it.delete() }
            return@withContext null
        } finally {
            runCatching { pfd.close() }
        }

        if (outFiles.isEmpty()) return@withContext null
        ImportedPdfData(title = displayTitle, pageFiles = outFiles)
    }

    private fun resolveDisplayTitle(uri: Uri): String {
        val fallback = "Imported PDF"
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else {
                        null
                    }
                }
        }.getOrNull() ?: return fallback

        val withoutExt = name.removeSuffix(".pdf").removeSuffix(".PDF").trim()
        return PdfExportEngine.sanitizeFileName(withoutExt, fallback)
    }
}
