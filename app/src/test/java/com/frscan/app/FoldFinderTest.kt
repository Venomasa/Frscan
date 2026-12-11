package com.frscan.app

import com.frscan.app.engine.FoldFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FoldFinderTest {

    /** A synthetic open book: text lines on two pages meeting in a crease at [fold], gutter shaded. */
    private fun spread(w: Int, h: Int, fold: Float, seed: Int = 1): IntArray {
        val rnd = Random(seed)
        val px = IntArray(w * h)
        val fx = (w * fold).toInt()
        val margin = w / 30
        for (y in 0 until h) {
            val line = (y / 6) % 2 == 0 && y > h / 10 && y < h * 9 / 10
            for (x in 0 until w) {
                var v = 235 - (14 * kotlin.math.exp(-((x - fx) / (w * 0.015)).let { it * it })).toInt()
                val inText = (x in margin until fx - margin) || (x in fx + margin until w - margin)
                if (line && inText && rnd.nextFloat() < 0.6f) v = 40
                if (kotlin.math.abs(x - fx) <= 1) v = 150
                px[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return px
    }

    private fun suggest(px: IntArray, w: Int, h: Int) =
        FoldFinder.suggestSplit(w, h) { y, out -> System.arraycopy(px, y * w, out, 0, w) }

    @Test
    fun findsAFoldAwayFromTheMiddle() {
        for (fold in floatArrayOf(0.38f, 0.5f, 0.61f)) {
            val w = 900
            val h = 640
            val got = suggest(spread(w, h, fold), w, h)
            assertEquals("fold $fold", fold, got, 0.02f)
        }
    }

    @Test
    fun staysInsideTheAllowedRangeOnABlankPage() {
        val w = 600
        val h = 800
        val px = IntArray(w * h) { 0xFFF0F0F0.toInt() }
        val got = suggest(px, w, h)
        assertTrue(got in FoldFinder.MIN_RATIO..FoldFinder.MAX_RATIO)
    }

    @Test
    fun tinyImagesKeepTheMiddle() {
        val px = IntArray(30 * 30) { 0xFF000000.toInt() }
        assertEquals(0.5f, suggest(px, 30, 30), 0f)
    }

    @Test
    fun binLumaAveragesEachCell() {
        // 4 x 2 source: left half black, right half white -> 2 x 1 cells of 0 and 255
        val px = intArrayOf(
            0xFF000000.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(),
            0xFF000000.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()
        )
        val lum = FoldFinder.binLuma(4, 2, 2, 1) { y, out -> System.arraycopy(px, y * 4, out, 0, 4) }
        assertEquals(0f, lum[0], 1e-3f)
        assertEquals(255f, lum[1], 1e-2f)
    }
}
