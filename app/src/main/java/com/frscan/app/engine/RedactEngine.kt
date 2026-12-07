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
        val safeL = if (left.isFinite()) left else 0f
        val safeR = if (right.isFinite()) right else 0f
        val safeT = if (top.isFinite()) top else 0f
        val safeB = if (bottom.isFinite()) bottom else 0f
        val l = min(safeL, safeR).coerceIn(0f, 1f)
        val r = max(safeL, safeR).coerceIn(0f, 1f)
        val t = min(safeT, safeB).coerceIn(0f, 1f)
        val b = max(safeT, safeB).coerceIn(0f, 1f)
        return copy(left = l, top = t, right = r, bottom = b)
    }

    fun isUsable(): Boolean {
        val n = normalized()
        val w = n.right - n.left
        val h = n.bottom - n.top
        return w >= 0.006f && h >= 0.006f && max(w, h) >= 0.012f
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
            ?: throw IllegalStateException("Failed to allocate mutable bitmap for redaction")
        if (usable.isEmpty() || out.width <= 0 || out.height <= 0) return out

        try {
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
                        if (rw < 8 || rh < 8) {
                            canvas.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), blackoutPaint)
                        } else {
                            val crop = Bitmap.createBitmap(out, l, t, rw, rh)
                            try {
                                val maxBlocksW = max(2, min(12, rw / 4))
                                val maxBlocksH = max(2, min(12, rh / 4))
                                val blockW = (rw / 24f).roundToInt().coerceIn(2, maxBlocksW)
                                val blockH = (rh / 24f).roundToInt().coerceIn(2, maxBlocksH)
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
            }
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }
}
