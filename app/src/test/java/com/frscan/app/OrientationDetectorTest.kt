package com.frscan.app

import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.OcrOrientationRule
import com.frscan.app.engine.TextOrientation
import com.frscan.app.engine.TextOrientationDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class OrientationDetectorTest {

    private val width = 600
    private val height = 820

    /**
     * Synthetic printed page: every line has a dense baseline body, many tall strokes rising
     * above it (alef/lam/ascenders, dots) and few short tails below it.
     */
    private fun syntheticPage(lines: Int = 14, seed: Int = 7, withRules: Boolean = false): BooleanArray {
        val rnd = Random(seed)
        val ink = BooleanArray(width * height)
        fun set(x: Int, y: Int) {
            if (x in 0 until width && y in 0 until height) ink[y * width + x] = true
        }
        val pitch = 52
        for (l in 0 until lines) {
            val bodyTop = 40 + l * pitch + 14
            val bodyHeight = 10
            for (y in bodyTop until bodyTop + bodyHeight) {
                for (x in 40 until width - 40) if (rnd.nextFloat() < 0.75f) set(x, y)
            }
            // Ascenders: tall, frequent
            var x = 44
            while (x < width - 44) {
                val h = 8 + rnd.nextInt(6)
                for (y in bodyTop - h until bodyTop) {
                    set(x, y)
                    set(x + 1, y)
                }
                x += 9 + rnd.nextInt(8)
            }
            // Descenders: short, rare
            x = 50
            while (x < width - 50) {
                val h = 3 + rnd.nextInt(3)
                for (y in bodyTop + bodyHeight until bodyTop + bodyHeight + h) set(x, y)
                x += 45 + rnd.nextInt(30)
            }
        }
        if (withRules) {
            // Thin table rules between lines must not be treated as text lines
            for (l in 0..lines step 3) {
                val y = 40 + l * pitch + 2
                for (x in 20 until width - 20) {
                    set(x, y)
                    set(x, y + 1)
                }
            }
        }
        return ink
    }

    private fun rotate180(ink: BooleanArray): BooleanArray {
        val out = BooleanArray(ink.size)
        for (i in ink.indices) out[ink.size - 1 - i] = ink[i]
        return out
    }

    private fun rotateSmall(ink: BooleanArray, degrees: Double): BooleanArray {
        val rad = Math.toRadians(degrees)
        val c = cos(rad)
        val s = sin(rad)
        val cx = width / 2.0
        val cy = height / 2.0
        val out = BooleanArray(ink.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                // inverse mapping, nearest neighbour
                val sx = (c * (x - cx) + s * (y - cy) + cx).roundToInt()
                val sy = (-s * (x - cx) + c * (y - cy) + cy).roundToInt()
                if (sx in 0 until width && sy in 0 until height && ink[sy * width + sx]) {
                    out[y * width + x] = true
                }
            }
        }
        return out
    }

    @Test
    fun uprightPage_isDetectedUpright() {
        val result = TextOrientationDetector.analyze(syntheticPage(), width, height)
        assertEquals(TextOrientation.UPRIGHT, result.orientation)
        assertTrue(result.score > TextOrientationDetector.MIN_SCORE)
        assertTrue(result.lineCount >= TextOrientationDetector.MIN_LINES)
        assertNotNull(result.ocrBand)
    }

    @Test
    fun flippedPage_isDetectedUpsideDown_andStrong() {
        val result = TextOrientationDetector.analyze(rotate180(syntheticPage()), width, height)
        assertEquals(TextOrientation.UPSIDE_DOWN, result.orientation)
        assertTrue(result.score < -TextOrientationDetector.MIN_SCORE)
        assertTrue(result.isStrongUpsideDown)
    }

    @Test
    fun blankPage_reportsNoText() {
        val result = TextOrientationDetector.analyze(BooleanArray(width * height), width, height)
        assertEquals(TextOrientation.NO_TEXT, result.orientation)
        assertNull(result.ocrBand)
        assertFalse(result.isStrongUpsideDown)
    }

    @Test
    fun skewedPages_areDeskewedAndStillClassified() {
        val upright = rotateSmall(syntheticPage(seed = 11), 2.5)
        val flipped = rotateSmall(rotate180(syntheticPage(seed = 11)), -3.0)
        val a = TextOrientationDetector.analyze(upright, width, height)
        val b = TextOrientationDetector.analyze(flipped, width, height)
        assertEquals(TextOrientation.UPRIGHT, a.orientation)
        assertEquals(TextOrientation.UPSIDE_DOWN, b.orientation)
        assertTrue(kotlin.math.abs(a.skewDegrees) in 1.5f..3.5f)
    }

    @Test
    fun tableRules_doNotFlipTheDecision() {
        val page = syntheticPage(withRules = true)
        assertEquals(TextOrientation.UPRIGHT, TextOrientationDetector.analyze(page, width, height).orientation)
        assertEquals(
            TextOrientation.UPSIDE_DOWN,
            TextOrientationDetector.analyze(rotate180(page), width, height).orientation
        )
    }

    @Test
    fun ocrBand_staysInsideImage() {
        val band = TextOrientationDetector.analyze(syntheticPage(), width, height).ocrBand!!
        assertTrue(band.top in 0 until height)
        assertTrue(band.bottom in (band.top + 1)..height)
    }

    @Test
    fun binarize_ignoresSmoothShadow_butKeepsInk() {
        val w = 200
        val h = 120
        val lum = IntArray(w * h) { i ->
            val x = i % w
            // paper gets darker towards the right (shadow), from 240 down to 150
            240 - (x * 90 / w)
        }
        // a dark stroke in the shadowed area
        for (y in 50 until 60) for (x in 150 until 170) lum[y * w + x] = 40
        val ink = TextOrientationDetector.binarize(lum, w, h)
        assertTrue(ink[55 * w + 160])
        assertFalse(ink[20 * w + 190])
        assertFalse(ink[20 * w + 10])
    }

    @Test
    fun segmentLines_dropsThinRulesAndOversizedBlocks() {
        val profile = IntArray(200)
        // three normal 12-row lines
        for (start in listOf(10, 40, 70)) for (y in start until start + 12) profile[y] = 50
        // 2-row rule (too short to be a run)
        for (y in 100 until 102) profile[y] = 300
        // giant 60-row block (image / photo), > 2.2 x median
        for (y in 120 until 180) profile[y] = 50
        val lines = TextOrientationDetector.segmentLines(profile)
        assertEquals(listOf(10..21, 40..51, 70..81), lines)
    }

    @Test
    fun lineVote_signFollowsAsymmetry() {
        val profile = IntArray(30)
        // ascender region rows 0..5 (light), body rows 6..11 (dense), short tail 12..13
        for (y in 0..5) profile[y] = 10
        for (y in 6..11) profile[y] = 100
        for (y in 12..13) profile[y] = 5
        val (vote, mass) = TextOrientationDetector.lineVote(profile, 0..13)!!
        assertTrue(vote > 0.5f)
        assertEquals((6 * 10 + 6 * 100 + 2 * 5).toFloat(), mass, 0.01f)

        val flipped = profile.copyOfRange(0, 14).reversedArray()
        val (flippedVote, _) = TextOrientationDetector.lineVote(flipped, 0..13)!!
        assertEquals(-vote, flippedVote, 1e-4f)
    }

    @Test
    fun lineVote_returnsNullWithoutSignal() {
        val profile = IntArray(10) { 40 }
        assertNull(TextOrientationDetector.lineVote(profile, 0..9))
    }

    @Test
    fun decide_requiresEnoughLinesAndAgreement() {
        val fewLines = List(3) { 0.6f to 100f }
        assertEquals(TextOrientation.UNSURE, TextOrientationDetector.decide(fewLines).orientation)

        val upright = List(8) { 0.5f to 100f }
        assertEquals(TextOrientation.UPRIGHT, TextOrientationDetector.decide(upright).orientation)

        val upside = List(8) { -0.5f to 100f }
        val d = TextOrientationDetector.decide(upside)
        assertEquals(TextOrientation.UPSIDE_DOWN, d.orientation)
        assertEquals(1f, d.agreement, 1e-4f)

        // Mixed votes: mean is negative but agreement is too low to act on
        val mixed = List(5) { -0.6f to 100f } + List(4) { 0.4f to 100f }
        assertEquals(TextOrientation.UNSURE, TextOrientationDetector.decide(mixed).orientation)

        assertEquals(TextOrientation.NO_TEXT, TextOrientationDetector.decide(emptyList()).orientation)
    }

    @Test
    fun ocrRule_rotatesOnlyOnClearConfidenceGain() {
        assertTrue(OcrOrientationRule.shouldRotate180(confidenceAsIs = 20, confidenceRotated = 78))
        assertTrue(OcrOrientationRule.shouldRotate180(confidenceAsIs = 30, confidenceRotated = 45))
        // Gain too small
        assertFalse(OcrOrientationRule.shouldRotate180(confidenceAsIs = 60, confidenceRotated = 70))
        // Rotated reading too weak to trust (e.g. handwriting / noise)
        assertFalse(OcrOrientationRule.shouldRotate180(confidenceAsIs = 5, confidenceRotated = 40))
        // Upright already reads better
        assertFalse(OcrOrientationRule.shouldRotate180(confidenceAsIs = 85, confidenceRotated = 30))
    }

    @Test
    fun orphanDirectoryRule_isConservative() {
        val now = 100L * 60 * 60 * 1000
        val old = now - ScanFileStorage.ORPHAN_DIR_MIN_AGE_MS - 1
        val valid = setOf(1L, 2L)
        assertTrue(ScanFileStorage.isOrphanDocDirectory("doc_9", valid, old, now))
        assertTrue(ScanFileStorage.isOrphanDocDirectory("doc_abc", valid, old, now))
        assertFalse(ScanFileStorage.isOrphanDocDirectory("doc_1", valid, old, now))
        // Too recent: may belong to an import that has not inserted its row yet
        assertFalse(ScanFileStorage.isOrphanDocDirectory("doc_9", valid, now - 1000, now))
        // Not a document directory at all
        assertFalse(ScanFileStorage.isOrphanDocDirectory("exports", valid, old, now))
    }
}
