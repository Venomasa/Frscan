package com.frscan.app.engine

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Vertical shift field that straightens curved text lines: the output pixel (x, y) comes from
 * (x, y + shiftAt(x, y)) of the curved page. Shifts are sampled on a grid of strip centres
 * [xs] by block centres [ys] and interpolated bilinearly between them.
 */
class DewarpField(
    val xs: FloatArray,
    val ys: FloatArray,
    /** Row-major: shift[b * xs.size + s] for block b and strip s. */
    val shift: FloatArray
) {
    val maxShift: Float get() = shift.maxOfOrNull { abs(it) } ?: 0f

    fun shiftAt(x: Float, y: Float): Float {
        val n = xs.size
        val m = ys.size
        val s0: Int
        val s1: Int
        val fx: Float
        when {
            n <= 1 || x <= xs[0] -> { s0 = 0; s1 = 0; fx = 0f }
            x >= xs[n - 1] -> { s0 = n - 1; s1 = n - 1; fx = 0f }
            else -> {
                var lo = 0
                var hi = n - 2
                while (lo < hi) {
                    val mid = (lo + hi + 1) ushr 1
                    if (xs[mid] <= x) lo = mid else hi = mid - 1
                }
                s0 = lo
                s1 = lo + 1
                val span = xs[s1] - xs[s0]
                fx = if (span > 1e-6f) (x - xs[s0]) / span else 0f
            }
        }
        val b0: Int
        val b1: Int
        val fy: Float
        when {
            m <= 1 || y <= ys[0] -> { b0 = 0; b1 = 0; fy = 0f }
            y >= ys[m - 1] -> { b0 = m - 1; b1 = m - 1; fy = 0f }
            else -> {
                var lo = 0
                var hi = m - 2
                while (lo < hi) {
                    val mid = (lo + hi + 1) ushr 1
                    if (ys[mid] <= y) lo = mid else hi = mid - 1
                }
                b0 = lo
                b1 = lo + 1
                val span = ys[b1] - ys[b0]
                fy = if (span > 1e-6f) (y - ys[b0]) / span else 0f
            }
        }
        val top = shift[b0 * n + s0] * (1f - fx) + shift[b0 * n + s1] * fx
        val bottom = shift[b1 * n + s0] * (1f - fx) + shift[b1 * n + s1] * fx
        return top * (1f - fy) + bottom * fy
    }

    /** The same field for an image [factor] times larger. */
    fun scaled(factor: Float): DewarpField = DewarpField(
        FloatArray(xs.size) { xs[it] * factor },
        FloatArray(ys.size) { ys[it] * factor },
        FloatArray(shift.size) { shift[it] * factor }
    )
}

/**
 * Flattens photographed book pages whose text lines bend near the spine (pure Kotlin,
 * unit-tested). The page is cut into narrow vertical strips; the ink profile of each strip is
 * matched against its neighbour's to follow every text line across the page, and the lines are
 * then moved back onto straight rows. Only vertical bending is corrected; pages without enough
 * lines of text are left alone.
 */
object PageDewarper {

    /** Long side the shape is measured at. */
    const val ESTIMATE_MAX_DIMENSION = 1200

    /** Shifts below this (pixels at estimate size) count as a page that is already flat. */
    const val FLAT_SHIFT = 1.5f

    private const val MIN_MATCH = 0.45f
    private const val MIN_VALID_SHARE = 0.4f

    data class Estimate(val field: DewarpField, val validShare: Float, val lineSpacing: Int)

