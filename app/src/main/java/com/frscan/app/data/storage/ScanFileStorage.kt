package com.frscan.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.frscan.app.data.db.PageEntity
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.BookSplitEngine
import com.frscan.app.engine.ImageFilterEngine
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PageOrientationCorrector
import com.frscan.app.engine.PerspectiveCropEngine
import com.frscan.app.engine.RedactEngine
import kotlinx.coroutines.Dispatchers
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
    val rotationDegrees: Int = 0
)

data class StorageStats(
    val documentsBytes: Long,
    val cacheBytes: Long
)

data class PreparedCropSource(
    val tempFile: File,
    val detectedQuad: NormalizedQuad
)

class ScanFileStorage(private val context: Context) {

    companion object {
        private const val MAX_STORAGE_DIMENSION = 3600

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
    }

    private val scansRoot: File get() = File(context.filesDir, "scans").apply { mkdirs() }
    val exportsCacheDir: File get() = File(context.cacheDir, "exports").apply { mkdirs() }
    val cameraTempDir: File get() = File(context.cacheDir, "camera_tmp").apply { mkdirs() }
    private val coilCacheDir: File get() = File(context.cacheDir, "image_cache")

    private fun docDir(docId: Long): File = File(scansRoot, "doc_$docId").apply { mkdirs() }

    suspend fun prepareTempImageForCrop(
        sourceUri: Uri,
        lockPortrait: Boolean
    ): PreparedCropSource? = withContext(Dispatchers.IO) {
        val decoded = decodeUriSafely(
            uri = sourceUri,
            maxDimension = MAX_STORAGE_DIMENSION,
            applyExif = true,
            lockPortrait = lockPortrait
        ) ?: return@withContext null

        val tempFile = File(cameraTempDir, "crop_src_${UUID.randomUUID().toString().take(10)}.jpg")
        try {
            writeJpeg(decoded, tempFile, quality = 96)
            val quad = runCatching { AutoDocumentDetector.detectDocumentQuad(decoded) }.getOrNull()
                ?: NormalizedQuad()
            PreparedCropSource(tempFile = tempFile, detectedQuad = quad)
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        } finally {
            decoded.recycle()
        }
    }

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

    suspend fun importCroppedFileToPageFiles(
        docId: Long,
        sourceFile: File,
        quad: NormalizedQuad,
        applyEnhancedFilter: Boolean = true
    ): PageFileSet? = withContext(Dispatchers.IO) {
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")

        val decoded = decodeFileSafely(sourceFile, maxDimension = MAX_STORAGE_DIMENSION) ?: return@withContext null
        val cropped = try {
            PerspectiveCropEngine.warpCrop(decoded, quad)
        } finally {
            decoded.recycle()
        }

        val targetFilter = if (applyEnhancedFilter) PageFilterType.ENHANCED else PageFilterType.ORIGINAL
        try {
            writeJpeg(cropped, origFile, quality = 96)
            if (targetFilter == PageFilterType.ORIGINAL) {
                atomicCopyFile(origFile, procFile)
                writeThumbnail(cropped, thumbFile)
            } else {
                val enhanced = ImageFilterEngine.processBitmap(cropped, targetFilter, 0)
                try {
                    writeJpeg(enhanced, procFile, quality = 95)
                    writeThumbnail(enhanced, thumbFile)
                } finally {
                    enhanced.recycle()
                }
            }
        } catch (t: Throwable) {
            origFile.delete()
            procFile.delete()
            thumbFile.delete()
            throw t
        } finally {
            cropped.recycle()
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = targetFilter
        )
    }

