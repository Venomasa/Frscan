package com.frscan.app.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Colour-keeping paper clean-up behind the Enhanced filter (pure Kotlin, unit-tested).
 *
 * 1. [lightField] estimates how light falls across the page from a coarse [GRID] x [GRID]
 *    thumbnail: a smooth bright-paper envelope (local maximum, then blurred, so ink does not
 *    darken it) and the page-wide paper colour.
 * 2. [enhanceRow] divides the light out: the paper colour cast is balanced towards neutral white
 *    (limited, so coloured paper keeps a tint) and shadows are lifted to the paper level. Cells
 *    much darker or more colourful than the paper (photos, logos, coloured blocks) only get the
 *    page-wide correction, so they are not bleached.
 * 3. A tone curve turns near-white into pure white and deepens ink; colours get a small boost.
 */
object PaperEnhancer {

    /** Thumbnail size the light field is estimated from. */
    const val GRID = 40

    /** Value clean paper is scaled to before the tone curve; 255 x [WHITE_POINT] and up is white. */
    private const val PAPER = 240f
    private const val WHITE_POINT = 0.95f
    private const val INK_GAMMA = 1.6f
    /** Colour boost after the tone curve, in 1/256 steps (1.15). */
    private const val SATURATION_256 = 294

    /** Largest ratio between the paper's channel gains (balances light casts, keeps coloured paper tinted). */
    private const val MAX_CAST_CORRECTION = 1.18f

    /** Per-cell shading gain (lifting shadows) and page-wide per-channel gains. */
    class LightField internal constructor(
        val gridW: Int,
        val gridH: Int,
        internal val shading: FloatArray,
        internal val gainR: Float,
        internal val gainG: Float,
        internal val gainB: Float
    )

    /** Light field from the page shrunk to [gridW] x [gridH] ARGB [small] pixels. */
    fun lightField(small: IntArray, gridW: Int, gridH: Int): LightField {
        val n = gridW * gridH
        require(small.size >= n && n > 0)
        val r = FloatArray(n) { ((small[it] ushr 16) and 0xFF).toFloat() }
        val g = FloatArray(n) { ((small[it] ushr 8) and 0xFF).toFloat() }
        val b = FloatArray(n) { (small[it] and 0xFF).toFloat() }
        // Luminance-coupled 3x3 dilation avoids inventing phantom rainbow fringes at coloured edges.
        val rawLum = FloatArray(n) { luma(r[it], g[it], b[it]) }
        val dr = FloatArray(n)
        val dg = FloatArray(n)
        val db = FloatArray(n)
        for (y in 0 until gridH) for (x in 0 until gridW) {
            var bestIdx = y * gridW + x
            var bestL = -1f
            for (dy in -1..1) {
                val yy = (y + dy).coerceIn(0, gridH - 1) * gridW
                for (dx in -1..1) {
                    val idx = yy + (x + dx).coerceIn(0, gridW - 1)
                    if (rawLum[idx] > bestL) {
                        bestL = rawLum[idx]
                        bestIdx = idx
                    }
                }
            }
            val dst = y * gridW + x
            dr[dst] = r[bestIdx]
            dg[dst] = g[bestIdx]
            db[dst] = b[bestIdx]
        }
        val er = blur(blur(dr, gridW, gridH), gridW, gridH)
        val eg = blur(blur(dg, gridW, gridH), gridW, gridH)
        val eb = blur(blur(db, gridW, gridH), gridW, gridH)
        val lum = FloatArray(n) { luma(er[it], eg[it], eb[it]) }

        // Page paper colour: median of the brightest third of the cells
        val order = (0 until n).sortedByDescending { lum[it] }
        val top = order.take(max(1, n / 3))
        val pr = median(top.map { er[it] }).coerceAtLeast(24f)
        val pg = median(top.map { eg[it] }).coerceAtLeast(24f)
        val pb = median(top.map { eb[it] }).coerceAtLeast(24f)
        val paperLum = luma(pr, pg, pb)

        var gr = PAPER / pr
        var gg = PAPER / pg
        var gb = PAPER / pb
        val mean = (gr + gg + gb) / 3f
        val lo = mean / kotlin.math.sqrt(MAX_CAST_CORRECTION)
        val hi = mean * kotlin.math.sqrt(MAX_CAST_CORRECTION)
        gr = gr.coerceIn(lo, hi)
        gg = gg.coerceIn(lo, hi)
        gb = gb.coerceIn(lo, hi)
        // Never darken a page that is already brighter than the target
        val floor = min(1f, max(gr, max(gg, gb)))
        if (floor < 1f) {
            gr /= floor
            gg /= floor
            gb /= floor
        }

        val shading = FloatArray(n) { i ->
            val ratio = lum[i] / paperLum
            // How different this cell's colour is from the paper's, beyond plain dimming
            val shift = maxOf(
                kotlin.math.abs(er[i] / pr - ratio),
                kotlin.math.abs(eg[i] / pg - ratio),
                kotlin.math.abs(eb[i] / pb - ratio)
            ) / max(ratio, 0.05f)
            val trust = smooth(0.35f, 0.55f, ratio) * (1f - smooth(0.10f, 0.22f, shift))
            (1f + trust * (1f / max(ratio, 0.05f) - 1f)).coerceIn(0.85f, 3f)
        }
        return LightField(gridW, gridH, shading, gr, gg, gb)
    }

