package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportProgressListener
import com.frscan.app.data.storage.ImportStage
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.pdf.FilePdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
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
    val wasTruncated: Boolean = false,
    /**
     * The original PDF kept in the content-addressed store when its pages can be copied as
     * vector pages on export (null when the file is encrypted or our reader cannot parse it).
     */
    val vectorSourcePath: String? = null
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
     * at a time using Android's built-in PdfRenderer in print mode. The PDF is first copied to a
     * seekable temp file (works for pipe URIs from Gmail, Telegram, Drive, Outlook); that copy is
     * kept in the PDF store when its pages can later be exported as untouched vector pages.
     */
    suspend fun renderPdfPages(
        pdfUri: Uri,
        progress: ImportProgressListener? = null
    ): ImportedPdfData? = withContext(Dispatchers.IO) {
        val displayTitle = resolveDisplayTitle(pdfUri)
        val outFiles = mutableListOf<File>()
        var stagedPdfFile: File? = null
        var pfd: ParcelFileDescriptor? = null
        var keptSource: File? = null
        var keptIsNew = false
        var success = false

        try {
            val staged = stagePdfToTempFile(pdfUri) ?: return@withContext null
            stagedPdfFile = staged
            pfd = ParcelFileDescriptor.open(staged, ParcelFileDescriptor.MODE_READ_ONLY)

            val renderer = try {
                PdfRenderer(pfd)
            } catch (_: SecurityException) {
                throw PdfPasswordProtectedException()
            }

            var totalPageCount = 0
            try {
                totalPageCount = renderer.pageCount
                val pageCount = totalPageCount.coerceAtMost(MAX_IMPORT_PAGES)
                if (pageCount <= 0) return@withContext null

                if (isVectorCopyable(staged, totalPageCount)) {
                    runCatching { storage.storePdfSource(staged) }.getOrNull()?.let { (file, isNew) ->
                        keptSource = file
                        keptIsNew = isNew
                    }
                }

                for (i in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
                    val tempFile = renderPage(renderer, i)
                    outFiles += tempFile
                    if (progress != null) {
                        val preview = storage.writeProgressPreview(tempFile)
                        progress.onProgress(ImportProgress(i, pageCount, ImportStage.RENDERING_PDF, preview))
                    }
                }
            } finally {
                renderer.close()
            }

            if (outFiles.isEmpty()) return@withContext null
            success = true
            ImportedPdfData(
                title = displayTitle,
                pageFiles = outFiles,
                totalPageCount = totalPageCount,
                wasTruncated = totalPageCount > MAX_IMPORT_PAGES,
                vectorSourcePath = keptSource?.absolutePath
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (pe: PdfPasswordProtectedException) {
            throw pe
        } catch (_: Throwable) {
            null
        } finally {
            if (!success) {
                outFiles.forEach { it.delete() }
                if (keptIsNew) keptSource?.delete()
            }
            runCatching { pfd?.close() }
            stagedPdfFile?.delete()
        }
    }

    private fun renderPage(renderer: PdfRenderer, index: Int): File {
        val page = renderer.openPage(index)
        try {
            val (w, h) = computeRenderDimensions(page.width, page.height)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                val tempFile = File(
                    storage.cameraTempDir,
                    "pdf_p${index}_${UUID.randomUUID().toString().take(8)}.jpg"
                )
                val compressed = FileOutputStream(tempFile).use { out ->
                    val ok = bmp.compress(Bitmap.CompressFormat.JPEG, 98, out)
                    out.flush()
                    ok
                }
                if (!compressed) {
                    tempFile.delete()
                    throw IOException("Failed to compress rendered PDF page $index")
                }
                return tempFile
            } finally {
                bmp.recycle()
            }
        } finally {
            page.close()
        }
    }

    /**
     * True when our pure-Kotlin reader can walk the PDF (not encrypted, same page count as
     * PdfRenderer), so its pages can be copied verbatim into exported PDFs.
     */
    private fun isVectorCopyable(file: File, rendererPageCount: Int): Boolean = runCatching {
        PdfDocumentReader(FilePdfSource(file)).use { reader ->
            !reader.isEncrypted && reader.pages.size == rendererPageCount
        }
    }.getOrDefault(false)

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
