package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One brush stroke of the eraser: page-normalised points and the brush width as a share of the page width. */
data class EraseStroke(val points: List<NPoint>, val widthFraction: Float)

/**
 * Page eraser: removes stains, fingers, punch holes and stray marks by filling the painted area
 * with the paper around it. The fill is a push-pull interpolation (pure Kotlin, unit-tested): the
 * pixels outside the brush are averaged up an image pyramid and the holes are filled back down from
 * the coarser levels, so the result follows the paper's shading smoothly in a few passes.
 */
object PageEraser {

    /** Largest number of pixels the fill works on at full detail; larger areas are filled at a reduced scale. */
    private const val MAX_WORK_PIXELS = 3_000_000

    /** Returns a copy of [source] with every pixel under [strokes] filled from its surroundings. */
    fun erase(source: Bitmap, strokes: List<EraseStroke>): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Failed to allocate bitmap for erasing")
        try {
            eraseInPlace(out, strokes)
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }

    private fun eraseInPlace(bitmap: Bitmap, strokes: List<EraseStroke>) {
        val usable = strokes.filter { it.points.isNotEmpty() && it.widthFraction > 0f }
        if (usable.isEmpty()) return
        val w = bitmap.width
        val h = bitmap.height
        // Cluster disjoint strokes so erasing opposite corners never allocates a full-page buffer
        for (cluster in clusterStrokes(usable, w, h)) {
            eraseClusterInPlace(bitmap, cluster, w, h)
        }
    }

