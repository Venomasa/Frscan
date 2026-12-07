package com.frscan.app

import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PdfJpegPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class MinimalPdfWriterTest {

    @Test
    fun writeMultiPagePdf_producesValidXrefAndDctDecodeStreams() {
        // Minimal valid-looking JPEG byte payloads for testing stream pass-through
        val fakeJpeg1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val fakeJpeg2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x03, 0x04, 0x05, 0xFF.toByte(), 0xD9.toByte())

        val pages = listOf(
            PdfJpegPage(jpegBytes = fakeJpeg1, pixelWidth = 1200, pixelHeight = 1600),
            PdfJpegPage(jpegBytes = fakeJpeg2, pixelWidth = 1600, pixelHeight = 1100)
        )

        val baos = ByteArrayOutputStream()
        val totalWritten = MinimalPdfWriter.writePdf(
            output = baos,
            pages = pages,
            pageSizing = MinimalPdfWriter.PageSizing.A4,
            title = "Test Doc"
        )

        val rawBytes = baos.toByteArray()
        assertEquals(rawBytes.size.toLong(), totalWritten)

        val pdfText = String(rawBytes, StandardCharsets.ISO_8859_1)
        assertTrue(pdfText.startsWith("%PDF-1.4\n"))
        assertTrue(pdfText.contains("/Type /Catalog /Pages 2 0 R"))
        assertTrue(pdfText.contains("/Type /Pages /Kids [3 0 R 6 0 R] /Count 2"))
        assertTrue(pdfText.contains("/Subtype /Image /Width 1200 /Height 1600"))
        assertTrue(pdfText.contains("/Subtype /Image /Width 1600 /Height 1100"))
        assertTrue(pdfText.contains("/Filter /DCTDecode"))
        assertTrue(pdfText.contains("/Producer (Frscan) /Title (Test Doc)"))
        assertTrue(pdfText.endsWith("%%EOF\n"))

        // Verify startxref points directly to "xref"
        val startXrefMarker = "startxref\n"
        val idx = pdfText.lastIndexOf(startXrefMarker)
        assertTrue(idx > 0)
        val after = pdfText.substring(idx + startXrefMarker.length)
        val xrefOffset = after.lineSequence().first().trim().toInt()
        val atOffset = String(rawBytes, xrefOffset, 4, StandardCharsets.US_ASCII)
        assertEquals("xref", atOffset)

        // Verify byte-exact offsets for every object in xref table
        val trailerIdx = pdfText.indexOf("trailer\n", xrefOffset)
        assertTrue(trailerIdx > xrefOffset)
        val xrefBlock = pdfText.substring(xrefOffset, trailerIdx)
        val lines = xrefBlock.lines().drop(3).filter { it.isNotBlank() }
        // 9 objects total (1..9): Catalog, Pages, Page1(3), Page2(3), Info
        assertEquals(9, lines.size)
        lines.forEachIndexed { i, entry ->
            val objId = i + 1
            val objOffset = entry.substring(0, 10).toInt()
            val expectedPrefix = "$objId 0 obj"
            val actualPrefix = String(rawBytes, objOffset, expectedPrefix.length, StandardCharsets.US_ASCII)
            assertEquals("Object $objId offset mismatch", expectedPrefix, actualPrefix)
        }
    }

    @Test
    fun writeAutoSizedPdf_matchesImageAspectRatio() {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x10, 0xFF.toByte(), 0xD9.toByte())
        val baos = ByteArrayOutputStream()
        MinimalPdfWriter.writePdf(
            output = baos,
            pages = listOf(PdfJpegPage(fakeJpeg, pixelWidth = 1000, pixelHeight = 2000)),
            pageSizing = MinimalPdfWriter.PageSizing.AUTO,
            title = "Tall Receipt"
        )
        val pdfText = String(baos.toByteArray(), StandardCharsets.ISO_8859_1)
        // Width = 595.28, Height = 595.28 * 2 = 1190.56
        assertTrue(pdfText.contains("/MediaBox [0 0 595.28 1190.56]"))
    }

    @Test
    fun writeStreamingPdf_preservesArabicTitleAsUtf16BeAndDetectsJpegColorSpaces() {
        // Minimal valid JPEG with SOF0 (1-component grayscale, 800x600)
        val grayJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(), 0x00, 0x0B, // SOF0, length 11
            0x08, // 8-bit precision
            0x02, 0x58, // height = 600
            0x03, 0x20, // width = 800
            0x01, // 1 component -> /DeviceGray
            0x01, 0x11, 0x00,
            0xFF.toByte(), 0xD9.toByte()
        )
        // Minimal valid JPEG with Adobe APP14 + SOF2 (4-component CMYK, 400x300)
        val cmykJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xEE.toByte(), 0x00, 0x07, // APP14 length 7 ("Adobe")
            'A'.code.toByte(), 'd'.code.toByte(), 'o'.code.toByte(), 'b'.code.toByte(), 'e'.code.toByte(),
            0xFF.toByte(), 0xC2.toByte(), 0x00, 0x0B, // SOF2 length 11
            0x08,
            0x01, 0x2C, // height = 300
            0x01, 0x90.toByte(), // width = 400
            0x04, // 4 components -> /DeviceCMYK + /Decode
            0x01, 0x11, 0x00,
            0xFF.toByte(), 0xD9.toByte()
        )

        val supplied = mutableListOf<Int>()
        val baos = ByteArrayOutputStream()
        MinimalPdfWriter.writePdfStreaming(
            output = baos,
            pageCount = 2,
            pageSizing = MinimalPdfWriter.PageSizing.A4,
            title = "فاتورة الكهرباء"
        ) { idx ->
            supplied += idx
            if (idx == 0) PdfJpegPage(grayJpeg, 1, 1) else PdfJpegPage(cmykJpeg, 1, 1)
        }

        assertEquals(listOf(0, 1), supplied)
        val pdfText = String(baos.toByteArray(), StandardCharsets.ISO_8859_1)
        // UTF-16BE hex with BOM for Arabic title
        assertTrue(pdfText.contains("/Title <FEFF"))
        // SOF0 grayscale detected with true SOF dimensions
        assertTrue(pdfText.contains("/Width 800 /Height 600 /ColorSpace /DeviceGray /BitsPerComponent 8"))
        // SOF2 CMYK + Adobe APP14 detected with /Decode array
        assertTrue(pdfText.contains("/Width 400 /Height 300 /ColorSpace /DeviceCMYK /Decode [1 0 1 0 1 0 1 0]"))
    }
}
