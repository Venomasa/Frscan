package com.frscan.app

import com.frscan.app.engine.EraseStroke
import com.frscan.app.engine.NPoint
import com.frscan.app.engine.PageEraser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PageEraserTest {

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    /** Paper shaded from 230 (left) to 170 (right) with a dark coffee stain disc. */
    private fun page(w: Int, h: Int, cx: Int, cy: Int, r: Int): Pair<IntArray, BooleanArray> {
        val paper = { x: Int -> 230 - 60 * x / (w - 1) }
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val inStain = (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r
            if (inStain) (0xFF shl 24) or (120 shl 16) or (80 shl 8) or 40 else gray(paper(x))
        }
        // The brush covers the stain with a little to spare
        val mask = BooleanArray(w * h) { i ->
            val x = i % w
            val y = i / w
            (x - cx) * (x - cx) + (y - cy) * (y - cy) <= (r + 2) * (r + 2)
        }
        return px to mask
    }

    private fun checkFill(maxWork: Int) {
        val w = 400
        val h = 300
        val (px, mask) = page(w, h, 200, 150, 30)
        val before = px.copyOf()
        PageEraser.fill(px, w, h, mask, maxWork)
        for (i in px.indices) {
            val x = i % w
            if (!mask[i]) {
                assertEquals("unmasked pixel $i changed", before[i], px[i])
                continue
            }
            val want = 230 - 60 * x / (w - 1)
            val c = px[i]
            for (shift in intArrayOf(16, 8, 0)) {
                val got = (c ushr shift) and 0xFF
                assertTrue("pixel $i channel $shift: $got vs $want", abs(got - want) <= 8)
            }
        }
    }

    @Test
    fun fillsAStainWithTheShadedPaperAroundIt() = checkFill(maxWork = 3_000_000)

    @Test
    fun largeAreasAreFilledAtAReducedScale() = checkFill(maxWork = 10_000)

    @Test
    fun nothingToFillOrNothingToFillFrom() {
        val px = IntArray(16) { gray(100 + it) }
        val copy = px.copyOf()
        PageEraser.fill(px, 4, 4, BooleanArray(16), 1000)
        assertArrayEquals(copy, px)
        PageEraser.fill(px, 4, 4, BooleanArray(16) { true }, 1000)
        assertArrayEquals(copy, px)
    }

    @Test
    fun strokeBoundsCoverTheBrush() {
        val b = PageEraser.strokeBounds(listOf(EraseStroke(listOf(NPoint(0.5f, 0.5f), NPoint(0.6f, 0.5f)), 0.1f)), 1000, 800)!!
        // Brush radius 50 px (+1) around x 500..600 at y 400
        assertEquals(449, b[0])
        assertEquals(349, b[1])
        assertEquals(651, b[2])
        assertEquals(451, b[3])
        assertNull(PageEraser.strokeBounds(listOf(EraseStroke(listOf(NPoint(3f, 3f)), 0.01f)), 100, 100))
    }
}
