package com.frscan.app

import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.PageSegmenter
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.hypot
import kotlin.random.Random

/** Zoom-in second look for sheets that cover only a small part of the photo. */
class ZoomInTest {

    private val n = PageSegmenter.OUTPUT

    @Before
    fun loadNet() {
        AutoDocumentDetector.useSegmenter { File("src/main/assets/pagenet.bin").inputStream().use { PageSegmenter.load(it) } }
    }

    @After
    fun reset() {
        AutoDocumentDetector.useSegmenter(null)
        AutoDocumentDetector.zoomMaxShare = 0.16f
    }

    @Test
    fun largestBlob_keepsTheBiggestAreaAndItsBox() {
        val mask = FloatArray(n * n) { 0.1f }
        for (y in 10..19) for (x in 30..49) mask[y * n + x] = 0.9f // 200 cells
        for (y in 60..70) for (x in 5..9) mask[y * n + x] = 0.8f // 55 cells
        // Touching only at a corner is not connected
        mask[20 * n + 50] = 0.9f
        assertArrayEquals(intArrayOf(200, 30, 10, 49, 19), AutoDocumentDetector.largestBlob(mask, n))
        assertNull(AutoDocumentDetector.largestBlob(FloatArray(n * n) { 0.4f }, n))
    }

    /**
     * Photo [w] x [h] of a textured dark desk with a white printed sheet whose corners are [c]
     * (normalised, clockwise from top-left).
     */
    private fun desk(w: Int, h: Int, c: List<Pair<Float, Float>>?, seed: Int): IntArray {
        val rnd = Random(seed)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val grain = ((x * 0.07 + y * 0.013 + rnd.nextDouble() * 0.6) % 1.0 * 30).toInt()
            val r = 96 + grain
            val g = 64 + grain * 2 / 3
            val b = 40 + grain / 2
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        if (c == null) return px
        for (y in 0 until h) for (x in 0 until w) {
            val fx = (x + 0.5f) / w
            val fy = (y + 0.5f) / h
            var inside = false
            var j = 3
            for (k in 0 until 4) {
                val (xi, yi) = c[k]
                val (xj, yj) = c[j]
                if ((yi > fy) != (yj > fy) && fx < (xj - xi) * (fy - yi) / (yj - yi) + xi) inside = !inside
                j = k
            }
            if (!inside) continue
            // Text lines across the sheet
            val u = (fx - c[0].first) / (c[1].first - c[0].first)
            val v = (fy - c[0].second) / (c[3].second - c[0].second)
            val ink = u in 0.12f..0.88f && v in 0.1f..0.9f && ((v * 40).toInt() % 2 == 0) && ((u * 37).toInt() % 6 != 5)
            val l = if (ink) 40 else 236 + rnd.nextInt(10)
            px[y * w + x] = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
        }
        return px
    }

    private fun worstCorner(q: NormalizedQuad, c: List<Pair<Float, Float>>, w: Int, h: Int): Float {
        val got = listOf(q.topLeftX to q.topLeftY, q.topRightX to q.topRightY, q.bottomRightX to q.bottomRightY, q.bottomLeftX to q.bottomLeftY)
        return got.indices.maxOf { hypot((got[it].first - c[it].first) * w, (got[it].second - c[it].second) * h) } / hypot(w.toFloat(), h.toFloat())
    }

    @Test
    fun findsASheetTooSmallForTheFirstLook() {
        val w = 1200
        val h = 900
        val sheet = listOf(0.40f to 0.38f, 0.62f to 0.38f, 0.62f to 0.68f, 0.40f to 0.68f) // 6.6 % of the frame
        val px = desk(w, h, sheet, 3)
        AutoDocumentDetector.zoomMaxShare = 0f
        val first = AutoDocumentDetector.detect(px, w, h)
        assertTrue("first look alone should miss it: $first", first == null || worstCorner(first, sheet, w, h) > 0.1f)
        AutoDocumentDetector.zoomMaxShare = 0.16f
        val q = AutoDocumentDetector.detect(px, w, h)
        assertNotNull(q)
        assertTrue("worst corner ${worstCorner(q!!, sheet, w, h)}", worstCorner(q, sheet, w, h) < 0.02f)
    }

    @Test
    fun largeSheetsSkipTheSecondLook() {
        val w = 1200
        val h = 900
        val sheet = listOf(0.15f to 0.12f, 0.85f to 0.12f, 0.85f to 0.9f, 0.15f to 0.9f)
        val px = desk(w, h, sheet, 4)
        val with = AutoDocumentDetector.detect(px, w, h)
        AutoDocumentDetector.zoomMaxShare = 0f
        val without = AutoDocumentDetector.detect(px, w, h)
        assertNotNull(with)
        assertEquals(without, with)
    }

    @Test
    fun aDeskWithoutPaperStaysUncropped() {
        assertNull(AutoDocumentDetector.detect(desk(1200, 900, null, 5), 1200, 900))
    }
}