    /**
     * Measures the bend of text lines in a grey image ([gray] 0..255, row-major [w] x [h]).
     * Null when there are not enough text lines to follow.
     */
    fun estimate(gray: IntArray, w: Int, h: Int): Estimate? {
        if (w < 120 || h < 120) return null
        val ink = inkMask(gray, w, h)
        // Ink per row, cumulative along x, so any strip's profile is two lookups per row
        val rowPrefix = IntArray(h * (w + 1))
        for (y in 0 until h) {
            var acc = 0
            val base = y * (w + 1)
            for (x in 0 until w) {
                if (ink[y * w + x]) acc++
                rowPrefix[base + x + 1] = acc
            }
        }
        fun profile(x0: Int, x1: Int): FloatArray {
            val a = x0.coerceIn(0, w)
            val b = x1.coerceIn(0, w)
            val p = FloatArray(h) { y -> (rowPrefix[y * (w + 1) + b] - rowPrefix[y * (w + 1) + a]).toFloat() }
            return smooth(p, 1)
        }

        val spacing = lineSpacing(profile(w / 4, w - w / 4), h) ?: run {
            // Steep curls or two-column gutters can smear a wide projection; fall back to narrow strips.
            val halfW = max(16, w / 16)
            val candidates = ArrayList<Int>(5)
            for (frac in floatArrayOf(0.20f, 0.35f, 0.50f, 0.65f, 0.80f)) {
                val cx = (w * frac).roundToInt()
                lineSpacing(profile(cx - halfW, cx + halfW), h)?.let { candidates += it }
            }
            if (candidates.isEmpty()) return null
            candidates.sort()
            candidates[candidates.size / 2]
        }
        val strips = (w / 32).coerceIn(12, 40)
        val blocks = (h / max(spacing * 5, 60)).coerceIn(4, 16)
        val stripW = w.toFloat() / strips
        val blockH = h.toFloat() / blocks
        val xs = FloatArray(strips) { (it + 0.5f) * stripW }
        val ys = FloatArray(blocks) { (it + 0.5f) * blockH }
        val profiles = Array(strips) { s ->
            profile((xs[s] - stripW).roundToInt(), (xs[s] + stripW).roundToInt())
        }

        val reach = max(2f, spacing * 0.42f)
        val half = max(blockH, spacing * 3f).roundToInt()
        val shift = FloatArray(strips * blocks)
        var valid = 0
        var tried = 0
        val center = strips / 2
        for (b in 0 until blocks) {
            for (dir in intArrayOf(1, -1)) {
                var prevSlope = 0f
                var s = center
                while (s + dir in 0 until strips) {
                    val from = s
                    val to = s + dir
                    val yc = ys[b] + shift[b * strips + from]
                    tried++
                    val match = bestOffset(profiles[from], profiles[to], yc, half, prevSlope, reach)
                    val step = if (match != null) {
                        valid++
                        match
                    } else {
                        // Keep bending the same way, more gently, across a gap without text
                        prevSlope * 0.5f
                    }
                    prevSlope = step
                    shift[b * strips + to] = shift[b * strips + from] + step
                    s = to
                }
            }
        }
        val share = if (tried == 0) 0f else valid.toFloat() / tried
        if (share < MIN_VALID_SHARE) return null
        smoothField(shift, strips, blocks, blockH)
        return Estimate(DewarpField(xs, ys, shift), share, spacing)
    }

