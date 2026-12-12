package com.frscan.app.data.storage

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.frscan.app.data.db.PageEntity
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.BookSplitEngine
import com.frscan.app.engine.DewarpField
import com.frscan.app.engine.EraseStroke
import com.frscan.app.engine.PageFlattener
import com.frscan.app.engine.ImageFilterEngine
import com.frscan.app.engine.Markup
import com.frscan.app.engine.MarkupEngine
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PageEraser
import com.frscan.app.engine.PageOrientationCorrector
import com.frscan.app.engine.PerspectiveCropEngine
import com.frscan.app.engine.RedactEngine
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class PageFileSet(
    val originalPath: String,
    val processedPath: String,
    val thumbPath: String,
    val appliedFilter: PageFilterType = PageFilterType.ORIGINAL,
    /** Non-destructive display rotation chosen at import (e.g. 180 for an upside-down scan). */
    val rotationDegrees: Int = 0,
    /** Uncropped image kept by Auto-clean so the page can be restored later. */
    val sourcePath: String? = null
)

data class StorageStats(
    val documentsBytes: Long,
    val cacheBytes: Long,
    /** Original photos kept by Auto-clean for Undo (part of [documentsBytes]). */
    val keptOriginalsBytes: Long = 0L
)

class ScanFileStorage(private val context: Context) {

    companion object {
        private const val MAX_STORAGE_DIMENSION = 3600

        /** Long side the reduced decode used for sheet detection keeps at least (twice the detector's work size). */
        const val DETECT_MIN_SIDE = 800

        /** Largest JPEG reduction (inSampleSize 2, 4 or 8) the reduced detection decode may use. */
        private const val DETECT_MAX_SAMPLE = 8

        /** Encoder quality of Auto-clean page images (original and Enhanced render), see [importUriToPageFiles]. */
        const val AUTO_CLEAN_JPEG_QUALITY = 92

        /**
         * Pure helper (unit-tested): encoder quality of a processed page render. Enhanced pages are
         * white paper and ink, where q92 is visually lossless (SSIM 0.998) and about a fifth smaller
         * than q95; other filters keep q95. Baked originals always stay at q96 because crops,
         * splits and redactions re-encode them.
         */
        fun processedJpegQuality(filter: PageFilterType): Int =
            if (filter == PageFilterType.ENHANCED) AUTO_CLEAN_JPEG_QUALITY else 95

        /**
         * Pure helper (unit-tested): JPEG reduction for the early sheet-detection decode, the
         * largest power of two that keeps the long side at least [DETECT_MIN_SIDE]. 1 means the
         * photo is too small for the reduced decode to save anything.
         */
        fun detectionSampleSize(width: Int, height: Int): Int {
            val longSide = max(width, height)
            var sample = 1
            while (sample < DETECT_MAX_SAMPLE && longSide / (sample * 2) >= DETECT_MIN_SIDE) sample *= 2
            return sample
        }
        private const val PDF_SOURCES_DIR = "pdf_sources"

        /**
         * Pure helper (unit-tested): a stored PDF may be deleted only when no page references it
         * and it is old enough that an import still in progress cannot be about to reference it.
         */
        fun isUnreferencedPdfSource(
            path: String,
            referenced: Set<String>,
            lastModifiedMs: Long,
            nowMs: Long,
            minAgeMs: Long = ORPHAN_DIR_MIN_AGE_MS
        ): Boolean = path !in referenced && nowMs - lastModifiedMs >= minAgeMs

        /** Doc directories younger than this are never treated as orphans (import may be in flight). */
        const val ORPHAN_DIR_MIN_AGE_MS = 6L * 60L * 60L * 1000L

        /**
         * Pure helper (unit-tested): a `doc_<id>` directory is an orphan only when its id is not in
         * the database AND it has not been touched recently, so a document that is still being
         * imported (row inserted after the id snapshot was taken) can never be deleted.
         */
        fun isOrphanDocDirectory(
            dirName: String,
            validDocIds: Set<Long>,
            lastModifiedMs: Long,
            nowMs: Long,
            minAgeMs: Long = ORPHAN_DIR_MIN_AGE_MS
        ): Boolean {
            if (!dirName.startsWith("doc_")) return false
            if (nowMs - lastModifiedMs < minAgeMs) return false
            val id = dirName.removePrefix("doc_").toLongOrNull()
            return id == null || id <= 0L || id !in validDocIds
        }

        /**
         * Pure-Kotlin helper (unit-tested):
         * When [lockPortrait] is true (e.g., Direct Camera held flat above a desk), prevents
         * gravity sensor overshoot from flipping portrait pages 180 degrees upside down.
         */
        fun normalizePortraitExif(orientation: Int, lockPortrait: Boolean): Int {
            if (!lockPortrait) return orientation
            return when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_270 -> ExifInterface.ORIENTATION_ROTATE_90
                ExifInterface.ORIENTATION_ROTATE_180 -> ExifInterface.ORIENTATION_NORMAL
                else -> orientation
            }
        }

