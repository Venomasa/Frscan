package com.frscan.app

import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PageSegmenter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.random.Random

class V184PerformanceTest {

    // ---------- reduced decode for sheet detection ----------

    @Test
    fun detectionSampleSize_keepsLongSideAtLeast800() {
        assertEquals(4, ScanFileStorage.detectionSampleSize(4000, 3000)) // 12 MP -> 1000 px
        assertEquals(8, ScanFileStorage.detectionSampleSize(8160, 6120)) // 50 MP -> 1020 px
        assertEquals(2, ScanFileStorage.detectionSampleSize(2000, 1506))
        assertEquals(4, ScanFileStorage.detectionSampleSize(2700, 3600))
        assertEquals(1, ScanFileStorage.detectionSampleSize(1500, 1000)) // too small to gain anything
        assertEquals(8, ScanFileStorage.detectionSampleSize(16000, 12000)) // never beyond 1/8
        for (w in listOf(1600, 2400, 3264, 4032, 4624, 6000, 9248)) {
            val s = ScanFileStorage.detectionSampleSize(w, w * 3 / 4)
            assert(w / s >= ScanFileStorage.DETECT_MIN_SIDE) { "$w / $s" }
        }
    }

    @Test
    fun processedJpegQuality_onlyEnhancedPagesUseQ92() {
        assertEquals(92, ScanFileStorage.processedJpegQuality(PageFilterType.ENHANCED))
        assertEquals(95, ScanFileStorage.processedJpegQuality(PageFilterType.ORIGINAL))
        assertEquals(95, ScanFileStorage.processedJpegQuality(PageFilterType.GRAYSCALE))
        assertEquals(95, ScanFileStorage.processedJpegQuality(PageFilterType.BW_CRISP))
    }

    // ---------- exact separable area downsampling ----------

    /** The v1.8.3 box average, one box at a time. */
    private fun reference(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        for (dy in 0 until dh) {
            val y0 = dy * sh / dh
            val y1 = max(y0 + 1, (dy + 1) * sh / dh)
            for (dx in 0 until dw) {
                val x0 = dx * sw / dw
                val x1 = max(x0 + 1, (dx + 1) * sw / dw)
                var r = 0L
                var g = 0L
                var b = 0L
                for (y in y0 until y1) for (x in x0 until x1) {
                    val c = src[y * sw + x]
                    r += (c ushr 16) and 0xFF
                    g += (c ushr 8) and 0xFF
                    b += c and 0xFF
                }
                val n = ((y1 - y0) * (x1 - x0)).toLong()
                out[dy * dw + dx] = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            }
        }
        return out
    }

    @Test
    fun areaDownsample_matchesBoxByBoxAverageExactly() {
        val rnd = Random(184)
        val shapes = listOf(
            intArrayOf(1200, 900, 400, 300), intArrayOf(1201, 897, 224, 224), intArrayOf(640, 480, 40, 40),
            intArrayOf(37, 23, 37, 23), intArrayOf(20, 10, 50, 30), intArrayOf(999, 1003, 7, 400)
        )
        for ((sw, sh, dw, dh) in shapes.map { it.toList() }) {
            val src = IntArray(sw * sh) { (0xFF shl 24) or rnd.nextInt(0x1000000) }
            assertArrayEquals("${sw}x$sh -> ${dw}x$dh", reference(src, sw, sh, dw, dh), AutoDocumentDetector.areaDownsample(src, sw, sh, dw, dh))
        }
    }

    // ---------- reused network buffers ----------

    @Test
    fun segmenter_reusedBuffersNeverLeakBetweenPhotos() {
        val net = File("src/main/assets/pagenet.bin").inputStream().use { PageSegmenter.load(it) }
        val n = PageSegmenter.INPUT
        val rnd = Random(7)
        val photoA = IntArray(n * n) { (0xFF shl 24) or rnd.nextInt(0x1000000) }
        val photoB = IntArray(n * n) { i -> if ((i % n) in 40..180 && (i / n) in 30..200) -0x1 else -0xd0d0e }
        val first = net.segment(photoA, n, n)
        val other = net.segment(photoB, n, n)
        val again = net.segment(photoA, n, n)
        assertArrayEquals(first, again, 0f)
        assertEquals(first.size, other.size)
        // A fresh network gives the same answer as one whose buffers were used before
        val fresh = File("src/main/assets/pagenet.bin").inputStream().use { PageSegmenter.load(it) }
        assertArrayEquals(other, fresh.segment(photoB, n, n), 0f)
    }
}
