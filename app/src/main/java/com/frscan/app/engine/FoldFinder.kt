package com.frscan.app.engine

import android.graphics.Bitmap
import android.os.Build
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds the fold of an open two-page spread so Book Split can start its line there instead of at
 * the middle. Pure Kotlin (unit-tested); the page is reduced to [WORK_LONG] px of luminance first.
 *
 * Each column between 25 % and 75 % of the width is scored on three cues for a vertical fold:
 * - text on both sides but not on the column itself (text = vertical brightness changes of lines),
 * - a darker column than its surroundings (gutter shadow, page curvature),
 * - a straight vertical edge (where two pages meet).
 * The best column wins. On the held-out spreads it lands within 5 % of the width about twice as
 * often as the middle does.
 */
object FoldFinder {

    const val WORK_LONG = 480
    const val MIN_RATIO = 0.25f
    const val MAX_RATIO = 0.75f

    /** Pictures taller than this times their width start the divider in the middle. */
    const val PORTRAIT_RATIO = 1.15f

    // Cue weights, tuned on half of the held-out spreads and checked on the other half
    @Volatile internal var textWeight = 3f
    @Volatile internal var shadeWeight = 3f
    @Volatile internal var edgeWeight = 5f

    /** Suggested split ratio for [bitmap] (already turned as shown), or 0.5 if it is too small. */
    fun suggestSplit(bitmap: Bitmap): Float {
        val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return 0.5f
        } else {
            bitmap
        }
        return try {
            suggestSplit(readable.width, readable.height) { y, out ->
                readable.getPixels(out, 0, readable.width, 0, y, readable.width, 1)
            }
        } finally {
            if (readable !== bitmap) readable.recycle()
        }
    }

    /** As [suggestSplit] for ARGB rows supplied one at a time by [readRow] (row index, out). */
    fun suggestSplit(width: Int, height: Int, readRow: (Int, IntArray) -> Unit): Float {
        if (width < 40 || height < 40) return 0.5f
        // A tall picture is one page, not an open book: a column gap there is no fold
        if (height > width * PORTRAIT_RATIO) return 0.5f
        val s = WORK_LONG.toFloat() / max(width, height)
        val w = max(32, (width * s).roundToInt()).coerceAtMost(width)
        val h = max(32, (height * s).roundToInt()).coerceAtMost(height)
        return foldRatio(binLuma(width, height, w, h, readRow), w, h)
    }

    /** Box-averaged luminance at [dw] x [dh], reading the source one row at a time. */
    internal fun binLuma(sw: Int, sh: Int, dw: Int, dh: Int, readRow: (Int, IntArray) -> Unit): FloatArray {
        val sum = FloatArray(dw * dh)
        val cnt = IntArray(dw * dh)
        val col = IntArray(sw) { (it.toLong() * dw / sw).toInt() }
        val row = IntArray(sw)
        for (y in 0 until sh) {
            readRow(y, row)
            val base = (y.toLong() * dh / sh).toInt() * dw
            for (x in 0 until sw) {
                val c = row[x]
                val l = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
                sum[base + col[x]] += l
                cnt[base + col[x]]++
            }
        }
        for (i in sum.indices) sum[i] /= max(1, cnt[i])
        return sum
    }

    /** Fold position (share of the width) of a vertical fold in luminance [lum] of size [w] x [h]. */
    internal fun foldRatio(lum: FloatArray, w: Int, h: Int): Float = bestColumn(lum, w, h).second

    /** (score, position) of the best fold column; exposed for tests and the lab. */
    internal fun bestColumn(lum: FloatArray, w: Int, h: Int): Pair<Float, Float> {
        val y0 = (h * 0.08).toInt()
        val y1 = (h * 0.92).toInt()
        val rows = y1 - y0
        if (w < 16 || rows < 3) return 0f to 0.5f
        val text = FloatArray(w)
        val lumCol = FloatArray(w)
        val gx = FloatArray(w)
        for (y in y0 until y1) {
            val o = y * w
            for (x in 0 until w) {
                lumCol[x] += lum[o + x]
                if (y + 1 < y1) text[x] += kotlin.math.abs(lum[o + w + x] - lum[o + x])
                if (x + 1 < w) gx[x] += kotlin.math.abs(lum[o + x + 1] - lum[o + x])
            }
        }
        for (x in 0 until w) {
            text[x] /= (rows - 1)
            lumCol[x] /= rows
            gx[x] /= rows
        }
        gx[w - 1] = gx[w - 2]
        val r = max(1, w / 80)
        val textAt = smooth(text, r)
        val lumAt = smooth(lumCol, r)
        val edgeRaw = smooth(gx, 1)
        val textS = prefix(textAt)
        val lumS = prefix(lumAt)
        val edgeS = prefix(edgeRaw)

        val a = max(1, (w * 0.06).toInt())
        val b = (w * 0.25).toInt()
        var best = Float.NEGATIVE_INFINITY
        var at = w / 2
        for (x in (w * 0.25).toInt() until (w * 0.75).toInt()) {
            val l0 = max(0, x - b)
            val r1 = minOf(w, x + b)
            val lt = mean(textS, l0, x - a)
            val rt = mean(textS, x + a, r1)
            val flank = minOf(lt, rt)
            val chan = (flank - textAt[x]) / max(1f, flank)
            val around = (mean(lumS, l0, x - a) + mean(lumS, x + a, r1)) / 2
            val shade = (around - lumAt[x]) / max(1f, around)
            val loc = mean(edgeS, l0, r1)
            val edge = (edgeRaw[x] - loc) / max(1f, loc)
            val score = textWeight * chan + shadeWeight * shade + edgeWeight * edge
            if (score > best) {
                best = score
                at = x
            }
        }
        return best to (at.toFloat() / w).coerceIn(MIN_RATIO, MAX_RATIO)
    }

    /** Box mean of radius [r] with edge padding (same length as [v]). */
    private fun smooth(v: FloatArray, r: Int): FloatArray {
        val n = v.size
        val out = FloatArray(n)
        var acc = 0.0
        for (k in -r..r) acc += v[k.coerceIn(0, n - 1)]
        val inv = 1.0 / (2 * r + 1)
        for (i in 0 until n) {
            out[i] = (acc * inv).toFloat()
            acc += v[(i + r + 1).coerceIn(0, n - 1)] - v[(i - r).coerceIn(0, n - 1)]
        }
        return out
    }

    private fun prefix(v: FloatArray): DoubleArray {
        val p = DoubleArray(v.size + 1)
        for (i in v.indices) p[i + 1] = p[i] + v[i]
        return p
    }

    /** Mean of the values in [from, to) given their prefix sums; empty ranges give 0. */
    private fun mean(p: DoubleArray, from: Int, to: Int): Float =
        if (to <= from) 0f else ((p[to] - p[from]) / (to - from)).toFloat()
}
