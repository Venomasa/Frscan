package com.frscan.app

import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.PaperEnhancer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperEnhancerTest {

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun lum(c: Int) = (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    private fun enhance(px: IntArray, w: Int, h: Int): IntArray {
        val g = PaperEnhancer.GRID
        val field = PaperEnhancer.lightField(AutoDocumentDetector.areaDownsample(px, w, h, g, g), g, g)
        val out = px.copyOf()
        val row = IntArray(w)
        for (y in 0 until h) {
            System.arraycopy(out, y * w, row, 0, w)
            PaperEnhancer.enhanceRow(row, y, w, h, field)
            System.arraycopy(row, 0, out, y * w, w)
        }
        return out
    }

    @Test
    fun toneCurve_whitensPaperKeepsInkAndRises() {
        assertEquals(255, PaperEnhancer.tone(240f))
        assertEquals(0, PaperEnhancer.tone(0f))
        var last = -1
        for (v in 0..400) {
            val t = PaperEnhancer.tone(v.toFloat())
            assertTrue(t >= last)
            last = t
        }
        assertTrue(PaperEnhancer.tone(60f) < 60)
    }

    @Test
    fun shadowOnPaper_isLiftedToEvenWhiteAndInkStaysDark() {
        val w = 400
        val h = 400
        // Paper 230 with a soft shadow down to 140 over the left half; ink dots every 20 px
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val shade = if (x < 180) 140 else if (x < 220) 140 + (x - 180) * 90 / 40 else 230
            val ink = x % 20 == 10 && y % 20 == 10
            val v = if (ink) shade / 4 else shade
            rgb(v, v, v)
        }
        val out = enhance(px, w, h)
        assertTrue("shadowed paper ${lum(out[200 * w + 50])}", lum(out[200 * w + 52]) >= 245)
        assertTrue("lit paper ${lum(out[200 * w + 350])}", lum(out[200 * w + 352]) >= 245)
        assertTrue("ink ${lum(out[210 * w + 50])}", lum(out[210 * w + 50]) < 80)
    }

    @Test
    fun largeDarkPhoto_isNotBleached() {
        val w = 400
        val h = 400
        // White page with a brown photo covering the middle 60 % (much darker than the paper)
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 80 until 320 && y in 80 until 320) rgb(90, 60, 40) else rgb(235, 235, 235)
        }
        val out = enhance(px, w, h)
        val c = out[200 * w + 200]
        assertTrue("photo centre ${lum(c)}", lum(c) < 140)
        assertTrue("still brown", ((c ushr 16) and 0xFF) > (c and 0xFF) + 30)
    }

    @Test
    fun warmLightCast_isBalancedTowardsWhite() {
        val w = 200
        val h = 200
        val px = IntArray(w * h) { rgb(235, 220, 190) }
        val c = enhance(px, w, h)[100 * w + 100]
        val r = (c ushr 16) and 0xFF
        val b = c and 0xFF
        assertTrue("r $r b $b", r - b < 20 && lum(c) >= 245)
    }
}
