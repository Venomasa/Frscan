package com.frscan.app

import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.OcrOrientationRule
import com.frscan.app.engine.TextAxis
import com.frscan.app.engine.TextOrientationDetector
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/**
 * Edge detection on cluttered photos (paper filling most of the frame, inner table frames,
 * textured backgrounds) and sideways-text detection for the orientation auto-fix.
 */
class DetectionOrientationTest {

    // ---------- synthetic photo scenes ----------

    private fun pointInQuad(px: Double, py: Double, q: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = q.size - 1
        for (i in q.indices) {
            val (xi, yi) = q[i]
            val (xj, yj) = q[j]
            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Warm, textured carpet-like background with a light grey paper and an inner table frame. */
    private fun scene(w: Int, h: Int, paper: List<Pair<Double, Double>>?, seed: Int = 3): IntArray {
        val rnd = Random(seed)
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val blotch = ((x / 37 + y / 23) % 3) * 12
                val n = rnd.nextInt(-22, 23)
                val inPaper = paper == null || pointInQuad(x + 0.5, y + 0.5, paper)
                val (r, g, b) = if (inPaper) {
                    val v = 200 + rnd.nextInt(-6, 7)
                    Triple(v, v, v - 4)
                } else {
                    Triple(150 + blotch + n, 118 + blotch + n, 92 + blotch / 2 + n)
                }
                px[y * w + x] = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            }
        }
        return px
    }

    /** Draws dark table rules inside [box] (x0, y0, x1, y1) like a printed form. */
    private fun drawTable(px: IntArray, w: Int, box: IntArray) {
        val (x0, y0, x1, y1) = box.toList()
        fun dot(x: Int, y: Int) {
            px[y * w + x] = 0xFF303030.toInt()
        }
        for (t in 0 until 3) {
            for (x in x0..x1) {
                dot(x, y0 + t)
                dot(x, y1 - t)
            }
            for (y in y0..y1) {
                dot(x0 + t, y)
                dot(x1 - t, y)
            }
        }
        var y = y0 + 40
        while (y < y1) {
            for (x in x0..x1) dot(x, y)
            y += 40
        }
        var x = x0 + 70
        while (x < x1) {
            for (yy in y0..y1) dot(x, yy)
            x += 70
        }
    }

    private fun assertCorners(q: NormalizedQuad, expected: List<Pair<Double, Double>>, w: Int, h: Int, tol: Float) {
        val got = listOf(
            q.topLeftX to q.topLeftY, q.topRightX to q.topRightY,
            q.bottomRightX to q.bottomRightY, q.bottomLeftX to q.bottomLeftY
        )
        for (i in 0 until 4) {
            assertEquals("corner $i x", (expected[i].first / w).toFloat(), got[i].first, tol)
            assertEquals("corner $i y", (expected[i].second / h).toFloat(), got[i].second, tol)
        }
    }

    @Test
    fun detector_findsPaperEdgeNotInnerTableFrame() {
        val w = 1200
        val h = 900
        val paper = listOf(180.0 to 120.0, 1010.0 to 90.0, 1060.0 to 820.0, 150.0 to 850.0)
        val px = scene(w, h, paper)
        drawTable(px, w, intArrayOf(300, 260, 900, 720))
        val quad = AutoDocumentDetector.detect(px, w, h)
        assertNotNull("paper should be detected", quad)
        assertCorners(quad!!, paper, w, h, tol = 0.03f)
    }

    @Test
    fun detector_paperFillingMostOfTheFrame_cropsToVisibleBorder() {
        // Paper overflows the left, top and right edges; desk shows only along the bottom
        val w = 1200
        val h = 900
        val paper = listOf(-40.0 to -40.0, 1240.0 to -40.0, 1240.0 to 780.0, -40.0 to 800.0)
        val px = scene(w, h, paper)
        drawTable(px, w, intArrayOf(200, 150, 1000, 650))
        val quad = AutoDocumentDetector.detect(px, w, h)
        assertNotNull(quad)
        // Bottom edge follows the paper border, not the table frame at y = 650
        assertEquals(800f / h, quad!!.bottomLeftY, 0.03f)
        assertEquals(780f / h, quad.bottomRightY, 0.03f)
        assertTrue(quad.topLeftY < 0.03f && quad.topRightY < 0.03f)
    }

    @Test
    fun detector_alreadyCroppedPage_isLeftAlone() {
        val w = 900
        val h = 1200
        val px = scene(w, h, paper = null)
        drawTable(px, w, intArrayOf(120, 300, 780, 1050))
        assertNull(AutoDocumentDetector.detect(px, w, h))
    }

