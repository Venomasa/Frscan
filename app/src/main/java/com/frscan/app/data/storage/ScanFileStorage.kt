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
import com.frscan.app.engine.PerspectiveCropEngine
import com.frscan.app.engine.RedactEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class PageFileSet(
    val originalPath: String,
    val processedPath: String,
    val thumbPath: String,
    val appliedFilter: PageFilterType = PageFilterType.ORIGINAL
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
            val quad = AutoDocumentDetector.detectDocumentQuad(decoded) ?: NormalizedQuad()
            PreparedCropSource(tempFile = tempFile, detectedQuad = quad)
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
                origFile.copyTo(procFile, overwrite = true)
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
        lockPortrait: Boolean = false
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
            val quad = AutoDocumentDetector.detectDocumentQuad(decoded)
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

        try {
            writeJpeg(baseBitmap, origFile, quality = 96)
            if (targetFilter == PageFilterType.ORIGINAL) {
                origFile.copyTo(procFile, overwrite = true)
                writeThumbnail(baseBitmap, thumbFile)
            } else {
                val enhanced = ImageFilterEngine.processBitmap(baseBitmap, targetFilter, 0)
                try {
                    writeJpeg(enhanced, procFile, quality = 95)
                    writeThumbnail(enhanced, thumbFile)
                } finally {
                    enhanced.recycle()
                }
            }
        } finally {
            baseBitmap.recycle()
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = targetFilter
        )
    }

    suspend fun importFileToPageFiles(
        docId: Long,
        sourceFile: File,
        filterType: PageFilterType = PageFilterType.ORIGINAL,
        preserveSourceJpeg: Boolean = false
    ): PageFileSet? = withContext(Dispatchers.IO) {
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")

        if (preserveSourceJpeg && sourceFile.exists()) {
            sourceFile.copyTo(origFile, overwrite = true)
            sourceFile.copyTo(procFile, overwrite = true)
            val thumbSource = decodeFileSafely(sourceFile, maxDimension = 420)
                ?: return@withContext null
            try {
                writeThumbnail(thumbSource, thumbFile)
            } finally {
                thumbSource.recycle()
            }
        } else {
            val decoded = decodeFileSafely(sourceFile, maxDimension = MAX_STORAGE_DIMENSION)
                ?: return@withContext null
            try {
                writeJpeg(decoded, origFile, quality = 96)
                origFile.copyTo(procFile, overwrite = true)
                writeThumbnail(decoded, thumbFile)
            } finally {
                decoded.recycle()
            }
        }

        PageFileSet(
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            thumbPath = thumbFile.absolutePath,
            appliedFilter = filterType
        )
    }

    suspend fun copyPageFilesToDoc(docId: Long, sourcePage: PageEntity): PageFileSet = withContext(Dispatchers.IO) {
        val dir = docDir(docId)
        val token = UUID.randomUUID().toString().take(12)
        val origFile = File(dir, "orig_$token.jpg")
        val procFile = File(dir, "proc_$token.jpg")
        val thumbFile = File(dir, "thumb_$token.jpg")

        File(sourcePage.originalPath).copyTo(origFile, overwrite = true)
        File(sourcePage.processedPath).copyTo(procFile, overwrite = true)
        File(sourcePage.thumbPath).copyTo(thumbFile, overwrite = true)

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
    ) = withContext(Dispatchers.IO) {
        val origFile = File(originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION) ?: return@withContext
        val processed = try {
            ImageFilterEngine.processBitmap(source, filterType, rotationDegrees)
        } finally {
            source.recycle()
        }

        try {
            writeJpeg(processed, File(processedPath), quality = 95)
            writeThumbnail(processed, File(thumbPath))
        } finally {
            processed.recycle()
        }
    }

    suspend fun applyManualCrop(
        page: PageEntity,
        quad: NormalizedQuad
    ) = withContext(Dispatchers.IO) {
        val origFile = File(page.originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION) ?: return@withContext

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
            writeJpeg(cropped, origFile, quality = 96)
            val filtered = ImageFilterEngine.processBitmap(
                cropped,
                PageFilterType.fromString(page.filterType),
                rotationDegrees = 0
            )
            try {
                writeJpeg(filtered, File(page.processedPath), quality = 95)
                writeThumbnail(filtered, File(page.thumbPath))
            } finally {
                filtered.recycle()
            }
        } finally {
            cropped.recycle()
        }
    }

    suspend fun applyRedactionsToPage(
        page: PageEntity,
        regions: List<NormalizedRect>
    ) = withContext(Dispatchers.IO) {
        val origFile = File(page.originalPath)
        val source = decodeFileSafely(origFile, maxDimension = MAX_STORAGE_DIMENSION) ?: return@withContext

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
            writeJpeg(redacted, origFile, quality = 96)
            val filtered = ImageFilterEngine.processBitmap(
                redacted,
                PageFilterType.fromString(page.filterType),
                rotationDegrees = 0
            )
            try {
                writeJpeg(filtered, File(page.processedPath), quality = 95)
                writeThumbnail(filtered, File(page.thumbPath))
            } finally {
                filtered.recycle()
            }
        } finally {
            redacted.recycle()
        }
    }

    /**
     * Splits [page] vertically into two pages. Overwrites [page]'s files with the first half,
     * and creates a brand-new [PageFileSet] in [docId]'s directory for the second half.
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

        try {
            // 1. Overwrite existing page with first half
            writeJpeg(firstBmp, origFile, quality = 96)
            val firstProcessed = ImageFilterEngine.processBitmap(firstBmp, filter, 0)
            try {
                writeJpeg(firstProcessed, File(page.processedPath), quality = 95)
                writeThumbnail(firstProcessed, File(page.thumbPath))
            } finally {
                firstProcessed.recycle()
            }

            // 2. Write new page files for second half
            val dir = docDir(docId)
            val token = UUID.randomUUID().toString().take(12)
            val secondOrig = File(dir, "orig_$token.jpg")
            val secondProc = File(dir, "proc_$token.jpg")
            val secondThumb = File(dir, "thumb_$token.jpg")

            writeJpeg(secondBmp, secondOrig, quality = 96)
            val secondProcessed = ImageFilterEngine.processBitmap(secondBmp, filter, 0)
            try {
                writeJpeg(secondProcessed, secondProc, quality = 95)
                writeThumbnail(secondProcessed, secondThumb)
            } finally {
                secondProcessed.recycle()
            }

            PageFileSet(
                originalPath = secondOrig.absolutePath,
                processedPath = secondProc.absolutePath,
                thumbPath = secondThumb.absolutePath,
                appliedFilter = filter
            )
        } finally {
            firstBmp.recycle()
            secondBmp.recycle()
        }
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
        return File(cameraTempDir, "cam_${System.currentTimeMillis()}.jpg")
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

    suspend fun clearAllTempCache() = withContext(Dispatchers.IO) {
        listOf(exportsCacheDir, cameraTempDir).forEach { dir ->
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    suspend fun calculateStorageStats(): StorageStats = withContext(Dispatchers.IO) {
        val docsBytes = directorySize(scansRoot)
        val cacheBytes = directorySize(exportsCacheDir) + directorySize(cameraTempDir)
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

        val rawOrientation = if (applyExif) {
            resolver.openInputStream(uri)?.use { stream ->
                runCatching {
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }
        val orientation = normalizePortraitExif(rawOrientation, lockPortrait)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null

        val exifRotated = applyExifOrientation(raw, orientation)
        return scaleDownIfNeeded(exifRotated, maxDimension)
    }

    private fun decodeFileSafely(file: File, maxDimension: Int): Bitmap? {
        if (!file.exists()) return null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val exifRotated = applyExifOrientation(raw, orientation)
        return scaleDownIfNeeded(exifRotated, maxDimension)
    }

    private fun computeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w > maxDim * 2 || h > maxDim * 2) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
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

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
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
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
    }
}