    private fun clusterStrokes(strokes: List<EraseStroke>, w: Int, h: Int): List<List<EraseStroke>> {
        val bounds = strokes.mapNotNull { s -> strokeBounds(listOf(s), w, h)?.let { s to it } }
        if (bounds.size <= 1) return bounds.map { listOf(it.first) }
        val parent = IntArray(bounds.size) { it }
        fun find(a: Int): Int {
            var x = a
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun padded(b: IntArray): IntArray {
            val pad = max(8, max(b[4] * 2, min(b[2] - b[0], b[3] - b[1]) / 4))
            return intArrayOf(b[0] - pad, b[1] - pad, b[2] + pad, b[3] + pad)
        }
        val rects = bounds.map { padded(it.second) }
        for (i in bounds.indices) {
            val a = rects[i]
            for (j in i + 1 until bounds.size) {
                val b = rects[j]
                if (a[0] <= b[2] && a[2] >= b[0] && a[1] <= b[3] && a[3] >= b[1]) {
                    val ri = find(i)
                    val rj = find(j)
                    if (ri != rj) parent[ri] = rj
                }
            }
        }
        val groups = LinkedHashMap<Int, ArrayList<EraseStroke>>()
        for (i in bounds.indices) {
            groups.getOrPut(find(i)) { ArrayList() }.add(bounds[i].first)
        }
        return groups.values.toList()
    }

    private fun eraseClusterInPlace(bitmap: Bitmap, cluster: List<EraseStroke>, w: Int, h: Int) {
        val box = strokeBounds(cluster, w, h) ?: return
        // Work on the strokes' area plus a generous ring of paper around them to fill from
        val pad = max(8, max(box[4] * 2, min(box[2] - box[0], box[3] - box[1]) / 4))
        val x0 = max(0, box[0] - pad)
        val y0 = max(0, box[1] - pad)
        val x1 = min(w, box[2] + pad)
        val y1 = min(h, box[3] + pad)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw <= 0 || rh <= 0) return

        val maskBmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ALPHA_8)
        val mask: BooleanArray
        try {
            val canvas = Canvas(maskBmp)
            canvas.translate(-x0.toFloat(), -y0.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = 0xFF000000.toInt()
            }
            for (s in cluster) {
                paint.strokeWidth = (s.widthFraction * w).coerceAtLeast(1f)
                if (s.points.size == 1) {
                    canvas.drawPoint(s.points[0].x * w, s.points[0].y * h, paint)
                } else {
                    val path = Path()
                    path.moveTo(s.points[0].x * w, s.points[0].y * h)
                    for (i in 1 until s.points.size) path.lineTo(s.points[i].x * w, s.points[i].y * h)
                    canvas.drawPath(path, paint)
                }
            }
            // Respect ALPHA_8 rowBytes padding on Skia builds that align rows to 4 bytes
            val stride = maskBmp.rowBytes
            val alpha = ByteArray(maskBmp.byteCount)
            maskBmp.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(alpha))
            mask = BooleanArray(rw * rh)
            for (y in 0 until rh) {
                val srcRow = y * stride
                val dstRow = y * rw
                for (x in 0 until rw) {
                    mask[dstRow + x] = alpha[srcRow + x].toInt() != 0
                }
            }
        } finally {
            maskBmp.recycle()
        }
        val px = IntArray(rw * rh)
        bitmap.getPixels(px, 0, rw, x0, y0, rw, rh)
        fill(px, rw, rh, mask)
        bitmap.setPixels(px, 0, rw, x0, y0, rw, rh)
    }

    /** Pixel bounds (x0, y0, x1, y1) of all strokes and the widest brush radius, or null when off the page. */
    internal fun strokeBounds(strokes: List<EraseStroke>, w: Int, h: Int): IntArray? {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var radius = 0f
        for (s in strokes) {
            val r = s.widthFraction * w / 2f + 1f
            radius = max(radius, r)
            for (p in s.points) {
                minX = min(minX, p.x * w - r)
                maxX = max(maxX, p.x * w + r)
                minY = min(minY, p.y * h - r)
                maxY = max(maxY, p.y * h + r)
            }
        }
        val x0 = max(0, minX.toInt())
        val y0 = max(0, minY.toInt())
        val x1 = min(w, ceil(maxX).toInt())
        val y1 = min(h, ceil(maxY).toInt())
        if (x1 <= x0 || y1 <= y0) return null
        return intArrayOf(x0, y0, x1, y1, ceil(radius).toInt())
    }

    /**
     * Fills the ARGB pixels of [px] ([w] x [h]) where [mask] is true from the unmasked ones, in
     * place (push-pull). Pixels outside the mask are never changed. Areas larger than
     * [maxWorkPixels] are filled on a block-averaged copy, which is smooth anyway.
     */
    internal fun fill(px: IntArray, w: Int, h: Int, mask: BooleanArray, maxWorkPixels: Int = MAX_WORK_PIXELS) {
        if (mask.none { it }) return
        if (mask.all { it }) return // nothing to fill from
        // Fill from the paper only: print next to the brush would smear in as grey ghost text
        val source = paperSources(px, w, h, mask)
        val f = max(1, ceil(sqrt(w.toDouble() * h / maxWorkPixels)).toInt())
        val bw = (w + f - 1) / f
        val bh = (h + f - 1) / f
        // Base level: per block, weighted colour sums and exact fractional coverage in [0, 1]
        var lw = bw
        var lh = bh
        var level = FloatArray(bw * bh * 4)
        val blockCount = IntArray(bw * bh)
        for (y in 0 until h) {
            val by = y / f
            for (x in 0 until w) {
                val bi = by * bw + x / f
                blockCount[bi]++
                val i = y * w + x
                if (!source[i]) continue
                val c = px[i]
                val k = bi * 4
                level[k] += ((c ushr 16) and 0xFF).toFloat()
                level[k + 1] += ((c ushr 8) and 0xFF).toFloat()
                level[k + 2] += (c and 0xFF).toFloat()
                level[k + 3] += 1f
            }
        }
        for (bi in 0 until bw * bh) {
            val inv = 1f / max(1, blockCount[bi])
            val k = bi * 4
            level[k] *= inv
            level[k + 1] *= inv
            level[k + 2] *= inv
            level[k + 3] *= inv
        }
        // Push: average 2x2 children up to a single cell so fractional coverage stays in [0, 1]
        // (avoids weight saturation where 1 pixel out of 4^L would zero out smoother coarser levels).
        val levels = ArrayList<FloatArray>()
        val sizes = ArrayList<IntArray>()
        levels += level
        sizes += intArrayOf(lw, lh)
        while (lw > 1 || lh > 1) {
            val nw = (lw + 1) / 2
            val nh = (lh + 1) / 2
            val up = FloatArray(nw * nh * 4)
            val childCnt = IntArray(nw * nh)
            for (y in 0 until lh) for (x in 0 until lw) {
                val s = (y * lw + x) * 4
                val di = (y / 2) * nw + x / 2
                childCnt[di]++
                val d = di * 4
                for (c in 0 until 4) up[d + c] += level[s + c]
            }
            for (di in 0 until nw * nh) {
                val inv = 1f / max(1, childCnt[di])
                val d = di * 4
                for (c in 0 until 4) up[d + c] *= inv
            }
            level = up
            lw = nw
            lh = nh
            levels += level
            sizes += intArrayOf(lw, lh)
        }
        // Pull: each level's colour, holes taken from the filled coarser level
        var coarse: FloatArray? = null
        var cw = 0
        var ch = 0
        for (li in levels.indices.reversed()) {
            val lv = levels[li]
            val (ww, hh) = sizes[li].let { it[0] to it[1] }
            val filled = FloatArray(ww * hh * 3)
            for (y in 0 until hh) for (x in 0 until ww) {
                val k = y * ww + x
                val wt = lv[k * 4 + 3]
                var r = 0f
                var g = 0f
                var b = 0f
                if (wt > 0f) {
                    r = lv[k * 4] / wt
                    g = lv[k * 4 + 1] / wt
                    b = lv[k * 4 + 2] / wt
                }
                val a = min(1f, wt)
                if (a < 1f && coarse != null) {
                    val sx = ((x + 0.5f) / 2f - 0.5f).coerceIn(0f, cw - 1f)
                    val sy = ((y + 0.5f) / 2f - 0.5f).coerceIn(0f, ch - 1f)
                    r = r * a + sample(coarse, cw, ch, sx, sy, 0) * (1f - a)
                    g = g * a + sample(coarse, cw, ch, sx, sy, 1) * (1f - a)
                    b = b * a + sample(coarse, cw, ch, sx, sy, 2) * (1f - a)
                }
                filled[k * 3] = r
                filled[k * 3 + 1] = g
                filled[k * 3 + 2] = b
            }
            coarse = filled
            cw = ww
            ch = hh
        }
        val base = coarse ?: return
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (!mask[i]) continue
            val sx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, bw - 1f)
            val sy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, bh - 1f)
            val r = sample(base, bw, bh, sx, sy, 0).toInt().coerceIn(0, 255)
            val g = sample(base, bw, bh, sx, sy, 1).toInt().coerceIn(0, 255)
            val b = sample(base, bw, bh, sx, sy, 2).toInt().coerceIn(0, 255)
            px[i] = (px[i] and (0xFF shl 24)) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Ink darker than this share of the local paper brightness never feeds the fill. */
    internal const val INK_RATIO = 0.72f

    /**
     * Unmasked pixels that look like paper: at least [INK_RATIO] of the brightest unmasked pixel
     * in their neighbourhood (blocks, 3 x 3 dilated), so shading and tinted paper still count but
     * text and lines do not. Falls back to every unmasked pixel when almost none qualify (a dark
     * photo, a solid colour), so the fill always has something to work from.
     */
    internal fun paperSources(px: IntArray, w: Int, h: Int, mask: BooleanArray): BooleanArray {
        val cell = max(8, min(w, h) / 12)
        val gw = (w + cell - 1) / cell
        val gh = (h + cell - 1) / cell
        val lum = IntArray(w * h)
        val grid = IntArray(gw * gh)
        var unmasked = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (mask[i]) continue
            unmasked++
            val c = px[i]
            val l = (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            lum[i] = l
            val g = (y / cell) * gw + x / cell
            if (l > grid[g]) grid[g] = l
        }
        val local = IntArray(gw * gh)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            var m = 0
            for (dy in -1..1) for (dx in -1..1) {
                val ny = gy + dy
                val nx = gx + dx
                if (ny in 0 until gh && nx in 0 until gw) m = max(m, grid[ny * gw + nx])
            }
            local[gy * gw + gx] = m
        }
        var kept = 0
        val source = BooleanArray(w * h) { i ->
            if (mask[i]) {
                false
            } else {
                val paper = local[((i / w) / cell) * gw + (i % w) / cell]
                (lum[i] >= paper * INK_RATIO).also { if (it) kept++ }
            }
        }
        return if (kept * 100 < unmasked) BooleanArray(w * h) { !mask[it] } else source
    }

    private fun sample(v: FloatArray, w: Int, h: Int, x: Float, y: Float, c: Int): Float {
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val fx = x - x0
        val fy = y - y0
        val a = v[(y0 * w + x0) * 3 + c] + (v[(y0 * w + x1) * 3 + c] - v[(y0 * w + x0) * 3 + c]) * fx
        val b = v[(y1 * w + x0) * 3 + c] + (v[(y1 * w + x1) * 3 + c] - v[(y1 * w + x0) * 3 + c]) * fx
        return a + (b - a) * fy
    }
}
