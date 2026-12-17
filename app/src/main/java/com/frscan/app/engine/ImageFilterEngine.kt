package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PageFilterType {
    ORIGINAL,
    ENHANCED,
    BW_CRISP,
    GRAYSCALE,
    WHITEBOARD;

    companion object {
        fun fromString(raw: String): PageFilterType {
            return entries.firstOrNull { it.name == raw } ?: ORIGINAL
        }
    }
}

object ImageFilterEngine {

    /**
     * Applies rotation (in multiples of 90 degrees) and filter in a single pass onto a new Bitmap.
     * Caller owns the returned Bitmap and is responsible for recycling it (and the input if different).
     */
    fun processBitmap(
        source: Bitmap,
        filterType: PageFilterType,
        rotationDegrees: Int
    ): Bitmap {
        val normalizedRot = ((rotationDegrees % 360) + 360) % 360

        if (filterType == PageFilterType.ORIGINAL) {
            return rotateBitmap(source, normalizedRot)
        }

        val swapDims = normalizedRot == 90 || normalizedRot == 270
        val outW = if (swapDims) source.height else source.width
        val outH = if (swapDims) source.width else source.height
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(out)
            val matrix = Matrix()
            when (normalizedRot) {
                90 -> {
                    matrix.postRotate(90f)
                    matrix.postTranslate(source.height.toFloat(), 0f)
                }
                180 -> {
                    matrix.postRotate(180f)
                    matrix.postTranslate(source.width.toFloat(), source.height.toFloat())
                }
                270 -> {
                    matrix.postRotate(270f)
                    matrix.postTranslate(0f, source.width.toFloat())
                }
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (filterType == PageFilterType.BW_CRISP) {
                canvas.drawBitmap(source, matrix, paint)
                applyIlluminationAwareBwInPlace(out)
            } else if (filterType == PageFilterType.ENHANCED) {
                canvas.drawBitmap(source, matrix, paint)
                applyPaperEnhanceInPlace(out)
            } else if (filterType == PageFilterType.WHITEBOARD) {
                canvas.drawBitmap(source, matrix, paint)
                applyWhiteboardInPlace(out)
            } else {
                paint.colorFilter = ColorMatrixColorFilter(colorMatrixFor(filterType))
                canvas.drawBitmap(source, matrix, paint)
            }
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }

    /**
     * Pure-Kotlin shadow normalization transfer function (unit-tested):
     * Divides pixel luminance by its smooth local paper background estimate so hand shadows
     * and uneven desk lighting map cleanly to crisp white paper while keeping ink dark and sharp.
     */
    internal fun normalizeShadowPixel(lum: Float, localBackground: Float): Int {
        val safeBg = localBackground.coerceAtLeast(48f)
        val reflectance = (lum / safeBg).coerceIn(0f, 1.3f)
        return when {
            reflectance >= 0.88f -> 255
            reflectance <= 0.42f -> 0
            else -> {
                val t = (reflectance - 0.42f) / (0.88f - 0.42f)
                // Smooth steep S-curve for crisp anti-aliased Arabic & Latin glyphs
                val curved = t * t * (3f - 2f * t)
                (curved * 255f).roundToInt().coerceIn(0, 255)
            }
        }
    }

    /**
     * Removes uneven lighting and hand shadows in-place using a 32x32 morphological bright-envelope
     * background map and row-by-row processing (~14 KB working buffer, zero extra full-page bitmap).
     */
    private fun applyIlluminationAwareBwInPlace(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return

        val gridW = 32
        val gridH = 32
        val small = Bitmap.createScaledBitmap(bitmap, gridW, gridH, true)
        val bgGrid = FloatArray(gridW * gridH)
        try {
            val smallPx = IntArray(gridW * gridH)
            small.getPixels(smallPx, 0, gridW, 0, 0, gridW, gridH)
            val smallLum = FloatArray(gridW * gridH)
            for (i in smallPx.indices) {
                val c = smallPx[i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                smallLum[i] = 0.299f * r + 0.587f * g + 0.114f * b
            }

            // 3x3 morphological dilation (local bright envelope) so dark ink does not darken the paper estimate
            val dilated = FloatArray(gridW * gridH)
            for (gy in 0 until gridH) {
                for (gx in 0 until gridW) {
                    var maxVal = 0f
                    for (dy in -1..1) {
                        val ny = (gy + dy).coerceIn(0, gridH - 1)
                        val rowOff = ny * gridW
                        for (dx in -1..1) {
                            val nx = (gx + dx).coerceIn(0, gridW - 1)
                            val v = smallLum[rowOff + nx]
                            if (v > maxVal) maxVal = v
                        }
                    }
                    dilated[gy * gridW + gx] = maxVal
                }
            }

            // Two 3x3 box-blur passes to make the illumination field smooth across shadow edges
            var cur = dilated
            var tmp = bgGrid
            repeat(2) {
                for (gy in 0 until gridH) {
                    for (gx in 0 until gridW) {
                        var sum = 0f
                        var cnt = 0
                        for (dy in -1..1) {
                            val ny = (gy + dy).coerceIn(0, gridH - 1)
                            val rowOff = ny * gridW
                            for (dx in -1..1) {
                                val nx = (gx + dx).coerceIn(0, gridW - 1)
                                sum += cur[rowOff + nx]
                                cnt++
                            }
                        }
                        tmp[gy * gridW + gx] = sum / cnt
                    }
                }
                val swap = cur
                cur = tmp
                tmp = swap
            }
            if (cur !== bgGrid) {
                cur.copyInto(bgGrid)
            }
        } finally {
            if (small !== bitmap) small.recycle()
        }

        // Global paper brightness floor prevents solid dark banners/headers from bleaching to mid-grey
        val sortedBg = bgGrid.sortedArray()
        val globalPaper = sortedBg[(sortedBg.size * 3) / 4].coerceAtLeast(80f)
        val headerFloor = globalPaper * 0.45f

        processBitmapChunks(bitmap) { buf, startY, rows ->
            ParallelWork.runBands(rows, minBandRows = 32) { r0, r1 ->
                for (k in r0 until r1) {
                    val y = startY + k
                    val fy = ((y + 0.5f) * gridH / h - 0.5f).coerceIn(0f, gridH - 1f)
                    val y0 = fy.toInt()
                    val y1 = min(gridH - 1, y0 + 1)
                    val wy = fy - y0
                    val row0 = y0 * gridW
                    val row1 = y1 * gridW
                    val off = k * w
                    for (x in 0 until w) {
                        val c = buf[off + x]
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        val lum = 0.299f * r + 0.587f * g + 0.114f * b

                        val fx = ((x + 0.5f) * gridW / w - 0.5f).coerceIn(0f, gridW - 1f)
                        val x0 = fx.toInt()
                        val x1 = min(gridW - 1, x0 + 1)
                        val wx = fx - x0

                        val top = bgGrid[row0 + x0] + (bgGrid[row0 + x1] - bgGrid[row0 + x0]) * wx
                        val bot = bgGrid[row1 + x0] + (bgGrid[row1 + x1] - bgGrid[row1 + x0]) * wx
                        val localBg = max(top + (bot - top) * wy, headerFloor)

                        val v = normalizeShadowPixel(lum, localBg)
                        buf[off + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    }
                }
            }
        }
    }

    /**
     * Enhanced filter ([PaperEnhancer]): even white paper without shadows or colour casts, ink
     * deepened, colours kept. Bitmap JNI getPixels/setPixels run strictly on the calling thread;
     * worker threads operate only on the disjoint IntArray slice so Skia is never raced and
     * exceptions cannot trigger native use-after-free.
     */
    private fun applyPaperEnhanceInPlace(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return
        val g = PaperEnhancer.GRID
        val small = Bitmap.createScaledBitmap(bitmap, g, g, true)
        val field = try {
            val px = IntArray(g * g)
            small.getPixels(px, 0, g, 0, 0, g, g)
            PaperEnhancer.lightField(px, g, g)
        } finally {
            if (small !== bitmap) small.recycle()
        }
        applyPaperFieldInPlace(bitmap, field)
    }

    /** Applies a precomputed [PaperEnhancer.LightField] to [bitmap] safely in parallel chunks. */
    internal fun applyPaperFieldInPlace(bitmap: Bitmap, field: PaperEnhancer.LightField) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return
        val g = field.gridW
        processBitmapChunks(bitmap) { buf, startY, rows ->
            ParallelWork.runBands(rows, minBandRows = 32) { r0, r1 ->
                val rowGain = FloatArray(g)
                for (k in r0 until r1) {
                    PaperEnhancer.enhanceRow(buf, startY + k, w, h, field, rowGain, offset = k * w)
                }
            }
        }
    }

    /** Whiteboard filter ([WhiteboardEnhancer]), processed in safe IntArray chunks on a few cores. */
    private fun applyWhiteboardInPlace(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return
        val g = WhiteboardEnhancer.GRID
        val small = Bitmap.createScaledBitmap(bitmap, g, g, true)
        val light = try {
            val px = IntArray(g * g)
            small.getPixels(px, 0, g, 0, 0, g, g)
            WhiteboardEnhancer.boardLight(px, g, g)
        } finally {
            if (small !== bitmap) small.recycle()
        }
        processBitmapChunks(bitmap) { buf, startY, rows ->
            ParallelWork.runBands(rows, minBandRows = 32) { r0, r1 ->
                val rowR = FloatArray(g)
                val rowG = FloatArray(g)
                val rowB = FloatArray(g)
                for (k in r0 until r1) {
                    WhiteboardEnhancer.enhanceRow(buf, startY + k, w, h, light, offset = k * w, rowR = rowR, rowG = rowG, rowB = rowB)
                }
            }
        }
    }

    /**
     * Reads [bitmap] into a reusable ~1.5 MB IntArray chunk on the calling thread, passes it to
     * [processChunk], and writes it back on the calling thread (zero concurrent Bitmap JNI calls).
     */
    private inline fun processBitmapChunks(
        bitmap: Bitmap,
        processChunk: (buf: IntArray, startY: Int, rows: Int) -> Unit
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val chunkRows = (384 * 1024 / max(1, w)).coerceIn(32, 256).coerceAtMost(h)
        val buf = IntArray(w * chunkRows)
        var y = 0
        while (y < h) {
            val n = min(chunkRows, h - y)
            bitmap.getPixels(buf, 0, w, 0, y, w, n)
            processChunk(buf, y, n)
            bitmap.setPixels(buf, 0, w, 0, y, w, n)
            y += n
        }
    }

    fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Failed to copy bitmap")
        }
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun colorMatrixFor(filterType: PageFilterType): ColorMatrix {
        return when (filterType) {
            PageFilterType.ORIGINAL -> ColorMatrix()
            PageFilterType.ENHANCED -> ColorMatrix() // not used: see applyPaperEnhanceInPlace
            PageFilterType.WHITEBOARD -> ColorMatrix() // not used: see applyWhiteboardInPlace
            PageFilterType.GRAYSCALE -> {
                ColorMatrix().apply { setSaturation(0f) }
            }
            PageFilterType.BW_CRISP -> {
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 2.4f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 24f
                val thresholdLike = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                gray.postConcat(thresholdLike)
                gray
            }
        }
    }
}