    /** Enhances one row ([y] of [height]) of ARGB pixels in place starting at [offset]. */
    fun enhanceRow(
        row: IntArray,
        y: Int,
        width: Int,
        height: Int,
        field: LightField,
        rowGain: FloatArray = FloatArray(field.gridW),
        offset: Int = 0
    ) {
        val gw = field.gridW
        val gh = field.gridH
        // Grid cells are sampled at their centres
        val fy = ((y + 0.5f) * gh / height - 0.5f).coerceIn(0f, gh - 1f)
        val y0 = fy.toInt()
        val y1 = min(gh - 1, y0 + 1)
        val wy = fy - y0
        for (gx in 0 until gw) {
            val a = field.shading[y0 * gw + gx]
            rowGain[gx] = a + (field.shading[y1 * gw + gx] - a) * wy
        }
        val lut = TONE
        val xs = gw.toFloat() / width
        val kr = field.gainR * 256f
        val kg = field.gainG * 256f
        val kb = field.gainB * 256f
        for (x in 0 until width) {
            val fx = ((x + 0.5f) * xs - 0.5f).coerceIn(0f, gw - 1f)
            val x0 = fx.toInt()
            val x1 = min(gw - 1, x0 + 1)
            val s = rowGain[x0] + (rowGain[x1] - rowGain[x0]) * (fx - x0)
            val c = row[offset + x]
            // Channel x gain in 1/256 steps, through the tone table
            val r = lut[min(LUT_MAX, (((c ushr 16) and 0xFF) * (kr * s).toInt()) shr 8)]
            val g = lut[min(LUT_MAX, (((c ushr 8) and 0xFF) * (kg * s).toInt()) shr 8)]
            val b = lut[min(LUT_MAX, ((c and 0xFF) * (kb * s).toInt()) shr 8)]
            val l = (77 * r + 150 * g + 29 * b) shr 8
            row[offset + x] = (c and ALPHA) or
                (clampByte(l + (((r - l) * SATURATION_256) shr 8)) shl 16) or
                (clampByte(l + (((g - l) * SATURATION_256) shr 8)) shl 8) or
                clampByte(l + (((b - l) * SATURATION_256) shr 8))
        }
    }

    /** Tone curve on a corrected channel value (paper is about [PAPER]); unit-tested. */
    internal fun tone(v: Float): Int {
        val x = v / PAPER
        if (x >= WHITE_POINT) return 255
        if (x <= 0f) return 0
        return (255f * (x / WHITE_POINT).pow(INK_GAMMA)).roundToInt().coerceIn(0, 255)
    }

    private const val LUT_MAX = 1023
    private val TONE = IntArray(LUT_MAX + 1) { tone(it.toFloat()) }

    private const val ALPHA = 0xFF shl 24

    private fun clampByte(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

    private fun luma(r: Float, g: Float, b: Float) = 0.299f * r + 0.587f * g + 0.114f * b

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun median(v: List<Float>): Float = v.sorted()[v.size / 2]

    /** 3x3 box blur with clamped edges. */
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
