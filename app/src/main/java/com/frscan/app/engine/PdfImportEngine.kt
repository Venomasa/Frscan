package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportProgressListener
import com.frscan.app.data.storage.ImportStage
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.pdf.FilePdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfPageCopier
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

/**
 * Thrown when the PDF needs a password. [wrongPassword] is true when a password was given and
 * did not open the file.
 */
class PdfPasswordProtectedException(val wrongPassword: Boolean = false) : Exception("PDF is password-protected")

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
        const val MAX_IMPORT_PAGES = 200

        /** Free space always left on the device after an import (the pages are copied once more). */
        const val MIN_FREE_BYTES_AFTER_IMPORT = 150L * 1024L * 1024L

        /**
         * Pure function (unit-tested): rendered pages are copied into the document afterwards, so
         * the next page is rendered only while the free space still covers that second copy of
         * everything rendered so far plus a safety margin.
         */
        fun hasRoomForNextPage(usableBytes: Long, renderedBytes: Long): Boolean =
            usableBytes - renderedBytes > MIN_FREE_BYTES_AFTER_IMPORT
        private val PDF_EXT_REGEX = Regex("\\.pdf$", RegexOption.IGNORE_CASE)

        /**
         * Computes high-DPI render dimensions (~300 DPI for A4) capped safely by pixel budget and
         * maximum single edge (4096px) so extreme skinny receipts never exceed texture/memory limits.
         */
        fun computeRenderDimensions(pageWidthPt: Int, pageHeightPt: Int): Pair<Int, Int> {
            val safeW = max(1, pageWidthPt)
            val safeH = max(1, pageHeightPt)
            val longPt = max(safeW, safeH).toFloat()
            val baseScale = (TARGET_LONG_EDGE_PX / longPt).coerceIn(2.0f, 4.5f)
            var w = (safeW * baseScale).roundToInt().coerceAtLeast(1)
            var h = (safeH * baseScale).roundToInt().coerceAtLeast(1)
            val maxEdge = 4096
            val curLong = max(w, h)
            if (curLong > maxEdge) {
                val edgeScale = maxEdge.toDouble() / curLong.toDouble()
                w = (w * edgeScale).roundToInt().coerceAtLeast(1)
                h = (h * edgeScale).roundToInt().coerceAtLeast(1)
            }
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
        progress: ImportProgressListener? = null,
        password: String? = null
    ): ImportedPdfData? = withContext(Dispatchers.IO) {
        val displayTitle = resolveDisplayTitle(pdfUri)
        val outFiles = mutableListOf<File>()
        var stagedPdfFile: File? = null
        var decryptedFile: File? = null
        var pfd: ParcelFileDescriptor? = null
        var keptSource: File? = null
        var keptIsNew = false
        var success = false

        try {
            val staged = stagePdfToTempFile(pdfUri) ?: return@withContext null
            stagedPdfFile = staged

            // Our own reader decides first: plain, unlocked (decrypted copy) or locked
            var renderSource = staged
            var vectorCandidate: File? = null
            var vectorPageCount = -1
            when (val check = inspectPdf(staged, password)) {
                is PdfCheck.Plain -> {
                    vectorCandidate = staged
                    vectorPageCount = check.pageCount
                }
                is PdfCheck.Unlocked -> {
                    val copy = File(storage.cameraTempDir, "pdf_dec_${UUID.randomUUID().toString().take(10)}.pdf")
                    decryptedFile = copy
                    val copiedOk = try {
                        val checkCancel: () -> Unit = {
                            if (coroutineContext[kotlinx.coroutines.Job]?.isActive == false) {
                                throw CancellationException("Import cancelled")
                            }
                        }
                        writeDecryptedCopy(check.reader, copy, displayTitle, checkCancel)
                    } finally {
                        check.reader.close()
                    }
                    if (!copiedOk) {
                        // Password was accepted, so never fall through to PdfRenderer(staged) which
                        // would falsely report "Wrong password" on a damaged/unwritable stream.
                        return@withContext null
                    }
                    renderSource = copy
                    vectorCandidate = copy
                    vectorPageCount = check.pageCount.coerceAtMost(MAX_IMPORT_PAGES)
                }
                PdfCheck.Locked -> if (password != null) throw PdfPasswordProtectedException(wrongPassword = true)
                PdfCheck.Unreadable -> Unit
            }

            pfd = ParcelFileDescriptor.open(renderSource, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(pfd)
            } catch (_: SecurityException) {
                throw PdfPasswordProtectedException(wrongPassword = password != null)
            }

            var totalPageCount = 0
            try {
                totalPageCount = renderer.pageCount
                val pageCount = totalPageCount.coerceAtMost(MAX_IMPORT_PAGES)
                if (pageCount <= 0) return@withContext null

                if (vectorCandidate != null && vectorPageCount == totalPageCount) {
                    runCatching { storage.storePdfSource(vectorCandidate) }.getOrNull()?.let { (file, isNew) ->
                        keptSource = file
                        keptIsNew = isNew
                    }
                }

                var renderedBytes = 0L
                for (i in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
                    if (!hasRoomForNextPage(freeBytes(storage.cameraTempDir), renderedBytes)) break
                    val (tempFile, preview) = renderPage(renderer, i, createPreview = progress != null)
                    outFiles += tempFile
                    renderedBytes += tempFile.length()
                    if (progress != null) {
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
                wasTruncated = outFiles.size < totalPageCount,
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
            decryptedFile?.delete()
        }
    }

    private sealed interface PdfCheck {
        data class Plain(val pageCount: Int) : PdfCheck
        /** Encrypted, opened with the password (or the empty user password); caller closes it. */
        class Unlocked(val reader: PdfDocumentReader, val pageCount: Int) : PdfCheck
        data object Locked : PdfCheck
        /** Our reader cannot parse it: PdfRenderer still tries, without vector export. */
        data object Unreadable : PdfCheck
    }

    private fun inspectPdf(file: File, password: String?): PdfCheck {
        val reader = runCatching { PdfDocumentReader(FilePdfSource(file), password) }.getOrNull()
            ?: return PdfCheck.Unreadable
        val keepOpen = runCatching {
            when {
                reader.needsPassword -> PdfCheck.Locked
                reader.isEncrypted -> PdfCheck.Unlocked(reader, reader.pages.size)
                else -> PdfCheck.Plain(reader.pages.size)
            }
        }.getOrDefault(PdfCheck.Unreadable)
        if (keepOpen !is PdfCheck.Unlocked) reader.close()
        return keepOpen
    }

    /**
     * Writes an unencrypted copy of up to [MAX_IMPORT_PAGES] pages (vector, unchanged) so
     * PdfRenderer can render it and exports can reuse its pages.
     */
    private fun writeDecryptedCopy(
        reader: PdfDocumentReader,
        out: File,
        title: String,
        checkCancel: () -> Unit
    ): Boolean {
        return try {
            val pageCount = reader.pages.size.coerceAtMost(MAX_IMPORT_PAGES)
            if (pageCount <= 0) return false
            if (freeBytes(storage.cameraTempDir) <= MIN_FREE_BYTES_AFTER_IMPORT) return false
            val copier = PdfPageCopier(reader)
            FileOutputStream(out).use { stream ->
                MinimalPdfWriter.writeMixedPdfStreaming(
                    output = stream,
                    pageCount = pageCount,
                    pageSizing = MinimalPdfWriter.PageSizing.AUTO,
                    title = title
                ) { idx ->
                    checkCancel()
                    MinimalPdfWriter.PageContent.Vector(copier, idx, 0)
                }
            }
            true
        } catch (ce: CancellationException) {
            out.delete()
            throw ce
        } catch (_: Throwable) {
            out.delete()
            false
        }
    }

    /** Space the app may still write, counting cached data the system can clear on demand. */
    private fun freeBytes(dir: File): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(StorageManager::class.java)
            if (manager != null) {
                runCatching { manager.getAllocatableBytes(manager.getUuidForPath(dir)) }
                    .getOrNull()?.let { return it }
            }
        }
        return dir.usableSpace
    }

    private fun renderPage(renderer: PdfRenderer, index: Int, createPreview: Boolean): Pair<File, String?> {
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
                val preview = if (createPreview) storage.writeProgressPreview(bmp) else null
                return tempFile to preview
            } finally {
                bmp.recycle()
            }
        } finally {
            page.close()
        }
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
