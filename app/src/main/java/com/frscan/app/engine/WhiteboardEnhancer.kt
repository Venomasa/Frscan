package com.frscan.app.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Whiteboard filter (pure Kotlin, unit-tested): photos of whiteboards and flip charts have glare,
 * uneven light and grey boards with faint marker strokes. The board is white by definition, so
 * unlike [PaperEnhancer] the light is divided out per channel (removing any colour cast fully),
 * everything close to the board becomes pure white, and marker strokes are darkened and made more
 * colourful so faded blue, red and green markers stay readable.
 */
object WhiteboardEnhancer {

    /** Thumbnail size the board's light is estimated from. */
    const val GRID = 48

    /** Board brightness (share of the local board level) at and above which a pixel is white. */
    private const val WHITE_FROM = 0.86f

    /** At and below this a pixel is fully a marker stroke. */
    private const val STROKE_FROM = 0.58f

    /** Colour boost of marker strokes around their own brightness. */
    private const val STROKE_SATURATION = 1.9f

    /** Per-channel board level across the thumbnail, smooth and unaffected by thin strokes. */
    class BoardLight internal constructor(
        val gridW: Int,
        val gridH: Int,
        internal val r: FloatArray,
        internal val g: FloatArray,
        internal val b: FloatArray
    )

    /** Board light from the photo shrunk to [gridW] x [gridH] ARGB [small] pixels. */
    fun boardLight(small: IntArray, gridW: Int, gridH: Int): BoardLight {
        val n = gridW * gridH
        require(small.size >= n && n > 0)
        fun channel(shift: Int): FloatArray {
            val c = FloatArray(n) { ((small[it] ushr shift) and 0xFF).toFloat() }
            // Strokes are darker than the board: the local maximum ignores them, the blur smooths
            val env = blur(blur(dilate(dilate(c, gridW, gridH), gridW, gridH), gridW, gridH), gridW, gridH)
            for (i in env.indices) env[i] = env[i].coerceAtLeast(24f)
            return env
        }
        return BoardLight(gridW, gridH, channel(16), channel(8), channel(0))
    }

    /** Cleans one row ([y] of [height]) of ARGB pixels in place. */
    fun enhanceRow(row: IntArray, y: Int, width: Int, height: Int, light: BoardLight) {
        val gw = light.gridW
        val gh = light.gridH
        val fy = ((y + 0.5f) * gh / height - 0.5f).coerceIn(0f, gh - 1f)
        val y0 = fy.toInt()
        val y1 = min(gh - 1, y0 + 1)
        val wy = fy - y0
        val xs = gw.toFloat() / width
        for (x in 0 until width) {
            val fx = ((x + 0.5f) * xs - 0.5f).coerceIn(0f, gw - 1f)
            val x0 = fx.toInt()
            val x1 = min(gw - 1, x0 + 1)
            val wx = fx - x0
            fun level(v: FloatArray): Float {
                val top = v[y0 * gw + x0] + (v[y0 * gw + x1] - v[y0 * gw + x0]) * wx
                val bot = v[y1 * gw + x0] + (v[y1 * gw + x1] - v[y1 * gw + x0]) * wx
                return top + (bot - top) * wy
            }
            val c = row[x]
            val qr = (((c ushr 16) and 0xFF) / level(light.r)).coerceIn(0f, 1.2f)
            val qg = (((c ushr 8) and 0xFF) / level(light.g)).coerceIn(0f, 1.2f)
            val qb = ((c and 0xFF) / level(light.b)).coerceIn(0f, 1.2f)
            row[x] = (c and ALPHA) or clean(qr, qg, qb)
        }
    }

    /** RGB (no alpha) for a pixel whose channels are [qr], [qg], [qb] times the board level. */
    internal fun clean(qr: Float, qg: Float, qb: Float): Int {
        val l = 0.299f * qr + 0.587f * qg + 0.114f * qb
        val s = smooth(WHITE_FROM, STROKE_FROM, l)
        if (s <= 0f) return 0xFFFFFF
        // Stroke colour: darker, then more colourful around its own brightness
        val dr = deepen(qr)
        val dg = deepen(qg)
        val db = deepen(qb)
        val dl = 0.299f * dr + 0.587f * dg + 0.114f * db
        val sr = (dl + (dr - dl) * STROKE_SATURATION).coerceIn(0f, 1f)
        val sg = (dl + (dg - dl) * STROKE_SATURATION).coerceIn(0f, 1f)
        val sb = (dl + (db - dl) * STROKE_SATURATION).coerceIn(0f, 1f)
        val r = (255f * (1f - s + sr * s)).toInt().coerceIn(0, 255)
        val g = (255f * (1f - s + sg * s)).toInt().coerceIn(0, 255)
        val b = (255f * (1f - s + sb * s)).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    private fun deepen(q: Float): Float = ((q - 0.12f) / 0.78f).coerceIn(0f, 1f).pow(1.5f)

    private const val ALPHA = 0xFF shl 24

    /** 0 at [from], 1 at [to] (either order), smooth in between. */
    private fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun dilate(src: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0f
            for (dy in -1..1) {
                val yy = (y + dy).coerceIn(0, h - 1) * w
                for (dx in -1..1) m = max(m, src[yy + (x + dx).coerceIn(0, w - 1)])
            }
            out[y * w + x] = m
        }
        return out
    }

    private fun blur(src: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (dy in -1..1) {
                val yy = (y + dy).coerceIn(0, h - 1) * w
                for (dx in -1..1) s += src[yy + (x + dx).coerceIn(0, w - 1)]
            }
            out[y * w + x] = s / 9f
        }
        return out
    }
}
