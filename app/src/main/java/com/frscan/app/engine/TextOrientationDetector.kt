package com.frscan.app.engine

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class TextOrientation {
    UPRIGHT,
    UPSIDE_DOWN,
    UNSURE,
    NO_TEXT
}

/** Direction text lines run in on the page as captured. */
enum class TextAxis {
    HORIZONTAL,
    VERTICAL,
    UNKNOWN
}

/**
 * Layout evidence for one page, judged on the detected sheet only ([region] = x0, y0, x1, y1 of
 * its bounding box in the analysed image, null when no sheet was found and the whole image was
 * used). [analysis] covers the page as captured, or turned 90 degrees clockwise when [axis] is
 * VERTICAL; its OCR band is in rows of that (cropped, possibly turned) image.
 */
class PageLayout(val region: IntArray?, val axis: TextAxis, val analysis: OrientationAnalysis)

/** A horizontal text band in original (un-deskewed) image rows, [top, bottom). */
data class TextBand(val top: Int, val bottom: Int)

data class OrientationAnalysis(
    val orientation: TextOrientation,
    /** Mass-weighted mean line vote: > 0 means upright, < 0 means upside down. */
    val score: Float,
    /** Share of line mass whose vote agrees with the sign of [score] (0..1). */
    val agreement: Float,
    val lineCount: Int,
    val skewDegrees: Float,
    /** Densest window of consecutive text lines, used to crop an OCR verification sample. */
    val ocrBand: TextBand?
) {
}

/**
 * Pure-Kotlin 0/180-degree text orientation detector (unit-tested, no Android dependencies).
 *
 * Printed Arabic joins letters along a dense horizontal baseline; tall letters (alef, lam, kaf),
 * dots and diacritics rise above it far more than tails descend below it. Latin text behaves the
 * same way (ascenders and capitals outnumber descenders). For every text line the detector
 * compares the ink above and below the line's dense body band; rotating a page by 180 degrees
 * flips the sign of that asymmetry.
 *
 * Pipeline: background-normalized binarization, projection-variance deskew (+-6 degrees),
 * line segmentation in three vertical strips, mass-weighted voting with agreement gating.
 */
object TextOrientationDetector {

    const val MIN_LINES = 4
    const val MIN_SCORE = 0.10f
    const val MIN_AGREEMENT = 0.70f

    private const val INK_RATIO = 0.72f
    private const val MAX_SKEW_DEGREES = 6f
    private const val STRIPS = 3
    private const val MAX_INK_SAMPLES = 400_000
    private const val OCR_WINDOW_LINES = 4

    /**
     * Print covers well under a third of a sheet; solid patterns (checkerboards, tiles, dark
     * graphics) cover far more and only look like text lines to the profile vote.
     */
    const val MAX_TEXT_INK_FRACTION = 0.35f

