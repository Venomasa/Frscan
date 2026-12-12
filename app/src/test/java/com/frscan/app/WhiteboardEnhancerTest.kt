package com.frscan.app

import com.frscan.app.engine.WhiteboardEnhancer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

class WhiteboardEnhancerTest {

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /**
     * A 600 x 400 grey-blue board lit from the left (light falls to about 55 % on the right) with a
     * glare spot, and thin red, blue and black marker strokes.
     */
    private fun board(): IntArray {
        val w = 600
        val h = 400
        return IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val light = 1f - 0.45f * x / w
            val glare = if ((x - 150) * (x - 150) + (y - 100) * (y - 100) < 40 * 40) 1.25f else 1f
            var r = 190f
            var g = 196f
            var b = 205f
            if (y in 100..104 && x in 60..540) { r = 170f; g = 40f; b = 45f } // red
            if (y in 200..204 && x in 60..540) { r = 40f; g = 60f; b = 160f } // blue
            if (x in 300..304 && y in 40..360) { r = 35f; g = 35f; b = 40f } // black
            fun c(v: Float) = (v * light * glare).toInt().coerceIn(0, 255)
            rgb(c(r), c(g), c(b))
        }
    }

    private fun clean(px: IntArray, w: Int, h: Int): IntArray {
        val g = WhiteboardEnhancer.GRID
        // Box-average thumbnail, as Bitmap.createScaledBitmap with filtering would give
        val small = IntArray(g * g) { k ->
            val gx = k % g
            val gy = k / g
            var r = 0L; var gg = 0L; var b = 0L; var n = 0
            for (y in gy * h / g until (gy + 1) * h / g) for (x in gx * w / g until (gx + 1) * w / g) {
                val c = px[y * w + x]
                r += (c ushr 16) and 0xFF; gg += (c ushr 8) and 0xFF; b += c and 0xFF; n++
            }
            rgb((r / n).toInt(), (gg / n).toInt(), (b / n).toInt())
        }
        val light = WhiteboardEnhancer.boardLight(small, g, g)
        val out = px.copyOf()
        val row = IntArray(w)
        for (y in 0 until h) {
            System.arraycopy(out, y * w, row, 0, w)
            WhiteboardEnhancer.enhanceRow(row, y, w, h, light)
            System.arraycopy(row, 0, out, y * w, w)
        }
        return out
    }

    @Test
    fun boardTurnsWhiteAndStrokesKeepTheirColour() {
        val w = 600
        val h = 400
        val out = clean(board(), w, h)
        fun at(x: Int, y: Int) = out[y * w + x]
        fun r(c: Int) = (c ushr 16) and 0xFF
        fun g(c: Int) = (c ushr 8) and 0xFF
        fun b(c: Int) = c and 0xFF
        // Board, in the bright and the dim half, and inside the glare spot
        for ((x, y) in listOf(20 to 20, 580 to 380, 450 to 300, 150 to 120)) {
            val c = at(x, y)
            assertTrue("board at $x,$y is ${Integer.toHexString(c)}", minOf(r(c), g(c), b(c)) >= 245)
        }
        // Red stays clearly red, blue clearly blue, also where the light is dim
        for (x in listOf(100, 500)) {
            val red = at(x, 102)
            assertTrue("red at $x: ${Integer.toHexString(red)}", r(red) > g(red) + 80 && r(red) > b(red) + 80)
            val blue = at(x, 202)
            assertTrue("blue at $x: ${Integer.toHexString(blue)}", b(blue) > r(blue) + 60 && b(blue) > g(blue) + 40)
        }
        val black = at(302, 300)
        assertTrue("black: ${Integer.toHexString(black)}", max(r(black), max(g(black), b(black))) < 70)
    }

    @Test
    fun cleanPixelRules() {
        assertEquals(0xFFFFFF, WhiteboardEnhancer.clean(0.95f, 0.95f, 0.95f))
        assertEquals(0xFFFFFF, WhiteboardEnhancer.clean(1.2f, 1.1f, 1.15f))
        val ink = WhiteboardEnhancer.clean(0.15f, 0.15f, 0.15f)
        assertTrue(Integer.toHexString(ink), ((ink ushr 16) and 0xFF) < 20)
    }
}
