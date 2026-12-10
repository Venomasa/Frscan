package com.frscan.app

import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.OcrOrientationRule
import com.frscan.app.engine.PageSegmenter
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
    fun chooseSideways_needsClearOcr() {
        assertEquals(90, OcrOrientationRule.chooseSideways(78, 31))
        assertEquals(270, OcrOrientationRule.chooseSideways(22, 70))
        // Too close, too weak or no OCR: leave the page as captured
        assertEquals(0, OcrOrientationRule.chooseSideways(50, 47))
        assertEquals(0, OcrOrientationRule.chooseSideways(30, 36))
        assertEquals(0, OcrOrientationRule.chooseSideways(null, null))
    }

    @Test
    fun tiltDegrees_followsSheetRotation() {
        // A square turned 10 degrees clockwise about its centre (screen space, +y down)
        val a = Math.toRadians(10.0)
        fun corner(x: Double, y: Double) = (0.5 + x * Math.cos(a) - y * Math.sin(a)).toFloat() to
            (0.5 + x * Math.sin(a) + y * Math.cos(a)).toFloat()
        val tl = corner(-0.3, -0.3)
        val tr = corner(0.3, -0.3)
        val br = corner(0.3, 0.3)
        val bl = corner(-0.3, 0.3)
        val quad = NormalizedQuad(tl.first, tl.second, tr.first, tr.second, br.first, br.second, bl.first, bl.second)
        assertEquals(10f, AutoDocumentDetector.tiltDegrees(quad, 1000, 1000), 0.5f)
        val level = NormalizedQuad(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        assertEquals(0f, AutoDocumentDetector.tiltDegrees(level, 800, 1200), 0.01f)
    }

    @Test
    fun cropLuminance_copiesTheRegion() {
        val lum = IntArray(5 * 4) { it }
        val crop = TextOrientationDetector.cropLuminance(lum, 5, 4, intArrayOf(1, 1, 4, 3))
        assertArrayEquals(intArrayOf(6, 7, 8, 11, 12, 13), crop)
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
     * Hand-marked sheet corners (normalized, clockwise from top-left) of the local sample photos.
     * Corners may lie outside the photo; they are clamped into it the same way the app clamps a
     * crop. Stacks of overlapping sheets list the front sheet: any crop that covers it without
     * taking in much more passes.
     */
    private val sheetCorners = mapOf(
        "g00_h0" to listOf(0.032 to 0.020, 0.934 to 0.012, 1.0 to 0.975, 0.052 to 0.990),
        "g01_v90" to listOf(0.007 to 0.066, 1.0 to 0.0, 0.980 to 0.975, 0.030 to 0.971),
        "g02_v90" to listOf(0.0 to 0.046, 1.0 to 0.012, 0.993 to 0.978, 0.010 to 1.0),
        "g03_v90" to listOf(0.010 to 0.019, 1.0 to 0.0, 0.948 to 1.0, 0.0 to 0.931),
        "g04_v90" to listOf(0.020 to 0.056, 0.965 to 0.032, 0.918 to 1.0, 0.0 to 0.971),
        "s01_h0" to listOf(0.165 to 0.137, 0.865 to 0.160, 0.835 to 0.905, 0.150 to 0.890),
        "s02_h0" to listOf(0.096 to 0.211, 0.875 to 0.235, 0.890 to 1.0, 0.097 to 1.0),
        "s03_x" to listOf(0.440 to 0.265, 0.960 to 0.680, 0.470 to 1.190, -0.020 to 0.470),
        "s04_x" to listOf(0.605 to 0.202, 0.965 to 0.450, 0.473 to 1.191, -0.092 to 0.569),
        "s05_h0" to listOf(0.270 to 0.230, 0.765 to 0.235, 0.735 to 0.760, 0.250 to 0.755),
        "s07_v270" to listOf(0.0 to 0.065, 0.955 to 0.055, 0.970 to 0.955, 0.0 to 0.965),
        "s08_v270" to listOf(0.0 to 0.200, 0.995 to 0.190, 0.990 to 0.750, 0.0 to 0.745),
        "s10_h180" to listOf(0.085 to 0.115, 0.850 to 0.130, 0.830 to 0.950, 0.100 to 0.960),
        "s11_v270" to listOf(0.0 to 0.183, 0.713 to 0.148, 0.775 to 0.850, 0.0 to 0.893)
    )
    private val knownSidewaysMisses = setOf("s09_v")
    private val stackFrontSheet = mapOf(
        "s09_v" to listOf(0.235 to 0.085, 0.860 to 0.105, 0.800 to 0.830, 0.240 to 0.740)
    )

    /** Null when the crop matches the marked sheet; otherwise what is wrong (also reported). */
    private fun checkCrop(name: String, quad: NormalizedQuad?, report: File): String? {
        val expected = sheetCorners[name] ?: stackFrontSheet[name] ?: return null
        if (quad == null) return "no sheet found"
        val want = expected.map { (x, y) -> x.coerceIn(0.0, 1.0) to y.coerceIn(0.0, 1.0) }
        val got = listOf(
            quad.topLeftX to quad.topLeftY, quad.topRightX to quad.topRightY,
            quad.bottomRightX to quad.bottomRightY, quad.bottomLeftX to quad.bottomLeftY
        ).map { (x, y) -> x.toDouble() to y.toDouble() }
        var both = 0
        var inWant = 0
        var inGot = 0
        val n = 300
        for (j in 0 until n) {
            for (i in 0 until n) {
                val x = (i + 0.5) / n
                val y = (j + 0.5) / n
                val a = pointInQuad(x, y, want)
                val b = pointInQuad(x, y, got)
                if (a) inWant++
                if (b) inGot++
                if (a && b) both++
            }
        }
        val union = inWant + inGot - both
        val iou = both.toDouble() / union
        report.appendText("iou $iou cover ${both.toDouble() / inWant} size ${inGot.toDouble() / inWant}\n")
        return if (name in stackFrontSheet) {
            if (both < 0.9 * inWant || inGot > 1.6 * inWant) "crop misses the front sheet (iou $iou)" else null
        } else {
            if (iou < 0.88) "crop does not follow the sheet (iou $iou)" else null
        }
    }

    /**
     * Real photos kept only on the maintainer's machine in `app/samples-local/` (git-excluded,
     * they contain private documents) as `<name>_h<rot>.rgb` (text across), `<name>_v<rot>.rgb`
     * (photographed sideways) or `<name>_x.rgb` (steeply tilted). Results go to `out/<name>.txt`.
     */
    @Test
    fun realPhotos_cropToPaperAndSpotSidewaysText() {
        val dir = File("samples-local")
        val samples = dir.listFiles { f -> f.isFile && f.name.endsWith(".rgb") }?.sortedBy { it.name }.orEmpty()
        assumeTrue("No samples in ${dir.absolutePath}", samples.isNotEmpty())
        val outDir = File(dir, "out").apply { mkdirs() }
        val failures = ArrayList<String>()
        // Production path: the learned sheet mask from the bundled weights
        AutoDocumentDetector.useSegmenter { File("src/main/assets/pagenet.bin").inputStream().use { PageSegmenter.load(it) } }
        try {
            checkRealPhotos(samples, outDir, failures)
        } finally {
            AutoDocumentDetector.useSegmenter(null)
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private fun checkRealPhotos(samples: List<File>, outDir: File, failures: MutableList<String>) {
        for (file in samples) {
            val (px, w, h) = readRgb(file)
            val started = System.nanoTime()
            val quad = AutoDocumentDetector.detect(px, w, h)
            val millis = (System.nanoTime() - started) / 1_000_000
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
            } else {
                report.writeText("none\n")
            }
            report.appendText("detect ms $millis\n")
            checkCrop(file.nameWithoutExtension, quad, report)?.let { failures += "${file.name}: $it" }

            // Text axis at the orientation corrector's analysis size (1400 px long side)
            val s = 1400f / maxOf(w, h)
            val aw = (w * s).toInt()
            val ah = (h * s).toInt()
            val apx = AutoDocumentDetector.areaDownsample(px, w, h, aw, ah)
            val lum = IntArray(aw * ah) { i ->
                val c = apx[i]
                (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            }
            val sheet = AutoDocumentDetector.detect(apx, aw, ah)
            val layout = TextOrientationDetector.pageLayout(lum, aw, ah, sheet)
            val axis = layout.axis
            val a = layout.analysis
            report.appendText(
                "axis $axis tilt ${sheet?.let { AutoDocumentDetector.tiltDegrees(it, aw, ah) }} " +
                    "${a.orientation} score ${a.score} agree ${a.agreement} lines ${a.lineCount}\n"
            )
            for (c in AutoDocumentDetector.rankedCandidates(px, w, h)) {
                val q = c.quad
                report.appendText("cand score ${c.score} support ${c.support} : ${q.topLeftX} ${q.topLeftY} ${q.topRightX} ${q.topRightY} ${q.bottomRightX} ${q.bottomRightY} ${q.bottomLeftX} ${q.bottomLeftY}\n")
            }
            // Label: <name>_<h|v|x><rotation?>; h = text across, v = sideways, x = steeply tilted (no axis check)
            val label = Regex("_([hvx])(\\d*)$").find(file.nameWithoutExtension)
            val kind = label?.groupValues?.get(1) ?: "x"
            report.appendText("label ${label?.value}\n")
            when (kind) {
                "v" -> if (axis != TextAxis.VERTICAL) {
                    // Known limit: handwriting on a stack of sheets stays UNKNOWN (the page is left as captured)
                    if (file.nameWithoutExtension in knownSidewaysMisses) {
                        report.appendText("known miss: axis $axis\n")
                    } else {
                        failures += "${file.name}: axis $axis, expected VERTICAL"
                    }
                }
                "h" -> if (axis == TextAxis.VERTICAL) failures += "${file.name}: text across the page read as sideways"
            }
        }
    }
}
