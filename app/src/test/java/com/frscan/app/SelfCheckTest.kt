package com.frscan.app

import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.PageSegmenter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** Crop/mask self-check and the segmenter's memory pool. */
class SelfCheckTest {

    private val n = PageSegmenter.OUTPUT

    /** Mask of a convex quad given as normalised (x, y) corners. */
    private fun maskOf(c: List<Pair<Float, Float>>): FloatArray = FloatArray(n * n) { i ->
        val px = (i % n + 0.5f) / n
        val py = (i / n + 0.5f) / n
        var inside = false
        var j = 3
        for (k in 0 until 4) {
            val (xi, yi) = c[k]
            val (xj, yj) = c[j]
            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) inside = !inside
            j = k
        }
        if (inside) 0.97f else 0.03f
    }

    private val tilted = listOf(0.22f to 0.12f, 0.84f to 0.20f, 0.76f to 0.90f, 0.12f to 0.80f)

    @Test
    fun maskOutline_findsTheCornersOfATiltedSheet() {
        val mask = maskOf(tilted)
        // A stray blob that is not the largest area must be ignored
        for (y in 2..6) for (x in 100..108) mask[y * n + x] = 0.9f
        val o = AutoDocumentDetector.maskOutline(mask, n)!!
        for ((tx, ty) in tilted) {
            val nearest = (0 until 4).minOf { hypot(o[2 * it] - tx, o[2 * it + 1] - ty) }
            assertTrue("corner ($tx, $ty) off by $nearest", nearest < 2.5f / n)
        }
    }

    @Test
    fun maskOutline_isNullWithoutEnoughSheet() {
        val mask = FloatArray(n * n) { 0.02f }
        for (y in 10..20) for (x in 10..20) mask[y * n + x] = 0.9f
        assertNull(AutoDocumentDetector.maskOutline(mask, n))
    }

    @Test
    fun maskAgreement_separatesTheRightQuadFromAWrongOne() {
        val mask = maskOf(tilted)
        val right = NormalizedQuad(0.22f, 0.12f, 0.84f, 0.20f, 0.76f, 0.90f, 0.12f, 0.80f)
        val inner = NormalizedQuad(0.40f, 0.35f, 0.62f, 0.38f, 0.60f, 0.62f, 0.38f, 0.60f)
        assertTrue(AutoDocumentDetector.maskAgreement(mask, right) > 0.97f)
        assertTrue(AutoDocumentDetector.maskAgreement(mask, inner) < 0.3f)
    }

    @Test
    fun maskAgreement_boundedScanEqualsTheFullScan() {
        val rnd = Random(5)
        repeat(60) {
            val mask = FloatArray(n * n) { rnd.nextFloat() }
            val c = List(4) { rnd.nextFloat() * 1.2f - 0.1f }
            val q = NormalizedQuad(
                c[0] * 0.5f, c[1] * 0.5f, 0.5f + c[2] * 0.5f, c[3] * 0.5f,
                0.5f + c[0] * 0.5f, 0.5f + c[1] * 0.5f, c[2] * 0.5f, 0.5f + c[3] * 0.5f
            )
            val xs = floatArrayOf(q.topLeftX, q.topRightX, q.bottomRightX, q.bottomLeftX)
            val ys = floatArrayOf(q.topLeftY, q.topRightY, q.bottomRightY, q.bottomLeftY)
            var inter = 0
            var union = 0
            for (i in 0 until n * n) {
                val px = (i % n + 0.5f) / n
                val py = (i / n + 0.5f) / n
                var inside = false
                var j = 3
                for (k in 0 until 4) {
                    if ((ys[k] > py) != (ys[j] > py) && px < (xs[j] - xs[k]) * (py - ys[k]) / (ys[j] - ys[k]) + xs[k]) inside = !inside
                    j = k
                }
                val m = mask[i] > 0.5f
                if (m && inside) inter++
                if (m || inside) union++
            }
            assertEquals(inter.toFloat() / union, AutoDocumentDetector.maskAgreement(mask, q), 0f)
        }
    }

    @Test
    fun segmenter_poolStaysSmallAndResultsMatchAFreshNetwork() {
        val load = { File("src/main/assets/pagenet.bin").inputStream().use { PageSegmenter.load(it) } }
        val net = load()
        val m = PageSegmenter.INPUT
        val rnd = Random(11)
        val photos = List(4) { k -> IntArray(m * m) { i -> if (k % 2 == 0) (0xFF shl 24) or rnd.nextInt(0x1000000) else if ((i % m) in 30 + k..190 && (i / m) in 20..200) -0x1 else -0xd0d0e } }
        val used = photos.map { net.segment(it, m, m) }
        val fresh = load()
        for ((k, p) in photos.withIndex()) assertArrayEquals(fresh.segment(p, m, m), used[k], 0f)
        // Best-fit reuse keeps about the peak live set, not one array per distinct size (12.7 MB)
        val mb = net.pooledFloats() * 4 / 1e6
        assertTrue("pool $mb MB", mb in 1.0..7.0)
        assertTrue(abs(used[0].size - PageSegmenter.OUTPUT * PageSegmenter.OUTPUT) == 0)
    }
}
