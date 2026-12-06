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
import kotlin.math.sqrt

data class ImportedPdfData(
    val title: String,
    val pageFiles: List<File>
)

class PdfImportEngine(
    private val context: Context,
    private val storage: ScanFileStorage
) {

    companion object {
        const val TARGET_LONG_EDGE_PX = 3508f
        const val MAX_RENDER_PIXELS = 10_000_000L

        /**
         * Computes high-DPI render dimensions (~300 DPI for A4) capped safely by pixel budget.
         */
        fun computeRenderDimensions(pageWidthPt: Int, pageHeightPt: Int): Pair<Int, Int> {
            val safeW = max(1, pageWidthPt)
            val safeH = max(1, pageHeightPt)
            val longPt = max(safeW, safeH).toFloat()
            val baseScale = (TARGET_LONG_EDGE_PX / longPt).coerceIn(2.0f, 4.5f)
            var w = (safeW * baseScale).roundToInt().coerceAtLeast(100)
            var h = (safeH * baseScale).roundToInt().coerceAtLeast(100)
            val totalPixels = w.toLong() * h.toLong()
            if (totalPixels > MAX_RENDER_PIXELS) {
                val downscale = sqrt(MAX_RENDER_PIXELS.toDouble() / totalPixels.toDouble())
                w = (w * downscale).roundToInt().coerceAtLeast(100)
                h = (h * downscale).roundToInt().coerceAtLeast(100)
            }
            return w to h
        }
    }

    /**
     * Renders up to 50 pages of an existing PDF URI into temporary JPEGs one page at a time
     * using Android's built-in PdfRenderer in print mode for sharp vector/SVG output.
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

                for (i in 0 until pageCount) {
                    val page = renderer.openPage(i)
                    try {
                        val (w, h) = computeRenderDimensions(page.width, page.height)

                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                            val tempFile = File(
                                storage.cameraTempDir,
                                "pdf_p${i}_${UUID.randomUUID().toString().take(8)}.jpg"
                            )
                            FileOutputStream(tempFile).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 98, out)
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
