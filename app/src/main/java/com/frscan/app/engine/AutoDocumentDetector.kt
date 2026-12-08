package com.frscan.app.engine

import android.graphics.Bitmap
import android.os.Build
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object AutoDocumentDetector {

    /**
     * Pure-Kotlin geometry validator (unit-tested):
     * Ensures [quad] is strictly clockwise convex, non-degenerate, covers a realistic document
     * area (15%..95% of frame so full-bleed scans aren't over-cropped), and has sensible edge lengths.
     */
    fun isValidDocumentQuad(quad: NormalizedQuad, maxArea: Float = 0.95f): Boolean {
        val pts = listOf(
            quad.topLeftX to quad.topLeftY,
            quad.topRightX to quad.topRightY,
            quad.bottomRightX to quad.bottomRightY,
            quad.bottomLeftX to quad.bottomLeftY
        )

        if (pts.any { (x, y) -> !x.isFinite() || !y.isFinite() || x < 0f || x > 1f || y < 0f || y > 1f }) {
            return false
        }

        for (i in 0 until 4) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[(i + 1) % 4]
            if (hypot(x2 - x1, y2 - y1) < 0.18f) return false
        }

        // Enforce strictly clockwise winding in screen space (+X right, +Y down) so quads are never mirrored
        for (i in 0 until 4) {
            val (x0, y0) = pts[i]
            val (x1, y1) = pts[(i + 1) % 4]
            val (x2, y2) = pts[(i + 2) % 4]
            val cross = (x1 - x0) * (y2 - y1) - (y1 - y0) * (x2 - x1)
            if (cross <= 1e-4f) return false
        }

        var area2 = 0f
        for (i in 0 until 4) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[(i + 1) % 4]
            area2 += (x1 * y2 - x2 * y1)
        }
        val area = abs(area2) * 0.5f
        return area in 0.15f..maxArea
    }

    /**
     * Pure-Kotlin Andrew's Monotone Chain convex hull + maximum-area inscribed 4-corner extractor
     * (unit-tested). Accurately finds document corners even for strongly trapezoidal perspective
     * shots or ~45-degree rotated pages where min/max(x±y) clips corners.
     */
    internal fun extractQuadFromBoundaryPoints(
        points: List<Pair<Int, Int>>,
        w: Int,
        h: Int,
        pad: Float = 0.008f,
        maxArea: Float = 0.95f
    ): NormalizedQuad? {
        if (points.size < 4 || w <= 1 || h <= 1) return null
        val hull = computeConvexHull(points)
        if (hull.size < 4) return null

        // Subsample hull only if unusually dense so exact max-area 4-gon stays < 1ms
        val sampled = if (hull.size <= 48) {
            hull
        } else {
            val step = hull.size.toFloat() / 48f
            List(48) { i -> hull[(i * step).toInt().coerceIn(0, hull.lastIndex)] }
        }

        val n = sampled.size
        var bestArea = -1.0
        var bestQuad: List<Pair<Int, Int>>? = null

        for (i in 0 until n - 3) {
            val a = sampled[i]
            for (j in i + 1 until n - 2) {
                val b = sampled[j]
                // Find best k between j+1 and n-2 and best l > k using triangle maximization
                for (k in j + 1 until n - 1) {
                    val c = sampled[k]
                    val areaABC = abs(cross(a, b, c)) * 0.5
                    // Best fourth vertex l in (k+1..n-1) maximizing triangle (a, c, l)
                    var bestL = -1
                    var maxTri = -1.0
                    for (l in k + 1 until n) {
                        val tri = abs(cross(a, c, sampled[l])) * 0.5
                        if (tri > maxTri) {
                            maxTri = tri
                            bestL = l
                        }
                    }
                    if (bestL >= 0) {
                        val total = areaABC + maxTri
                        if (total > bestArea) {
                            bestArea = total
                            bestQuad = listOf(a, b, c, sampled[bestL])
                        }
                    }
                }
            }
        }

        val chosen = bestQuad ?: return null
        val ordered = orderCornersClockwiseFromTopLeft(chosen)
        val maxX = (w - 1).toFloat()
        val maxY = (h - 1).toFloat()

        val candidate = NormalizedQuad(
            topLeftX = (ordered[0].first / maxX - pad).coerceIn(0f, 1f),
            topLeftY = (ordered[0].second / maxY - pad).coerceIn(0f, 1f),
            topRightX = (ordered[1].first / maxX + pad).coerceIn(0f, 1f),
            topRightY = (ordered[1].second / maxY - pad).coerceIn(0f, 1f),
            bottomRightX = (ordered[2].first / maxX + pad).coerceIn(0f, 1f),
            bottomRightY = (ordered[2].second / maxY + pad).coerceIn(0f, 1f),
            bottomLeftX = (ordered[3].first / maxX - pad).coerceIn(0f, 1f),
            bottomLeftY = (ordered[3].second / maxY + pad).coerceIn(0f, 1f)
        )
        return if (isValidDocumentQuad(candidate, maxArea)) candidate else null
    }

    private fun cross(o: Pair<Int, Int>, a: Pair<Int, Int>, b: Pair<Int, Int>): Long {
        return (a.first - o.first).toLong() * (b.second - o.second).toLong() -
            (a.second - o.second).toLong() * (b.first - o.first).toLong()
    }

    private fun computeConvexHull(pts: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val sorted = pts.distinct().sortedWith(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })
        if (sorted.size <= 2) return sorted

        val lower = ArrayList<Pair<Int, Int>>(sorted.size)
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0L) {
                lower.removeAt(lower.lastIndex)
            }
            lower.add(p)
        }

        val upper = ArrayList<Pair<Int, Int>>(sorted.size)
        for (i in sorted.lastIndex downTo 0) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0L) {
                upper.removeAt(upper.lastIndex)
            }
            upper.add(p)
        }

        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        lower.addAll(upper)
        return lower
    }

    private fun orderCornersClockwiseFromTopLeft(corners: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val cx = corners.sumOf { it.first }.toDouble() / corners.size
        val cy = corners.sumOf { it.second }.toDouble() / corners.size
        // In screen coordinates (+X right, +Y down), sorting ascending by atan2(y - cy, x - cx) orders clockwise
        val cw = corners.sortedBy { atan2(it.second - cy, it.first - cx) }
        var tlIdx = 0
        var minSum = Int.MAX_VALUE
        cw.forEachIndexed { idx, p ->
            val sum = p.first + p.second
            if (sum < minSum) {
                minSum = sum
                tlIdx = idx
            }
        }
        return List(4) { i -> cw[(tlIdx + i) % 4] }
    }

    /** Working resolution of the detector (long side, pixels). */
    internal const val WORK_MAX_SIDE = 400
    private const val PRESCALE_MAX_SIDE = 1200

    /** Minimum mean brightness step across a quad's visible edges for it to count as a paper border. */
    internal const val MIN_EDGE_CONTRAST = 12f

    /** Every visible edge must step at least this much (an edge running through the page fails). */
    internal const val MIN_SINGLE_EDGE_CONTRAST = 8f

    /** Mean and weakest edge contrast of a candidate's visible (non-frame) edges. */
    internal data class EdgeScore(val mean: Float, val weakest: Float, val edges: Int)

    /**
     * Detects document corners in [source]. The bitmap is shrunk once by the platform and then
     * area-averaged to [WORK_MAX_SIDE] in pure Kotlin ([detect]) so carpet / wood texture does not
     * alias into false edges. Returns null when no paper border is visible (already cropped or
     * the paper fills the frame).
     */
    fun detectDocumentQuad(source: Bitmap): NormalizedQuad? {
        if (source.width < 64 || source.height < 64) return null
        val scale = min(1f, PRESCALE_MAX_SIDE.toFloat() / max(source.width, source.height).toFloat())
        val w = max(1, (source.width * scale).roundToInt())
        val h = max(1, (source.height * scale).roundToInt())
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(source, w, h, true) else source
        val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            scaled.config == Bitmap.Config.HARDWARE
        ) {
            val swCopy = scaled.copy(Bitmap.Config.ARGB_8888, false)
            if (scaled !== source) scaled.recycle()
            swCopy ?: return null
        } else {
            scaled
        }
        return try {
            val pixels = IntArray(w * h)
            readable.getPixels(pixels, 0, w, 0, 0, w, h)
            detect(pixels, w, h)
        } finally {
            if (readable !== source) readable.recycle()
        }
    }

    /**
     * Pure-Kotlin detector on ARGB [pixels] (unit-tested on real photos). Builds several candidate
     * quads (bright neutral "paper" mask, background-contrast mask, edge projection) and keeps the
     * one whose non-frame edges show the strongest inside/outside brightness step. Inner table
     * frames and text blocks have paper on both sides of their lines, so they score near zero.
     */
    fun detect(pixels: IntArray, width: Int, height: Int): NormalizedQuad? {
        // Candidates come most-trusted first; the paper mask follows the real sheet outline, the
        // fallbacks are only used when it is missing or one of its edges runs through the page.
        return scoredCandidates(pixels, width, height).firstOrNull { (_, score) ->
            score != null && score.mean >= MIN_EDGE_CONTRAST && score.weakest >= MIN_SINGLE_EDGE_CONTRAST
        }?.first
    }

    /** Candidate quads, most trusted first, with edge scores (null = all edges on the frame). */
    internal fun scoredCandidates(pixels: IntArray, width: Int, height: Int): List<Pair<NormalizedQuad, EdgeScore?>> {
        if (width < 64 || height < 64 || pixels.size < width * height) return emptyList()
        val f = max(width, height).toFloat() / WORK_MAX_SIDE
        val w = if (f > 1f) max(16, (width / f).roundToInt()) else width
        val h = if (f > 1f) max(16, (height / f).roundToInt()) else height
        val small = if (w == width && h == height) pixels else areaDownsample(pixels, width, height, w, h)

        val lum = FloatArray(w * h)
        val chroma = FloatArray(w * h)
        for (i in 0 until w * h) {
            val c = small[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
            chroma[i] = (max(r, max(g, b)) - min(r, min(g, b))).toFloat()
        }

        val candidates = ArrayList<NormalizedQuad>(3)
        paperMaskCandidate(lum, chroma, w, h)?.let { candidates += it }
        contrastMaskCandidate(small, lum, w, h)?.let { candidates += it }
        detectByEdgeProjection(sobel(lum, w, h), w, h)?.let { candidates += it }

        return candidates.map { it to quadEdgeScore(it, lum, chroma, w, h) }
    }

    /** Box-averages [src] (sw x sh ARGB) down to dw x dh (pure, unit-tested via [detect]). */
    internal fun areaDownsample(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        for (dy in 0 until dh) {
            val y0 = dy * sh / dh
            val y1 = max(y0 + 1, (dy + 1) * sh / dh)
            for (dx in 0 until dw) {
                val x0 = dx * sw / dw
                val x1 = max(x0 + 1, (dx + 1) * sw / dw)
                var r = 0L
                var g = 0L
                var b = 0L
                for (y in y0 until y1) {
                    val row = y * sw
                    for (x in x0 until x1) {
                        val c = src[row + x]
                        r += (c ushr 16) and 0xFF
                        g += (c ushr 8) and 0xFF
                        b += c and 0xFF
                    }
                }
                val n = ((y1 - y0) * (x1 - x0)).toLong()
                out[dy * dw + dx] = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            }
        }
        return out
    }

    /**
     * Median inside/outside brightness step along the quad's edges, skipping edges that run along
     * the image frame (paper extending past the photo). Null when every edge is on the frame.
     */
    internal fun quadEdgeScore(quad: NormalizedQuad, lum: FloatArray, chroma: FloatArray, w: Int, h: Int): EdgeScore? {
        val maxX = (w - 1).toFloat()
        val maxY = (h - 1).toFloat()
        val xs = floatArrayOf(quad.topLeftX * maxX, quad.topRightX * maxX, quad.bottomRightX * maxX, quad.bottomLeftX * maxX)
        val ys = floatArrayOf(quad.topLeftY * maxY, quad.topRightY * maxY, quad.bottomRightY * maxY, quad.bottomLeftY * maxY)
        val cx = xs.average().toFloat()
        val cy = ys.average().toFloat()
        val offset = max(4f, max(w, h) * 0.018f)
        val frame = 2.5f
        var sum = 0f
        var weakest = Float.MAX_VALUE
        var edges = 0
        val samples = FloatArray(40)
        for (i in 0 until 4) {
            val x0 = xs[i]
            val y0 = ys[i]
            val x1 = xs[(i + 1) % 4]
            val y1 = ys[(i + 1) % 4]
            val onFrame = (x0 < frame && x1 < frame) || (y0 < frame && y1 < frame) ||
                (x0 > maxX - frame && x1 > maxX - frame) || (y0 > maxY - frame && y1 > maxY - frame)
            if (onFrame) continue
            val len = hypot(x1 - x0, y1 - y0)
            if (len < 1f) continue
            var nx = (y1 - y0) / len
            var ny = -(x1 - x0) / len
            if (((x0 + x1) / 2f - cx) * nx + ((y0 + y1) / 2f - cy) * ny < 0f) {
                nx = -nx
                ny = -ny
            }
            var n = 0
            for (k in 0 until 40) {
                val t = 0.1f + 0.8f * k / 39f
                val px = x0 + (x1 - x0) * t
                val py = y0 + (y1 - y0) * t
                val ox = px + nx * offset
                val oy = py + ny * offset
                if (ox < 0f || ox > maxX || oy < 0f || oy > maxY) continue
                val ix = (px - nx * offset).coerceIn(0f, maxX).toInt()
                val iy = (py - ny * offset).coerceIn(0f, maxY).toInt()
                val inside = iy * w + ix
                val outside = oy.toInt() * w + ox.toInt()
                samples[n++] = abs(lum[inside] - lum[outside]) + 0.7f * abs(chroma[inside] - chroma[outside])
            }
            if (n < 10) continue
            java.util.Arrays.sort(samples, 0, n)
            val median = samples[n / 2]
            sum += median
            weakest = min(weakest, median)
            edges++
        }
        return if (edges == 0) null else EdgeScore(sum / edges, weakest, edges)
    }

    /**
     * Paper is brighter and more neutral than desks, carpets and fabric: Otsu-threshold
     * (luminance - 1.6 x chroma), close text gaps, open texture specks, then fit the largest blob.
     */
    private fun paperMaskCandidate(lum: FloatArray, chroma: FloatArray, w: Int, h: Int): NormalizedQuad? {
        val score = FloatArray(w * h) { lum[it] - 1.6f * chroma[it] }
        val threshold = otsuThreshold(score) ?: return null
        var mask = BooleanArray(w * h) { score[it] > threshold }
        val r = max(2, (max(w, h) * 0.012f).roundToInt())
        mask = dilate(mask, w, h, r).let { erode(it, w, h, r) } // closing
        mask = erode(mask, w, h, r).let { dilate(it, w, h, r) } // opening
        val component = findLargestComponent(mask, w, h, minFraction = 0.12f, maxFraction = 0.995f) ?: return null
        // Edge contrast (not area) guards against over-cropping here, so allow sheets that nearly fill the photo
        return extractQuadFromComponent(component, mask, w, h, maxArea = 0.99f)
    }

    internal fun otsuThreshold(values: FloatArray): Float? {
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (v in values) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        if (hi - lo < 1f) return null
        val bins = 256
        val hist = IntArray(bins)
        val span = (hi - lo) / bins
        for (v in values) hist[((v - lo) / span).toInt().coerceIn(0, bins - 1)]++
        val total = values.size.toDouble()
        var sumAll = 0.0
        for (i in 0 until bins) sumAll += i * hist[i].toDouble()
        var wB = 0.0
        var sumB = 0.0
        var best = -1.0
        var bestIdx = 0
        for (i in 0 until bins) {
            wB += hist[i]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) {
                best = between
                bestIdx = i
            }
        }
        return lo + (bestIdx + 1) * span
    }

    /** Square-window dilation (separable running count, O(n) per pass). */
    private fun dilate(mask: BooleanArray, w: Int, h: Int, r: Int): BooleanArray =
        windowPass(windowPass(mask, w, h, r, horizontal = true, any = true), w, h, r, horizontal = false, any = true)

    private fun erode(mask: BooleanArray, w: Int, h: Int, r: Int): BooleanArray =
        windowPass(windowPass(mask, w, h, r, horizontal = true, any = false), w, h, r, horizontal = false, any = false)

    private fun windowPass(mask: BooleanArray, w: Int, h: Int, r: Int, horizontal: Boolean, any: Boolean): BooleanArray {
        val out = BooleanArray(w * h)
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        for (line in 0 until lines) {
            fun at(i: Int): Boolean {
                val c = i.coerceIn(0, len - 1) // edge replicate
                return if (horizontal) mask[line * w + c] else mask[c * w + line]
            }
            var count = 0
            for (i in -r..r) if (at(i)) count++
            for (i in 0 until len) {
                val hit = if (any) count > 0 else count == 2 * r + 1
                if (horizontal) out[line * w + i] = hit else out[i * w + line] = hit
                if (at(i - r)) count--
                if (at(i + r + 1)) count++
            }
        }
        return out
    }

    private fun sobel(lum: FloatArray, w: Int, h: Int): FloatArray {
        val edges = FloatArray(w * h)
        for (y in 1 until h - 1) {
            val rPrev = (y - 1) * w
            val rCur = y * w
            val rNext = (y + 1) * w
            for (x in 1 until w - 1) {
                val gx = -lum[rPrev + x - 1] + lum[rPrev + x + 1] -
                    2f * lum[rCur + x - 1] + 2f * lum[rCur + x + 1] -
                    lum[rNext + x - 1] + lum[rNext + x + 1]
                val gy = -lum[rPrev + x - 1] - 2f * lum[rPrev + x] - lum[rPrev + x + 1] +
                    lum[rNext + x - 1] + 2f * lum[rNext + x] + lum[rNext + x + 1]
                edges[rCur + x] = abs(gx) + abs(gy)
            }
        }
        return edges
    }

    /** Foreground = pixels whose color differs from the median frame-border color. */
    private fun contrastMaskCandidate(pixels: IntArray, lum: FloatArray, w: Int, h: Int): NormalizedQuad? {
        val edges = sobel(lum, w, h)

        // Robust median border background sampling (resists document touching one frame edge)
        val borderX = max(2, (w * 0.045f).roundToInt())
        val borderY = max(2, (h * 0.045f).roundToInt())

        val rSamples = ArrayList<Int>(w * 8)
        val gSamples = ArrayList<Int>(w * 8)
        val bSamples = ArrayList<Int>(w * 8)
        for (y in 0 until h) {
            val inY = y < borderY || y >= h - borderY
            for (x in 0 until w) {
                if (inY || x < borderX || x >= w - borderX) {
                    val c = pixels[y * w + x]
                    rSamples.add((c ushr 16) and 0xFF)
                    gSamples.add((c ushr 8) and 0xFF)
                    bSamples.add(c and 0xFF)
                }
            }
        }
        val count = rSamples.size
        if (count == 0) return null

        rSamples.sort()
        gSamples.sort()
        bSamples.sort()
        val mid = count / 2
        val bgR = rSamples[mid].toFloat()
        val bgG = gSamples[mid].toFloat()
        val bgB = bSamples[mid].toFloat()
        val bgLum = 0.299f * bgR + 0.587f * bgG + 0.114f * bgB

        val borderDists = FloatArray(count)
        var idxSample = 0
        for (y in 0 until h) {
            val inY = y < borderY || y >= h - borderY
            for (x in 0 until w) {
                if (inY || x < borderX || x >= w - borderX) {
                    val c = pixels[y * w + x]
                    val dr = ((c ushr 16) and 0xFF) - bgR
                    val dg = ((c ushr 8) and 0xFF) - bgG
                    val db = (c and 0xFF) - bgB
                    borderDists[idxSample++] = sqrt(dr * dr + dg * dg + db * db)
                }
            }
        }
        borderDists.sort()
        val medianDev = borderDists[count / 2]
        val colorThreshold = max(28f, medianDev * 2.6f).coerceAtMost(85f)

        val rawMask = BooleanArray(w * h)
        for (i in 0 until w * h) {
            val c = pixels[i]
            val r = ((c ushr 16) and 0xFF).toFloat()
            val g = ((c ushr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            val dist = sqrt((r - bgR) * (r - bgR) + (g - bgG) * (g - bgG) + (b - bgB) * (b - bgB))
            val isColorDiff = dist > colorThreshold && (lum[i] >= bgLum - 22f || dist > colorThreshold * 1.25f)
            val isVeryStrongEdge = edges[i] > 145f && dist > colorThreshold * 0.6f
            rawMask[i] = isColorDiff || isVeryStrongEdge
        }

        // 3x3 majority smoothing
        val cleanMask = BooleanArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                var hits = 0
                for (dy in -1..1) {
                    val nRow = (y + dy) * w
                    for (dx in -1..1) {
                        if (rawMask[nRow + x + dx]) hits++
                    }
                }
                cleanMask[row + x] = hits >= 5
            }
        }

        val component = findLargestComponent(cleanMask, w, h, minFraction = 0.14f, maxFraction = 0.92f) ?: return null
        return extractQuadFromComponent(component, cleanMask, w, h)
    }

    private fun findLargestComponent(
        mask: BooleanArray,
        w: Int,
        h: Int,
        minFraction: Float,
        maxFraction: Float
    ): IntArray? {
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var bestSize = 0
        var bestComponent: IntArray? = null

        for (startIdx in mask.indices) {
            if (!mask[startIdx] || visited[startIdx]) continue
            var head = 0
            var tail = 0
            queue[tail++] = startIdx
            visited[startIdx] = true

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % w
                val cy = cur / w

                if (cx > 0) {
                    val n = cur - 1
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (cx < w - 1) {
                    val n = cur + 1
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (cy > 0) {
                    val n = cur - w
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (cy < h - 1) {
                    val n = cur + w
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
            }

            if (tail > bestSize) {
                bestSize = tail
                bestComponent = queue.copyOf(tail)
            }
        }

        val comp = bestComponent ?: return null
        val frac = comp.size.toFloat() / (w * h).toFloat()
        return if (frac in minFraction..maxFraction) comp else null
    }

    private fun extractQuadFromComponent(
        component: IntArray,
        mask: BooleanArray,
        w: Int,
        h: Int,
        maxArea: Float = 0.95f
    ): NormalizedQuad? {
        val boundary = ArrayList<Pair<Int, Int>>(component.size / 6 + 16)
        for (idx in component) {
            val x = idx % w
            val y = idx / w
            val isEdge = x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                !mask[idx - 1] || !mask[idx + 1] || !mask[idx - w] || !mask[idx + w]
            if (isEdge) {
                boundary.add(x to y)
            }
        }
        return extractQuadFromBoundaryPoints(boundary, w, h, maxArea = maxArea)
    }

    private fun detectByEdgeProjection(edges: FloatArray, w: Int, h: Int): NormalizedQuad? {
        val edgeThresh = 95f
        val rowCounts = IntArray(h)
        val colCounts = IntArray(w)

        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                if (edges[row + x] > edgeThresh) {
                    rowCounts[y]++
                    colCounts[x]++
                }
            }
        }

        val minRowHits = max(4, (w * 0.08f).roundToInt())
        val minColHits = max(4, (h * 0.08f).roundToInt())

        val top = (2 until h - 2).firstOrNull { rowCounts[it] >= minRowHits } ?: return null
        val bottom = (h - 3 downTo 2).firstOrNull { rowCounts[it] >= minRowHits } ?: return null
        val left = (2 until w - 2).firstOrNull { colCounts[it] >= minColHits } ?: return null
        val right = (w - 3 downTo 2).firstOrNull { colCounts[it] >= minColHits } ?: return null

        val maxX = (w - 1).toFloat()
        val maxY = (h - 1).toFloat()
        val candidate = NormalizedQuad(
            topLeftX = (left / maxX).coerceIn(0f, 1f),
            topLeftY = (top / maxY).coerceIn(0f, 1f),
            topRightX = (right / maxX).coerceIn(0f, 1f),
            topRightY = (top / maxY).coerceIn(0f, 1f),
            bottomRightX = (right / maxX).coerceIn(0f, 1f),
            bottomRightY = (bottom / maxY).coerceIn(0f, 1f),
            bottomLeftX = (left / maxX).coerceIn(0f, 1f),
            bottomLeftY = (bottom / maxY).coerceIn(0f, 1f)
        )
        return if (isValidDocumentQuad(candidate)) candidate else null
    }
}
