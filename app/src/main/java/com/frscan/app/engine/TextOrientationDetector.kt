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
    /** Strong enough to act on without OCR confirmation (fallback when OCR is unavailable). */
    val isStrongUpsideDown: Boolean
        get() = orientation == TextOrientation.UPSIDE_DOWN &&
            score <= -TextOrientationDetector.STRONG_SCORE &&
            agreement >= TextOrientationDetector.STRONG_AGREEMENT &&
            lineCount >= TextOrientationDetector.STRONG_MIN_LINES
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

    const val STRONG_SCORE = 0.22f
    const val STRONG_AGREEMENT = 0.85f
    const val STRONG_MIN_LINES = 6

    private const val INK_RATIO = 0.72f
    private const val MAX_SKEW_DEGREES = 6f
    private const val STRIPS = 3
    private const val MAX_INK_SAMPLES = 400_000
    private const val OCR_WINDOW_LINES = 4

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
        // 4. Bilinear background lookup + ratio threshold
        val ink = BooleanArray(width * height)
        for (y in 0 until height) {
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
                ink[row + x] = luminance[row + x] / bg < INK_RATIO
            }
        }
        return ink
    }

    fun analyzeLuminance(luminance: IntArray, width: Int, height: Int): OrientationAnalysis {
        return analyze(binarize(luminance, width, height), width, height)
    }

    fun analyze(ink: BooleanArray, width: Int, height: Int): OrientationAnalysis {
        require(width > 0 && height > 0 && ink.size >= width * height) { "Invalid ink mask" }

        // Collect ink coordinates once (subsampled for very dense pages)
        var total = 0
        for (i in 0 until width * height) if (ink[i]) total++
        if (total == 0) return noText(0f)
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

        val skew = estimateSkewDegrees(xs, ys, n, width, height)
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
    internal fun estimateSkewDegrees(xs: IntArray, ys: IntArray, n: Int, width: Int, height: Int): Float {
        if (n == 0) return 0f
        var bestAngle = 0f
        var bestEnergy = -1.0
        fun consider(angle: Float) {
            val e = Projection(angle, width, height).energy(xs, ys, n)
            if (e > bestEnergy) {
                bestEnergy = e
                bestAngle = angle
            }
        }
        var a = -MAX_SKEW_DEGREES
        while (a <= MAX_SKEW_DEGREES + 1e-3f) {
            consider(a)
            a += 0.5f
        }
        val center = bestAngle
        var f = center - 0.5f
        while (f <= center + 0.5f + 1e-3f) {
            if (abs(f) <= MAX_SKEW_DEGREES) consider((f * 10f).roundToInt() / 10f)
            f += 0.1f
        }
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

    /** True when the 180-degree rotated sample reads clearly better than the page as captured. */
    fun shouldRotate180(confidenceAsIs: Int, confidenceRotated: Int): Boolean {
        return confidenceRotated >= MIN_ROTATED_CONFIDENCE &&
            confidenceRotated - confidenceAsIs >= MIN_CONFIDENCE_GAIN
    }
}
