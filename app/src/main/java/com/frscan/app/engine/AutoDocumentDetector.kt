package com.frscan.app.engine

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object AutoDocumentDetector {

    /**
     * Pure-Kotlin geometry validator (unit-tested):
     * Ensures [quad] is strictly convex, non-degenerate, covers a realistic document
     * area (15%..93% of frame so full-bleed scans aren't over-cropped), and has sensible edge lengths.
     */
    fun isValidDocumentQuad(quad: NormalizedQuad): Boolean {
        val pts = listOf(
            quad.topLeftX to quad.topLeftY,
            quad.topRightX to quad.topRightY,
            quad.bottomRightX to quad.bottomRightY,
            quad.bottomLeftX to quad.bottomLeftY
        )

        if (pts.any { (x, y) -> x < 0f || x > 1f || y < 0f || y > 1f }) return false

        for (i in 0 until 4) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[(i + 1) % 4]
            if (hypot(x2 - x1, y2 - y1) < 0.18f) return false
        }

        var sign = 0
        for (i in 0 until 4) {
            val (x0, y0) = pts[i]
            val (x1, y1) = pts[(i + 1) % 4]
            val (x2, y2) = pts[(i + 2) % 4]
            val cross = (x1 - x0) * (y2 - y1) - (y1 - y0) * (x2 - x1)
            if (abs(cross) < 1e-4f) return false
            val curSign = if (cross > 0f) 1 else -1
            if (sign == 0) {
                sign = curSign
            } else if (sign != curSign) {
                return false
            }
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
     * Detects document corners on a downscaled copy of [source] combining border background
     * contrast + Sobel edge detection + gradient bounding fallback.
     * Returns null if image is already full-bleed or edges are ambiguous.
     */
    fun detectDocumentQuad(source: Bitmap): NormalizedQuad? {
        if (source.width < 64 || source.height < 64) return null

        val maxSide = 320f
        val scale = maxSide / max(source.width, source.height).toFloat()
        val w = (source.width * scale).roundToInt().coerceIn(48, 320)
        val h = (source.height * scale).roundToInt().coerceIn(48, 320)

        val small = Bitmap.createScaledBitmap(source, w, h, true)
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

        val borderX = max(2, (w * 0.045f).roundToInt())
        val borderY = max(2, (h * 0.045f).roundToInt())

        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var count = 0
        for (y in 0 until h) {
            val inY = y < borderY || y >= h - borderY
            for (x in 0 until w) {
                if (inY || x < borderX || x >= w - borderX) {
                    val c = pixels[y * w + x]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                    count++
                }
            }
        }
        if (count == 0) return null
        val bgR = (sumR / count).toFloat()
        val bgG = (sumG / count).toFloat()
        val bgB = (sumB / count).toFloat()
        val bgLum = 0.299f * bgR + 0.587f * bgG + 0.114f * bgB

        var distSum = 0.0
        for (y in 0 until h) {
            val inY = y < borderY || y >= h - borderY
            for (x in 0 until w) {
                if (inY || x < borderX || x >= w - borderX) {
                    val c = pixels[y * w + x]
                    val dr = ((c ushr 16) and 0xFF) - bgR
                    val dg = ((c ushr 8) and 0xFF) - bgG
                    val db = (c and 0xFF) - bgB
                    distSum += sqrt(dr * dr + dg * dg + db * db)
                }
            }
        }
        val meanBorderDev = (distSum / count).toFloat()
        val colorThreshold = max(28f, meanBorderDev * 2.15f).coerceAtMost(90f)

        // Pass 1: Color + edge hybrid foreground mask
        val rawMask = BooleanArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = ((c ushr 16) and 0xFF).toFloat()
            val g = ((c ushr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            val dist = sqrt((r - bgR) * (r - bgR) + (g - bgG) * (g - bgG) + (b - bgB) * (b - bgB))
            val isColorDiff = dist > colorThreshold && (lum[i] >= bgLum - 22f || dist > colorThreshold * 1.25f)
            val isStrongEdge = edges[i] > 110f
            rawMask[i] = isColorDiff || isStrongEdge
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

        // Connected-component extraction
        val component = findLargestComponent(cleanMask, w, h)
        if (component != null) {
            val quad = extractQuadFromComponent(component, w, h)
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

    private fun extractQuadFromComponent(component: IntArray, w: Int, h: Int): NormalizedQuad? {
        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var minDiff = Int.MAX_VALUE
        var maxDiff = Int.MIN_VALUE

        var tlX = 0; var tlY = 0
        var trX = 0; var trY = 0
        var brX = 0; var brY = 0
        var blX = 0; var blY = 0

        for (idx in component) {
            val x = idx % w
            val y = idx / w
            val sum = x + y
            val diff = x - y
            if (sum < minSum) { minSum = sum; tlX = x; tlY = y }
            if (sum > maxSum) { maxSum = sum; brX = x; brY = y }
            if (diff > maxDiff) { maxDiff = diff; trX = x; trY = y }
            if (diff < minDiff) { minDiff = diff; blX = x; blY = y }
        }

        val pad = 0.01f
        val candidate = NormalizedQuad(
            topLeftX = (tlX.toFloat() / w - pad).coerceIn(0f, 1f),
            topLeftY = (tlY.toFloat() / h - pad).coerceIn(0f, 1f),
            topRightX = (trX.toFloat() / w + pad).coerceIn(0f, 1f),
            topRightY = (trY.toFloat() / h - pad).coerceIn(0f, 1f),
            bottomRightX = (brX.toFloat() / w + pad).coerceIn(0f, 1f),
            bottomRightY = (brY.toFloat() / h + pad).coerceIn(0f, 1f),
            bottomLeftX = (blX.toFloat() / w - pad).coerceIn(0f, 1f),
            bottomLeftY = (blY.toFloat() / h + pad).coerceIn(0f, 1f)
        )
        return if (isValidDocumentQuad(candidate)) candidate else null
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

        val candidate = NormalizedQuad(
            topLeftX = (left.toFloat() / w).coerceIn(0f, 1f),
            topLeftY = (top.toFloat() / h).coerceIn(0f, 1f),
            topRightX = (right.toFloat() / w).coerceIn(0f, 1f),
            topRightY = (top.toFloat() / h).coerceIn(0f, 1f),
            bottomRightX = (right.toFloat() / w).coerceIn(0f, 1f),
            bottomRightY = (bottom.toFloat() / h).coerceIn(0f, 1f),
            bottomLeftX = (left.toFloat() / w).coerceIn(0f, 1f),
            bottomLeftY = (bottom.toFloat() / h).coerceIn(0f, 1f)
        )
        return if (isValidDocumentQuad(candidate)) candidate else null
    }
}
