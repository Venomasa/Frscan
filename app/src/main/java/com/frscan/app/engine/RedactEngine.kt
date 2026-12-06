package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class RedactStyle {
    BLACKOUT,
    PIXELATE
}

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val style: RedactStyle = RedactStyle.BLACKOUT
) {
    fun normalized(): NormalizedRect {
        val l = min(left, right).coerceIn(0f, 1f)
        val r = max(left, right).coerceIn(0f, 1f)
        val t = min(top, bottom).coerceIn(0f, 1f)
        val b = max(top, bottom).coerceIn(0f, 1f)
        return copy(left = l, top = t, right = r, bottom = b)
    }

    fun isUsable(): Boolean {
        val n = normalized()
        return (n.right - n.left) >= 0.015f && (n.bottom - n.top) >= 0.015f
    }
}

object RedactEngine {

    /**
     * Permanently paints blackout or pixelated mosaic blocks onto a new copy of [source]
     * so sensitive regions cannot be recovered from the exported image or PDF.
     */
    fun applyRedactions(source: Bitmap, regions: List<NormalizedRect>): Bitmap {
        val usable = regions.map { it.normalized() }.filter { it.isUsable() }
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        if (usable.isEmpty()) return out

        val canvas = Canvas(out)
        val w = out.width
        val h = out.height

        val blackoutPaint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        val mosaicPaint = Paint().apply {
            isFilterBitmap = false // Nearest-neighbor upscaling for crisp mosaic blocks
            isAntiAlias = false
        }

        for (region in usable) {
            val l = (region.left * w).roundToInt().coerceIn(0, w - 1)
            val t = (region.top * h).roundToInt().coerceIn(0, h - 1)
            val r = (region.right * w).roundToInt().coerceIn(l + 1, w)
            val b = (region.bottom * h).roundToInt().coerceIn(t + 1, h)
            val rw = r - l
            val rh = b - t
            if (rw <= 0 || rh <= 0) continue

            when (region.style) {
                RedactStyle.BLACKOUT -> {
                    canvas.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), blackoutPaint)
                }
                RedactStyle.PIXELATE -> {
                    val crop = Bitmap.createBitmap(out, l, t, rw, rh)
                    try {
                        val blockW = max(3, (rw / 18f).roundToInt()).coerceAtMost(24)
                        val blockH = max(3, (rh / 18f).roundToInt()).coerceAtMost(24)
                        val tiny = Bitmap.createScaledBitmap(crop, blockW, blockH, true)
                        try {
                            val srcRect = Rect(0, 0, tiny.width, tiny.height)
                            val dstRect = Rect(l, t, r, b)
                            canvas.drawBitmap(tiny, srcRect, dstRect, mosaicPaint)
                        } finally {
                            if (tiny !== crop) tiny.recycle()
                        }
                    } finally {
                        crop.recycle()
                    }
                }
            }
        }
        return out
    }
}