    suspend fun importUriToPageFiles(
        docId: Long,
        sourceUri: Uri,
        autoEnhance: Boolean = false,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false,
        orientation: PageOrientationCorrector.OrientationSession? = null
    ): PageFileSet? = withContext(Dispatchers.IO) {
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")

        val decoded = decodeUriSafely(
            uri = sourceUri,
            maxDimension = MAX_STORAGE_DIMENSION,
            applyExif = applyExif,
            lockPortrait = lockPortrait
        ) ?: return@withContext null

        val baseBitmap = if (autoEnhance) {
            val quad = try {
                AutoDocumentDetector.detectDocumentQuad(decoded)
            } catch (t: Throwable) {
                decoded.recycle()
                throw t
            }
            if (quad != null) {
                try {
                    PerspectiveCropEngine.warpCrop(decoded, quad)
                } finally {
                    decoded.recycle()
                }
            } else {
                decoded
            }
        } else {
            decoded
        }

        val targetFilter = if (autoEnhance) PageFilterType.ENHANCED else PageFilterType.ORIGINAL
        val rotation = try {
            if (orientation?.shouldRotate180(baseBitmap) == true) 180 else 0
        } catch (t: Throwable) {
            baseBitmap.recycle()
            throw t
        }

        try {
            writeJpeg(baseBitmap, origFile, quality = 96)
            if (targetFilter == PageFilterType.ORIGINAL && rotation == 0) {
                atomicCopyFile(origFile, procFile)
                writeThumbnail(baseBitmap, thumbFile)
            } else {
                val processed = ImageFilterEngine.processBitmap(baseBitmap, targetFilter, rotation)
                try {
                    writeJpeg(processed, procFile, quality = 95)
                    writeThumbnail(processed, thumbFile)
                } finally {
                    processed.recycle()
                }
            }
        } catch (t: Throwable) {
            origFile.delete()
            procFile.delete()
            thumbFile.delete()
            throw t
        } finally {
            baseBitmap.recycle()
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = targetFilter,
            rotationDegrees = rotation
        )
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
                            writeJpeg(filtered, procFile, quality = 95)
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

        try {
            atomicCopyFile(srcOrig, origFile)
            atomicCopyFile(srcProc, procFile)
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
            throw t
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = PageFilterType.fromString(sourcePage.filterType)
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
            writeJpeg(processed, File(processedPath), quality = 95)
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
                writeJpeg(secondProcessed, secondProc, quality = 95)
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
    private fun stageAndCommitPageFiles(page: PageEntity, bakedOriginal: Bitmap) {
        val staged = ArrayList<Pair<File, File>>(3)
        try {
            staged += stageJpeg(bakedOriginal, File(page.originalPath), quality = 96)
            val filtered = ImageFilterEngine.processBitmap(
                bakedOriginal,
                PageFilterType.fromString(page.filterType),
                rotationDegrees = 0
            )
            try {
                staged += stageJpeg(filtered, File(page.processedPath), quality = 95)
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

    fun deleteDocumentFiles(docId: Long) {
        File(scansRoot, "doc_$docId").deleteRecursively()
    }

    fun deletePageFiles(page: PageEntity) {
        File(page.originalPath).delete()
        File(page.processedPath).delete()
        File(page.thumbPath).delete()
    }

    fun createCameraTempFile(): File {
        return File(cameraTempDir, "cam_${UUID.randomUUID().toString().take(12)}.jpg")
    }

    suspend fun cleanOrphanedTempFiles(olderThanMs: Long = 12L * 60L * 60L * 1000L) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        listOf(exportsCacheDir, cameraTempDir).forEach { dir ->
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
        listOf(exportsCacheDir, cameraTempDir, coilCacheDir).forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.deleteRecursively() }
            }
        }
    }

    suspend fun calculateStorageStats(): StorageStats = withContext(Dispatchers.IO) {
        val docsBytes = directorySize(scansRoot)
        val cacheBytes = directorySize(exportsCacheDir) +
            directorySize(cameraTempDir) +
            directorySize(coilCacheDir)
        StorageStats(documentsBytes = docsBytes, cacheBytes = cacheBytes)
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { if (it.isFile) sum += it.length() }
        return sum
    }

    private fun decodeUriSafely(
        uri: Uri,
        maxDimension: Int,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): Bitmap? {
        val resolver = context.contentResolver
        val stagedFile = File(cameraTempDir, "uri_${UUID.randomUUID().toString().take(12)}.tmp")
        return try {
            val copied = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(stagedFile).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                    true
                } ?: false
            }.getOrDefault(false)
            if (!copied || !stagedFile.exists() || stagedFile.length() == 0L) {
                return null
            }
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

    private fun decodeFileSafely(
        file: File,
        maxDimension: Int,
        applyExif: Boolean = true,
        lockPortrait: Boolean = false
    ): Bitmap? {
        if (!file.exists()) return null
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
        val orientation = normalizePortraitExif(rawOrientation, lockPortrait)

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
