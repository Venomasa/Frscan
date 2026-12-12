package com.frscan.app

import com.frscan.app.engine.PageDewarper
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

class PageDewarperTest {

    private val w = 900
    private val h = 1200

    /** A text page: lines of word-like dark runs with ascenders, on light paper. */
    private fun flatPage(seed: Int = 7, spacing: Int = 32): IntArray {
        val rnd = Random(seed)
        val g = IntArray(w * h) { 232 }
        var y = 80
        while (y < h - 80) {
            var x = 70
            while (x < w - 70) {
                val len = rnd.nextInt(18, 80)
                val end = minOf(w - 70, x + len)
                for (xx in x until end) {
                    val top = if (rnd.nextInt(6) == 0) y - 6 else y
                    val bottom = if (rnd.nextInt(9) == 0) y + 15 else y + 11
                    for (yy in top until bottom) g[yy * w + xx] = 45
                }
                x = end + rnd.nextInt(9, 22)
            }
            y += spacing
        }
        return g
    }

    /** Lines bend down away from the middle, more towards the bottom, like a page curling to the spine. */
    private fun bend(x: Int, y: Int, amount: Float): Float {
        val u = (x - w / 2f) / (w / 2f)
        return amount * u * u * (0.6f + 0.8f * y / h)
    }

    private fun warp(flat: IntArray, amount: Float): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val sy = (y - bend(x, y, amount)).roundToInt().coerceIn(0, h - 1)
            out[y * w + x] = flat[sy * w + x]
        }
        return out
    }

    private fun argb(g: IntArray) = IntArray(g.size) { 0xFF000000.toInt() or (g[it] * 0x010101) }

    private fun flatten(gray: IntArray): IntArray? {
        val est = PageDewarper.estimate(gray, w, h) ?: return null
        val out = IntArray(w * h)
        PageDewarper.remapRows(argb(gray), 0, h, w, h, est.field, 0, h, out)
        return IntArray(w * h) { out[it] and 0xFF }
    }

    private fun mae(a: IntArray, b: IntArray): Double {
        var s = 0L
        // Leave out the outer margin, where a bent line can leave the page
        for (y in 120 until h - 120) for (x in 0 until w) s += abs(a[y * w + x] - b[y * w + x])
        return s.toDouble() / ((h - 240) * w)
    }

    @Test
    fun curvedLines_comeOutStraight() {
        val flat = flatPage()
        for (amount in floatArrayOf(14f, 30f)) {
            val curved = warp(flat, amount)
            val fixed = flatten(curved)
            assertNotNull("amount $amount: lines should be found", fixed)
            val before = mae(curved, flat)
            val after = mae(fixed!!, flat)
            println("bend $amount: error before %.2f after %.2f".format(before, after))
            assertTrue("amount $amount: before $before after $after", after < before * 0.35)
        }
    }

    @Test
    fun strongAndOneSidedCurls_areFlattened() {
        val flat = flatPage(seed = 11, spacing = 36)
        // A single page curling into the spine on its right side only
        val oneSided = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val u = ((x - w * 0.35f) / (w * 0.65f)).coerceAtLeast(0f)
            val sy = (y - 45f * u * u * u).roundToInt().coerceIn(0, h - 1)
            oneSided[y * w + x] = flat[sy * w + x]
        }
        for ((name, curved) in listOf("strong" to warp(flat, 50f), "one-sided" to oneSided)) {
            val fixed = flatten(curved)
            assertNotNull("$name: lines should be found", fixed)
            val before = mae(curved, flat)
            val after = mae(fixed!!, flat)
            println("$name: error before %.2f after %.2f".format(before, after))
            assertTrue("$name: before $before after $after", after < before * 0.4)
        }
    }

    @Test
    fun straightPage_isLeftAsItIs() {
        val flat = flatPage(seed = 3, spacing = 28)
        val est = PageDewarper.estimate(flat, w, h)
        assertNotNull(est)
        assertTrue("max shift ${est!!.field.maxShift}", est.field.maxShift < PageDewarper.FLAT_SHIFT)
        assertTrue(est.lineSpacing in 26..30)
    }

    @Test
    fun pagesWithoutTextLines_areRefused() {
        assertNull(PageDewarper.estimate(IntArray(w * h) { 230 }, w, h))
        val rnd = Random(1)
        assertNull(PageDewarper.estimate(IntArray(w * h) { rnd.nextInt(60, 240) }, w, h))
        // A photo-like smooth gradient with a dark blob
        val blob = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val d = (x - 450) * (x - 450) + (y - 600) * (y - 600)
            if (d < 200 * 200) 60 else 120 + x / 10
        }
        assertNull(PageDewarper.estimate(blob, w, h))
    }
}
