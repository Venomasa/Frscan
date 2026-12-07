package com.frscan.app

import com.frscan.app.engine.BookSplitEngine
import com.frscan.app.engine.CompressionPreset
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PdfImportEngine
import com.frscan.app.engine.RedactStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewEnginesTest {

    @Test
    fun normalizedRect_clampsSwapsAndValidatesArea() {
        val reversed = NormalizedRect(
            left = 0.8f,
            top = 1.2f,
            right = -0.1f,
            bottom = 0.3f,
            style = RedactStyle.PIXELATE
        ).normalized()

        assertEquals(0.0f, reversed.left, 0.0001f)
        assertEquals(0.8f, reversed.right, 0.0001f)
        assertEquals(0.3f, reversed.top, 0.0001f)
        assertEquals(1.0f, reversed.bottom, 0.0001f)
        assertEquals(RedactStyle.PIXELATE, reversed.style)
        assertTrue(reversed.isUsable())

        val tinyTap = NormalizedRect(0.5f, 0.5f, 0.505f, 0.505f)
        assertFalse(tinyTap.isUsable())

        // Tight single-line text redaction (wide, thin) must remain usable
        val tightLine = NormalizedRect(0.10f, 0.40f, 0.35f, 0.408f)
        assertTrue(tightLine.isUsable())

        // NaN inputs must normalize safely without throwing
        val nanRect = NormalizedRect(Float.NaN, Float.NaN, 0.2f, 0.2f).normalized()
        assertEquals(0.0f, nanRect.left, 0.0001f)
        assertEquals(0.2f, nanRect.right, 0.0001f)
    }

    @Test
    fun bookSplitEngine_ordersRtlAndLtrCorrectlyAndClampsRatio() {
        val (rtlFirst, rtlSecond) = BookSplitEngine.computeSplitRects(
            width = 2000,
            height = 1400,
            splitRatio = 0.5f,
            rtlOrder = true
        )
        // RTL: right page is first (1000..2000), left page is second (0..1000)
        assertEquals(1000, rtlFirst.left)
        assertEquals(2000, rtlFirst.right)
        assertEquals(0, rtlSecond.left)
        assertEquals(1000, rtlSecond.right)
        assertEquals(2000, rtlFirst.width + rtlSecond.width)

        val (ltrFirst, ltrSecond) = BookSplitEngine.computeSplitRects(
            width = 2000,
            height = 1400,
            splitRatio = 0.05f, // Clamped to 0.2f -> 400px
            rtlOrder = false
        )
        assertEquals(0, ltrFirst.left)
        assertEquals(400, ltrFirst.right)
        assertEquals(400, ltrSecond.left)
        assertEquals(2000, ltrSecond.right)
    }

    @Test
    fun pdfImportEngine_rendersA4At300DpiWithinPixelBudget() {
        val (w, h) = PdfImportEngine.computeRenderDimensions(595, 842)
        assertTrue("Expected >= 2400px width, got $w", w >= 2400)
        assertTrue("Expected >= 3400px height, got $h", h >= 3400)
        assertTrue(w.toLong() * h.toLong() <= PdfImportEngine.MAX_RENDER_PIXELS)

        val (sqW, sqH) = PdfImportEngine.computeRenderDimensions(2000, 2000)
        assertTrue(sqW.toLong() * sqH.toLong() <= PdfImportEngine.MAX_RENDER_PIXELS)
        assertTrue(sqW >= 100 && sqH >= 100)
    }

    @Test
    fun pdfExportEngine_passThroughOriginalAndJpegHeaderDetection() {
        assertTrue(
            PdfExportEngine.shouldPassThroughOriginal(
                ExportOptions(preset = CompressionPreset.ORIGINAL, watermarkEnabled = false)
            )
        )
        assertTrue(
            PdfExportEngine.shouldPassThroughOriginal(
                ExportOptions(
                    preset = CompressionPreset.ORIGINAL,
                    watermarkEnabled = true,
                    watermarkText = "   "
                )
            )
        )
        assertFalse(
            PdfExportEngine.shouldPassThroughOriginal(
                ExportOptions(
                    preset = CompressionPreset.ORIGINAL,
                    watermarkEnabled = true,
                    watermarkText = "CONFIDENTIAL"
                )
            )
        )
        assertFalse(
            PdfExportEngine.shouldPassThroughOriginal(
                ExportOptions(preset = CompressionPreset.BALANCED)
            )
        )
        assertFalse(
            PdfExportEngine.shouldPassThroughOriginal(
                ExportOptions(preset = CompressionPreset.UNDER_1MB)
            )
        )

        val validJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        assertTrue(PdfExportEngine.isJpegHeader(validJpeg))
        assertFalse(PdfExportEngine.isJpegHeader(pngHeader))
        assertFalse(PdfExportEngine.isJpegHeader(byteArrayOf(0xFF.toByte(), 0xD8.toByte())))
    }
}
