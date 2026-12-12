package com.frscan.app

import com.frscan.app.engine.FoldFinder
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.PageEraser
import com.frscan.app.engine.PageText
import com.frscan.app.engine.PageTextCodec
import com.frscan.app.engine.PerspectiveCropEngine
import com.frscan.app.engine.TextLine
import com.frscan.app.engine.TextReadingChoice
import com.frscan.app.engine.TextWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Improvements found while testing 1.9.0 on the emulator. */
class V191ImprovementsTest {

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    /** White paper (240) covered in lines of dark print (30), like a page of text. */
    private fun printedPage(w: Int, h: Int): IntArray = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val inLine = (y / 4) % 3 == 0
        val inLetter = (x / 3) % 4 != 3
        if (inLine && inLetter) gray(30) else gray(240)
    }

    @Test
    fun eraser_fillsWithPaperNotWithNearbyPrint() {
        val w = 240
        val h = 180
        val px = printedPage(w, h)
        val mask = BooleanArray(w * h) { i ->
            val x = i % w
            val y = i / w
            x in 80 until 160 && y in 60 until 120
        }
        PageEraser.fill(px, w, h, mask)
        for (i in px.indices) {
            if (!mask[i]) continue
            val v = px[i] and 0xFF
            assertTrue("pixel $i is $v, should be paper", v >= 225)
        }
    }

    @Test
    fun eraser_paperSources_dropPrintKeepShadedPaper() {
        val w = 120
        val h = 90
        // Paper shaded from 230 to 170 left to right, with a dark word in the middle
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (y in 40 until 48 && x in 50 until 70) gray(25) else gray(230 - 60 * x / (w - 1))
        }
        val src = PageEraser.paperSources(px, w, h, BooleanArray(w * h))
        assertFalse(src[44 * w + 60])
        assertTrue(src[44 * w + 5])
        assertTrue(src[44 * w + 115])
    }

    @Test
    fun eraser_paperSources_keepEverythingOnAPlainDarkPicture() {
        val w = 60
        val h = 40
        // A dark photo has no paper; its own surface is what the fill must use
        val px = IntArray(w * h) { gray(20 + (it % 7)) }
        val mask = BooleanArray(w * h) { it % w in 20 until 30 }
        val src = PageEraser.paperSources(px, w, h, mask)
        for (i in px.indices) assertEquals(!mask[i], src[i])
    }

    private fun page(letters: Int, confidence: Int): PageText {
        val text = "a".repeat(letters)
        return PageText(listOf(TextLine(listOf(TextWord(text, 0.1f, 0.2f, 0.4f, 0.3f, confidence)))))
    }

    @Test
    fun reading_retriesOnlyPoorReadings() {
        assertTrue(TextReadingChoice.worthRetrying(PageText(emptyList())))
        assertTrue(TextReadingChoice.worthRetrying(page(10, 95)))
        assertTrue(TextReadingChoice.worthRetrying(page(200, 40)))
        assertFalse(TextReadingChoice.worthRetrying(page(200, 90)))
    }

    @Test
    fun reading_keepsTheTurnedReadingOnlyWhenClearlyBetter() {
        assertTrue(TextReadingChoice.preferTurned(page(30, 35), page(300, 90)))
        assertFalse(TextReadingChoice.preferTurned(page(200, 80), page(210, 82)))
        // A few confident letters are not a page of text
        assertFalse(TextReadingChoice.preferTurned(PageText(emptyList()), page(5, 95)))
    }

    @Test
    fun turnedText_mapsBackOntoTheStoredImage() {
        val turned = page(12, 90).copy(turned180 = true)
        val w = turned.inImageFrame().lines.single().words.single()
        assertEquals(0.6f, w.x0, 1e-5f)
        assertEquals(0.7f, w.y0, 1e-5f)
        assertEquals(0.9f, w.x1, 1e-5f)
        assertEquals(0.8f, w.y1, 1e-5f)
        assertFalse(turned.inImageFrame().turned180)
        val upright = page(12, 90)
        assertEquals(upright, upright.inImageFrame())
    }

    @Test
    fun turnedText_survivesTheCache() {
        val turned = page(12, 90).copy(turned180 = true)
        assertTrue(PageTextCodec.decode(PageTextCodec.encode(turned))!!.turned180)
        assertFalse(PageTextCodec.decode(PageTextCodec.encode(page(12, 90)))!!.turned180)
    }

    @Test
    fun crop_startsOnAClearSheetOtherwiseTheWholeImage() {
        val sheet = NormalizedQuad(0.2f, 0.1f, 0.8f, 0.12f, 0.82f, 0.9f, 0.18f, 0.88f)
        assertEquals(sheet, PerspectiveCropEngine.startingQuad(sheet))
        assertEquals(NormalizedQuad.FULL, PerspectiveCropEngine.startingQuad(null))
        // Almost the whole frame: the photo is already the page
        val nearlyFull = NormalizedQuad(0.02f, 0.02f, 0.98f, 0.02f, 0.98f, 0.98f, 0.02f, 0.98f)
        assertEquals(NormalizedQuad.FULL, PerspectiveCropEngine.startingQuad(nearlyFull))
        // A speck is no sheet
        val tiny = NormalizedQuad(0.4f, 0.4f, 0.5f, 0.4f, 0.5f, 0.5f, 0.4f, 0.5f)
        assertEquals(NormalizedQuad.FULL, PerspectiveCropEngine.startingQuad(tiny))
    }

    @Test
    fun crop_quadArea() {
        assertEquals(1f, PerspectiveCropEngine.quadArea(NormalizedQuad.FULL), 1e-5f)
        val half = NormalizedQuad(0f, 0f, 0.5f, 0f, 0.5f, 1f, 0f, 1f)
        assertEquals(0.5f, PerspectiveCropEngine.quadArea(half), 1e-5f)
    }

    @Test
    fun bookSplit_startsInTheMiddleOfATallPage() {
        val w = 400
        val h = 640
        // A single page with a wide gutter between two text columns at 68 %
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val line = (y / 6) % 2 == 0
            val text = line && (x in 20 until 250 || x in 300 until 380) && (x / 3) % 3 != 0
            if (text) gray(40) else gray(235)
        }
        val got = FoldFinder.suggestSplit(w, h) { y, out -> System.arraycopy(px, y * w, out, 0, w) }
        assertEquals(0.5f, got, 1e-6f)
    }
}