    /** Dark marks against their surroundings (text, not shading). */
    internal fun inkMask(gray: IntArray, w: Int, h: Int): BooleanArray {
        val r = max(6, min(w, h) / 50)
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += gray[y * w + x]
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + row
            }
        }
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r)
            val y1 = min(h, y + r + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w, x + r + 1)
                val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] -
                    integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
                val mean = sum.toFloat() / ((x1 - x0) * (y1 - y0))
                out[y * w + x] = mean - gray[y * w + x] > max(18f, mean * 0.12f)
            }
        }
        return out
    }

    /** Distance between text lines from the profile's autocorrelation, or null without a clear rhythm. */
    internal fun lineSpacing(profile: FloatArray, h: Int): Int? {
        val n = profile.size
        val mean = profile.average().toFloat()
        val c = FloatArray(n) { profile[it] - mean }
        var energy = 0.0
        for (v in c) energy += (v * v).toDouble()
        if (energy <= 1e-6) return null
        val minLag = max(6, h / 150)
        val maxLag = max(minLag + 2, h / 8)
        var best = -1
        var bestVal = 0.0
        var prev = Double.MAX_VALUE
        var rising = false
        for (lag in minLag..min(maxLag, n - 1)) {
            var acc = 0.0
            for (i in 0 until n - lag) acc += (c[i] * c[i + lag]).toDouble()
            val v = acc / energy
            // The first clear peak after the curve has started to rise again
            if (v > prev) rising = true
            if (rising && v < prev && prev > 0.15) {
                best = lag - 1
                bestVal = prev
                break
            }
            prev = v
        }
        return if (best > 0 && bestVal > 0.15) best else null
    }

    /**
     * Offset t (sub-pixel) that best aligns rows around [yc] of [a] with rows around yc + t of
     * [b], searched within [reach] of [predicted]. Null when the match is weak or there is too
     * little ink to tell.
     */
    private fun bestOffset(a: FloatArray, b: FloatArray, yc: Float, half: Int, predicted: Float, reach: Float): Float? {
        val n = a.size
        val y0 = (yc - half).roundToInt().coerceIn(0, n)
        val y1 = (yc + half).roundToInt().coerceIn(0, n)
        if (y1 - y0 < half) return null
        var ma = 0f
        for (y in y0 until y1) ma += a[y]
        ma /= (y1 - y0)
        var va = 0f
        for (y in y0 until y1) va += (a[y] - ma) * (a[y] - ma)
        if (va / (y1 - y0) < 0.5f) return null

        val lo = floor(predicted - reach).toInt()
        val hi = floor(predicted + reach).toInt() + 1
        val scores = FloatArray(hi - lo + 1) { Float.NaN }
        var bestT = Int.MIN_VALUE
        var bestScore = -2f
        for (t in lo..hi) {
            val s = ncc(a, b, y0, y1, t, ma, va) ?: continue
            scores[t - lo] = s
            if (s > bestScore) {
                bestScore = s
                bestT = t
            }
        }
        if (bestT == Int.MIN_VALUE || bestScore < MIN_MATCH) return null
        // A best match on the edge of the search is a line further away: do not trust it
        if (bestT == lo || bestT == hi) return null
        val l = scores[bestT - 1 - lo]
        val r = scores[bestT + 1 - lo]
        var frac = 0f
        if (!l.isNaN() && !r.isNaN()) {
            val denom = l - 2 * bestScore + r
            if (denom < -1e-6f) frac = (0.5f * (l - r) / denom).coerceIn(-0.5f, 0.5f)
        }
        return bestT + frac
    }

    private fun ncc(a: FloatArray, b: FloatArray, y0: Int, y1: Int, t: Int, ma: Float, va: Float): Float? {
        val n = b.size
        if (y0 + t < 0 || y1 + t > n) return null
        var mb = 0f
        for (y in y0 until y1) mb += b[y + t]
        mb /= (y1 - y0)
        var vb = 0f
        var cov = 0f
        for (y in y0 until y1) {
            val db = b[y + t] - mb
            vb += db * db
            cov += (a[y] - ma) * db
        }
        if (vb / (y1 - y0) < 0.5f) return null
        return cov / sqrt(va * vb)
    }

    private fun smooth(p: FloatArray, r: Int): FloatArray {
        val out = FloatArray(p.size)
        for (i in p.indices) {
            var acc = 0f
            var cnt = 0
            for (k in max(0, i - r)..min(p.size - 1, i + r)) {
                acc += p[k]
                cnt++
            }
            out[i] = acc / cnt
        }
        return out
    }

    private fun median3(a: Float, b: Float, c: Float): Float =
        max(min(a, b), min(max(a, b), c))

    /** Median of three then a small box blur, across strips and across blocks, keeping y + shift monotonic. */
    private fun smoothField(f: FloatArray, sw: Int, bh: Int, blockH: Float) {
        val tmp = f.copyOf()
        for (b in 0 until bh) {
            val row = b * sw
            for (s in 1 until sw - 1) {
                f[row + s] = median3(tmp[row + s - 1], tmp[row + s], tmp[row + s + 1])
            }
        }
        if (bh >= 3) {
            for (b in 0 until bh) {
                val bLo = max(0, b - 1)
                val bHi = min(bh - 1, b + 1)
                for (s in 0 until sw) {
                    tmp[b * sw + s] = if (bLo == b || bHi == b) {
                        0.5f * (f[bLo * sw + s] + f[bHi * sw + s])
                    } else {
                        median3(f[bLo * sw + s], f[b * sw + s], f[bHi * sw + s])
                    }
                }
            }
        } else {
            System.arraycopy(f, 0, tmp, 0, f.size)
        }
        for (b in 0 until bh) for (s in 0 until sw) {
            var acc = 0f
            var cnt = 0
            for (bb in max(0, b - 1)..min(bh - 1, b + 1)) for (ss in max(0, s - 1)..min(sw - 1, s + 1)) {
                acc += tmp[bb * sw + ss]
                cnt++
            }
            f[b * sw + s] = acc / cnt
        }
        // Prevent vertical self-folding: output rows must map monotonically in source Y.
        val minStep = -0.8f * blockH
        for (s in 0 until sw) {
            for (b in 1 until bh) {
                val prev = f[(b - 1) * sw + s]
                val cur = f[b * sw + s]
                if (cur - prev < minStep) f[b * sw + s] = prev + minStep
            }
        }
    }

    /**
     * Applies [field] to rows [y0, y1) of the output. [src] holds source rows starting at
     * [srcTop] ([srcRows] of them, full width [w]); [out] receives (y1 - y0) rows. Pixels are
     * ARGB; colours are blended per channel between the two nearest source rows.
     */
    fun remapRows(
        src: IntArray, srcTop: Int, srcRows: Int, w: Int, fullH: Int,
        field: DewarpField, y0: Int, y1: Int, out: IntArray
    ) {
        val totalRows = y1 - y0
        if (totalRows <= 0) return
        ParallelWork.runBands(totalRows, minBandRows = 48) { bandStart, bandEnd ->
            val shifts = FloatArray(w)
            for (relY in bandStart until bandEnd) {
                val y = y0 + relY
                val fy = y.toFloat() + 0.5f
                // The field changes slowly: sample it every 8 pixels and interpolate
                var x = 0
                while (x < w) {
                    val xe = min(w - 1, x + 8)
                    val a = field.shiftAt(x + 0.5f, fy)
                    val b = field.shiftAt(xe + 0.5f, fy)
                    for (k in x..xe) shifts[k] = if (xe == x) a else a + (b - a) * (k - x) / (xe - x)
                    x = xe + 1
                }
                val row = relY * w
                for (xx in 0 until w) {
                    val sy = (y + shifts[xx]).coerceIn(0f, (fullH - 1).toFloat())
                    val iy = floor(sy).toInt()
                    val f = sy - iy
                    val r0 = (iy - srcTop).coerceIn(0, srcRows - 1)
                    val r1 = (iy + 1 - srcTop).coerceIn(0, srcRows - 1)
                    val p0 = src[r0 * w + xx]
                    val p1 = src[r1 * w + xx]
                    out[row + xx] = if (f < 0.004f || p0 == p1) p0 else blend(p0, p1, f)
                }
            }
        }
    }

    private fun blend(p0: Int, p1: Int, f: Float): Int {
        val g = 1f - f
        val a = ((p0 ushr 24) * g + (p1 ushr 24) * f).roundToInt()
        val r = (((p0 shr 16) and 0xFF) * g + ((p1 shr 16) and 0xFF) * f).roundToInt()
        val gg = (((p0 shr 8) and 0xFF) * g + ((p1 shr 8) and 0xFF) * f).roundToInt()
        val b = ((p0 and 0xFF) * g + (p1 and 0xFF) * f).roundToInt()
        return (a shl 24) or (r shl 16) or (gg shl 8) or b
    }

    /** Source rows output rows [y0, y1) can reach under [field]. */
    fun sourceRange(field: DewarpField, y0: Int, y1: Int, fullH: Int): IntRange {
        val m = field.maxShift.toInt() + 2
        return max(0, y0 - m) until min(fullH, y1 + m)
    }
}

