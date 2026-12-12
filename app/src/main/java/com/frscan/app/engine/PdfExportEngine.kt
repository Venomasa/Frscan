package com.frscan.app.engine

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.frscan.app.data.db.PageEntity
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.pdf.FilePdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfEncryptor
import com.frscan.app.engine.pdf.PdfPageCopier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class ExportFormat { PDF, JPG }

enum class CompressionPreset {
    ORIGINAL,
    BALANCED,
    UNDER_500KB,
    UNDER_1MB,
    UNDER_2MB,
    CUSTOM_KB
}

data class ExportOptions(
    val format: ExportFormat = ExportFormat.PDF,
    val pageSizing: MinimalPdfWriter.PageSizing = MinimalPdfWriter.PageSizing.A4,
    val preset: CompressionPreset = CompressionPreset.BALANCED,
    val customTargetKb: Int = 800,
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "",
    val watermarkOpacity: Float = 0.22f,
    /** When set, the PDF is locked with this password (AES-256). Ignored for JPG. */
    val password: String? = null,
    /** Recognise the text of image pages and add it invisibly, so the PDF can be searched and copied from. */
    val searchable: Boolean = false
)

data class ExportResult(
    val files: List<File>,
    val mimeType: String,
    val totalBytes: Long,
    val targetExceededWarning: Boolean = false,
    /** Searchable export: image pages whose text was read, and how many of them could not be read. */
    val textPages: Int = 0,
    val textMissingPages: Int = 0
)

data class CompressionStep(val maxDim: Int, val jpegQuality: Int)

/** The folder chosen for saved files was removed or its access was revoked. */
class SaveFolderUnavailableException(cause: Throwable? = null) : IOException("Save folder unavailable", cause)