    @Test
    fun areaDownsample_averagesBlocks() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val src = intArrayOf(white, black, white, black, white, black, white, black)
        val out = AutoDocumentDetector.areaDownsample(src, 4, 2, 2, 1)
        assertEquals(2, out.size)
        assertEquals(127, (out[0] ushr 16) and 0xFF)
        assertEquals(127, out[1] and 0xFF)
    }

    // ---------- sideways text ----------

    private val pw = 600
    private val ph = 820

    private fun syntheticPage(seed: Int = 5): BooleanArray {
        val rnd = Random(seed)
        val ink = BooleanArray(pw * ph)
        fun set(x: Int, y: Int) {
            if (x in 0 until pw && y in 0 until ph) ink[y * pw + x] = true
        }
        for (l in 0 until 14) {
            val top = 54 + l * 52
            for (y in top until top + 10) for (x in 40 until pw - 40) if (rnd.nextFloat() < 0.75f) set(x, y)
            var x = 44
            while (x < pw - 44) {
                val hgt = 8 + rnd.nextInt(6)
                for (y in top - hgt until top) set(x, y)
                x += 9 + rnd.nextInt(8)
            }
        }
        // A table frame and rules must not decide the axis
        for (y in 20 until ph - 20) {
            set(20, y)
            set(pw - 20, y)
            set(300, y)
        }
        return ink
    }

    private fun transpose90(ink: BooleanArray, w: Int, h: Int): BooleanArray {
        // Turn clockwise: result is h wide, w tall
        val out = BooleanArray(w * h)
        for (y in 0 until w) for (x in 0 until h) out[y * h + x] = ink[(h - 1 - x) * w + y]
        return out
    }

    @Test
    fun textAxis_tellsHorizontalFromSidewaysText() {
        val page = syntheticPage()
        assertEquals(TextAxis.HORIZONTAL, TextOrientationDetector.textAxis(page, pw, ph))
        assertEquals(TextAxis.VERTICAL, TextOrientationDetector.textAxis(transpose90(page, pw, ph), ph, pw))
        assertEquals(TextAxis.UNKNOWN, TextOrientationDetector.textAxis(BooleanArray(pw * ph), pw, ph))
    }

    @Test
    fun axisFromStats_needsClearMargin() {
        fun stats(rc: Float, cc: Float, rl: Float, cl: Float) = TextOrientationDetector.AxisStats(rc, cc, rl, cl)
        // Values measured on real photos: four taken sideways, one upright form with a table
        assertEquals(TextAxis.VERTICAL, TextOrientationDetector.axisFromStats(stats(2.26f, 3.42f, 0.88f, 1.86f)))
        assertEquals(TextAxis.VERTICAL, TextOrientationDetector.axisFromStats(stats(2.41f, 6.85f, 0.81f, 1.42f)))
        assertEquals(TextAxis.HORIZONTAL, TextOrientationDetector.axisFromStats(stats(3.27f, 2.58f, 1.93f, 1.21f)))
        // Balanced or structureless ink stays undecided
        assertEquals(TextAxis.UNKNOWN, TextOrientationDetector.axisFromStats(stats(2.0f, 2.2f, 0.9f, 1.0f)))
        assertEquals(TextAxis.UNKNOWN, TextOrientationDetector.axisFromStats(stats(1.0f, 1.6f, 0.05f, 0.2f)))
    }

    @Test
    fun lineness_isHighForTextLinesAndLowForABroadBand() {
        val lines = IntArray(400) { if ((it / 10) % 4 == 0) 50 else 0 }
        val band = IntArray(400) { if (it in 0 until 60) 50 else 0 }
        assertTrue(TextOrientationDetector.lineness(lines, 24) > 1.0)
        assertTrue(TextOrientationDetector.lineness(band, 24) < 0.2)
    }

    @Test
    fun rotateLuminance90_turnsClockwiseAndFourTurnsRestore() {
        // 3 wide, 2 tall:  1 2 3 / 4 5 6  ->  2 wide, 3 tall: 4 1 / 5 2 / 6 3
        val src = intArrayOf(1, 2, 3, 4, 5, 6)
        val once = TextOrientationDetector.rotateLuminance90(src, 3, 2)
        assertArrayEquals(intArrayOf(4, 1, 5, 2, 6, 3), once)
        var cur = src
        var w = 3
        var h = 2
        repeat(4) {
            cur = TextOrientationDetector.rotateLuminance90(cur, w, h)
            val t = w
            w = h
            h = t
        }
        assertArrayEquals(src, cur)
    }

    @Test
    fun chooseSideways_prefersClearOcrThenLayout() {
        assertEquals(90, OcrOrientationRule.chooseSideways(78, 31, layoutScore = -0.3f))
        assertEquals(270, OcrOrientationRule.chooseSideways(22, 70, layoutScore = 0.3f))
        // OCR too close or too weak: fall back to the ascender layout score
        assertEquals(270, OcrOrientationRule.chooseSideways(50, 47, layoutScore = -0.2f))
        assertEquals(90, OcrOrientationRule.chooseSideways(null, null, layoutScore = 0.15f))
        assertEquals(0, OcrOrientationRule.chooseSideways(30, 33, layoutScore = 0.02f))
    }

    // ---------- real photos (local only) ----------

    /** Reads `<name>.rgb`: big-endian int width, int height, then packed RGB bytes. */
    private fun readRgb(file: File): Triple<IntArray, Int, Int> {
        DataInputStream(file.inputStream().buffered()).use { input ->
            val w = input.readInt()
            val h = input.readInt()
            val bytes = ByteArray(w * h * 3)
            input.readFully(bytes)
            val px = IntArray(w * h) { i ->
                (0xFF shl 24) or ((bytes[3 * i].toInt() and 0xFF) shl 16) or
                    ((bytes[3 * i + 1].toInt() and 0xFF) shl 8) or (bytes[3 * i + 2].toInt() and 0xFF)
            }
            return Triple(px, w, h)
        }
    }

    /**
     * Real gallery photos in `app/build/detect-samples/` as `<name>_h.rgb` (text across) or
     * `<name>_v.rgb` (photographed sideways). Each detected crop is written to `out/<name>.txt`.
     */
    @Test
    fun realPhotos_cropToPaperAndSpotSidewaysText() {
        val dir = File("build/detect-samples")
        val samples = dir.listFiles { f -> f.isFile && f.name.endsWith(".rgb") }?.sortedBy { it.name }.orEmpty()
        assumeTrue("No samples in ${dir.absolutePath}", samples.isNotEmpty())
        val outDir = File(dir, "out").apply { mkdirs() }
        val failures = ArrayList<String>()
        for (file in samples) {
            val (px, w, h) = readRgb(file)
            val quad = AutoDocumentDetector.detect(px, w, h)
            val report = File(outDir, file.nameWithoutExtension + ".txt")
            if (quad != null) {
                val area = 0.5f * abs(
                    (quad.topLeftX * quad.topRightY - quad.topRightX * quad.topLeftY) +
                        (quad.topRightX * quad.bottomRightY - quad.bottomRightX * quad.topRightY) +
                        (quad.bottomRightX * quad.bottomLeftY - quad.bottomLeftX * quad.bottomRightY) +
                        (quad.bottomLeftX * quad.topLeftY - quad.topLeftX * quad.bottomLeftY)
                )
                report.writeText(
                    listOf(
                        quad.topLeftX, quad.topLeftY, quad.topRightX, quad.topRightY,
                        quad.bottomRightX, quad.bottomRightY, quad.bottomLeftX, quad.bottomLeftY
                    ).joinToString(" ") + "\narea $area\n"
                )
                if (area <= 0.6f) failures += "${file.name}: crop shrank to an inner frame (area $area)"
            } else {
                report.writeText("none\n")
            }

            // Text axis at the orientation corrector's analysis size (1400 px long side)
            val s = 1400f / maxOf(w, h)
            val aw = (w * s).toInt()
            val ah = (h * s).toInt()
            val apx = AutoDocumentDetector.areaDownsample(px, w, h, aw, ah)
            val lum = IntArray(aw * ah) { i ->
                val c = apx[i]
                (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            }
            val ink = TextOrientationDetector.binarize(lum, aw, ah)
            val region = AutoDocumentDetector.detect(apx, aw, ah)?.let { q ->
                intArrayOf(
                    (minOf(q.topLeftX, q.bottomLeftX) * aw).toInt(), (minOf(q.topLeftY, q.topRightY) * ah).toInt(),
                    (maxOf(q.topRightX, q.bottomRightX) * aw).toInt(), (maxOf(q.bottomLeftY, q.bottomRightY) * ah).toInt()
                )
            }
            val axis = TextOrientationDetector.textAxis(ink, aw, ah, region)
            report.appendText("axis $axis ${TextOrientationDetector.axisStats(ink, aw, ah, region)}\n")
            for ((q, sc) in AutoDocumentDetector.scoredCandidates(px, w, h)) {
                report.appendText("cand score $sc : ${q.topLeftX} ${q.topLeftY} ${q.topRightX} ${q.topRightY} ${q.bottomRightX} ${q.bottomRightY} ${q.bottomLeftX} ${q.bottomLeftY}\n")
            }
            val expectVertical = file.nameWithoutExtension.endsWith("_v")
            if (expectVertical) {
                if (axis != TextAxis.VERTICAL) failures += "${file.name}: axis $axis, expected VERTICAL"
                val turned = TextOrientationDetector.analyzeLuminance(TextOrientationDetector.rotateLuminance90(lum, aw, ah), ah, aw)
                report.appendText("turned90 ${turned.orientation} score ${turned.score} agree ${turned.agreement} lines ${turned.lineCount}\n")
            } else {
                if (axis == TextAxis.VERTICAL) failures += "${file.name}: text across the page read as sideways"
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }
}
