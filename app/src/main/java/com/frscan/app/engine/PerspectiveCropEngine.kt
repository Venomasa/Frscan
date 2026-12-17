package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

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

    const val MAX_WARP_DIMENSION = 3600

    /** A sheet found by detection is offered as the crop start only inside this share of the frame. */
    const val MIN_START_AREA = 0.08f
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
     * Recovers the true physical width/height aspect ratio of a planar rectangle photographed under
     * perspective foreshortening (Zhang & He, 2007), falling back cleanly to Euclidean edge ratio
     * when the view is near-affine (parallel opposite edges) or the recovered focal length is out
     * of a realistic phone-camera range. Pure Kotlin, unit-tested.
     */
    fun estimateProjectiveAspectRatio(
        tlX: Float, tlY: Float,
        trX: Float, trY: Float,
        brX: Float, brY: Float,
        blX: Float, blY: Float,
        imgW: Float, imgH: Float
    ): Float {
        val topW = hypot(trX - tlX, trY - tlY)
        val botW = hypot(brX - blX, brY - blY)
        val leftH = hypot(blX - tlX, blY - tlY)
        val rightH = hypot(brX - trX, brY - trY)
        val eucW = max(topW, botW).coerceAtLeast(1f)
        val eucH = max(leftH, rightH).coerceAtLeast(1f)
        val fallback = eucW / eucH

        val cx = imgW * 0.5
        val cy = imgH * 0.5
        // Corner order for Zhang & He: m1=TL, m2=TR, m3=BL, m4=BR (centered at principal point)
        val m1x = tlX - cx; val m1y = tlY - cy
        val m2x = trX - cx; val m2y = trY - cy
        val m3x = blX - cx; val m3y = blY - cy
        val m4x = brX - cx; val m4y = brY - cy

        fun det3(ax: Double, ay: Double, bx: Double, by: Double, cxp: Double, cyp: Double): Double =
            ax * (by - cyp) - ay * (bx - cxp) + (bx * cyp - by * cxp)

        val num2 = det3(m1x, m1y, m4x, m4y, m3x, m3y)
        val den2 = det3(m2x, m2y, m4x, m4y, m3x, m3y)
        val num3 = det3(m1x, m1y, m4x, m4y, m2x, m2y)
        val den3 = det3(m3x, m3y, m4x, m4y, m2x, m2y)
        if (abs(den2) < 1e-6 || abs(den3) < 1e-6) return fallback

        val k2 = num2 / den2
        val k3 = num3 / den3
        val n2x = k2 * m2x - m1x
        val n2y = k2 * m2y - m1y
        val n2z = k2 - 1.0
        val n3x = k3 * m3x - m1x
        val n3y = k3 * m3y - m1y
        val n3z = k3 - 1.0

        val n2zN3z = n2z * n3z
        if (abs(n2zN3z) < 1e-6) return fallback

        val f2 = -(n2x * n3x + n2y * n3y) / n2zN3z
        val longSide = max(imgW, imgH).toDouble()
        val fMin = 0.45 * longSide
        val fMax = 3.5 * longSide
        if (!f2.isFinite() || f2 < fMin * fMin || f2 > fMax * fMax) return fallback

        val w2 = n2x * n2x + n2y * n2y + f2 * n2z * n2z
        val h2 = n3x * n3x + n3y * n3y + f2 * n3z * n3z
        if (w2 <= 0.0 || h2 <= 0.0) return fallback
        val ratio = sqrt(w2 / h2).toFloat()
        // Guard against extreme distortion from noisy corners (never deviate > 2.2x from Euclidean)
        return if (ratio.isFinite() && ratio in (fallback / 2.2f)..(fallback * 2.2f)) ratio else fallback
    }

    /**
     * Warps the 4-corner normalized quad in [source] into an upright rectangular Bitmap
     * using Android's native Matrix.setPolyToPoly (zero native dependencies).
     */
    fun warpCrop(source: Bitmap, quad: NormalizedQuad): Bitmap {
        val softSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Failed to copy hardware bitmap")
        } else {
            source
        }
        try {
            val q = quad.clamped()
            val isIdentity = q.topLeftX <= 1e-4f && q.topLeftY <= 1e-4f &&
                q.topRightX >= 1f - 1e-4f && q.topRightY <= 1e-4f &&
                q.bottomRightX >= 1f - 1e-4f && q.bottomRightY >= 1f - 1e-4f &&
                q.bottomLeftX <= 1e-4f && q.bottomLeftY >= 1f - 1e-4f
            if (isIdentity || !isValidClockwiseConvexQuad(q)) {
                return if (softSource !== source) softSource
                else softSource.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw IllegalStateException("Failed to copy bitmap")
            }

            val w = softSource.width.toFloat()
            val h = softSource.height.toFloat()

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

            val eucW = max(topWidth, bottomWidth)
            val eucH = max(leftHeight, rightHeight)
            val aspect = estimateProjectiveAspectRatio(tlX, tlY, trX, trY, brX, brY, blX, blY, w, h)
            val rawW: Float
            val rawH: Float
            if (aspect >= eucW / eucH.coerceAtLeast(1f)) {
                rawH = eucH
                rawW = eucH * aspect
            } else {
                rawW = eucW
                rawH = eucW / aspect.coerceAtLeast(0.05f)
            }

            val (dstW, dstH) = computeOutputDimensions(rawW = rawW, rawH = rawH)

            val srcPts = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
            val dstPts = floatArrayOf(0f, 0f, dstW.toFloat(), 0f, dstW.toFloat(), dstH.toFloat(), 0f, dstH.toFloat())

            val matrix = Matrix()
            val ok = matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
            if (!ok) {
                return if (softSource !== source) softSource
                else softSource.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw IllegalStateException("Failed to copy bitmap")
            }

            val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(out)
                canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(softSource, matrix, paint)
                return out
            } catch (t: Throwable) {
                out.recycle()
                throw t
            }
        } finally {
            if (softSource !== source && !softSource.isRecycled) softSource.recycle()
        }
    }
}
