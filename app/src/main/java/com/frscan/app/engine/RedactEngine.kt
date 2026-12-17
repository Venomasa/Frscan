package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.security.SecureRandom
import kotlin.math.ceil
import kotlin.math.floor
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

    private val random = SecureRandom()

    /**
     * Pure helper (unit-tested): expands normalized bounds outward with a safety margin so
     * sub-pixel rounding can never leave edge glyph pixels exposed outside a redaction box.
     */
    internal fun computeOutwardPixelBounds(
        region: NormalizedRect,
        width: Int,
        height: Int,
        marginPx: Int = 2
    ): IntArray {
        val n = region.normalized()
        val l = (floor(n.left * width).toInt() - marginPx).coerceIn(0, (width - 1).coerceAtLeast(0))
        val t = (floor(n.top * height).toInt() - marginPx).coerceIn(0, (height - 1).coerceAtLeast(0))
        val r = (ceil(n.right * width).toInt() + marginPx).coerceIn((l + 1).coerceAtMost(width), width)
        val b = (ceil(n.bottom * height).toInt() + marginPx).coerceIn((t + 1).coerceAtMost(height), height)
        return intArrayOf(l, t, r, b)
    }

    /**
     * Permanently paints blackout or hardened pixelated mosaic blocks onto a new copy of [source]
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
                val bounds = computeOutwardPixelBounds(region, w, h)
                val l = bounds[0]
                val t = bounds[1]
                val r = bounds[2]
                val b = bounds[3]
                val rw = r - l
                val rh = b - t
                if (rw <= 0 || rh <= 0) continue

                when (region.style) {
                    RedactStyle.BLACKOUT -> {
                        canvas.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), blackoutPaint)
                    }
                    RedactStyle.PIXELATE -> {
                        if (rw < 12 || rh < 12) {
                            canvas.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), blackoutPaint)
                        } else {
                            val crop = Bitmap.createBitmap(out, l, t, rw, rh)
                            try {
                                // Coarser blocks + quantized random jitter defeat linear-average
                                // (Depix-style) text recovery while keeping a clean mosaic look.
                                val maxBlocksW = max(2, min(8, rw / 8))
                                val maxBlocksH = max(2, min(8, rh / 10))
                                val blockW = (rw / 36f).roundToInt().coerceIn(2, maxBlocksW)
                                val blockH = (rh / 36f).roundToInt().coerceIn(2, maxBlocksH)
                                val tiny = Bitmap.createScaledBitmap(crop, blockW, blockH, true)
                                try {
                                    val hardened = if (tiny.isMutable) tiny else tiny.copy(Bitmap.Config.ARGB_8888, true)
                                    try {
                                        val px = IntArray(hardened.width * hardened.height)
                                        hardened.getPixels(px, 0, hardened.width, 0, 0, hardened.width, hardened.height)
                                        for (i in px.indices) {
                                            val c = px[i]
                                            val jitter = random.nextInt(29) - 14
                                            val rr = ((((c ushr 16) and 0xFF) / 16) * 16 + jitter).coerceIn(0, 255)
                                            val gg = ((((c ushr 8) and 0xFF) / 16) * 16 + jitter).coerceIn(0, 255)
                                            val bb = (((c and 0xFF) / 16) * 16 + jitter).coerceIn(0, 255)
                                            px[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                                        }
                                        hardened.setPixels(px, 0, hardened.width, 0, 0, hardened.width, hardened.height)
                                        val srcRect = Rect(0, 0, hardened.width, hardened.height)
                                        val dstRect = Rect(l, t, r, b)
                                        canvas.drawBitmap(hardened, srcRect, dstRect, mosaicPaint)
                                    } finally {
                                        if (hardened !== tiny) hardened.recycle()
                                    }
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
