package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.frscan.app.data.storage.ScanFileStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Thrown when the PDF is encrypted; PdfRenderer cannot open password-protected files. */
class PdfPasswordProtectedException : Exception("PDF is password-protected")

data class ImportedPdfData(
    val title: String,
    val pageFiles: List<File>,
    val totalPageCount: Int = pageFiles.size,
    val wasTruncated: Boolean = false
)

class PdfImportEngine(
    private val context: Context,
    private val storage: ScanFileStorage
) {

    companion object {
        const val TARGET_LONG_EDGE_PX = 3508f
        const val MAX_RENDER_PIXELS = 10_000_000L
        const val MAX_IMPORT_PAGES = 50
        private val PDF_EXT_REGEX = Regex("\\.pdf$", RegexOption.IGNORE_CASE)

        /**
         * Computes high-DPI render dimensions (~300 DPI for A4) capped safely by pixel budget.
         */
        fun computeRenderDimensions(pageWidthPt: Int, pageHeightPt: Int): Pair<Int, Int> {
            val safeW = max(1, pageWidthPt)
            val safeH = max(1, pageHeightPt)
            val longPt = max(safeW, safeH).toFloat()
            val baseScale = (TARGET_LONG_EDGE_PX / longPt).coerceIn(2.0f, 4.5f)
            var w = (safeW * baseScale).roundToInt().coerceAtLeast(1)
            var h = (safeH * baseScale).roundToInt().coerceAtLeast(1)
            val totalPixels = w.toLong() * h.toLong()
            if (totalPixels > MAX_RENDER_PIXELS) {
                val downscale = sqrt(MAX_RENDER_PIXELS.toDouble() / totalPixels.toDouble())
                w = (w * downscale).roundToInt().coerceAtLeast(1)
                h = (h * downscale).roundToInt().coerceAtLeast(1)
            }
            return w to h
        }
    }

    /**
     * Renders up to [MAX_IMPORT_PAGES] pages of an existing PDF URI into temporary JPEGs one page
     * at a time using Android's built-in PdfRenderer in print mode. Automatically falls back to a
     * local seekable temp file for non-seekable pipe URIs (Gmail, Telegram, Drive, Outlook).
     */
    suspend fun renderPdfPages(pdfUri: Uri): ImportedPdfData? = withContext(Dispatchers.IO) {
        val displayTitle = resolveDisplayTitle(pdfUri)
        val outFiles = mutableListOf<File>()
        var stagedPdfFile: File? = null
        var pfd: ParcelFileDescriptor? = null

        try {
            val opened = openSeekablePdf(pdfUri) ?: return@withContext null
            pfd = opened.first
            stagedPdfFile = opened.second

            val renderer = try {
                PdfRenderer(pfd)
            } catch (_: SecurityException) {
                throw PdfPasswordProtectedException()
            } catch (_: IOException) {
                // Direct PFD wasn't seekable (pipe-backed content URI); copy to seekable temp file
                if (stagedPdfFile != null) throw IOException("Temp PDF file could not be opened")
                runCatching { pfd.close() }
                val fallback = stagePdfToTempFile(pdfUri) ?: return@withContext null
                stagedPdfFile = fallback
                pfd = ParcelFileDescriptor.open(fallback, ParcelFileDescriptor.MODE_READ_ONLY)
                PdfRenderer(pfd)
            }

            var totalPageCount = 0
            try {
                totalPageCount = renderer.pageCount
                val pageCount = totalPageCount.coerceAtMost(MAX_IMPORT_PAGES)
                if (pageCount <= 0) return@withContext null

                for (i in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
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
                            val compressed = FileOutputStream(tempFile).use { out ->
                                val ok = bmp.compress(Bitmap.CompressFormat.JPEG, 98, out)
                                out.flush()
                                ok
                            }
                            if (!compressed) {
                                tempFile.delete()
                                throw IOException("Failed to compress rendered PDF page $i")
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

            if (outFiles.isEmpty()) return@withContext null
            ImportedPdfData(
                title = displayTitle,
                pageFiles = outFiles,
                totalPageCount = totalPageCount,
                wasTruncated = totalPageCount > MAX_IMPORT_PAGES
            )
        } catch (ce: CancellationException) {
            outFiles.forEach { it.delete() }
            throw ce
        } catch (pe: PdfPasswordProtectedException) {
            outFiles.forEach { it.delete() }
            throw pe
        } catch (_: Throwable) {
            outFiles.forEach { it.delete() }
            null
        } finally {
            runCatching { pfd?.close() }
            stagedPdfFile?.delete()
        }
    }

    private fun openSeekablePdf(pdfUri: Uri): Pair<ParcelFileDescriptor, File?>? {
        val directPfd = runCatching { context.contentResolver.openFileDescriptor(pdfUri, "r") }.getOrNull()
        if (directPfd != null && directPfd.statSize > 0L) {
            return directPfd to null
        }
        runCatching { directPfd?.close() }
        val staged = stagePdfToTempFile(pdfUri) ?: return null
        val stagedPfd = runCatching {
            ParcelFileDescriptor.open(staged, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull()
        if (stagedPfd == null) {
            staged.delete()
            return null
        }
        return stagedPfd to staged
    }

    private fun stagePdfToTempFile(pdfUri: Uri): File? {
        val tempPdf = File(storage.cameraTempDir, "pdf_src_${UUID.randomUUID().toString().take(10)}.pdf")
        val copied = runCatching {
            context.contentResolver.openInputStream(pdfUri)?.use { input ->
                FileOutputStream(tempPdf).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
                true
            } ?: false
        }.getOrDefault(false)
        if (!copied || !tempPdf.exists() || tempPdf.length() == 0L) {
            tempPdf.delete()
            return null
        }
        return tempPdf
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

        val withoutExt = name.replace(PDF_EXT_REGEX, "").trim()
        return PdfExportEngine.sanitizeFileName(withoutExt, fallback)
    }
}