        /**
         * Pure function (unit-tested): whether a staged source file can be kept byte for byte as
         * the Auto-clean `src_*.jpg` instead of re-encoding the decoded photo. True only for a
         * JPEG that restore ([restorePageSource] decodes with EXIF applied and no portrait lock)
         * turns into exactly the pixels the import used: same orientation and no downscale.
         */
        fun canKeepSourceVerbatim(
            isJpeg: Boolean,
            rawOrientation: Int,
            applyExif: Boolean,
            lockPortrait: Boolean,
            fileWidth: Int,
            fileHeight: Int,
            decodedWidth: Int,
            decodedHeight: Int
        ): Boolean {
            if (!isJpeg || fileWidth <= 0 || fileHeight <= 0) return false
            fun plain(o: Int) = if (o == ExifInterface.ORIENTATION_UNDEFINED) ExifInterface.ORIENTATION_NORMAL else o
            val used = plain(normalizePortraitExif(if (applyExif) rawOrientation else ExifInterface.ORIENTATION_NORMAL, lockPortrait))
            val restored = plain(rawOrientation)
            if (used != restored) return false
            val swaps = used == ExifInterface.ORIENTATION_ROTATE_90 || used == ExifInterface.ORIENTATION_ROTATE_270 ||
                used == ExifInterface.ORIENTATION_TRANSPOSE || used == ExifInterface.ORIENTATION_TRANSVERSE
            val w = if (swaps) fileHeight else fileWidth
            val h = if (swaps) fileWidth else fileHeight
            return w == decodedWidth && h == decodedHeight
        }
    }

    private val scansRoot: File get() = File(context.filesDir, "scans").apply { mkdirs() }
    val exportsCacheDir: File get() = File(context.cacheDir, "exports").apply { mkdirs() }
    val cameraTempDir: File get() = File(context.cacheDir, "camera_tmp").apply { mkdirs() }
    private val coilCacheDir: File get() = File(context.cacheDir, "image_cache")
    private val progressDir: File get() = File(context.cacheDir, "progress").apply { mkdirs() }

    /** Content-addressed store of imported PDFs (shared by every page copied from them). */
    private val pdfSourcesDir: File get() = File(scansRoot, PDF_SOURCES_DIR).apply { mkdirs() }

    private fun docDir(docId: Long): File = File(scansRoot, "doc_$docId").apply { mkdirs() }

    /**
     * Decodes a URI respecting [applyExif] and [lockPortrait] into a temporary JPEG in [cameraTempDir].
     * Used by ID Card composition to avoid polluting permanent scan storage.
     */
    suspend fun decodeUriToTempJpeg(
        sourceUri: Uri,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): File? = withContext(Dispatchers.IO) {
        val decoded = decodeUriSafely(
            uri = sourceUri,
            maxDimension = MAX_STORAGE_DIMENSION,
            applyExif = applyExif,
            lockPortrait = lockPortrait
        ) ?: return@withContext null

        val tempFile = File(cameraTempDir, "id_side_${UUID.randomUUID().toString().take(12)}.jpg")
        try {
            writeJpeg(decoded, tempFile, quality = 95)
            tempFile
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        } finally {
            decoded.recycle()
        }
    }

    /**
     * Imports one photo / scanner page. With [autoEnhance] (Auto-clean) the decoded photo is kept
     * as `src_*.jpg` so the page can be restored, then edge-detected, straightened and given the
     * Enhanced filter. [reporter] receives each visible step with small preview images.
     */
    suspend fun importUriToPageFiles(
        docId: Long,
        sourceUri: Uri,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        orientation: PageOrientationCorrector.OrientationSession? = null,
        reporter: PageStageReporter? = null
    ): PageFileSet? = withContext(Dispatchers.IO) {
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")
        val srcFile = File(dir, "src_$token.jpg")

        val timer = StageTimer()
        val staged = stageUri(sourceUri) ?: return@withContext null
        try {
            coroutineScope {
                // Auto-clean finds the sheet on a reduced JPEG decode while the full photo decodes
                val early = if (autoEnhance) {
                    async(Dispatchers.Default) {
                        runCatching { detectOnReducedJpeg(staged, applyExif, lockPortrait) }.getOrNull()
                    }
                } else {
                    null
                }
                val decoded = decodeFileSafely(staged, MAX_STORAGE_DIMENSION, applyExif, lockPortrait)
                if (decoded == null) {
                    early?.cancel()
                    return@coroutineScope null
                }
                if (autoEnhance) keepSourceIfVerbatim(staged, decoded, applyExif, lockPortrait, srcFile)
                timer.lap("decode")
                buildPageFiles(
                    decoded, early, autoEnhance, orientation, reporter, timer,
                    origFile, procFile, thumbFile, srcFile
                )
            }
        } finally {
            staged.delete()
        }
    }

    /** Sheet detection result of the reduced decode; [quad] is null when no sheet was seen. */
    private class EarlyDetection(val quad: NormalizedQuad?)

    /**
     * Detects the sheet on a DCT-reduced decode of a JPEG [file] (1/2..1/8 scale, orientation
     * applied exactly like the full decode). Null when the file is not a JPEG or is too small
     * for the reduced decode to help; the caller then detects on the full photo.
     */
    private fun detectOnReducedJpeg(file: File, applyExif: Boolean, lockPortrait: Boolean): EarlyDetection? {
        val isJpeg = file.inputStream().use { it.read() == 0xFF && it.read() == 0xD8 && it.read() == 0xFF }
        if (!isJpeg) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = detectionSampleSize(bounds.outWidth, bounds.outHeight)
        if (sample < 2) return null
        val raw = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        val reduced = applyExifAndScale(raw, exifOrientation(file, applyExif, lockPortrait), Int.MAX_VALUE)
        try {
            val w = reduced.width
            val h = reduced.height
            val pixels = IntArray(w * h)
            reduced.getPixels(pixels, 0, w, 0, 0, w, h)
            return EarlyDetection(AutoDocumentDetector.detect(pixels, w, h))
        } finally {
            reduced.recycle()
        }
    }

    private suspend fun buildPageFiles(
        decoded: Bitmap,
        early: Deferred<EarlyDetection?>?,
        autoEnhance: Boolean,
        orientation: PageOrientationCorrector.OrientationSession?,
        reporter: PageStageReporter?,
        timer: StageTimer,
        origFile: File,
        procFile: File,
        thumbFile: File,
        srcFile: File
    ): PageFileSet? {
        val owned = ArrayList<Bitmap>(3).apply { add(decoded) }
        val written = ArrayList<File>(4)
        if (srcFile.exists()) written += srcFile
        var success = false
        try {
            val preview = reporter?.let { writeProgressPreview(decoded) }
            reporter?.report(ImportStage.PREPARING, preview)

            var base = decoded
            var quad: NormalizedQuad? = null
            var enhanced: Bitmap? = null
            var resultPreview: String? = null
            if (autoEnhance) {
                if (!srcFile.exists()) {
                    written += srcFile
                    writeJpeg(decoded, srcFile, quality = 95)
                }
                timer.lap("keep source")
                reporter?.report(ImportStage.DETECTING, preview)
                val found = early?.await()
                quad = if (found != null) found.quad else AutoDocumentDetector.detectDocumentQuad(decoded)
                timer.lap("detect")
                if (quad != null) {
                    reporter?.report(ImportStage.CROPPING, preview, quad = quad)
                    base = PerspectiveCropEngine.warpCrop(decoded, quad)
                    owned += base
                    decoded.recycle() // keep at most two full-size bitmaps alive
                    timer.lap("crop")
                }
                enhanced = ImageFilterEngine.processBitmap(base, PageFilterType.ENHANCED, 0)
                timer.lap("enhance")
                owned += enhanced
                resultPreview = reporter?.let { writeProgressPreview(enhanced) }
                reporter?.report(ImportStage.ENHANCING, preview, resultPreview, quad)
            }

            var rotation = 0
            if (orientation != null) {
                reporter?.report(ImportStage.ORIENTATION, preview, resultPreview, quad)
                // Auto-clean already looked for the sheet: the page is the sheet (or none was seen)
                rotation = orientation.detectRotation(base, findSheet = !autoEnhance)
                timer.lap("orientation")
                if (rotation != 0) {
                    reporter?.report(ImportStage.ORIENTATION, preview, resultPreview, quad, turnDegrees = rotation)
                }
            }
            reporter?.report(ImportStage.SAVING, preview, resultPreview, quad, turnDegrees = rotation)

            val targetFilter = if (autoEnhance) PageFilterType.ENHANCED else PageFilterType.ORIGINAL
            written += origFile
            written += procFile
            written += thumbFile
            // The straightened Auto-clean crop is written once here (the photo itself is kept as src)
            writeJpeg(base, origFile, quality = if (autoEnhance) AUTO_CLEAN_JPEG_QUALITY else 96)
            if (targetFilter == PageFilterType.ORIGINAL && rotation == 0) {
                atomicCopyFile(origFile, procFile)
                writeThumbnail(base, thumbFile)
            } else {
                val processed = if (rotation == 0 && enhanced != null) {
                    enhanced
                } else if (enhanced != null) {
                    // Quarter turns only move pixels: turn the finished page instead of enhancing again
                    ImageFilterEngine.rotateBitmap(enhanced, rotation).also {
                        owned += it
                        enhanced.recycle()
                    }
                } else {
                    ImageFilterEngine.processBitmap(base, targetFilter, rotation).also { owned += it }
                }
                writeJpeg(processed, procFile, quality = processedJpegQuality(targetFilter))
                writeThumbnail(processed, thumbFile)
            }
            timer.lap("save")
            timer.log("import page")
            success = true
            return PageFileSet(
                originalPath = origFile.absolutePath,
                processedPath = procFile.absolutePath,
                thumbPath = thumbFile.absolutePath,
                appliedFilter = targetFilter,
                rotationDegrees = rotation,
                sourcePath = if (autoEnhance) srcFile.absolutePath else null
            )
        } finally {
            owned.forEach { if (!it.isRecycled) it.recycle() }
            if (!success) written.forEach { it.delete() }
        }
    }

    /**
     * Undo Auto-clean: puts the kept uncropped photo back as the page original (Original filter,
     * same display rotation, so an upside-down fix still applies) and removes the kept copy.
     * Returns false when there is nothing to restore.
     */
    suspend fun restorePageSource(page: PageEntity): Boolean = withContext(Dispatchers.IO) {
        val src = page.sourcePath?.let(::File)?.takeIf { it.exists() } ?: return@withContext false
        val decoded = decodeFileSafely(src, maxDimension = MAX_STORAGE_DIMENSION) ?: return@withContext false
        try {
            stageAndCommitPageFiles(page, decoded, PageFilterType.ORIGINAL, page.rotationDegrees)
        } finally {
            decoded.recycle()
        }
        src.delete()
        true
    }

    /** Small JPEG of [bitmap] for the processing animation (cache only, never a page file). */
    private fun writeProgressPreview(bitmap: Bitmap): String? = runCatching {
        val small = scaleBitmapCopy(bitmap, maxDim = 900)
        try {
            val file = File(progressDir, "prev_${UUID.randomUUID().toString().take(10)}.jpg")
            writeJpeg(small, file, quality = 82)
            file.absolutePath
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }.getOrNull()

    /** Small preview of an already-encoded page image (e.g. a rendered PDF page). */
    fun writeProgressPreview(file: File): String? {
        val bmp = decodeFileSafely(file, maxDimension = 900) ?: return null
        return try {
            writeProgressPreview(bmp)
        } finally {
            bmp.recycle()
        }
    }

    fun clearProgressPreviews() {
        progressDir.listFiles()?.forEach { it.delete() }
    }

    suspend fun importFileToPageFiles(
        docId: Long,
        sourceFile: File,
        filterType: PageFilterType = PageFilterType.ORIGINAL,
        preserveSourceJpeg: Boolean = false
    ): PageFileSet? = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) return@withContext null
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")

        try {
            if (preserveSourceJpeg && filterType == PageFilterType.ORIGINAL) {
                val thumbSource = decodeFileSafely(sourceFile, maxDimension = 420)
                    ?: return@withContext null
                try {
                    atomicCopyFile(sourceFile, origFile)
                    atomicCopyFile(sourceFile, procFile)
                    writeThumbnail(thumbSource, thumbFile)
                } finally {
                    thumbSource.recycle()
                }
            } else {
                val decoded = decodeFileSafely(sourceFile, maxDimension = MAX_STORAGE_DIMENSION)
                    ?: return@withContext null
                try {
                    writeJpeg(decoded, origFile, quality = 96)
                    if (filterType == PageFilterType.ORIGINAL) {
                        atomicCopyFile(origFile, procFile)
                        writeThumbnail(decoded, thumbFile)
                    } else {
                        val filtered = ImageFilterEngine.processBitmap(decoded, filterType, 0)
                        try {
                            writeJpeg(filtered, procFile, quality = processedJpegQuality(filterType))
                            writeThumbnail(filtered, thumbFile)
                        } finally {
                            filtered.recycle()
                        }
                    }
                } finally {
                    decoded.recycle()
                }
            }
        } catch (t: Throwable) {
            origFile.delete()
            procFile.delete()
            thumbFile.delete()
            throw t
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = filterType
        )
    }

    suspend fun copyPageFilesToDoc(docId: Long, sourcePage: PageEntity): PageFileSet? = withContext(Dispatchers.IO) {
        val srcOrig = File(sourcePage.originalPath)
        val srcProc = File(sourcePage.processedPath)
        val srcThumb = File(sourcePage.thumbPath)
        if (!srcOrig.exists() || !srcProc.exists()) return@withContext null

        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")

        val srcSource = sourcePage.sourcePath?.let(::File)?.takeIf { it.exists() }
        val sourceFile = srcSource?.let { File(dir, "src_$token.jpg") }

        try {
            atomicCopyFile(srcOrig, origFile)
            atomicCopyFile(srcProc, procFile)
            if (srcSource != null && sourceFile != null) atomicCopyFile(srcSource, sourceFile)
            if (srcThumb.exists()) {
                atomicCopyFile(srcThumb, thumbFile)
            } else {
                val fallback = decodeFileSafely(procFile, maxDimension = 420)
                if (fallback != null) {
                    try {
                        writeThumbnail(fallback, thumbFile)
                    } finally {
                        fallback.recycle()
                    }
                }
            }
        } catch (t: Throwable) {
            origFile.delete()
            procFile.delete()
            thumbFile.delete()
            sourceFile?.delete()
            throw t
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = PageFilterType.fromString(sourcePage.filterType),
            sourcePath = sourceFile?.absolutePath
        )
    }

    suspend fun rerenderProcessedPage(
        originalPath: String,
        processedPath: String,
        thumbPath: String,
        filterType: PageFilterType,
        rotationDegrees: Int
    ): Boolean = withContext(Dispatchers.IO) {
        val origFile = File(originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION)
            ?: return@withContext false
        val processed = try {
            ImageFilterEngine.processBitmap(source, filterType, rotationDegrees)
        } finally {
            source.recycle()
        }

        try {
            writeJpeg(processed, File(processedPath), quality = processedJpegQuality(filterType))
            writeThumbnail(processed, File(thumbPath))
            true
        } finally {
            processed.recycle()
        }
    }

    suspend fun applyManualCrop(
        page: PageEntity,
        quad: NormalizedQuad
    ): Boolean = withContext(Dispatchers.IO) {
        val origFile = File(page.originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION)
            ?: return@withContext false

        val oriented = try {
            if (page.rotationDegrees % 360 != 0) {
                ImageFilterEngine.rotateBitmap(source, page.rotationDegrees)
            } else {
                source
            }
        } finally {
            if (page.rotationDegrees % 360 != 0) {
                source.recycle()
            }
        }

        val cropped = try {
            PerspectiveCropEngine.warpCrop(oriented, quad)
        } finally {
            oriented.recycle()
        }

        try {
            stageAndCommitPageFiles(page, cropped)
            true
        } finally {
            cropped.recycle()
        }
    }

    suspend fun applyRedactionsToPage(
        page: PageEntity,
        regions: List<NormalizedRect>
    ): Boolean = withContext(Dispatchers.IO) {
        val origFile = File(page.originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION)
            ?: return@withContext false

        val oriented = try {
            if (page.rotationDegrees % 360 != 0) {
                ImageFilterEngine.rotateBitmap(source, page.rotationDegrees)
            } else {
                source
            }
        } finally {
            if (page.rotationDegrees % 360 != 0) {
                source.recycle()
            }
        }

        val redacted = try {
            RedactEngine.applyRedactions(oriented, regions)
        } finally {
            oriented.recycle()
        }

        try {
            stageAndCommitPageFiles(page, redacted)
            // Clear cached export artifacts so pre-redaction exports cannot linger
            exportsCacheDir.listFiles()?.forEach { file ->
                if (!file.name.endsWith(".apk", ignoreCase = true)) {
                    file.deleteRecursively()
                }
            }
            true
        } finally {
            redacted.recycle()
        }
    }

    /** The user's saved signature (transparent PNG, black ink), kept privately in the app. */
    val signatureFile: File get() = File(File(context.filesDir, "signatures").apply { mkdirs() }, "signature.png")

    /** Saves [bitmap] as the user's signature, replacing the previous one atomically. */
    suspend fun saveSignature(bitmap: Bitmap): File = withContext(Dispatchers.IO) {
        val target = signatureFile
        val tmp = File(target.parentFile, ".signature.${UUID.randomUUID().toString().take(6)}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("Failed to encode signature")
            }
            replaceAtomically(tmp, target)
        } finally {
            tmp.delete()
        }
        target
    }

    fun deleteSignature() {
        signatureFile.delete()
    }

    /** Bakes pen, highlighter, arrows, text and signatures into the page (like crop and redact). */
    suspend fun applyMarkupToPage(page: PageEntity, markups: List<Markup>): Boolean = withContext(Dispatchers.IO) {
        val source = decodeFileSafely(File(page.originalPath), maxDimension = MAX_STORAGE_DIMENSION)
            ?: return@withContext false
        val oriented = try {
            if (page.rotationDegrees % 360 != 0) ImageFilterEngine.rotateBitmap(source, page.rotationDegrees) else source
        } finally {
            if (page.rotationDegrees % 360 != 0) source.recycle()
        }
        val marked = try {
            MarkupEngine.render(oriented, markups) { path ->
                runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
            }
        } finally {
            oriented.recycle()
        }
        try {
            stageAndCommitPageFiles(page, marked)
            true
        } finally {
            marked.recycle()
        }
    }

    /** Fills the areas painted with the eraser from the paper around them, baked in like markup. */
    suspend fun applyEraseToPage(page: PageEntity, strokes: List<EraseStroke>): Boolean = withContext(Dispatchers.IO) {
        val source = decodeFileSafely(File(page.originalPath), maxDimension = MAX_STORAGE_DIMENSION)
            ?: return@withContext false
        val oriented = try {
            if (page.rotationDegrees % 360 != 0) ImageFilterEngine.rotateBitmap(source, page.rotationDegrees) else source
        } finally {
            if (page.rotationDegrees % 360 != 0) source.recycle()
        }
        val erased = try {
            PageEraser.erase(oriented, strokes)
        } finally {
            oriented.recycle()
        }
        try {
            stageAndCommitPageFiles(page, erased)
            true
        } finally {
            erased.recycle()
        }
    }

    /**
     * Straightens the curved text lines of [page] with [field], measured on a [fieldWidth]-pixel
     * wide preview of the same page (scaled to the stored size here). Baked into the original
     * like a crop.
     */
    suspend fun applyFlattenToPage(page: PageEntity, field: DewarpField, fieldWidth: Int): Boolean = withContext(Dispatchers.IO) {
        if (fieldWidth <= 0) return@withContext false
        val source = decodeFileSafely(File(page.originalPath), maxDimension = MAX_STORAGE_DIMENSION)
            ?: return@withContext false
        val oriented = try {
            if (page.rotationDegrees % 360 != 0) ImageFilterEngine.rotateBitmap(source, page.rotationDegrees) else source
        } finally {
            if (page.rotationDegrees % 360 != 0) source.recycle()
        }
        val flattened = try {
            PageFlattener.apply(oriented, field.scaled(oriented.width.toFloat() / fieldWidth))
        } finally {
            oriented.recycle()
        }
        try {
            stageAndCommitPageFiles(page, flattened)
            true
        } finally {
            flattened.recycle()
        }
    }

    /**
     * Splits [page] vertically into two pages. Writes the second half completely before atomically
     * replacing [page]'s files with the first half so a mid-operation failure never loses page 2.
     */
    suspend fun splitPageIntoTwoFiles(
        docId: Long,
        page: PageEntity,
        splitRatio: Float,
        rtlOrder: Boolean
    ): PageFileSet? = withContext(Dispatchers.IO) {
        val origFile = File(page.originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION) ?: return@withContext null

        val oriented = try {
            if (page.rotationDegrees % 360 != 0) {
                ImageFilterEngine.rotateBitmap(source, page.rotationDegrees)
            } else {
                source
            }
        } finally {
            if (page.rotationDegrees % 360 != 0) {
                source.recycle()
            }
        }

        val (firstBmp, secondBmp) = try {
            BookSplitEngine.splitBitmap(oriented, splitRatio, rtlOrder)
        } finally {
            oriented.recycle()
        }

        val filter = PageFilterType.fromString(page.filterType)
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val secondOrig = File(dir, "orig_$token.jpg")
        val secondProc = File(dir, "proc_$token.jpg")
        val secondThumb = File(dir, "thumb_$token.jpg")

        try {
            // 1. Write new page files for second half FIRST so original stays intact if this fails
            writeJpeg(secondBmp, secondOrig, quality = 96)
            val secondProcessed = ImageFilterEngine.processBitmap(secondBmp, filter, 0)
            try {
                writeJpeg(secondProcessed, secondProc, quality = processedJpegQuality(filter))
                writeThumbnail(secondProcessed, secondThumb)
            } finally {
                secondProcessed.recycle()
            }

            // 2. Replace existing page with first half only once all of its files are fully staged
            stageAndCommitPageFiles(page, firstBmp)

            PageFileSet(
                originalPath = secondOrig.absolutePath,
                processedPath = secondProc.absolutePath,
                thumbPath = secondThumb.absolutePath,
                appliedFilter = filter
            )
        } catch (t: Throwable) {
            secondOrig.delete()
            secondProc.delete()
            secondThumb.delete()
            throw t
        } finally {
            firstBmp.recycle()
            secondBmp.recycle()
        }
    }

    /**
     * Encodes the new baked original plus its processed render and thumbnail into temp files first,
     * and only then swaps all three into place. A failure while encoding (e.g. OOM) leaves the page
     * untouched, so the database rotation can never get out of step with the stored original.
     */
    private fun stageAndCommitPageFiles(
        page: PageEntity,
        bakedOriginal: Bitmap,
        filterOverride: PageFilterType? = null,
        rotationDegrees: Int = 0
    ) {
        val staged = ArrayList<Pair<File, File>>(3)
        try {
            staged += stageJpeg(bakedOriginal, File(page.originalPath), quality = 96)
            val filter = filterOverride ?: PageFilterType.fromString(page.filterType)
            val filtered = ImageFilterEngine.processBitmap(bakedOriginal, filter, rotationDegrees = rotationDegrees)
            try {
                staged += stageJpeg(filtered, File(page.processedPath), quality = processedJpegQuality(filter))
                val thumb = scaleBitmapCopy(filtered, maxDim = 420)
                try {
                    staged += stageJpeg(thumb, File(page.thumbPath), quality = 80)
                } finally {
                    if (thumb !== filtered) thumb.recycle()
                }
            } finally {
                filtered.recycle()
            }
        } catch (t: Throwable) {
            staged.forEach { (tmp, _) -> tmp.delete() }
            throw t
        }
        staged.forEach { (tmp, target) -> replaceAtomically(tmp, target) }
    }

    private fun stageJpeg(bitmap: Bitmap, target: File, quality: Int): Pair<File, File> {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.${UUID.randomUUID().toString().take(6)}.stage")
        try {
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                    throw IOException("Failed to encode JPEG to ${target.name}")
                }
                out.flush()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        return tmp to target
    }

    /** Bytes used by one document's page files (shared PDF sources not counted). */
    fun documentSizeBytes(docId: Long): Long = directorySize(File(scansRoot, "doc_$docId"))

    /** A new, unused page file path inside [docId]'s folder, e.g. kind "orig" -> orig_<token>.jpg. */
    fun newPageFile(docId: Long, kind: String): File =
        File(docDir(docId), "${kind}_${UUID.randomUUID().toString().take(12)}.jpg")

    fun deleteDocumentFiles(docId: Long) {
        File(scansRoot, "doc_$docId").deleteRecursively()
    }

    /** Removes the files of a page that was written but never stored in the database. */
    fun deletePageFiles(files: PageFileSet) {
        File(files.originalPath).delete()
        File(files.processedPath).delete()
        File(files.thumbPath).delete()
        files.sourcePath?.let { File(it).delete() }
    }

    /** Photos of one import of [pageCount] pages to process at the same time on this device. */
    fun importParallelism(pageCount: Int): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 1
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return ImportParallelism.pagesAtOnce(
            pageCount = pageCount,
            cores = Runtime.getRuntime().availableProcessors(),
            totalRamBytes = info.totalMem,
            lowRamDevice = am.isLowRamDevice,
            sdkInt = Build.VERSION.SDK_INT
        )
    }

    fun deletePageFiles(page: PageEntity) {
        File(page.originalPath).delete()
        File(page.processedPath).delete()
        File(page.thumbPath).delete()
        page.sourcePath?.let { File(it).delete() }
    }

    /** Deletes the kept Auto-clean photo (e.g. after a redaction, which must stay irreversible). */
    fun deleteSourceFile(path: String?) {
        path?.let { File(it).delete() }
    }

    /**
     * Copies [pdf] into the content-addressed store and returns the stored file plus whether it
     * was newly created (an identical PDF imported earlier is reused, never duplicated).
     */
    fun storePdfSource(pdf: File): Pair<File, Boolean> {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        pdf.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val name = digest.digest().joinToString("") { "%02x".format(it) } + ".pdf"
        val target = File(pdfSourcesDir, name)
        if (target.exists() && target.length() == pdf.length()) {
            target.setLastModified(System.currentTimeMillis())
            return target to false
        }
        atomicCopyFile(pdf, target)
        return target to true
    }

    /** Removes stored PDFs that no page references any more. */
    suspend fun cleanUnreferencedPdfSources(referenced: Set<String>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        pdfSourcesDir.listFiles()?.forEach { file ->
            if (file.isFile && isUnreferencedPdfSource(file.absolutePath, referenced, file.lastModified(), now)) {
                file.delete()
            }
        }
    }

    fun createCameraTempFile(): File {
        return File(cameraTempDir, "cam_${UUID.randomUUID().toString().take(12)}.jpg")
    }

    suspend fun cleanOrphanedTempFiles(olderThanMs: Long = 12L * 60L * 60L * 1000L) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        listOf(exportsCacheDir, cameraTempDir, progressDir).forEach { dir ->
            dir.listFiles()?.forEach { file ->
                if (now - file.lastModified() > olderThanMs) {
                    file.deleteRecursively()
                }
            }
        }
    }

    suspend fun cleanOrphanedDocDirectories(validDocIds: Set<Long>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        scansRoot.listFiles()?.forEach { entry ->
            if (entry.isDirectory && isOrphanDocDirectory(entry.name, validDocIds, newestModified(entry), now)) {
                entry.deleteRecursively()
            }
        }
    }

    private fun newestModified(dir: File): Long {
        var newest = dir.lastModified()
        dir.listFiles()?.forEach { if (it.lastModified() > newest) newest = it.lastModified() }
        return newest
    }

    suspend fun clearAllTempCache() = withContext(Dispatchers.IO) {
        listOf(exportsCacheDir, cameraTempDir, coilCacheDir, progressDir).forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.deleteRecursively() }
            }
        }
    }

    suspend fun calculateStorageStats(): StorageStats = withContext(Dispatchers.IO) {
        val docsBytes = directorySize(scansRoot)
        val cacheBytes = directorySize(exportsCacheDir) +
            directorySize(cameraTempDir) +
            directorySize(coilCacheDir) +
            directorySize(progressDir)
        var keptBytes = 0L
        scansRoot.walkTopDown().forEach {
            if (it.isFile && it.name.startsWith("src_") && it.name.endsWith(".jpg")) keptBytes += it.length()
        }
        StorageStats(documentsBytes = docsBytes, cacheBytes = cacheBytes, keptOriginalsBytes = keptBytes)
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { if (it.isFile) sum += it.length() }
        return sum
    }

    /** Copies [uri] into a temporary file the caller deletes; null when it cannot be read. */
    private fun stageUri(uri: Uri): File? {
        val stagedFile = File(cameraTempDir, "uri_${UUID.randomUUID().toString().take(12)}.tmp")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
                true
            } ?: false
        }.getOrDefault(false)
        if (!copied || !stagedFile.exists() || stagedFile.length() == 0L) {
            stagedFile.delete()
            return null
        }
        return stagedFile
    }

    private fun decodeUriSafely(
        uri: Uri,
        maxDimension: Int,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): Bitmap? {
        val stagedFile = stageUri(uri) ?: return null
        return try {
            decodeFileSafely(
                file = stagedFile,
                maxDimension = maxDimension,
                applyExif = applyExif,
                lockPortrait = lockPortrait
            )
        } finally {
            stagedFile.delete()
        }
    }

    /** Copies [staged] to [target] when it decodes to exactly [decoded] (see [canKeepSourceVerbatim]). */
    private fun keepSourceIfVerbatim(staged: File, decoded: Bitmap, applyExif: Boolean, lockPortrait: Boolean, target: File) {
        runCatching {
            val isJpeg = staged.inputStream().use { input ->
                input.read() == 0xFF && input.read() == 0xD8 && input.read() == 0xFF
            }
            val raw = ExifInterface(staged.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(staged.absolutePath, bounds)
            if (canKeepSourceVerbatim(
                    isJpeg, raw, applyExif, lockPortrait,
                    bounds.outWidth, bounds.outHeight, decoded.width, decoded.height
                )
            ) {
                atomicCopyFile(staged, target)
            }
        }.onFailure { target.delete() }
    }

    private fun decodeFileSafely(
        file: File,
        maxDimension: Int,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): Bitmap? {
        if (!file.exists()) return null
        val orientation = exifOrientation(file, applyExif, lockPortrait)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return applyExifAndScale(raw, orientation, maxDimension)
    }

    /** EXIF orientation the decode applies to [file] (normal when [applyExif] is off). */
    private fun exifOrientation(file: File, applyExif: Boolean, lockPortrait: Boolean): Int {
        val rawOrientation = if (applyExif) {
            runCatching {
                ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }
        return normalizePortraitExif(rawOrientation, lockPortrait)
    }

    private fun computeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= maxDim || h / 2 >= maxDim || w.toLong() * h.toLong() > 20_000_000L) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }

    private fun applyExifAndScale(bitmap: Bitmap, orientation: Int, maxDim: Int): Bitmap {
        val currentMax = max(bitmap.width, bitmap.height)
        val needsScale = currentMax > maxDim
        val needsExif = orientation != ExifInterface.ORIENTATION_NORMAL &&
            orientation != ExifInterface.ORIENTATION_UNDEFINED
        if (!needsScale && !needsExif) return bitmap

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }
        if (needsScale) {
            val ratio = maxDim.toFloat() / currentMax.toFloat()
            matrix.postScale(ratio, ratio)
        }

        return try {
            val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (transformed !== bitmap) bitmap.recycle()
            transformed
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }

    private fun writeThumbnail(source: Bitmap, outFile: File) {
        val thumb = scaleBitmapCopy(source, maxDim = 420)
        try {
            writeJpeg(thumb, outFile, quality = 80)
        } finally {
            if (thumb !== source) thumb.recycle()
        }
    }

    private fun scaleBitmapCopy(source: Bitmap, maxDim: Int): Bitmap {
        val currentMax = max(source.width, source.height)
        if (currentMax <= maxDim) return source
        val ratio = maxDim.toFloat() / currentMax.toFloat()
        val newW = (source.width * ratio).roundToInt().coerceAtLeast(1)
        val newH = (source.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    private fun writeJpeg(bitmap: Bitmap, file: File, quality: Int) {
        file.parentFile?.mkdirs()
        val tmpFile = File(file.parentFile, ".${file.name}.${UUID.randomUUID().toString().take(6)}.tmp")
        try {
            FileOutputStream(tmpFile).use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (!ok) throw IOException("Failed to encode JPEG to ${file.name}")
                out.flush()
            }
            replaceAtomically(tmpFile, file)
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    private fun atomicCopyFile(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val tmpFile = File(dst.parentFile, ".${dst.name}.${UUID.randomUUID().toString().take(6)}.tmp")
        try {
            src.copyTo(tmpFile, overwrite = true)
            replaceAtomically(tmpFile, dst)
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    private fun replaceAtomically(tmpFile: File, targetFile: File) {
        if (tmpFile.renameTo(targetFile)) return
        if (targetFile.exists()) {
            targetFile.delete()
            if (tmpFile.renameTo(targetFile)) return
        }
        tmpFile.copyTo(targetFile, overwrite = true)
        tmpFile.delete()
    }
}