    /**
     * Converts 8-bit luminance into an ink mask, dividing every pixel by a smooth local
     * paper-brightness estimate so shadows and uneven lighting do not become "ink".
     */
    fun binarize(luminance: IntArray, width: Int, height: Int): BooleanArray {
        require(width > 0 && height > 0 && luminance.size >= width * height) { "Invalid luminance buffer" }
        val cell = max(8, max(width, height) / 70)
        val gw = (width + cell - 1) / cell
        val gh = (height + cell - 1) / cell

        // 1. Per-cell maximum (local paper brightness envelope)
        val grid = FloatArray(gw * gh)
        for (y in 0 until height) {
            val gy = y / cell
            val row = y * width
            for (x in 0 until width) {
                val idx = gy * gw + x / cell
                val v = luminance[row + x].toFloat()
                if (v > grid[idx]) grid[idx] = v
            }
        }
        // 2. 3x3 dilation so dense ink blocks do not darken the paper estimate
        val dilated = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                var m = 0f
                for (dy in -1..1) {
                    val ny = (gy + dy).coerceIn(0, gh - 1)
                    for (dx in -1..1) {
                        val nx = (gx + dx).coerceIn(0, gw - 1)
                        m = max(m, grid[ny * gw + nx])
                    }
                }
                dilated[gy * gw + gx] = m
            }
        }
        // 3. Two box-blur passes for a smooth illumination field
        var cur = dilated
        var tmp = FloatArray(gw * gh)
        repeat(2) {
            for (gy in 0 until gh) {
                for (gx in 0 until gw) {
                    var sum = 0f
                    var cnt = 0
                    for (dy in -1..1) {
                        val ny = (gy + dy).coerceIn(0, gh - 1)
                        for (dx in -1..1) {
                            val nx = (gx + dx).coerceIn(0, gw - 1)
                            sum += cur[ny * gw + nx]
                            cnt++
                        }
                    }
                    tmp[gy * gw + gx] = sum / cnt
                }
            }
            val s = cur
            cur = tmp
            tmp = s
        }
        // 4. Bilinear background lookup + ratio threshold (bands of rows on a few cores)
        val ink = BooleanArray(width * height)
        val bg = cur
        val bands = min(8, max(1, height / 64))
        ParallelWork.map(bands) { band -> thresholdRows(luminance, ink, bg, width, height, cell, gw, gh, band * height / bands, (band + 1) * height / bands) }
        return ink
    }

    private fun thresholdRows(
        luminance: IntArray, ink: BooleanArray, cur: FloatArray,
        width: Int, height: Int, cell: Int, gw: Int, gh: Int, yFrom: Int, yTo: Int
    ) {
        for (y in yFrom until yTo) {
            val fy = ((y + 0.5f) / cell - 0.5f).coerceIn(0f, (gh - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(gh - 1, y0 + 1)
            val wy = fy - y0
            val row = y * width
            for (x in 0 until width) {
                val fx = ((x + 0.5f) / cell - 0.5f).coerceIn(0f, (gw - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(gw - 1, x0 + 1)
                val wx = fx - x0
                val top = cur[y0 * gw + x0] * (1f - wx) + cur[y0 * gw + x1] * wx
                val bot = cur[y1 * gw + x0] * (1f - wx) + cur[y1 * gw + x1] * wx
                val bg = max(1f, top * (1f - wy) + bot * wy)
                val lum = luminance[row + x]
                ink[row + x] = bg >= 32f && (bg - lum) >= 18f && lum / bg < INK_RATIO
            }
        }
    }

    /** Columns must be this much more line-structured than rows to call the page sideways. */
    const val SIDEWAYS_RATIO = 1.4f
    private const val MIN_LINENESS = 0.25f
    private const val LONG_RUN_FRACTION = 0.06f
    private const val AXIS_MARGIN_FRACTION = 0.04f
    private const val LINENESS_WINDOW_FRACTION = 0.06f

    /**
     * Line structure of the ink projected onto rows and onto columns. Concentration is
     * sum(p^2) * bins / n^2 (1.0 = evenly spread); lineness is the share of profile energy at
     * text-line frequency (profile minus its 6%-window moving average), which ignores large dark
     * areas such as a strip of desk at the photo border.
     */
    data class AxisStats(
        val rowConcentration: Float,
        val colConcentration: Float,
        val rowLineness: Float,
        val colLineness: Float
    )

    /**
     * Decides whether text lines run across (HORIZONTAL) or down (VERTICAL, page photographed
     * sideways). Table rules and page borders are removed first (ink runs longer than 6% of the
     * page), then the ink inside [region] (x0, y0, x1, y1; whole image when null) is projected
     * onto rows and onto columns (+-5 degrees of skew); text lines bunch ink up only along
     * their own direction.
     */
    fun textAxis(ink: BooleanArray, width: Int, height: Int, region: IntArray? = null, tiltDegrees: Float = 0f): TextAxis {
        val stats = axisStats(ink, width, height, region, tiltDegrees) ?: return TextAxis.UNKNOWN
        return axisFromStats(stats)
    }

    /**
     * Row/column line statistics (see [textAxis]); null when there is too little ink. The +-5
     * degree skew search is centred on [tiltDegrees], the clockwise tilt of the sheet in the photo.
     */
    fun axisStats(
        ink: BooleanArray,
        width: Int,
        height: Int,
        region: IntArray? = null,
        tiltDegrees: Float = 0f
    ): AxisStats? {
        require(width > 0 && height > 0 && ink.size >= width * height) { "Invalid ink mask" }
        val rx0 = (region?.get(0) ?: 0).coerceIn(0, width - 1)
        val ry0 = (region?.get(1) ?: 0).coerceIn(0, height - 1)
        val rx1 = (region?.get(2) ?: width).coerceIn(rx0 + 1, width)
        val ry1 = (region?.get(3) ?: height).coerceIn(ry0 + 1, height)
        val marginX = ((rx1 - rx0) * AXIS_MARGIN_FRACTION).toInt()
        val marginY = ((ry1 - ry0) * AXIS_MARGIN_FRACTION).toInt()
        val x0 = rx0 + marginX
        val x1 = rx1 - marginX
        val y0 = ry0 + marginY
        val y1 = ry1 - marginY
        if (x1 - x0 < 16 || y1 - y0 < 16) return null
        val keep = ink.copyOf()
        removeLongRuns(keep, width, height, ((rx1 - rx0) * LONG_RUN_FRACTION).toInt(), horizontal = true)
        removeLongRuns(keep, width, height, ((ry1 - ry0) * LONG_RUN_FRACTION).toInt(), horizontal = false)
        var total = 0
        for (y in y0 until y1) {
            for (x in x0 until x1) if (keep[y * width + x]) total++
        }
        if (total < 200) return null
        val stride = max(1, ceil(total / MAX_INK_SAMPLES.toDouble()).toInt())
        val count = (total + stride - 1) / stride
        val xs = IntArray(count)
        val ys = IntArray(count)
        var seen = 0
        var n = 0
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                if (keep[y * width + x]) {
                    if (seen % stride == 0 && n < count) {
                        xs[n] = x
                        ys[n] = y
                        n++
                    }
                    seen++
                }
            }
        }
        val rowWindow = max(9, ((y1 - y0) * LINENESS_WINDOW_FRACTION).toInt())
        val colWindow = max(9, ((x1 - x0) * LINENESS_WINDOW_FRACTION).toInt())
        var rowC = 0.0
        var colC = 0.0
        var rowL = 0.0
        var colL = 0.0
        // One skew angle per task (-5..5 degrees); maxima do not depend on the order
        val perAngle = ParallelWork.map(11) { k ->
            val a = k - 5
            val rows = Projection(tiltDegrees + a, width, height).profile(xs, ys, n, 0, width)
            // Columns of the page are rows of the page turned 90 degrees (where the tilt reverses)
            val cols = Projection(a - tiltDegrees, height, width).profile(ys, xs, n, 0, height)
            doubleArrayOf(concentration(rows, n), concentration(cols, n), lineness(rows, rowWindow), lineness(cols, colWindow))
        }
        for (v in perAngle) {
            rowC = max(rowC, v[0])
            colC = max(colC, v[1])
            rowL = max(rowL, v[2])
            colL = max(colL, v[3])
        }
        return AxisStats(rowC.toFloat(), colC.toFloat(), rowL.toFloat(), colL.toFloat())
    }

    /** Pure decision on [AxisStats]: combines the concentration and lineness ratios. */
    fun axisFromStats(stats: AxisStats): TextAxis {
        val lineRatio = stats.colLineness / max(stats.rowLineness, 1e-3f)
        val concRatio = stats.colConcentration / max(stats.rowConcentration, 1e-3f)
        val sideways = kotlin.math.sqrt(lineRatio * concRatio)
        return when {
            sideways >= SIDEWAYS_RATIO && stats.colLineness >= MIN_LINENESS -> TextAxis.VERTICAL
            sideways < 1f && stats.rowLineness >= MIN_LINENESS -> TextAxis.HORIZONTAL
            else -> TextAxis.UNKNOWN
        }
    }

    private fun concentration(profile: IntArray, n: Int): Double {
        if (n == 0) return 0.0
        var first = -1
        var last = -1
        var e = 0.0
        for (i in profile.indices) {
            val v = profile[i]
            if (v > 0) {
                if (first < 0) first = i
                last = i
                e += v.toDouble() * v
            }
        }
        val bins = (last - first + 1).coerceAtLeast(1)
        return e * bins / (n.toDouble() * n)
    }

    /** Energy of [profile] minus its centered moving average, relative to the average's energy. */
    internal fun lineness(profile: IntArray, window: Int): Double {
        val half = window / 2
        var run = 0L
        for (i in 0 until min(half, profile.size)) run += profile[i]
        var detail = 0.0
        var smooth = 0.0
        for (i in profile.indices) {
            val enter = i + half
            if (enter < profile.size) run += profile[enter]
            val leave = i - half - 1
            if (leave >= 0) run -= profile[leave]
            val s = run.toDouble() / (2 * half + 1)
            val d = profile[i] - s
            detail += d * d
            smooth += s * s
        }
        return if (smooth <= 0.0) 0.0 else detail / smooth
    }

    private fun removeLongRuns(ink: BooleanArray, width: Int, height: Int, maxRun: Int, horizontal: Boolean) {
        if (maxRun < 2) return
        val lines = if (horizontal) height else width
        val len = if (horizontal) width else height
        for (line in 0 until lines) {
            var i = 0
            while (i < len) {
                val idx = if (horizontal) line * width + i else i * width + line
                if (!ink[idx]) {
                    i++
                    continue
                }
                val start = i
                while (i < len && ink[if (horizontal) line * width + i else i * width + line]) i++
                if (i - start > maxRun) {
                    for (k in start until i) ink[if (horizontal) line * width + k else k * width + line] = false
                }
            }
        }
    }

    /**
     * Text direction and up/down evidence for a page photo. When a [sheet] was detected only its
     * bounding box is analysed (desk wood grain and neighbouring papers otherwise add fake text
     * lines), and the sideways test follows the sheet's tilt.
     */
    fun pageLayout(luminance: IntArray, width: Int, height: Int, sheet: NormalizedQuad?): PageLayout {
        val region = sheet?.let { q ->
            intArrayOf(
                (min(q.topLeftX, q.bottomLeftX) * width).toInt().coerceIn(0, width - 1),
                (min(q.topLeftY, q.topRightY) * height).toInt().coerceIn(0, height - 1),
                (max(q.topRightX, q.bottomRightX) * width).roundToInt().coerceIn(1, width),
                (max(q.bottomLeftY, q.bottomRightY) * height).roundToInt().coerceIn(1, height)
            ).takeIf { it[2] - it[0] >= 32 && it[3] - it[1] >= 32 }
        }
        val w = region?.let { it[2] - it[0] } ?: width
        val h = region?.let { it[3] - it[1] } ?: height
        val lum = region?.let { cropLuminance(luminance, width, height, it) } ?: luminance
        val ink = binarize(lum, w, h)
        val tilt = sheet?.takeIf { region != null }?.let { AutoDocumentDetector.tiltDegrees(it, width, height) } ?: 0f
        val axis = textAxis(ink, w, h, null, tilt)
        val analysis = if (axis == TextAxis.VERTICAL) {
            // Turned 90 degrees clockwise the image is h wide and w tall; reuse ink without re-binarizing
            analyze(rotateInk90(ink, w, h), h, w, initialSkewDegrees = tilt)
        } else {
            analyze(ink, w, h, initialSkewDegrees = tilt)
        }
        return PageLayout(region, axis, analysis)
    }

    /**
     * Copies the [region] (x0, y0, x1, y1, clamped to the image) out of an 8-bit luminance image
     * so the orientation analysis sees the sheet and not the desk around it.
     */
    fun cropLuminance(luminance: IntArray, width: Int, height: Int, region: IntArray): IntArray {
        val x0 = region[0].coerceIn(0, width - 1)
        val y0 = region[1].coerceIn(0, height - 1)
        val x1 = region[2].coerceIn(x0 + 1, width)
        val y1 = region[3].coerceIn(y0 + 1, height)
        val cw = x1 - x0
        val out = IntArray(cw * (y1 - y0))
        for (y in y0 until y1) System.arraycopy(luminance, y * width + x0, out, (y - y0) * cw, cw)
        return out
    }

    /** Rotates an 8-bit luminance image 90 degrees clockwise; the result is [height] wide. */
    fun rotateLuminance90(luminance: IntArray, width: Int, height: Int): IntArray {
        val out = IntArray(width * height)
        for (yr in 0 until width) {
            val row = yr * height
            for (xr in 0 until height) {
                out[row + xr] = luminance[(height - 1 - xr) * width + yr]
            }
        }
        return out
    }

    /** Rotates a binarized ink mask 90 degrees clockwise; the result is [height] wide. */
    internal fun rotateInk90(ink: BooleanArray, width: Int, height: Int): BooleanArray {
        val out = BooleanArray(width * height)
        for (yr in 0 until width) {
            val row = yr * height
            for (xr in 0 until height) {
                out[row + xr] = ink[(height - 1 - xr) * width + yr]
            }
        }
        return out
    }

    fun analyzeLuminance(luminance: IntArray, width: Int, height: Int): OrientationAnalysis {
        return analyze(binarize(luminance, width, height), width, height)
    }

    fun analyze(ink: BooleanArray, width: Int, height: Int, initialSkewDegrees: Float = 0f): OrientationAnalysis {
        require(width > 0 && height > 0 && ink.size >= width * height) { "Invalid ink mask" }

        // Collect ink coordinates once (subsampled for very dense pages)
        var total = 0
        for (i in 0 until width * height) if (ink[i]) total++
        if (total == 0) return noText(0f)
        if (total > width.toLong() * height * MAX_TEXT_INK_FRACTION) return noText(0f)
        val stride = max(1, ceil(total / MAX_INK_SAMPLES.toDouble()).toInt())
        val count = (total + stride - 1) / stride
        val xs = IntArray(count)
        val ys = IntArray(count)
        var seen = 0
        var n = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (ink[row + x]) {
                    if (seen % stride == 0 && n < count) {
                        xs[n] = x
                        ys[n] = y
                        n++
                    }
                    seen++
                }
            }
        }

        val skew = estimateSkewDegrees(xs, ys, n, width, height, centerDegrees = initialSkewDegrees.coerceIn(-30f, 30f))
        val proj = Projection(skew, width, height)

        // Votes from three vertical strips (robust to residual skew and multi-column layouts)
        val votes = ArrayList<Pair<Float, Float>>()
        for (k in 0 until STRIPS) {
            val x0 = k * width / STRIPS
            val x1 = (k + 1) * width / STRIPS
            val profile = proj.profile(xs, ys, n, x0, x1)
            for (line in segmentLines(profile)) {
                lineVote(profile, line)?.let { votes += it }
            }
        }

        // OCR sample band from the full-width deskewed profile
        val fullProfile = proj.profile(xs, ys, n, 0, width)
        val ocrBand = selectOcrWindow(fullProfile, segmentLines(fullProfile))?.let { proj.toImageRows(it) }

        if (votes.isEmpty()) return noText(skew)
        val decision = decide(votes)
        return OrientationAnalysis(
            orientation = decision.orientation,
            score = decision.score,
            agreement = decision.agreement,
            lineCount = votes.size,
            skewDegrees = skew,
            ocrBand = ocrBand
        )
    }

    internal data class Decision(val orientation: TextOrientation, val score: Float, val agreement: Float)

    /** Mass-weighted vote aggregation with score/agreement/line-count gating. */
    internal fun decide(votes: List<Pair<Float, Float>>): Decision {
        var wsum = 0.0
        var vsum = 0.0
        for ((v, m) in votes) {
            vsum += v * m
            wsum += m
        }
        if (wsum <= 0.0) return Decision(TextOrientation.NO_TEXT, 0f, 0f)
        val mean = (vsum / wsum).toFloat()
        var agreeMass = 0.0
        for ((v, m) in votes) {
            if (v != 0f && (v > 0f) == (mean > 0f)) agreeMass += m
        }
        val agreement = (agreeMass / wsum).toFloat()
        val orientation = when {
            votes.size < MIN_LINES -> TextOrientation.UNSURE
            abs(mean) <= MIN_SCORE || agreement < MIN_AGREEMENT -> TextOrientation.UNSURE
            mean > 0f -> TextOrientation.UPRIGHT
            else -> TextOrientation.UPSIDE_DOWN
        }
        return Decision(orientation, mean, agreement)
    }

    /** Splits a row-ink profile into text lines, dropping rule lines and noise by median height. */
    internal fun segmentLines(profile: IntArray): List<IntRange> {
        var peak = 0
        for (v in profile) if (v > peak) peak = v
        if (peak <= 0) return emptyList()
        val threshold = max(2f, 0.06f * peak)
        val runs = ArrayList<IntRange>()
        var y = 0
        while (y < profile.size) {
            if (profile[y] > threshold) {
                val start = y
                while (y < profile.size && profile[y] > threshold) y++
                if (y - start >= 5) runs += start until y
            } else {
                y++
            }
        }
        if (runs.isEmpty()) return emptyList()
        val heights = runs.map { it.last - it.first + 1 }.sorted()
        val median = heights[heights.size / 2].toFloat()
        return runs.filter {
            val h = it.last - it.first + 1
            h >= 0.5f * median && h <= 2.2f * median
        }
    }

    /** Returns (vote, mass) for one line, or null when the line carries no asymmetry signal. */
    internal fun lineVote(profile: IntArray, line: IntRange): Pair<Float, Float>? {
        var peak = 0
        var mass = 0L
        for (y in line) {
            val v = profile[y]
            if (v > peak) peak = v
            mass += v
        }
        if (peak <= 0) return null
        val half = 0.5f * peak
        var bodyTop = -1
        var bodyBottom = -1
        for (y in line) {
            if (profile[y] >= half) {
                if (bodyTop < 0) bodyTop = y
                bodyBottom = y
            }
        }
        var above = 0L
        for (y in line.first until bodyTop) above += profile[y]
        var below = 0L
        for (y in bodyBottom + 1..line.last) below += profile[y]
        if (above + below < 1L) return null
        val vote = (above - below).toFloat() / (above + below).toFloat()
        return vote to mass.toFloat()
    }

    /** Chooses the densest run of up to [OCR_WINDOW_LINES] consecutive lines (profile coordinates). */
    internal fun selectOcrWindow(profile: IntArray, lines: List<IntRange>): IntRange? {
        if (lines.isEmpty()) return null
        val window = min(OCR_WINDOW_LINES, lines.size)
        var bestStart = 0
        var bestMass = -1L
        for (s in 0..lines.size - window) {
            var mass = 0L
            for (i in s until s + window) for (y in lines[i]) mass += profile[y]
            if (mass > bestMass) {
                bestMass = mass
                bestStart = s
            }
        }
        val first = lines[bestStart]
        val last = lines[bestStart + window - 1]
        val pad = max(2, (first.last - first.first + 1) / 2)
        return max(0, first.first - pad)..min(profile.size - 1, last.last + pad)
    }

    /** Finds the skew angle maximizing projection-profile energy (coarse 0.5 then fine 0.1 degree). */
    internal fun estimateSkewDegrees(
        xs: IntArray,
        ys: IntArray,
        n: Int,
        width: Int,
        height: Int,
        centerDegrees: Float = 0f
    ): Float {
        if (n == 0) return 0f
        var bestAngle = centerDegrees
        var bestEnergy = -1.0
        val lo = centerDegrees - MAX_SKEW_DEGREES
        val hi = centerDegrees + MAX_SKEW_DEGREES
        // Energies are computed in parallel, then considered in the original order (same ties)
        fun considerAll(angles: List<Float>) {
            val energies = ParallelWork.map(angles.size) { Projection(angles[it], width, height).energy(xs, ys, n) }
            for (i in angles.indices) {
                if (energies[i] > bestEnergy) {
                    bestEnergy = energies[i]
                    bestAngle = angles[i]
                }
            }
        }
        val coarse = ArrayList<Float>()
        var a = lo
        while (a <= hi + 1e-3f) {
            coarse += a
            a += 0.5f
        }
        considerAll(coarse)
        val center = bestAngle
        val fine = ArrayList<Float>()
        var f = center - 0.5f
        while (f <= center + 0.5f + 1e-3f) {
            if (f in lo - 1e-3f..hi + 1e-3f) fine += (f * 10f).roundToInt() / 10f
            f += 0.1f
        }
        considerAll(fine)
        return bestAngle
    }

    private fun noText(skew: Float) = OrientationAnalysis(
        orientation = TextOrientation.NO_TEXT,
        score = 0f,
        agreement = 0f,
        lineCount = 0,
        skewDegrees = skew,
        ocrBand = null
    )

    /**
     * Rotated row projection: an ink pixel (x, y) lands in bin y*cos(a) - x*sin(a) + offset,
     * which equals the row it would occupy after rotating the page by -a degrees.
     */
    private class Projection(angleDeg: Float, private val width: Int, private val height: Int) {
        private val rad = Math.toRadians(angleDeg.toDouble())
        private val cosA = cos(rad)
        private val sinA = sin(rad)
        private val offset = ceil(width * abs(sinA)).toInt() + 1
        val size = height + 2 * offset

        private fun bin(x: Int, y: Int): Int =
            (y * cosA - x * sinA).roundToInt() + offset

        fun profile(xs: IntArray, ys: IntArray, n: Int, x0: Int, x1: Int): IntArray {
            val out = IntArray(size)
            for (i in 0 until n) {
                val x = xs[i]
                if (x < x0 || x >= x1) continue
                val b = bin(x, ys[i])
                if (b in 0 until size) out[b]++
            }
            return out
        }

        fun energy(xs: IntArray, ys: IntArray, n: Int): Double {
            val p = profile(xs, ys, n, 0, width)
            var e = 0.0
            for (v in p) e += v.toDouble() * v
            return e
        }

        /** Maps a deskewed bin range back to the original image rows it spans across the width. */
        fun toImageRows(bins: IntRange): TextBand {
            val ypTop = (bins.first - offset).toDouble()
            val ypBottom = (bins.last + 1 - offset).toDouble()
            val shift = (width - 1) * sinA
            val c = if (cosA <= 1e-6) 1.0 else cosA
            val top = floor(min(ypTop, ypTop + shift) / c).toInt()
            val bottom = ceil(max(ypBottom, ypBottom + shift) / c).toInt()
            return TextBand(top.coerceIn(0, height - 1), bottom.coerceIn(1, height))
        }
    }
}

