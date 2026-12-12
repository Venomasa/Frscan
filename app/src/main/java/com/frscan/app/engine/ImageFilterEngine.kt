package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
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

        val rowBuf = IntArray(w)
        val scaleX = (gridW - 1).toFloat() / max(1, w - 1).toFloat()
        val scaleY = (gridH - 1).toFloat() / max(1, h - 1).toFloat()

        for (y in 0 until h) {
            bitmap.getPixels(rowBuf, 0, w, 0, y, w, 1)
            val fy = y * scaleY
            val y0 = fy.toInt().coerceIn(0, gridH - 1)
            val y1 = min(gridH - 1, y0 + 1)
            val wy = fy - y0
            val row0 = y0 * gridW
            val row1 = y1 * gridW

            for (x in 0 until w) {
                val c = rowBuf[x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val lum = 0.299f * r + 0.587f * g + 0.114f * b

                val fx = x * scaleX
                val x0 = fx.toInt().coerceIn(0, gridW - 1)
                val x1 = min(gridW - 1, x0 + 1)
                val wx = fx - x0

                val top = bgGrid[row0 + x0] * (1f - wx) + bgGrid[row0 + x1] * wx
                val bot = bgGrid[row1 + x0] * (1f - wx) + bgGrid[row1 + x1] * wx
                val localBg = top * (1f - wy) + bot * wy

                val v = normalizeShadowPixel(lum, localBg)
                rowBuf[x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            bitmap.setPixels(rowBuf, 0, w, 0, y, w, 1)
        }
    }

    /**
     * Enhanced filter ([PaperEnhancer]): even white paper without shadows or colour casts, ink
     * deepened, colours kept. Rows are processed in bands on a few cores (disjoint rows only).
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
        val bands = min(enhanceThreads, max(1, h / 64))
        val per = (h + bands - 1) / bands
        val work = (0 until bands).map { band ->
            Runnable {
                val y0 = band * per
                val y1 = min(h, y0 + per)
                val chunk = 32
                val buf = IntArray(w * chunk)
                val rowGain = FloatArray(g)
                val row = IntArray(w)
                var y = y0
                while (y < y1) {
                    val n = min(chunk, y1 - y)
                    bitmap.getPixels(buf, 0, w, 0, y, w, n)
                    for (k in 0 until n) {
                        System.arraycopy(buf, k * w, row, 0, w)
                        PaperEnhancer.enhanceRow(row, y + k, w, h, field, rowGain)
                        System.arraycopy(row, 0, buf, k * w, w)
                    }
                    bitmap.setPixels(buf, 0, w, 0, y, w, n)
                    y += n
                }
            }
        }
        if (work.size == 1) {
            work[0].run()
            return
        }
        val futures = work.drop(1).map { enhancePool.submit(it) }
        work[0].run()
        futures.forEach { it.get() }
    }

    /** Whiteboard filter ([WhiteboardEnhancer]), rows in bands on a few cores like Enhanced. */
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
        runInBands(h) { y0, y1 ->
            val row = IntArray(w)
            for (y in y0 until y1) {
                bitmap.getPixels(row, 0, w, 0, y, w, 1)
                WhiteboardEnhancer.enhanceRow(row, y, w, h, light)
                bitmap.setPixels(row, 0, w, 0, y, w, 1)
            }
        }
    }

    /** Runs [work] on disjoint row ranges of a [h]-row image, on a few cores. */
    private fun runInBands(h: Int, work: (Int, Int) -> Unit) {
        val bands = min(enhanceThreads, max(1, h / 64))
        val per = (h + bands - 1) / bands
        val jobs = (0 until bands).map { band -> Runnable { work(band * per, min(h, band * per + per)) } }
        if (jobs.size == 1) {
            jobs[0].run()
            return
        }
        val futures = jobs.drop(1).map { enhancePool.submit(it) }
        jobs[0].run()
        futures.forEach { it.get() }
    }

    private val enhanceThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private val enhancePool: ExecutorService by lazy {
        Executors.newFixedThreadPool(max(1, enhanceThreads - 1)) { r ->
            Thread(r, "enhance").apply { isDaemon = true }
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
