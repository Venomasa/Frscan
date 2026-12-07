package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.hypot
import kotlin.math.max

object WatermarkRenderer {

    /**
     * Draws a repeated tiled diagonal protective watermark onto [bitmap] in-place
     * (must be mutable). Uses StaticLayout so Arabic RTL shaping is rendered accurately,
     * scales proportionally to high-res pages, and adds a subtle light halo for dark IDs.
     */
    fun applyWatermarkInPlace(
        bitmap: Bitmap,
        text: String,
        opacityFraction: Float
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !bitmap.isMutable || bitmap.width <= 0 || bitmap.height <= 0) return

        val safeOpacity = if (opacityFraction.isFinite()) opacityFraction else 0.22f
        val alpha = (safeOpacity.coerceIn(0.08f, 0.55f) * 255).toInt()
        val haloAlpha = (alpha * 0.55f).toInt().coerceIn(8, 120)
        val canvas = Canvas(bitmap)

        val minDim = minOf(bitmap.width, bitmap.height).toFloat()
        val baseSize = (minDim * 0.036f).coerceIn(18f, 160f)

        val haloPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(haloAlpha, 255, 255, 255)
            textSize = baseSize
            isFakeBoldText = true
            style = Paint.Style.STROKE
            strokeWidth = (baseSize * 0.09f).coerceAtLeast(1.5f)
            strokeJoin = Paint.Join.ROUND
        }
        val textPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(alpha, 30, 58, 138) // Deep Ink Blue tint
            textSize = baseSize
            isFakeBoldText = true
            style = Paint.Style.FILL
        }

        val layoutWidth = max(200, (bitmap.width * 0.45f).toInt())
        val haloLayout = StaticLayout.Builder
            .obtain(trimmed, 0, trimmed.length, haloPaint, layoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
        val staticLayout = StaticLayout.Builder
            .obtain(trimmed, 0, trimmed.length, textPaint, layoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()

        val padX = max(64f, bitmap.width * 0.04f)
        val padY = max(90f, bitmap.height * 0.04f)
        val tileWidth = max(staticLayout.width + padX, bitmap.width * 0.48f)
        val tileHeight = max(staticLayout.height + padY, bitmap.height * 0.24f)
        val diag = hypot(bitmap.width.toFloat(), bitmap.height.toFloat())

        canvas.save()
        canvas.translate(bitmap.width / 2f, bitmap.height / 2f)
        canvas.rotate(-32f)

        var y = -diag / 2f
        var row = 0
        while (y < diag / 2f) {
            val xOffset = if (row % 2 == 0) 0f else tileWidth * 0.45f
            var x = -diag / 2f - tileWidth + xOffset
            while (x < diag / 2f + tileWidth) {
                canvas.save()
                canvas.translate(x, y)
                haloLayout.draw(canvas)
                staticLayout.draw(canvas)
                canvas.restore()
                x += tileWidth
            }
            y += tileHeight
            row++
        }

        canvas.restore()
    }
}
