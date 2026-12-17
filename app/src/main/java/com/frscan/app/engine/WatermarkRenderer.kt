package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

object WatermarkRenderer {

    /**
     * Draws a repeated tiled diagonal protective watermark onto [bitmap] in-place (must be
     * mutable). Renders one opaque tile offscreen and stamps it with the target alpha so Arabic
     * cursive glyph joins never double-blend into dark blotches, while avoiding repeated text
     * shaping across the page.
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
        val canvas = Canvas(bitmap)

        val minDim = minOf(bitmap.width, bitmap.height).toFloat()
        val baseSize = (minDim * 0.036f).coerceIn(18f, 160f)
        val strokeW = (baseSize * 0.09f).coerceAtLeast(1.5f)

        val haloPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 255, 255, 255)
            textSize = baseSize
            isFakeBoldText = true
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeJoin = Paint.Join.ROUND
        }
        val textPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 58, 138) // Deep Ink Blue, stamped at target alpha below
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

        var maxLineWidth = 0f
        for (line in 0 until staticLayout.lineCount) {
            maxLineWidth = max(maxLineWidth, staticLayout.getLineWidth(line))
        }
        val strokePad = ceil(strokeW).toInt() + 2
        val tileBmpW = (staticLayout.width + strokePad * 2).coerceAtLeast(1)
        val tileBmpH = (staticLayout.height + strokePad * 2).coerceAtLeast(1)
        val tileBitmap = Bitmap.createBitmap(tileBmpW, tileBmpH, Bitmap.Config.ARGB_8888)
        try {
            val tileCanvas = Canvas(tileBitmap)
            tileCanvas.translate(strokePad.toFloat(), strokePad.toFloat())
            haloLayout.draw(tileCanvas)
            staticLayout.draw(tileCanvas)

            val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.alpha = alpha
            }

            val padX = max(64f, bitmap.width * 0.05f)
            val padY = max(90f, bitmap.height * 0.05f)
            val tileWidth = max(maxLineWidth + padX, bitmap.width * 0.42f)
            val tileHeight = max(staticLayout.height + padY, bitmap.height * 0.22f)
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
                    canvas.drawBitmap(tileBitmap, x - tileBmpW / 2f, y - tileBmpH / 2f, stampPaint)
                    x += tileWidth
                }
                y += tileHeight
                row++
            }
            canvas.restore()
        } finally {
            tileBitmap.recycle()
        }
    }
}
