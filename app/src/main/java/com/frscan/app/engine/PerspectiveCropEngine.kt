package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

data class NormalizedQuad(
    val topLeftX: Float = 0.06f,
    val topLeftY: Float = 0.06f,
    val topRightX: Float = 0.94f,
    val topRightY: Float = 0.06f,
    val bottomRightX: Float = 0.94f,
    val bottomRightY: Float = 0.94f,
    val bottomLeftX: Float = 0.06f,
    val bottomLeftY: Float = 0.94f
) {
    private fun safeCoord(v: Float, fallback: Float): Float =
        if (v.isFinite()) v.coerceIn(0f, 1f) else fallback

    fun clamped(): NormalizedQuad = NormalizedQuad(
        topLeftX = safeCoord(topLeftX, 0.06f),
        topLeftY = safeCoord(topLeftY, 0.06f),
        topRightX = safeCoord(topRightX, 0.94f),
        topRightY = safeCoord(topRightY, 0.06f),
        bottomRightX = safeCoord(bottomRightX, 0.94f),
        bottomRightY = safeCoord(bottomRightY, 0.94f),
        bottomLeftX = safeCoord(bottomLeftX, 0.06f),
        bottomLeftY = safeCoord(bottomLeftY, 0.94f)
    )

    companion object {
        /** The whole image: where Manual Crop starts, so Apply without dragging never cuts anything off. */
        val FULL = NormalizedQuad(
            topLeftX = 0f, topLeftY = 0f,
            topRightX = 1f, topRightY = 0f,
            bottomRightX = 1f, bottomRightY = 1f,
            bottomLeftX = 0f, bottomLeftY = 1f
        )
    }
}

object PerspectiveCropEngine {

    const val MAX_WARP_DIMENSION = 3200

    /** A sheet found by detection is offered as the crop start only inside this share of the frame. */
    const val MIN_START_AREA = 0.15f
    const val MAX_START_AREA = 0.85f

    /** Area of [quad] as a share of the whole image (shoelace formula on normalised corners). */
    fun quadArea(quad: NormalizedQuad): Float {
        val q = quad.clamped()
        val xs = floatArrayOf(q.topLeftX, q.topRightX, q.bottomRightX, q.bottomLeftX)
        val ys = floatArrayOf(q.topLeftY, q.topRightY, q.bottomRightY, q.bottomLeftY)
        var sum = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            sum += xs[i] * ys[j] - xs[j] * ys[i]
        }
        return kotlin.math.abs(sum) / 2f
    }

    /**
     * Where Manual Crop starts on a photo that was not cropped yet: the [detected] sheet when it
     * is a clear sheet inside a larger photo, otherwise the whole image (never a guess that could
     * cut off part of an already cropped page).
     */
    fun startingQuad(detected: NormalizedQuad?): NormalizedQuad {
        if (detected == null || !isValidClockwiseConvexQuad(detected)) return NormalizedQuad.FULL
        val area = quadArea(detected)
        return if (area in MIN_START_AREA..MAX_START_AREA) detected.clamped() else NormalizedQuad.FULL
    }

    /**
     * Pure geometry check: verifies the 4 corners form a strictly clockwise convex quad
     * (in Android screen coordinates: +X right, +Y down) so perspective warp never mirrors
     * or creates bowtie singularities.
     */
    fun isValidClockwiseConvexQuad(quad: NormalizedQuad): Boolean {
        val q = quad.clamped()
        val xs = floatArrayOf(q.topLeftX, q.topRightX, q.bottomRightX, q.bottomLeftX)
        val ys = floatArrayOf(q.topLeftY, q.topRightY, q.bottomRightY, q.bottomLeftY)
        for (i in 0 until 4) {
            val x1 = xs[(i + 1) % 4] - xs[i]
            val y1 = ys[(i + 1) % 4] - ys[i]
            val x2 = xs[(i + 2) % 4] - xs[(i + 1) % 4]
            val y2 = ys[(i + 2) % 4] - ys[(i + 1) % 4]
            val cross = x1 * y2 - y1 * x2
            if (cross <= 1e-4f) return false
        }
        return true
    }

    /**
     * Pure proportional dimension clamp so cropping a high-res page never squishes its aspect ratio.
     */
    fun computeOutputDimensions(rawW: Float, rawH: Float, maxDim: Int = MAX_WARP_DIMENSION): Pair<Int, Int> {
        var w = if (rawW.isFinite()) rawW.coerceAtLeast(64f) else 64f
        var h = if (rawH.isFinite()) rawH.coerceAtLeast(64f) else 64f
        val longest = max(w, h)
        if (longest > maxDim) {
            val scale = maxDim.toFloat() / longest
            w *= scale
            h *= scale
        }
        return max(64, w.roundToInt()) to max(64, h.roundToInt())
    }

    /**
     * Warps the 4-corner normalized quad in [source] into an upright rectangular Bitmap
     * using Android's native Matrix.setPolyToPoly (zero native dependencies).
     */
    fun warpCrop(source: Bitmap, quad: NormalizedQuad): Bitmap {
        val q = quad.clamped()
        if (!isValidClockwiseConvexQuad(q)) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Failed to copy bitmap")
        }

        val w = source.width.toFloat()
        val h = source.height.toFloat()

        val tlX = q.topLeftX * w
        val tlY = q.topLeftY * h
        val trX = q.topRightX * w
        val trY = q.topRightY * h
        val brX = q.bottomRightX * w
        val brY = q.bottomRightY * h
        val blX = q.bottomLeftX * w
        val blY = q.bottomLeftY * h

        val topWidth = hypot(trX - tlX, trY - tlY)
        val bottomWidth = hypot(brX - blX, brY - blY)
        val leftHeight = hypot(blX - tlX, blY - tlY)
        val rightHeight = hypot(brX - trX, brY - trY)

        val (dstW, dstH) = computeOutputDimensions(
            rawW = max(topWidth, bottomWidth),
            rawH = max(leftHeight, rightHeight)
        )

        val srcPts = floatArrayOf(
            tlX, tlY,
            trX, trY,
            brX, brY,
            blX, blY
        )
        val dstPts = floatArrayOf(
            0f, 0f,
            dstW.toFloat(), 0f,
            dstW.toFloat(), dstH.toFloat(),
            0f, dstH.toFloat()
        )

        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
        if (!ok) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Failed to copy bitmap")
        }

        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, matrix, paint)
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }
}