/** Runs [PageDewarper] on Android bitmaps. */
object PageFlattener {

    /** Rows remapped per pass when applying a field, so a full page never needs a second copy in memory. */
    private const val BAND_ROWS = 256

    /**
     * The bend of [bitmap]'s text lines as a field for the bitmap's own size, or null when no text
     * lines could be followed.
     */
    fun estimate(bitmap: android.graphics.Bitmap): PageDewarper.Estimate? {
        val readable = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == android.graphics.Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            bitmap
        }
        val long = max(readable.width, readable.height)
        val s = min(1f, PageDewarper.ESTIMATE_MAX_DIMENSION.toFloat() / long)
        val w = max(1, (readable.width * s).roundToInt())
        val h = max(1, (readable.height * s).roundToInt())
        var small: android.graphics.Bitmap? = null
        val px = IntArray(w * h)
        try {
            val target = if (s < 1f) {
                android.graphics.Bitmap.createScaledBitmap(readable, w, h, true).also { small = it }
            } else {
                readable
            }
            target.getPixels(px, 0, w, 0, 0, w, h)
        } finally {
            if (small != null && small !== readable && small !== bitmap) small?.recycle()
            if (readable !== bitmap) readable.recycle()
        }
        val gray = IntArray(w * h) { i ->
            val p = px[i]
            (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        val est = PageDewarper.estimate(gray, w, h) ?: return null
        return est.copy(field = est.field.scaled(bitmap.width.toFloat() / w))
    }

    /** True when the bend is too small to be worth changing the page ([field] at [width] x [height]). */
    fun isFlat(field: DewarpField, width: Int, height: Int = width): Boolean {
        val scale = max(1f, max(width, height).toFloat() / PageDewarper.ESTIMATE_MAX_DIMENSION)
        return field.maxShift < PageDewarper.FLAT_SHIFT * scale
    }

    /** A new bitmap with [field] (for [bitmap]'s size) applied, band by band. */
    fun apply(bitmap: android.graphics.Bitmap, field: DewarpField): android.graphics.Bitmap {
        val readable = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == android.graphics.Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Failed to convert hardware bitmap for flattening")
        } else {
            bitmap
        }
        val w = readable.width
        val h = readable.height
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            var y0 = 0
            val dst = IntArray(w * min(BAND_ROWS, h))
            while (y0 < h) {
                val y1 = min(h, y0 + BAND_ROWS)
                val range = PageDewarper.sourceRange(field, y0, y1, h)
                val rows = range.last - range.first + 1
                val src = IntArray(w * rows)
                readable.getPixels(src, 0, w, 0, range.first, w, rows)
                PageDewarper.remapRows(src, range.first, rows, w, h, field, y0, y1, dst)
                out.setPixels(dst, 0, w, 0, y0, w, y1 - y0)
                y0 = y1
            }
        } catch (t: Throwable) {
            out.recycle()
            throw t
        } finally {
            if (readable !== bitmap) readable.recycle()
        }
        return out
    }
}
