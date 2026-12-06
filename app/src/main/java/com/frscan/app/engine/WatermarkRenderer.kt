package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.hypot
import kotlin.math.max

object WatermarkRenderer {

    /**
     * Draws a repeated tiled diagonal protective watermark onto [bitmap] in-place
     * (must be mutable). Uses StaticLayout so Arabic RTL shaping is rendered accurately.
     */
    fun applyWatermarkInPlace(
        bitmap: Bitmap,
        text: String,
        opacityFraction: Float
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val alpha = (opacityFraction.coerceIn(0.08f, 0.55f) * 255).toInt()
        val canvas = Canvas(bitmap)

        val baseSize = (minOf(bitmap.width, bitmap.height) * 0.036f).coerceIn(18f, 64f)
        val textPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(alpha, 30, 58, 138) // Deep Ink Blue tint
            textSize = baseSize
            isFakeBoldText = true
        }

        val layoutWidth = max(200, (bitmap.width * 0.45f).toInt())
        val staticLayout = StaticLayout.Builder
            .obtain(trimmed, 0, trimmed.length, textPaint, layoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()

        val tileWidth = max(staticLayout.width + 64f, bitmap.width * 0.48f)
        val tileHeight = max(staticLayout.height + 90f, bitmap.height * 0.24f)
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
