package com.frscan.app

import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.OcrOrientationRule
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PerspectiveCropEngine
import com.frscan.app.engine.RelativeTime
import com.frscan.app.engine.TextOrientation
import com.frscan.app.engine.TextOrientationDetector
import com.frscan.app.engine.UpdateCheckOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixes found while testing 1.9.0 on the emulator. */
class V191FixesTest {

    @Test
    fun manualCrop_startsOnTheWholeImage() {
        val full = NormalizedQuad.FULL
        assertEquals(0f, full.topLeftX)
        assertEquals(0f, full.topLeftY)
        assertEquals(1f, full.bottomRightX)
        assertEquals(1f, full.bottomRightY)
        assertEquals(full, full.clamped())
        assertTrue(PerspectiveCropEngine.isValidClockwiseConvexQuad(full))
    }

    private fun checkerboardLuminance(width: Int, height: Int, cell: Int): IntArray =
        IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            if ((x / cell + y / cell) % 2 == 0) 25 else 235
        }

    @Test
    fun checkerboard_isNotTreatedAsText() {
        val w = 640
        val h = 480
        val analysis = TextOrientationDetector.analyzeLuminance(checkerboardLuminance(w, h, 40), w, h)
        assertEquals(TextOrientation.NO_TEXT, analysis.orientation)
        val layout = TextOrientationDetector.pageLayout(checkerboardLuminance(w, h, 40), w, h, null)
        assertEquals(TextOrientation.NO_TEXT, layout.analysis.orientation)
    }

    @Test
    fun solidInkMask_isNotTreatedAsText() {
        val w = 300
        val h = 400
        val ink = BooleanArray(w * h) { i -> (i / w) % 20 < 12 } // 60% ink in thick bands
        assertEquals(TextOrientation.NO_TEXT, TextOrientationDetector.analyze(ink, w, h).orientation)
    }

    @Test
    fun ocrRule_needsRealLettersBeforeTurning() {
        val min = OcrOrientationRule.MIN_LETTERS
        assertTrue(OcrOrientationRule.shouldRotate180(30, 80, lettersRotated = min))
        assertFalse(OcrOrientationRule.shouldRotate180(30, 80, lettersRotated = min - 1))
        assertFalse(OcrOrientationRule.shouldRotate180(30, 80, lettersRotated = 0))
        assertEquals(90, OcrOrientationRule.chooseSideways(80, 30, letters90 = min, letters270 = 0))
        assertEquals(0, OcrOrientationRule.chooseSideways(80, 30, letters90 = 2, letters270 = 40))
        assertEquals(270, OcrOrientationRule.chooseSideways(30, 80, letters90 = 0, letters270 = min))
    }

    @Test
    fun updateFailure_tellsOfflineFromGithubErrors() {
        assertFalse(UpdateCheckOutcome.Failed().reachedServer)
        assertTrue(UpdateCheckOutcome.Failed(httpCode = 403).reachedServer)
        assertTrue(UpdateCheckOutcome.Failed(httpCode = 503).reachedServer)
    }

    @Test
    fun formattedSizes_areIsolatedLeftToRight() {
        val mb = PdfExportEngine.formatBytes(7_916_000L)
        assertTrue(mb.startsWith("⁦"))
        assertTrue(mb.endsWith("⁩"))
        assertEquals("7.55 MB", mb.trim('⁦', '⁩'))
        assertEquals("280 KB", PdfExportEngine.formatBytes(286_659L).trim('⁦', '⁩'))
        assertEquals("512 B", PdfExportEngine.formatBytes(512L).trim('⁦', '⁩'))
    }

    @Test
    fun relativeTime_saysJustNowForTheFirstMinute() {
        val now = 1_000_000_000L
        assertTrue(RelativeTime.isJustNow(now, now))
        assertTrue(RelativeTime.isJustNow(now - 59_999L, now))
        assertFalse(RelativeTime.isJustNow(now - 60_000L, now))
        assertTrue(RelativeTime.isJustNow(now + 5_000L, now)) // clock moved back
    }
}