class PdfExportEngine(
    private val context: Context,
    private val storage: ScanFileStorage,
    private val textReader: PageTextReader? = null
) {

    companion object {
        val COMPRESSION_LADDER = listOf(
            CompressionStep(1650, 78),
            CompressionStep(1400, 68),
            CompressionStep(1200, 58),
            CompressionStep(1024, 48),
            CompressionStep(880, 38),
            CompressionStep(760, 30)
        )

        /**
         * Pure function (unit-tested): calculates byte budget per page given total target KB.
         */
        fun computePerPageBudgetBytes(targetKb: Int, pageCount: Int): Long {
            val safePages = max(1, pageCount)
            val totalBudget = max(40L * 1024L, targetKb.toLong() * 1024L)
            val overhead = MinimalPdfWriter.estimatePdfOverheadBytes(safePages).toLong()
            val usable = max(16L * 1024L, totalBudget - overhead)
            return usable / safePages
        }

        /**
         * Pure function (unit-tested): sanitizes Arabic or Latin filenames cleanly.
         */
        fun sanitizeFileName(raw: String, fallback: String = "Frscan_Document"): String {
            val cleaned = raw.trim()
                .replace(Regex("[\\u0000-\\u001F]"), "")
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .replace(Regex("_+"), "_")
                .replace(Regex("\\s+"), " ")
                .trim('_', '.', ' ')
                .take(64)
                .trim('_', '.', ' ')
            return cleaned.ifBlank { fallback }
        }

        fun shouldPassThroughOriginal(options: ExportOptions): Boolean {
            return options.preset == CompressionPreset.ORIGINAL &&
                (!options.watermarkEnabled || options.watermarkText.isBlank())
        }

        /** Above this copied size a vector page is rasterized under the Balanced preset. */
        const val BALANCED_VECTOR_MAX_BYTES = 1_500_000L

        /**
         * Pure function (unit-tested): a page imported from a PDF keeps its original vector page
         * when it still shows exactly that page (Original filter, no watermark) and the copy fits
         * the size goal of the chosen preset. Rotation is applied as /Rotate, so it never matters.
         */
        fun shouldExportAsVector(
            hasPdfSource: Boolean,
            filter: PageFilterType,
            options: ExportOptions,
            perPageBudget: Long?,
            estimatedBytes: Long
        ): Boolean {
            if (!hasPdfSource || filter != PageFilterType.ORIGINAL) return false
            if (options.format != ExportFormat.PDF) return false
            if (options.watermarkEnabled && options.watermarkText.isNotBlank()) return false
            return when {
                perPageBudget != null -> estimatedBytes <= perPageBudget
                options.preset == CompressionPreset.ORIGINAL -> true
                else -> estimatedBytes <= BALANCED_VECTOR_MAX_BYTES
            }
        }

        fun isJpegHeader(bytes: ByteArray): Boolean {
            return bytes.size >= 3 &&
                (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xFF) == 0xD8 &&
                (bytes[2].toInt() and 0xFF) == 0xFF
        }

        /**
         * Human-readable size for the UI. Wrapped in a left-to-right isolate (U+2066 .. U+2069) so
         * Arabic sentences show "7.55 MB" and not "MB 7.55".
         */
        fun formatBytes(bytes: Long): String {
            val text = when {
                bytes < 1024 -> "$bytes B"
                bytes < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
                else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            }
            return "\u2066$text\u2069"
        }
    }

    /**
     * Exports [pages]. [onTextProgress] reports pages whose text has been read so far when
     * [ExportOptions.searchable] is on (text recognition is the slow part).
     */
    suspend fun exportDocument(
        title: String,
        pages: List<PageEntity>,
        options: ExportOptions,
        onTextProgress: ((done: Int, total: Int) -> Unit)? = null
    ): ExportResult = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "Document has no pages" }

        val exportDir = File(storage.exportsCacheDir, "job_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
            .apply { mkdirs() }
        try {
            val session = textReader?.takeIf { options.searchable && options.format == ExportFormat.PDF }?.openSession()
            val job = coroutineContext[Job]
            val seen = HashSet<Int>()
            val missing = HashSet<Int>()
            try {
                // Text is read only for pages written as images, as the writer reaches them (size
                // retries ask again and get the cached text)
                val textFor: ((Int) -> PageText?)? = session?.let { s ->
                    { idx ->
                        // The writer runs without suspending: stop between pages when cancelled
                        if (job?.isActive == false) throw CancellationException("Export cancelled")
                        if (seen.add(idx)) onTextProgress?.invoke(idx, pages.size)
                        s.read(pages[idx].processedPath, pages[idx].updatedAt).also {
                            if (it == null) missing += idx else missing -= idx
                        }
                    }
                }
                exportInto(exportDir, title, pages, options, textFor)
                    .copy(textPages = seen.size, textMissingPages = missing.size)
            } finally {
                session?.close()
            }
        } catch (t: Throwable) {
            // Never leave half-written PDFs/JPEGs behind in the share cache
            exportDir.deleteRecursively()
            throw t
        }
    }

    private fun exportInto(
        exportDir: File,
        title: String,
        pages: List<PageEntity>,
        options: ExportOptions,
        textFor: ((Int) -> PageText?)? = null
    ): ExportResult {
        val safeName = sanitizeFileName(title)

        val targetKb: Int? = when (options.preset) {
            CompressionPreset.ORIGINAL -> null
            CompressionPreset.BALANCED -> null
            CompressionPreset.UNDER_500KB -> 490
            CompressionPreset.UNDER_1MB -> 990
            CompressionPreset.UNDER_2MB -> 1980
            CompressionPreset.CUSTOM_KB -> options.customTargetKb.coerceAtLeast(80)
        }

        if (options.format == ExportFormat.JPG) {
            val jpgFiles = mutableListOf<File>()
            var totalBytes = 0L
            val perPageBudget = targetKb?.let { kb ->
                max(40L * 1024L, kb.toLong() * 1024L) / max(1, pages.size)
            }

            pages.forEachIndexed { idx, page ->
                val outFile = if (pages.size == 1) {
                    File(exportDir, "$safeName.jpg")
                } else {
                    File(exportDir, "${safeName}_p${idx + 1}.jpg")
                }
                val encoded = encodePageForExport(
                    page = page,
                    options = options,
                    perPageBudget = perPageBudget
                )
                FileOutputStream(outFile).use { it.write(encoded.jpegBytes) }
                jpgFiles += outFile
                totalBytes += outFile.length()
            }

            val exceeded = targetKb != null && totalBytes > targetKb.toLong() * 1024L
            return ExportResult(
                files = jpgFiles,
                mimeType = "image/jpeg",
                totalBytes = totalBytes,
                targetExceededWarning = exceeded
            )
        }

        // PDF format: stream pages one at a time directly to disk in O(1) RAM
        val perPageBudget = targetKb?.let { computePerPageBudgetBytes(it, pages.size) }
        val pdfFile = File(exportDir, "$safeName.pdf")
        val writtenBytes = VectorSources().use { sources ->
            val vectorPlan = pages.map { page -> sources.vectorPageFor(page, options, perPageBudget) }
            if (vectorPlan.all { it == null }) {
                writeRasterPdf(pdfFile, pages, options, perPageBudget, safeName, textFor)
            } else {
                try {
                    FileOutputStream(pdfFile).use { out ->
                        MinimalPdfWriter.writeMixedPdfStreaming(
                            output = out,
                            pageCount = pages.size,
                            pageSizing = options.pageSizing,
                            title = safeName
                        ) { idx ->
                            vectorPlan[idx] ?: MinimalPdfWriter.PageContent.Jpeg(
                                encodePageForExport(pages[idx], options, perPageBudget)
                                    .copy(text = textFor?.invoke(idx))
                            )
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // A source PDF our reader could open but not fully copy: never fail the
                    // export, fall back to the image pages (the same output as before v1.6).
                    writeRasterPdf(pdfFile, pages, options, perPageBudget, safeName, textFor)
                }
            }
        }

        val finalBytes = options.password?.takeIf { it.isNotEmpty() }?.let { pwd ->
            // Never fall back to an unprotected file: a failure here fails the export
            val locked = File(exportDir, "$safeName.locking")
            PdfEncryptor.encrypt(pdfFile, locked, pwd)
            if (!pdfFile.delete() || !locked.renameTo(pdfFile)) throw IOException("Could not finish locked PDF")
            pdfFile.length()
        } ?: writtenBytes

        val exceeded = targetKb != null && finalBytes > targetKb.toLong() * 1024L
        return ExportResult(
            files = listOf(pdfFile),
            mimeType = "application/pdf",
            totalBytes = finalBytes,
            targetExceededWarning = exceeded
        )
    }

    private fun writeRasterPdf(
        pdfFile: File,
        pages: List<PageEntity>,
        options: ExportOptions,
        perPageBudget: Long?,
        safeName: String,
        textFor: ((Int) -> PageText?)? = null
    ): Long = FileOutputStream(pdfFile).use { out ->
        if (textFor != null) {
            // Searchable: the text layer needs the writer that can add fonts
            MinimalPdfWriter.writeMixedPdfStreaming(
                output = out,
                pageCount = pages.size,
                pageSizing = options.pageSizing,
                title = safeName
            ) { idx ->
                MinimalPdfWriter.PageContent.Jpeg(
                    encodePageForExport(pages[idx], options, perPageBudget).copy(text = textFor(idx))
                )
            }
        } else {
            MinimalPdfWriter.writePdfStreaming(
                output = out,
                pageCount = pages.size,
                pageSizing = options.pageSizing,
                title = safeName
            ) { idx ->
                encodePageForExport(
                    page = pages[idx],
                    options = options,
                    perPageBudget = perPageBudget
                )
            }
        }
    }

    /**
     * Opens each stored source PDF once per export. One copier per source keeps fonts and images
     * shared by several pages written only once in the output.
     */
    private class VectorSources : java.io.Closeable {
        private val readers = HashMap<String, PdfDocumentReader?>()
        private val copiers = HashMap<String, PdfPageCopier>()

        fun vectorPageFor(
            page: PageEntity,
            options: ExportOptions,
            perPageBudget: Long?
        ): MinimalPdfWriter.PageContent.Vector? {
            val path = page.pdfSourcePath ?: return null
            val pageIndex = page.pdfPageIndex ?: return null
            val filter = PageFilterType.fromString(page.filterType)
            if (!shouldExportAsVector(true, filter, options, perPageBudget, 0L)) return null
            val copier = copierFor(path) ?: return null
            val estimate = runCatching { copier.estimatePageBytes(pageIndex) }.getOrDefault(Long.MAX_VALUE)
            if (!shouldExportAsVector(true, filter, options, perPageBudget, estimate)) return null
            return MinimalPdfWriter.PageContent.Vector(copier, pageIndex, page.rotationDegrees)
        }

        private fun copierFor(path: String): PdfPageCopier? {
            copiers[path]?.let { return it }
            if (readers.containsKey(path)) return null
            val reader = runCatching {
                val file = File(path)
                if (!file.isFile) return@runCatching null
                PdfDocumentReader(FilePdfSource(file)).also {
                    if (it.needsPassword || it.pages.isEmpty()) {
                        it.close()
                        return@runCatching null
                    }
                }
            }.getOrNull()
            readers[path] = reader
            return reader?.let { PdfPageCopier(it).also { copier -> copiers[path] = copier } }
        }

        override fun close() {
            readers.values.forEach { reader -> runCatching { reader?.close() } }
        }
    }

    private fun encodePageForExport(
        page: PageEntity,
        options: ExportOptions,
        perPageBudget: Long?
    ): PdfJpegPage {
        val file = File(page.processedPath)
        val needsWatermark = options.watermarkEnabled && options.watermarkText.isNotBlank()

        if (perPageBudget == null) {
            if (shouldPassThroughOriginal(options)) {
                readOriginalJpegVerbatim(file)?.let { return it }
            }
            val step = if (options.preset == CompressionPreset.ORIGINAL) {
                CompressionStep(maxDim = 3600, jpegQuality = 96)
            } else {
                CompressionStep(maxDim = 1800, jpegQuality = 80)
            }
            return renderStep(file, step, options)
        }

        // Fast-path: if unwatermarked original already fits within the page budget, embed verbatim
        if (!needsWatermark && file.exists() && file.length() in 1L..perPageBudget) {
            readOriginalJpegVerbatim(file)?.let { return it }
        }

        // Single-decode ladder: decode once at top ladder dimension, watermark once, step down in RAM
        val initialMaxDim = COMPRESSION_LADDER.first().maxDim
        val decoded = decodeSampled(file, initialMaxDim, mutable = needsWatermark)
            ?: throw IllegalStateException("Missing page image: ${file.name}")

        var working: Bitmap = decoded
        try {
            working = scaleDownIfNeeded(working, initialMaxDim)
            if (needsWatermark) {
                if (!working.isMutable) {
                    val copy = working.copy(Bitmap.Config.ARGB_8888, true)
                        ?: throw IllegalStateException("Failed to allocate mutable bitmap")
                    working.recycle()
                    working = copy
                }
                WatermarkRenderer.applyWatermarkInPlace(
                    bitmap = working,
                    text = options.watermarkText,
                    opacityFraction = options.watermarkOpacity
                )
            }

            var best: PdfJpegPage? = null
            for (step in COMPRESSION_LADDER) {
                working = scaleDownIfNeeded(working, step.maxDim)
                val baos = ByteArrayOutputStream(64 * 1024)
                val compressed = working.compress(Bitmap.CompressFormat.JPEG, step.jpegQuality, baos)
                if (!compressed) throw IOException("Failed to encode page ${file.name}")
                val candidate = PdfJpegPage(
                    jpegBytes = baos.toByteArray(),
                    pixelWidth = working.width,
                    pixelHeight = working.height
                )
                best = candidate
                if (candidate.jpegBytes.size <= perPageBudget) {
                    return candidate
                }
            }
            return best ?: throw IOException("Failed to encode page ${file.name}")
        } finally {
            if (!working.isRecycled) working.recycle()
        }
    }

    private fun readOriginalJpegVerbatim(file: File): PdfJpegPage? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (!isJpegHeader(bytes)) return null
        return PdfJpegPage(
            jpegBytes = bytes,
            pixelWidth = bounds.outWidth,
            pixelHeight = bounds.outHeight
        )
    }

    private fun renderStep(
        file: File,
        step: CompressionStep,
        options: ExportOptions
    ): PdfJpegPage {
        val needsWatermark = options.watermarkEnabled && options.watermarkText.isNotBlank()
        val decoded = decodeSampled(file, step.maxDim, mutable = needsWatermark)
            ?: throw IllegalStateException("Missing page image: ${file.name}")

        var current: Bitmap = decoded
        try {
            current = scaleDownIfNeeded(current, step.maxDim)
            if (needsWatermark) {
                if (!current.isMutable) {
                    val copy = current.copy(Bitmap.Config.ARGB_8888, true)
                        ?: throw IllegalStateException("Failed to allocate mutable bitmap")
                    current.recycle()
                    current = copy
                }
                WatermarkRenderer.applyWatermarkInPlace(
                    bitmap = current,
                    text = options.watermarkText,
                    opacityFraction = options.watermarkOpacity
                )
            }

            val baos = ByteArrayOutputStream(64 * 1024)
            val compressed = current.compress(Bitmap.CompressFormat.JPEG, step.jpegQuality, baos)
            if (!compressed) throw IOException("Failed to encode page ${file.name}")
            return PdfJpegPage(
                jpegBytes = baos.toByteArray(),
                pixelWidth = current.width,
                pixelHeight = current.height
            )
        } finally {
            if (!current.isRecycled) current.recycle()
        }
    }

    fun buildShareIntent(result: ExportResult, chooserTitle: String): Intent {
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(result.files.map { file ->
            FileProvider.getUriForFile(context, authority, file)
        })

        val baseIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = result.mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = result.mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        if (uris.isNotEmpty()) {
            val clip = ClipData.newUri(context.contentResolver, chooserTitle, uris.first())
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            baseIntent.clipData = clip
        }
        baseIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(baseIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Deletes the cache copy of an export once it was saved elsewhere (sharing still needs it,
     * so only Save calls this). Only folders inside the exports cache are removed.
     */
    suspend fun discard(result: ExportResult) = withContext(Dispatchers.IO) {
        val root = runCatching { storage.exportsCacheDir.canonicalFile }.getOrNull() ?: return@withContext
        result.files.mapNotNull { it.parentFile?.canonicalFile }.distinct()
            .filter { it.parentFile == root }
            .forEach { runCatching { it.deleteRecursively() } }
    }

    suspend fun saveToDownloads(result: ExportResult): List<String> = withContext(Dispatchers.IO) {
        val savedNames = mutableListOf<String>()
        for (file in result.files) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                    put(MediaStore.Downloads.MIME_TYPE, result.mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Frscan")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("MediaStore refused to create ${file.name} in Downloads")
                try {
                    val outStream = resolver.openOutputStream(uri)
                        ?: throw IOException("Unable to open MediaStore output stream")
                    outStream.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        out.flush()
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    savedNames += file.name
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Frscan"
                ).apply { mkdirs() }
                val dest = uniqueFile(downloadsDir, file.name)
                file.copyTo(dest, overwrite = false)
                savedNames += dest.name
            }
        }
        savedNames
    }

    /**
     * Saves the exported files into the folder the user picked ([treeUri], a document tree with
     * persisted access). The folder's provider renames files whose names are already taken.
     * Returns the saved display names.
     */
    suspend fun saveToFolder(result: ExportResult, treeUri: String): List<String> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val tree = Uri.parse(treeUri)
        val parent = try {
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        } catch (e: Exception) {
            throw SaveFolderUnavailableException(e)
        }
        val saved = mutableListOf<String>()
        for (file in result.files) {
            val target = try {
                DocumentsContract.createDocument(resolver, parent, result.mimeType, file.name)
            } catch (e: Exception) {
                throw SaveFolderUnavailableException(e)
            } ?: throw SaveFolderUnavailableException()
            try {
                val out = resolver.openOutputStream(target) ?: throw IOException("Unable to open ${file.name}")
                out.use { o -> file.inputStream().use { it.copyTo(o) } }
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(resolver, target) }
                throw t
            }
            saved += file.name
        }
        saved
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }

    private fun decodeSampled(file: File, maxDim: Int, mutable: Boolean = false): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w > maxDim * 2 || h > maxDim * 2) {
            w /= 2
            h /= 2
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = mutable
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val currentMax = max(bitmap.width, bitmap.height)
        if (currentMax <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / currentMax.toFloat()
        val newW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val newH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
