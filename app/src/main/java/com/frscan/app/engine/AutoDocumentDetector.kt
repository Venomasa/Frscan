package com.frscan.app.engine

import android.graphics.Bitmap
import android.os.Build
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Finds the sheet of paper in an uncropped photo (pure Kotlin, unit-tested on real photos).
 *
 * Paper is brighter and more neutral than desks, so the photo is first turned into a
 * "paperness" map (white-balanced luminance minus chroma). Straight edges are collected with a
 * gradient-directed Hough transform, every set of four lines that forms a plausible sheet is
 * scored, and the best one wins. An edge only counts where the paper side is clearly brighter
 * than the other side and the other side does not turn back into paper a little further out;
 * that rejects table rules, text blocks and dark printed bands inside the page. The image frame
 * itself is a valid edge where the paper runs out of the photo.
 */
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

    /** Working resolution of the detector (long side, pixels). */
    internal const val WORK_MAX_SIDE = 400
    private const val PRESCALE_MAX_SIDE = 1200

    /** Strongest straight lines kept from the Hough accumulator. */
    private const val MAX_LINES = 32

    /** Each edge pixel votes for line angles within this many degrees of its gradient direction. */
    private const val VOTE_SPREAD = 3
    private const val PEAK_THETA = 3
    private const val PEAK_RHO = 4

    /** Paperness step (inside minus outside) a sample needs to support a sheet edge. */
    private const val EDGE_STEP = 18f

    /** The same for the learned mask (0..255): a real sheet edge is a jump of well over a third. */
    private const val MASK_EDGE_STEP = 90f

    /** How far past an edge (in sampling offsets) the outside must stay unlike paper. */
    private const val FAR_STEPS = 10

    /** Opposite sides may differ by this much (degrees); neighbouring sides must meet at 55..125. */
    private const val PARALLEL_DEG = 35
    private const val MIN_CORNER_DEG = 55
    private const val MAX_CORNER_DEG = 125

    /** Share of each side ignored at both ends (rounded or curled corners). */
    private const val END_TRIM = 0.06f

    /** Supported edge length a sheet needs in total, relative to the long side. */
    private const val MIN_TOTAL_SUPPORT = 0.6f

    /** A visible side must be supported (or blocked only by nearby paper) along half its length. */
    private const val MIN_SIDE_SUPPORT = 0.5f

    /** Share of the frame the learned mask must mark as sheet before any edge is searched. */
    private const val MIN_MASK_SHARE = 0.08f

    /** Self-check defaults (see [selfCheckTrust]); chosen on half of the held-out photos. */
    private const val SELF_CHECK_TRUST = 0.95f
    private const val SELF_CHECK_GAIN = 0.02f
    private const val SELF_CHECK_HULL_MAX_AREA = 0.9f
    private const val SELF_CHECK_HULL_MIN_AGREE = 0.9f

    /** Zoom-in second look defaults (see [zoomMaxShare]); chosen on half of the held-out photos. */
    private const val ZOOM_MIN_SHARE = 0.003f
    private const val ZOOM_MAX_SHARE = 0.16f
    private const val ZOOM_MIN_AGREE = 0.8f
    private const val ZOOM_MARGIN = 0.3

    /** How far (share of the long side) a mask edge may be snapped onto the photo's real edge. */
    private const val SNAP_RADIUS = 0.012f

    /** A detected sheet with its score (sum over sides of supported minus unsupported length). */
    internal data class Candidate(val quad: NormalizedQuad, val score: Float, val support: Int)

    /**
     * Detects document corners in [source]. The bitmap is shrunk once by the platform and then
     * area-averaged to [WORK_MAX_SIDE] in pure Kotlin ([detect]) so carpet / wood texture does not
     * alias into false edges. Returns null when no paper border is visible (already cropped or
     * the paper fills the frame).
     */
    fun detectDocumentQuad(source: Bitmap): NormalizedQuad? {
        if (source.width < 64 || source.height < 64) return null
        val swSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            source.config == Bitmap.Config.HARDWARE
        ) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            source
        }
        val scale = min(1f, PRESCALE_MAX_SIDE.toFloat() / max(swSource.width, swSource.height).toFloat())
        val w = max(1, (swSource.width * scale).roundToInt())
        val h = max(1, (swSource.height * scale).roundToInt())
        var scaled: Bitmap? = null
        return try {
            val readable = if (scale < 1f) {
                Bitmap.createScaledBitmap(swSource, w, h, true).also { scaled = it }
            } else {
                swSource
            }
            val pixels = IntArray(w * h)
            readable.getPixels(pixels, 0, w, 0, 0, w, h)
            detect(pixels, w, h)
        } finally {
            if (scaled != null && scaled !== swSource && scaled !== source) scaled?.recycle()
            if (swSource !== source) swSource.recycle()
        }
    }

    /** Pure-Kotlin detector on ARGB [pixels]; null when no sheet edge is clearly visible. */
    fun detect(pixels: IntArray, width: Int, height: Int): NormalizedQuad? =
        rankedCandidates(pixels, width, height, limit = 1).firstOrNull()?.quad

    /** Accepted sheet candidates, best first (at most [limit]). */
    internal fun rankedCandidates(pixels: IntArray, width: Int, height: Int, limit: Int = 3): List<Candidate> =
        rankedCandidates(pixels, width, height, limit, secondLook = true)

    private fun rankedCandidates(pixels: IntArray, width: Int, height: Int, limit: Int, secondLook: Boolean): List<Candidate> {
        if (width < 64 || height < 64 || pixels.size < width * height) return emptyList()
        val net = segmenter() ?: return candidates(prepare(pixels, width, height), limit)
        val prob = net.segment(pixels, width, height)
        val result = maskScene(prob, pixels, width, height)?.let { candidates(it, limit) }.orEmpty()
        if (!secondLook) return result
        val topAgree = result.firstOrNull()?.let { maskAgreement(prob, it.quad) } ?: 0f
        if (topAgree >= selfCheckTrust) return result
        val zoomed = zoomIn(prob, pixels, width, height) ?: return result
        if (result.isNotEmpty() && maskAgreement(prob, zoomed.quad) <= topAgree) return result
        return (listOf(zoomed) + result).take(limit)
    }

    /**
     * Largest share of the frame the network's sheet may cover for the zoom-in second look (0
     * turns it off). Every edge threshold is relative to the frame, so a sheet under about a tenth
     * of it is never found; detecting again on the photo cut around it lets it fill the frame.
     * Paper 4: held-out gross failures 6.5 to 5.6 percent, sheets under a fifth of the frame
     * 31 to 12 percent, no more crops on photos without paper.
     */
    @Volatile
    internal var zoomMaxShare = ZOOM_MAX_SHARE

    /** Agreement with the full photo's mask the zoomed crop needs, so a stray blob is not cropped to. */
    @Volatile
    internal var zoomMinAgree = ZOOM_MIN_AGREE

    /**
     * Second look for a small sheet: detects again (once, without a further zoom) on the photo cut
     * around the mask's largest blob, grown by [ZOOM_MARGIN] of its size on each side, and maps
     * the crop back. Null when the blob is too small or large, or the crop disagrees with the mask.
     */
    private fun zoomIn(prob: FloatArray, pixels: IntArray, width: Int, height: Int): Candidate? {
        val n = PageSegmenter.OUTPUT
        val blob = largestBlob(prob, n) ?: return null
        val share = blob[0].toFloat() / (n * n)
        if (share < ZOOM_MIN_SHARE || share > zoomMaxShare) return null
        val bx0 = blob[1].toDouble() / n
        val by0 = blob[2].toDouble() / n
        val bx1 = (blob[3] + 1).toDouble() / n
        val by1 = (blob[4] + 1).toDouble() / n
        val mx = (bx1 - bx0) * ZOOM_MARGIN
        val my = (by1 - by0) * ZOOM_MARGIN
        val cx0 = ((bx0 - mx).coerceAtLeast(0.0) * width).toInt()
        val cy0 = ((by0 - my).coerceAtLeast(0.0) * height).toInt()
        val cx1 = ((bx1 + mx).coerceAtMost(1.0) * width).toInt()
        val cy1 = ((by1 + my).coerceAtMost(1.0) * height).toInt()
        val cw = cx1 - cx0
        val ch = cy1 - cy0
        if (cw < 64 || ch < 64 || (cw >= width && ch >= height)) return null
        val crop = IntArray(cw * ch)
        for (y in 0 until ch) System.arraycopy(pixels, (cy0 + y) * width + cx0, crop, y * cw, cw)
        val found = rankedCandidates(crop, cw, ch, limit = 1, secondLook = false).firstOrNull() ?: return null
        val q = found.quad
        fun mx(v: Float) = ((cx0 + v.toDouble() * cw) / width).toFloat()
        fun my(v: Float) = ((cy0 + v.toDouble() * ch) / height).toFloat()
        val mapped = NormalizedQuad(
            mx(q.topLeftX), my(q.topLeftY), mx(q.topRightX), my(q.topRightY),
            mx(q.bottomRightX), my(q.bottomRightY), mx(q.bottomLeftX), my(q.bottomLeftY)
        )
        if (maskAgreement(prob, mapped) < zoomMinAgree) return null
        return Candidate(mapped, found.score, found.support)
    }

    /**
     * Largest 4-connected area of [n] x [n] mask cells above one half, as (cells, x0, y0, x1, y1)
     * with its bounding box in cells; null when no cell is above one half.
     */
    internal fun largestBlob(mask: FloatArray, n: Int): IntArray? {
        val seen = BooleanArray(n * n)
        val stack = IntArray(n * n)
        var best: IntArray? = null
        for (start in 0 until n * n) {
            if (seen[start] || mask[start] <= 0.5f) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var size = 0
            var x0 = n
            var y0 = n
            var x1 = -1
            var y1 = -1
            while (sp > 0) {
                val c = stack[--sp]
                size++
                val x = c % n
                val y = c / n
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
                if (x > 0 && !seen[c - 1] && mask[c - 1] > 0.5f) { seen[c - 1] = true; stack[sp++] = c - 1 }
                if (x < n - 1 && !seen[c + 1] && mask[c + 1] > 0.5f) { seen[c + 1] = true; stack[sp++] = c + 1 }
                if (y > 0 && !seen[c - n] && mask[c - n] > 0.5f) { seen[c - n] = true; stack[sp++] = c - n }
                if (y < n - 1 && !seen[c + n] && mask[c + n] > 0.5f) { seen[c + n] = true; stack[sp++] = c + n }
            }
            if (best == null || size > best[0]) best = intArrayOf(size, x0, y0, x1, y1)
        }
        return best
    }

    /** Line search on a prepared [scene]: accepted sheets, best first (at most [limit]). */
    private fun candidates(scene: Scene, limit: Int): List<Candidate> {
        val lines = findLines(scene)
        val profiles = ArrayList<EdgeProfile>(lines.size + 4)
        for ((theta, rho) in lines) profiles += EdgeProfile(scene, theta, rho.toFloat(), frame = false)
        profiles += EdgeProfile(scene, 0, 0f, frame = true)
        profiles += EdgeProfile(scene, 0, (scene.w - 1).toFloat(), frame = true)
        profiles += EdgeProfile(scene, 90, 0f, frame = true)
        profiles += EdgeProfile(scene, 90, (scene.h - 1).toFloat(), frame = true)
        val raw = searchQuads(scene, profiles, limit * 4)
        val snapped = HashMap<FloatArray, NormalizedQuad?>()
        val result = finishQuads(scene, raw, limit, snapped)
        return if (scene.mask != null && selfCheckTrust > 0f) selfCheck(scene, scene.mask, raw, snapped, result, limit) else result
    }

    /**
     * Crop/mask agreement below which the crop is re-examined (0 turns the self-check off). The
     * line search and the network are independent views of the sheet; when the chosen quad covers
     * a clearly different area than the network's own mask, the crop is usually wrong (held-out
     * study: AUROC about 0.87 for a crop off by over 10 percent).
     */
    @Volatile
    internal var selfCheckTrust = SELF_CHECK_TRUST

    /** How much better another candidate must agree with the mask to replace the first. */
    @Volatile
    internal var selfCheckGain = SELF_CHECK_GAIN

    /** Largest share of the frame a mask-outline quad may take when no sheet edge was found. */
    @Volatile
    internal var selfCheckHullMaxArea = SELF_CHECK_HULL_MAX_AREA

    /**
     * Agreement a mask-outline quad needs on its own when the line search found no sheet at all,
     * so a stray blob in a photo without paper is never cropped to.
     */
    @Volatile
    internal var selfCheckHullMinAgree = SELF_CHECK_HULL_MIN_AGREE

    /**
     * When the best quad disagrees with the network's mask, tries the other line candidates and a
     * quad traced from the mask's outline (both snapped onto the photo's edges like any crop) and
     * keeps whichever agrees with the mask clearly better.
     */
    private fun selfCheck(
        s: Scene, mask: FloatArray, raw: List<Pair<Float, FloatArray>>, snapped: Map<FloatArray, NormalizedQuad?>,
        result: List<Candidate>, limit: Int
    ): List<Candidate> {
        val on = mask.count { it > 0.5f }
        val top = result.firstOrNull()
        val topAgree = top?.let { maskAgreement(mask, it.quad, on) } ?: 0f
        if (topAgree >= selfCheckTrust) return result
        var best = top
        var bestAgree = topAgree + selfCheckGain
        for ((score, c) in raw) {
            // Quads already snapped for the first result are not snapped again
            val quad = (if (c in snapped) snapped[c] else toQuad(if (s.lum != null) refine(s, s.lum, c) else c, s.w, s.h)) ?: continue
            if (top != null && quad == top.quad) continue
            val a = maskAgreement(mask, quad, on)
            if (a > bestAgree) {
                best = Candidate(quad, score, c[8].toInt())
                bestAgree = a
            }
        }
        val outline = maskOutline(mask, PageSegmenter.OUTPUT)
        if (outline != null) {
            val c = FloatArray(9) { if (it < 8) outline[it] * (if (it % 2 == 0) s.w - 1 else s.h - 1) else 0f }
            val quad = toQuad(if (s.lum != null) refine(s, s.lum, c) else c, s.w, s.h)
            if (quad != null && (top != null || quadArea(quad) <= selfCheckHullMaxArea)) {
                val a = maskAgreement(mask, quad, on)
                if (a > bestAgree && (top != null || a >= selfCheckHullMinAgree)) {
                    best = Candidate(quad, top?.score ?: 0f, 0)
                    bestAgree = a
                }
            }
        }
        if (best == null || best === top) return result
        return (listOf(best) + result.filter { it !== top }).take(limit)
    }

    private fun quadArea(q: NormalizedQuad): Float {
        val xs = floatArrayOf(q.topLeftX, q.topRightX, q.bottomRightX, q.bottomLeftX)
        val ys = floatArrayOf(q.topLeftY, q.topRightY, q.bottomRightY, q.bottomLeftY)
        var a2 = 0f
        for (k in 0 until 4) a2 += xs[k] * ys[(k + 1) % 4] - xs[(k + 1) % 4] * ys[k]
        return abs(a2) * 0.5f
    }

    /**
     * IoU between [quad] and the mask cells the network calls sheet (probability above one half);
     * [on] is how many such cells there are. Only cells within the quad's bounds are visited.
     */
    internal fun maskAgreement(mask: FloatArray, quad: NormalizedQuad, on: Int = mask.count { it > 0.5f }): Float {
        val n = PageSegmenter.OUTPUT
        val xs = floatArrayOf(quad.topLeftX, quad.topRightX, quad.bottomRightX, quad.bottomLeftX)
        val ys = floatArrayOf(quad.topLeftY, quad.topRightY, quad.bottomRightY, quad.bottomLeftY)
        val x0 = max(0, (xs.min() * n - 1f).toInt())
        val x1 = min(n - 1, (xs.max() * n + 1f).toInt())
        val y0 = max(0, (ys.min() * n - 1f).toInt())
        val y1 = min(n - 1, (ys.max() * n + 1f).toInt())
        var inter = 0
        var insideOnly = 0
        for (y in y0..y1) {
            val py = (y + 0.5f) / n
            for (x in x0..x1) {
                val px = (x + 0.5f) / n
                var inside = false
                var j = 3
                for (i in 0 until 4) {
                    if ((ys[i] > py) != (ys[j] > py) && px < (xs[j] - xs[i]) * (py - ys[i]) / (ys[j] - ys[i]) + xs[i]) inside = !inside
                    j = i
                }
                if (inside) {
                    if (mask[y * n + x] > 0.5f) inter++ else insideOnly++
                }
            }
        }
        val union = on + insideOnly
        return if (union == 0) 0f else inter.toFloat() / union
    }

    /**
     * Four corners (normalised x, y pairs in hull order) outlining the largest connected sheet
     * area of the [n] x [n] mask: its convex hull, with the vertex that loses least area dropped
     * until four remain. Null when that area is under [MIN_MASK_SHARE] of the mask.
     */
    internal fun maskOutline(mask: FloatArray, n: Int): FloatArray? {
        val label = IntArray(n * n)
        val stack = IntArray(n * n)
        var best = 0
        var bestSize = 0
        var next = 0
        for (i in 0 until n * n) {
            if (mask[i] <= 0.5f || label[i] != 0) continue
            next++
            var sp = 0
            var size = 0
            stack[sp++] = i
            label[i] = next
            while (sp > 0) {
                val c = stack[--sp]
                size++
                val x = c % n
                val y = c / n
                if (x > 0 && mask[c - 1] > 0.5f && label[c - 1] == 0) { label[c - 1] = next; stack[sp++] = c - 1 }
                if (x < n - 1 && mask[c + 1] > 0.5f && label[c + 1] == 0) { label[c + 1] = next; stack[sp++] = c + 1 }
                if (y > 0 && mask[c - n] > 0.5f && label[c - n] == 0) { label[c - n] = next; stack[sp++] = c - n }
                if (y < n - 1 && mask[c + n] > 0.5f && label[c + n] == 0) { label[c + n] = next; stack[sp++] = c + n }
            }
            if (size > bestSize) {
                bestSize = size
                best = next
            }
        }
        if (bestSize < MIN_MASK_SHARE * n * n) return null
        // Outer cell corners of each row's first and last sheet cell
        val px = ArrayList<Float>(4 * n)
        val py = ArrayList<Float>(4 * n)
        for (y in 0 until n) {
            var lo = -1
            var hi = -1
            for (x in 0 until n) if (label[y * n + x] == best) { if (lo < 0) lo = x; hi = x }
            if (lo < 0) continue
            for ((cx, cy) in arrayOf(lo to y, lo to y + 1, hi + 1 to y, hi + 1 to y + 1)) {
                px += cx.toFloat() / n
                py += cy.toFloat() / n
            }
        }
        // Monotone-chain convex hull
        val order = px.indices.sortedWith(compareBy({ px[it] }, { py[it] }))
        fun cross(o: Int, a: Int, b: Int) = (px[a] - px[o]) * (py[b] - py[o]) - (py[a] - py[o]) * (px[b] - px[o])
        val hull = ArrayList<Int>()
        for (pass in 0..1) {
            val start = hull.size
            for (p in if (pass == 0) order else order.asReversed()) {
                while (hull.size >= start + 2 && cross(hull[hull.size - 2], hull[hull.size - 1], p) <= 0f) hull.removeAt(hull.size - 1)
                hull += p
            }
            hull.removeAt(hull.size - 1)
        }
        while (hull.size > 4) {
            var drop = 0
            var least = Float.MAX_VALUE
            for (i in hull.indices) {
                val loss = abs(cross(hull[(i - 1 + hull.size) % hull.size], hull[i], hull[(i + 1) % hull.size]))
                if (loss < least) {
                    least = loss
                    drop = i
                }
            }
            hull.removeAt(drop)
        }
        if (hull.size < 4) return null
        return FloatArray(8) { if (it % 2 == 0) px[hull[it / 2]] else py[hull[it / 2]] }
    }

    /** Downsampled, white-balanced paperness map of a photo. */
    private class Scene(
        val w: Int,
        val h: Int,
        /** 3x3 box-blurred paperness (luminance - 1.6 x chroma). */
        val paper: FloatArray,
        /** Otsu split between paper and background paperness. */
        val paperThreshold: Float,
        /** Distance (pixels) at which both sides of an edge are sampled. */
        val offset: Float,
        /** Luminance at the same resolution, used to snap mask edges onto the real paper edge. */
        val lum: FloatArray? = null,
        /** Paperness step (inside minus outside) a sample needs to support a sheet edge. */
        val edgeStep: Float = EDGE_STEP,
        /** Whether an edge with paper resuming further out counts as neutral (colour map only). */
        val blockedIsNeutral: Boolean = true,
        /** The network's sheet probabilities ([PageSegmenter.OUTPUT] squared), for the self-check. */
        val mask: FloatArray? = null
    ) {
        fun inFrame(x: Float, y: Float) = x >= 0f && y >= 0f && x <= w - 1f && y <= h - 1f

        fun at(x: Float, y: Float): Float {
            val ix = x.roundToInt().coerceIn(0, w - 1)
            val iy = y.roundToInt().coerceIn(0, h - 1)
            return paper[iy * w + ix]
        }
    }

    private fun prepare(pixels: IntArray, width: Int, height: Int): Scene {
        val f = max(width, height).toFloat() / WORK_MAX_SIDE
        val w = if (f > 1f) max(16, (width / f).roundToInt()) else width
        val h = if (f > 1f) max(16, (height / f).roundToInt()) else height
        val small = if (w == width && h == height) pixels else areaDownsample(pixels, width, height, w, h)
        val n = w * h

        // White balance on the brightest tenth so blue- or yellow-tinted paper still reads as neutral
        val hist = IntArray(256)
        for (i in 0 until n) hist[luma(small[i])]++
        var bright = 0
        var cut = 255
        while (cut > 0 && bright + hist[cut] < n / 10) {
            bright += hist[cut]
            cut--
        }
        var sr = 0.0
        var sg = 0.0
        var sb = 0.0
        var cnt = 0
        for (i in 0 until n) {
            val c = small[i]
            if (luma(c) >= cut) {
                sr += (c ushr 16) and 0xFF
                sg += (c ushr 8) and 0xFF
                sb += c and 0xFF
                cnt++
            }
        }
        val mr = max(1.0, sr / max(1, cnt))
        val mg = max(1.0, sg / max(1, cnt))
        val mb = max(1.0, sb / max(1, cnt))
        val mean = (mr + mg + mb) / 3.0
        val gr = (mean / mr).toFloat()
        val gg = (mean / mg).toFloat()
        val gb = (mean / mb).toFloat()

        val raw = FloatArray(n)
        for (i in 0 until n) {
            val c = small[i]
            val r = min(255f, ((c ushr 16) and 0xFF) * gr)
            val g = min(255f, ((c ushr 8) and 0xFF) * gg)
            val b = min(255f, (c and 0xFF) * gb)
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val chroma = max(r, max(g, b)) - min(r, min(g, b))
            raw[i] = lum - 1.6f * chroma
        }
        val threshold = otsuThreshold(raw) ?: raw.average().toFloat()
        val blurred = FloatArray(n)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var s = 0f
                for (dy in -1..1) {
                    val row = (y + dy).coerceIn(0, h - 1) * w
                    for (dx in -1..1) s += raw[row + (x + dx).coerceIn(0, w - 1)]
                }
                blurred[y * w + x] = s / 9f
            }
        }
        return Scene(w, h, blurred, threshold, max(4f, max(w, h) * 0.018f))
    }

    @Volatile
    private var model: PageSegmenter? = null

    @Volatile
    private var modelLoader: (() -> PageSegmenter)? = null

    /**
     * Installs the learned sheet mask ([PageSegmenter]); it is loaded on first use. With no
     * loader, or when loading fails, the colour-based paperness map is used instead.
     */
    fun useSegmenter(loader: (() -> PageSegmenter)?) {
        synchronized(this) {
            modelLoader = loader
            model = null
        }
    }

    private fun segmenter(): PageSegmenter? {
        model?.let { return it }
        synchronized(this) {
            model?.let { return it }
            val loader = modelLoader ?: return null
            val loaded = try {
                loader()
            } catch (_: OutOfMemoryError) {
                // Transient memory pressure: allow a later photo to retry loading the asset.
                return null
            } catch (_: Throwable) {
                modelLoader = null
                return null
            }
            model = loaded
            return loaded
        }
    }

    /**
     * Scene whose "paperness" is the network's sheet probability (0..255), resized to the working
     * resolution. Null when the network sees no sheet at all.
     */
    private fun maskScene(prob: FloatArray, pixels: IntArray, width: Int, height: Int): Scene? {
        val n = PageSegmenter.OUTPUT
        var on = 0
        for (p in prob) if (p > 0.5f) on++
        if (on < MIN_MASK_SHARE * prob.size) return null
        val f = max(width, height).toFloat() / WORK_MAX_SIDE
        val w = if (f > 1f) max(16, (width / f).roundToInt()) else width
        val h = if (f > 1f) max(16, (height / f).roundToInt()) else height
        val paper = FloatArray(w * h)
        for (y in 0 until h) {
            val sy = ((y + 0.5f) * n / h - 0.5f).coerceIn(0f, n - 1f)
            val y0 = sy.toInt()
            val y1 = min(y0 + 1, n - 1)
            val fy = sy - y0
            for (x in 0 until w) {
                val sx = ((x + 0.5f) * n / w - 0.5f).coerceIn(0f, n - 1f)
                val x0 = sx.toInt()
                val x1 = min(x0 + 1, n - 1)
                val fx = sx - x0
                val a = prob[y0 * n + x0] + (prob[y0 * n + x1] - prob[y0 * n + x0]) * fx
                val b = prob[y1 * n + x0] + (prob[y1 * n + x1] - prob[y1 * n + x0]) * fx
                paper[y * w + x] = 255f * (a + (b - a) * fy)
            }
        }
        val small = if (w == width && h == height) pixels else areaDownsample(pixels, width, height, w, h)
        val lum = FloatArray(w * h) { luma(small[it]).toFloat() }
        return Scene(
            w, h, paper, 127.5f, max(4f, max(w, h) * 0.018f), lum,
            edgeStep = MASK_EDGE_STEP, blockedIsNeutral = false, mask = prob
        )
    }

    private fun luma(c: Int): Int =
        (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    /** Strongest straight lines as (normal angle in degrees 0..179, signed distance from origin). */
    private fun findLines(s: Scene): List<Pair<Int, Int>> {
        val w = s.w
        val h = s.h
        val p = s.paper
        val gx = FloatArray(w * h)
        val gy = FloatArray(w * h)
        val mag = FloatArray(w * h)
        for (y in 0 until h) {
            val ym = (y - 1).coerceAtLeast(0) * w
            val y0 = y * w
            val yp = (y + 1).coerceAtMost(h - 1) * w
            for (x in 0 until w) {
                val xm = (x - 1).coerceAtLeast(0)
                val xp = (x + 1).coerceAtMost(w - 1)
                val dx = (p[ym + xp] - p[ym + xm]) + 2f * (p[y0 + xp] - p[y0 + xm]) + (p[yp + xp] - p[yp + xm])
                val dy = (p[yp + xm] - p[ym + xm]) + 2f * (p[yp + x] - p[ym + x]) + (p[yp + xp] - p[ym + xp])
                gx[y0 + x] = dx
                gy[y0 + x] = dy
                mag[y0 + x] = hypot(dx, dy)
            }
        }
        var maxMag = 0f
        for (m in mag) if (m > maxMag) maxMag = m
        val threshold = if (maxMag <= 40f) {
            40f
        } else {
            val bins = 512
            val hist = IntArray(bins)
            val inv = (bins - 1) / maxMag
            for (m in mag) hist[(m * inv).toInt().coerceIn(0, bins - 1)]++
            val target = ((mag.size - 1) * 0.88f).toInt()
            var accCnt = 0
            var bin = 0
            while (bin < bins - 1 && accCnt + hist[bin] <= target) {
                accCnt += hist[bin]
                bin++
            }
            max(40f, bin * maxMag / (bins - 1))
        }

        val diag = ceil(hypot(w.toFloat(), h.toFloat())).toInt() + 1
        val stride = 2 * diag + 1
        val cosT = FloatArray(180) { cos(it * PI / 180.0).toFloat() }
        val sinT = FloatArray(180) { sin(it * PI / 180.0).toFloat() }
        val acc = FloatArray(180 * stride)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val m = mag[i]
                if (m <= threshold) continue
                val angle = Math.toDegrees(atan2(gy[i], gx[i]).toDouble()).roundToInt()
                val vote = min(m, 255f)
                for (dt in -VOTE_SPREAD..VOTE_SPREAD) {
                    val th = ((angle + dt) % 180 + 180) % 180
                    val rho = (x * cosT[th] + y * sinT[th]).roundToInt() + diag
                    acc[th * stride + rho] += vote
                }
            }
        }

        val lines = ArrayList<Pair<Int, Int>>(MAX_LINES)
        repeat(MAX_LINES) {
            var best = 0
            for (i in acc.indices) if (acc[i] > acc[best]) best = i
            if (acc[best] <= 0f) return lines
            val th = best / stride
            val rho = best % stride
            lines += th to (rho - diag)
            for (d in -PEAK_THETA..PEAK_THETA) {
                val raw = th + d
                // theta and theta + 180 describe the same line with the distance negated
                val (tt, rr) = if (raw < 0 || raw >= 180) ((raw + 180) % 180) to (2 * diag - rho) else raw to rho
                for (r in max(0, rr - PEAK_RHO)..min(stride - 1, rr + PEAK_RHO)) acc[tt * stride + r] = 0f
            }
        }
        return lines
    }

    /**
     * Edge evidence sampled once along a whole line (1 px steps), stored as prefix sums so any
     * side of a candidate sheet is scored in O(1). Frame lines carry no evidence of their own;
     * they only cost where the paper does not actually reach the frame.
     */
    private class EdgeProfile(s: Scene, val theta: Int, val rho: Float, val frame: Boolean) {
        val nx = cos(theta * PI / 180.0).toFloat()
        val ny = sin(theta * PI / 180.0).toFloat()
        private val dx = -ny
        private val dy = nx
        private val reach = ceil(hypot(s.w.toFloat(), s.h.toFloat())).toInt() + 2
        private val size = 2 * reach + 1
        private val visible = IntArray(size + 1)
        private val supportPos = IntArray(size + 1)
        private val supportNeg = IntArray(size + 1)
        private val blockedPos = IntArray(size + 1)
        private val blockedNeg = IntArray(size + 1)
        private val frameMiss = IntArray(size + 1)

        init {
            val off = s.offset
            // Frame lines: which side faces the image
            val inward = if ((s.w - 1) / 2f * nx + (s.h - 1) / 2f * ny - rho > 0f) 1f else -1f
            for (i in 0 until size) {
                val t = (i - reach).toFloat()
                val px = nx * rho + t * dx
                val py = ny * rho + t * dy
                var vis = 0
                var sp = 0
                var sn = 0
                var bp = 0
                var bn = 0
                var miss = 0
                if (s.inFrame(px, py)) {
                    if (frame) {
                        if (s.at(px + inward * nx * off, py + inward * ny * off) < s.paperThreshold) miss = 1
                    } else {
                        val ax = px + nx * off
                        val ay = py + ny * off
                        val bx = px - nx * off
                        val by = py - ny * off
                        if (s.inFrame(ax, ay) && s.inFrame(bx, by)) {
                            vis = 1
                            val vp = s.at(ax, ay)
                            val vn = s.at(bx, by)
                            val c = vp - vn
                            if (c > s.edgeStep) {
                                if (farClear(s, px, py, -1f, vp)) sp = 1 else bp = 1
                            } else if (-c > s.edgeStep) {
                                if (farClear(s, px, py, 1f, vn)) sn = 1 else bn = 1
                            }
                        }
                    }
                }
                visible[i + 1] = visible[i] + vis
                supportPos[i + 1] = supportPos[i] + sp
                supportNeg[i + 1] = supportNeg[i] + sn
                blockedPos[i + 1] = blockedPos[i] + bp
                blockedNeg[i + 1] = blockedNeg[i] + bn
                frameMiss[i + 1] = frameMiss[i] + miss
            }
        }

        /** True when the outside (direction [sign] along the normal) stays darker than [inside]. */
        private fun farClear(s: Scene, px: Float, py: Float, sign: Float, inside: Float): Boolean {
            val limit = inside - max(30f, 0.25f * abs(inside))
            for (k in 2..FAR_STEPS) {
                val qx = px + sign * nx * s.offset * k
                val qy = py + sign * ny * s.offset * k
                if (!s.inFrame(qx, qy)) return true
                if (s.at(qx, qy) > limit) return false
            }
            return true
        }

        /** Position of a point along this line. */
        fun along(x: Float, y: Float) = x * dx + y * dy

        /** Which side of the line a point lies on (> 0: the +normal side). */
        fun side(x: Float, y: Float) = x * nx + y * ny - rho

        /**
         * (visible, supported, blocked) sample counts between positions [a] and [b] for a sheet
         * lying on the +normal side when [insidePositive]; frame lines report misses as visible.
         */
        fun evaluate(a: Float, b: Float, insidePositive: Boolean, out: IntArray) {
            var i0 = (min(a, b).roundToInt() + reach).coerceIn(0, size - 1)
            var i1 = (max(a, b).roundToInt() + reach).coerceIn(0, size - 1)
            val trim = ((i1 - i0) * END_TRIM).toInt()
            i0 += trim
            i1 -= trim
            out[1] = 0
            out[2] = 0
            when {
                i1 <= i0 -> out[0] = 0
                frame -> out[0] = frameMiss[i1] - frameMiss[i0]
                else -> {
                    out[0] = visible[i1] - visible[i0]
                    out[1] = if (insidePositive) supportPos[i1] - supportPos[i0] else supportNeg[i1] - supportNeg[i0]
                    out[2] = if (insidePositive) blockedPos[i1] - blockedPos[i0] else blockedNeg[i1] - blockedNeg[i0]
                }
            }
        }
    }

    private fun angleGap(a: Int, b: Int): Int {
        val d = abs(a - b) % 180
        return min(d, 180 - d)
    }

    /** Best quads (score, corners + support) before snapping, at most [cap]. */
    private fun searchQuads(s: Scene, profiles: List<EdgeProfile>, cap: Int): List<Pair<Float, FloatArray>> {
        val w = s.w
        val h = s.h
        val n = profiles.size
        val pairs = ArrayList<IntArray>()
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (angleGap(profiles[i].theta, profiles[j].theta) < PARALLEL_DEG) pairs += intArrayOf(i, j)
            }
        }
        val minSide = max(w, h) * 0.1f
        val minSupport = max(w, h) * MIN_TOTAL_SUPPORT
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        val sides = arrayOfNulls<EdgeProfile>(4)
        val counts = IntArray(3)
        val kept = ArrayList<Pair<Float, FloatArray>>()

        for (p1 in pairs.indices) {
            val a = pairs[p1][0]
            val b = pairs[p1][1]
            for (p2 in p1 + 1 until pairs.size) {
                val c = pairs[p2][0]
                val d = pairs[p2][1]
                if (c == a || c == b || d == a || d == b) continue
                val gap = angleGap(profiles[a].theta, profiles[c].theta)
                if (gap < MIN_CORNER_DEG || gap > MAX_CORNER_DEG) continue
                sides[0] = profiles[a]
                sides[1] = profiles[c]
                sides[2] = profiles[b]
                sides[3] = profiles[d]
                if (!corners(sides, xs, ys, w, h) || !isConvex(xs, ys)) continue
                if (clampedArea(xs, ys, w, h) < 0.15f * w * h) continue
                val cx = xs.average().toFloat()
                val cy = ys.average().toFloat()
                var score = 0f
                var support = 0
                var ok = true
                // Side k + 1 runs from corner k to corner k + 1
                for (k in 0 until 4) {
                    val line = sides[(k + 1) % 4]!!
                    val k2 = (k + 1) % 4
                    line.evaluate(line.along(xs[k], ys[k]), line.along(xs[k2], ys[k2]), line.side(cx, cy) > 0f, counts)
                    val vis = counts[0]
                    val sup = counts[1]
                    val blocked = if (s.blockedIsNeutral) counts[2] else 0
                    if (line.frame) {
                        score -= vis
                    } else {
                        if (vis >= minSide && sup + blocked < MIN_SIDE_SUPPORT * vis) {
                            ok = false
                            break
                        }
                        score += sup - (vis - sup - blocked)
                        support += sup
                    }
                }
                if (!ok || support < minSupport) continue
                insertTop(
                    kept, score,
                    floatArrayOf(xs[0], ys[0], xs[1], ys[1], xs[2], ys[2], xs[3], ys[3], support.toFloat()),
                    cap
                )
            }
        }
        return kept
    }

    /** Snaps the best [kept] quads onto the photo's edges; the first [limit] valid ones. */
    private fun finishQuads(
        s: Scene, kept: List<Pair<Float, FloatArray>>, limit: Int, snapped: MutableMap<FloatArray, NormalizedQuad?>? = null
    ): List<Candidate> {
        val w = s.w
        val h = s.h
        val result = ArrayList<Candidate>(limit)
        for ((score, c) in kept) {
            val quad = toQuad(if (s.lum != null) refine(s, s.lum, c) else c, w, h)
            snapped?.put(c, quad)
            if (quad == null) continue
            result += Candidate(quad, score, c[8].toInt())
            if (result.size >= limit) break
        }
        return result
    }

    /**
     * Moves each end of every side (along its normal, at most [SNAP_RADIUS] of the long side) to
     * where the photo's luminance changes most consistently across it, then re-intersects the
     * sides. The learned mask is coarse; this puts the crop on the actual paper edge. Sides
     * mostly outside the frame are left alone. [c] holds the corners (x, y) x 4 plus extras.
     */
    private fun refine(s: Scene, lum: FloatArray, c: FloatArray): FloatArray {
        val r = max(2, (max(s.w, s.h) * SNAP_RADIUS).roundToInt())
        // Each side as a point pair (ax, ay, bx, by) after snapping
        val ends = FloatArray(16)
        for (k in 0 until 4) {
            val k2 = (k + 1) % 4
            val ax = c[2 * k]
            val ay = c[2 * k + 1]
            val bx = c[2 * k2]
            val by = c[2 * k2 + 1]
            val len = hypot(bx - ax, by - ay)
            var bestA = 0
            var bestB = 0
            if (len > 8f) {
                val nx = -(by - ay) / len
                val ny = (bx - ax) / len
                val base = sideContrast(s, lum, ax, ay, bx, by, nx, ny)
                if (base >= 0f) {
                    var best = base
                    for (da in -r..r) {
                        for (db in -r..r) {
                            if (da == 0 && db == 0) continue
                            val v = sideContrast(s, lum, ax + da * nx, ay + da * ny, bx + db * nx, by + db * ny, nx, ny)
                            // Small preference for the mask's own edge so inner rules do not win ties
                            val adj = v * (1f - 0.02f * (abs(da) + abs(db)))
                            if (adj > best) {
                                best = adj
                                bestA = da
                                bestB = db
                            }
                        }
                    }
                }
                ends[4 * k] = ax + bestA * nx
                ends[4 * k + 1] = ay + bestA * ny
                ends[4 * k + 2] = bx + bestB * nx
                ends[4 * k + 3] = by + bestB * ny
            } else {
                ends[4 * k] = ax
                ends[4 * k + 1] = ay
                ends[4 * k + 2] = bx
                ends[4 * k + 3] = by
            }
        }
        val out = c.copyOf()
        // Corner k is where side k - 1 (ending there) meets side k (starting there)
        for (k in 0 until 4) {
            val p = 4 * ((k + 3) % 4)
            val q = 4 * k
            val x1 = ends[p]
            val y1 = ends[p + 1]
            val x2 = ends[p + 2]
            val y2 = ends[p + 3]
            val x3 = ends[q]
            val y3 = ends[q + 1]
            val x4 = ends[q + 2]
            val y4 = ends[q + 3]
            val den = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
            if (abs(den) < 1e-3f) continue
            val a = x1 * y2 - y1 * x2
            val b = x3 * y4 - y3 * x4
            val x = (a * (x3 - x4) - (x1 - x2) * b) / den
            val y = (a * (y3 - y4) - (y1 - y2) * b) / den
            // Never let snapping move a corner further than a few radii
            if (hypot(x - c[2 * k], y - c[2 * k + 1]) <= 3f * r) {
                out[2 * k] = x
                out[2 * k + 1] = y
            }
        }
        return out
    }

    /**
     * Mean luminance step across the segment (absolute value of the signed mean, so one
     * consistent edge scores and texture cancels out); -1 when too little of it is in frame.
     */
    private fun sideContrast(
        s: Scene, lum: FloatArray, ax: Float, ay: Float, bx: Float, by: Float, nx: Float, ny: Float
    ): Float {
        val len = hypot(bx - ax, by - ay)
        val steps = max(8, len.toInt())
        var sum = 0f
        var n = 0
        for (i in 0..steps) {
            val t = 0.1f + 0.8f * i / steps
            val px = ax + (bx - ax) * t
            val py = ay + (by - ay) * t
            val ox = px + nx * 1.5f
            val oy = py + ny * 1.5f
            val ix = px - nx * 1.5f
            val iy = py - ny * 1.5f
            if (!s.inFrame(ox, oy) || !s.inFrame(ix, iy)) continue
            sum += bilinear(lum, s.w, s.h, ox, oy) - bilinear(lum, s.w, s.h, ix, iy)
            n++
        }
        if (n < max(8, steps / 3)) return -1f
        return abs(sum) / n
    }

    private fun bilinear(v: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val x0 = x.toInt().coerceIn(0, w - 1)
        val y0 = y.toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = (x - x0).coerceIn(0f, 1f)
        val fy = (y - y0).coerceIn(0f, 1f)
        val a = v[y0 * w + x0] + (v[y0 * w + x1] - v[y0 * w + x0]) * fx
        val b = v[y1 * w + x0] + (v[y1 * w + x1] - v[y1 * w + x0]) * fx
        return a + (b - a) * fy
    }

    /** Corner k joins side k and side k + 1; false when two sides are parallel or a corner is far off-frame. */
    private fun corners(sides: Array<EdgeProfile?>, xs: FloatArray, ys: FloatArray, w: Int, h: Int): Boolean {
        for (k in 0 until 4) {
            val l1 = sides[k]!!
            val l2 = sides[(k + 1) % 4]!!
            val det = l1.nx * l2.ny - l1.ny * l2.nx
            if (abs(det) < 1e-6f) return false
            val x = (l1.rho * l2.ny - l2.rho * l1.ny) / det
            val y = (l1.nx * l2.rho - l2.nx * l1.rho) / det
            if (x < -0.3f * w || x > 1.3f * w || y < -0.3f * h || y > 1.3f * h) return false
            xs[k] = x
            ys[k] = y
        }
        return true
    }

    private fun insertTop(kept: MutableList<Pair<Float, FloatArray>>, score: Float, corners: FloatArray, cap: Int) {
        if (kept.size >= cap && score <= kept.last().first) return
        var at = kept.size
        while (at > 0 && kept[at - 1].first < score) at--
        kept.add(at, score to corners)
        if (kept.size > cap) kept.removeAt(kept.lastIndex)
    }

    private fun isConvex(xs: FloatArray, ys: FloatArray): Boolean {
        var pos = 0
        var neg = 0
        for (k in 0 until 4) {
            val k1 = (k + 1) % 4
            val k2 = (k + 2) % 4
            val cr = (xs[k1] - xs[k]) * (ys[k2] - ys[k1]) - (ys[k1] - ys[k]) * (xs[k2] - xs[k1])
            if (cr > 0f) pos++ else if (cr < 0f) neg++
        }
        return pos == 4 || neg == 4
    }

    private fun clampedArea(xs: FloatArray, ys: FloatArray, w: Int, h: Int): Float {
        var a2 = 0f
        for (k in 0 until 4) {
            val k1 = (k + 1) % 4
            val x0 = xs[k].coerceIn(0f, w - 1f)
            val y0 = ys[k].coerceIn(0f, h - 1f)
            val x1 = xs[k1].coerceIn(0f, w - 1f)
            val y1 = ys[k1].coerceIn(0f, h - 1f)
            a2 += x0 * y1 - x1 * y0
        }
        return abs(a2) * 0.5f
    }

    /** Clamps corners into the frame, orders them clockwise from top-left and validates. */
    private fun toQuad(c: FloatArray, w: Int, h: Int): NormalizedQuad? {
        val px = FloatArray(4) { (c[2 * it] / (w - 1)).coerceIn(0f, 1f) }
        val py = FloatArray(4) { (c[2 * it + 1] / (h - 1)).coerceIn(0f, 1f) }
        var a2 = 0f
        for (k in 0 until 4) a2 += px[k] * py[(k + 1) % 4] - px[(k + 1) % 4] * py[k]
        // Screen space (+y down): positive signed area means clockwise
        val order = if (a2 >= 0f) intArrayOf(0, 1, 2, 3) else intArrayOf(0, 3, 2, 1)
        // Pick the clockwise edge oriented closest to +X (left-to-right top edge) so narrow
        // skewed receipts or wide tilted cards never misassign topLeft to a side corner.
        var first = 0
        var bestScore = -Float.MAX_VALUE
        var bestTie = Float.MAX_VALUE
        for (k in 0 until 4) {
            val i0 = order[k]
            val i1 = order[(k + 1) % 4]
            val dx = px[i1] - px[i0]
            val dy = py[i1] - py[i0]
            val len = hypot(dx, dy)
            val cosTop = if (len > 1e-6f) dx / len else -1f
            val tie = px[i0] + py[i0]
            if (cosTop > bestScore + 1e-4f || (abs(cosTop - bestScore) <= 1e-4f && tie < bestTie)) {
                bestScore = cosTop
                bestTie = tie
                first = k
            }
        }
        val o = IntArray(4) { order[(first + it) % 4] }
        val quad = NormalizedQuad(
            topLeftX = px[o[0]], topLeftY = py[o[0]],
            topRightX = px[o[1]], topRightY = py[o[1]],
            bottomRightX = px[o[2]], bottomRightY = py[o[2]],
            bottomLeftX = px[o[3]], bottomLeftY = py[o[3]]
        )
        return if (isValidDocumentQuad(quad, maxArea = 0.99f)) quad else null
    }

    /**
     * Clockwise tilt of a detected sheet in degrees (-45..45) in a [width] x [height] image,
     * averaged over its four sides (the vertical sides count as turned by 90 degrees).
     */
    fun tiltDegrees(quad: NormalizedQuad, width: Int, height: Int): Float {
        val xs = floatArrayOf(quad.topLeftX, quad.topRightX, quad.bottomRightX, quad.bottomLeftX)
        val ys = floatArrayOf(quad.topLeftY, quad.topRightY, quad.bottomRightY, quad.bottomLeftY)
        var sx = 0.0
        var sy = 0.0
        for (k in 0 until 4) {
            val dx = ((xs[(k + 1) % 4] - xs[k]) * width).toDouble()
            val dy = ((ys[(k + 1) % 4] - ys[k]) * height).toDouble()
            // Side k turned back by k x 90 degrees points along +x for an untilted sheet
            val (ux, uy) = when (k) {
                0 -> dx to dy
                1 -> dy to -dx
                2 -> -dx to -dy
                else -> -dy to dx
            }
            val len = hypot(ux, uy)
            if (len < 1e-9) continue
            sx += ux / len
            sy += uy / len
        }
        if (sx == 0.0 && sy == 0.0) return 0f
        val deg = Math.toDegrees(atan2(sy, sx)).toFloat()
        return ((deg + 45f) % 90f + 90f) % 90f - 45f
    }

    /**
     * Box-averages [src] (sw x sh ARGB) down to dw x dh (pure, unit-tested via [detect]). Rows of
     * one output band are first summed per column, then the columns of each box: the same integer
     * sums as averaging every box directly, so the result is exact, with fewer reads per pixel.
     */
    internal fun areaDownsample(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        val colR = IntArray(sw)
        val colG = IntArray(sw)
        val colB = IntArray(sw)
        for (dy in 0 until dh) {
            val y0 = dy * sh / dh
            val y1 = max(y0 + 1, (dy + 1) * sh / dh)
            java.util.Arrays.fill(colR, 0)
            java.util.Arrays.fill(colG, 0)
            java.util.Arrays.fill(colB, 0)
            for (y in y0 until y1) {
                val row = y * sw
                for (x in 0 until sw) {
                    val c = src[row + x]
                    colR[x] += (c ushr 16) and 0xFF
                    colG[x] += (c ushr 8) and 0xFF
                    colB[x] += c and 0xFF
                }
            }
            val rows = y1 - y0
            for (dx in 0 until dw) {
                val x0 = dx * sw / dw
                val x1 = max(x0 + 1, (dx + 1) * sw / dw)
                var r = 0L
                var g = 0L
                var b = 0L
                for (x in x0 until x1) {
                    r += colR[x]
                    g += colG[x]
                    b += colB[x]
                }
                val n = (rows * (x1 - x0)).toLong()
                out[dy * dw + dx] = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            }
        }
        return out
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
}
