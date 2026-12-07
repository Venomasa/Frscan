package com.frscan.app.engine

import android.graphics.Bitmap
import android.os.Build
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object AutoDocumentDetector {

    /**
     * Pure-Kotlin geometry validator (unit-tested):
     * Ensures [quad] is strictly clockwise convex, non-degenerate, covers a realistic document
     * area (15%..93% of frame so full-bleed scans aren't over-cropped), and has sensible edge lengths.
     */
    fun isValidDocumentQuad(quad: NormalizedQuad): Boolean {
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
        return area in 0.15f..0.93f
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
        pad: Float = 0.008f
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
        return if (isValidDocumentQuad(candidate)) candidate else null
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

    /**
     * Detects document corners on a downscaled copy of [source] combining robust median border
     * background contrast + Sobel edge detection + Convex Hull 4-corner fitting.
     * Returns null if image is already full-bleed or edges are ambiguous.
     */
    fun detectDocumentQuad(source: Bitmap): NormalizedQuad? {
        if (source.width < 64 || source.height < 64) return null

        val maxSide = 320f
        val scale = maxSide / max(source.width, source.height).toFloat()
        val w = (source.width * scale).roundToInt().coerceIn(48, 320)
        val h = (source.height * scale).roundToInt().coerceIn(48, 320)

        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        val small = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            scaled.config == Bitmap.Config.HARDWARE
        ) {
            val swCopy = scaled.copy(Bitmap.Config.ARGB_8888, false)
            if (scaled !== source) scaled.recycle()
            swCopy ?: return null
        } else {
            scaled
        }

        return try {
            detectOnSmallBitmap(small, w, h)
        } finally {
            if (small !== source) small.recycle()
        }
    }

    private fun detectOnSmallBitmap(small: Bitmap, w: Int, h: Int): NormalizedQuad? {
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)

        val lum = FloatArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // Compute Sobel gradient magnitude for crisp edge awareness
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

        // Pass 1: Color-contrast foreground mask (avoids bridging desk wood-grain edges)
        val rawMask = BooleanArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = ((c ushr 16) and 0xFF).toFloat()
            val g = ((c ushr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            val dist = sqrt((r - bgR) * (r - bgR) + (g - bgG) * (g - bgG) + (b - bgB) * (b - bgB))
            val isColorDiff = dist > colorThreshold && (lum[i] >= bgLum - 22f || dist > colorThreshold * 1.25f)
            val isVeryStrongEdge = edges[i] > 145f && dist > colorThreshold * 0.6f
            rawMask[i] = isColorDiff || isVeryStrongEdge
        }

        // 3x3 morphological smoothing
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

        // Connected-component extraction -> Convex Hull 4-corner fit
        val component = findLargestComponent(cleanMask, w, h)
        if (component != null) {
            val quad = extractQuadFromComponent(component, cleanMask, w, h)
            if (quad != null) return quad
        }

        // Pass 2: Edge-density projection fallback (works for white paper on pale/wooden desks)
        return detectByEdgeProjection(edges, w, h)
    }

    private fun findLargestComponent(mask: BooleanArray, w: Int, h: Int): IntArray? {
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
        return if (frac in 0.14f..0.92f) comp else null
    }

    private fun extractQuadFromComponent(
        component: IntArray,
        mask: BooleanArray,
        w: Int,
        h: Int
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
        return extractQuadFromBoundaryPoints(boundary, w, h)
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