/**
 * Pure decision rule (unit-tested) for the OCR verification stage: Tesseract's LSTM models are
 * trained on upright text only, so the correct orientation reads with clearly higher confidence.
 */
object OcrOrientationRule {
    const val MIN_CONFIDENCE_GAIN = 15
    const val MIN_ROTATED_CONFIDENCE = 45

    const val MIN_SIDEWAYS_CONFIDENCE = 40
    const val MIN_SIDEWAYS_GAIN = 8

    /** The winning reading must contain real letters: OCR on patterns can report high confidence on noise. */
    const val MIN_LETTERS = 8

    /**
     * For a page whose text runs vertically: returns 90 or 270 (clockwise turn that makes it
     * upright) or 0 when OCR is unavailable or reads both ways about equally. [confidence90] /
     * [confidence270] are OCR confidences of the sample turned each way. The ascender layout
     * score is not used here: on table-heavy pages it often points the wrong way, and a wrong
     * guess leaves the page upside down.
     */
    fun chooseSideways(
        confidence90: Int?,
        confidence270: Int?,
        letters90: Int = MIN_LETTERS,
        letters270: Int = MIN_LETTERS
    ): Int {
        if (confidence90 == null || confidence270 == null) return 0
        val best = max(confidence90, confidence270)
        if (best < MIN_SIDEWAYS_CONFIDENCE || abs(confidence90 - confidence270) < MIN_SIDEWAYS_GAIN) return 0
        val turn = if (confidence90 >= confidence270) 90 else 270
        val letters = if (turn == 90) letters90 else letters270
        return if (letters >= MIN_LETTERS) turn else 0
    }

    /** True when the 180-degree rotated sample reads clearly better than the page as captured. */
    fun shouldRotate180(confidenceAsIs: Int, confidenceRotated: Int, lettersRotated: Int = MIN_LETTERS): Boolean {
        return confidenceRotated >= MIN_ROTATED_CONFIDENCE &&
            confidenceRotated - confidenceAsIs >= MIN_CONFIDENCE_GAIN &&
            lettersRotated >= MIN_LETTERS
    }
}
