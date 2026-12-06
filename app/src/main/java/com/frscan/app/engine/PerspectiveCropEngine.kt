package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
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
    fun clamped(): NormalizedQuad = NormalizedQuad(
        topLeftX = topLeftX.coerceIn(0f, 1f),
        topLeftY = topLeftY.coerceIn(0f, 1f),
        topRightX = topRightX.coerceIn(0f, 1f),
        topRightY = topRightY.coerceIn(0f, 1f),
        bottomRightX = bottomRightX.coerceIn(0f, 1f),
        bottomRightY = bottomRightY.coerceIn(0f, 1f),
        bottomLeftX = bottomLeftX.coerceIn(0f, 1f),
        bottomLeftY = bottomLeftY.coerceIn(0f, 1f)
    )
}

object PerspectiveCropEngine {

    /**
     * Warps the 4-corner normalized quad in [source] into an upright rectangular Bitmap
     * using Android's native Matrix.setPolyToPoly (zero native dependencies).
     */
    fun warpCrop(source: Bitmap, quad: NormalizedQuad): Bitmap {
        val q = quad.clamped()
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

        val dstW = max(64, max(topWidth, bottomWidth).roundToInt()).coerceAtMost(3200)
        val dstH = max(64, max(leftHeight, rightHeight).roundToInt()).coerceAtMost(3200)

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
        }

        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }
}
