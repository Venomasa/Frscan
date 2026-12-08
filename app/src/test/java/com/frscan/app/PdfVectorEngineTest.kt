package com.frscan.app

import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PdfJpegPage
import com.frscan.app.engine.pdf.ByteArrayPdfSource
import com.frscan.app.engine.pdf.PdfArray
import com.frscan.app.engine.pdf.PdfDict
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfName
import com.frscan.app.engine.pdf.PdfNull
import com.frscan.app.engine.pdf.PdfNumber
import com.frscan.app.engine.pdf.PdfPageCopier
import com.frscan.app.engine.pdf.PdfParser
import com.frscan.app.engine.pdf.PdfRef
import com.frscan.app.engine.pdf.PdfStream
import com.frscan.app.engine.pdf.PdfString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater

class PdfVectorEngineTest {

    // ------------------------------------------------------------------ fixtures

    private val content1 = "BT /F1 24 Tf 72 700 Td (Hello \\(vector\\)) Tj ET\n0 0 1 RG 2 w 72 600 m 500 600 l S"
    private val content2 = "q 1 0 0 RG 50 50 m 300 300 l S Q"

    /** Object bodies (without `N 0 obj`) for a 2-page document with inherited attributes. */
    private fun sourceObjects(): LinkedHashMap<Int, String> = linkedMapOf(
        1 to "<< /Type /Catalog /Pages 2 0 R >>",
        2 to "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 /MediaBox [0 0 600 800] /Rotate 90 " +
            "/Resources << /Font << /F1 7 0 R >> >> >>",
        3 to "<< /Type /Page /Parent 2 0 R /Contents 5 0 R /Annots [8 0 R] >>",
        4 to "<< /Type /Page /Parent 2 0 R /Contents 6 0 R /MediaBox [0 0 842 595] /Rotate 0 " +
            "/Resources << /Font << /F1 7 0 R >> >> >>",
        5 to "STREAM:$content1",
        6 to "STREAM:$content2",
        7 to "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        8 to "<< /Type /Annot /Subtype /Link /Rect [0 0 10 10] /P 3 0 R /Dest [4 0 R /Fit] >>",
        9 to "${content1.length}"
    )

    /** Classic xref table; stream 5 uses an indirect /Length (object 9). */
    private fun buildClassicPdf(breakStartXref: Boolean = false, junkPrefix: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(StandardCharsets.ISO_8859_1))
        w(junkPrefix)
        w("%PDF-1.4\n")
        val offsets = HashMap<Int, Int>()
        for ((num, body) in sourceObjects()) {
            offsets[num] = out.size() - junkPrefix.length
            if (body.startsWith("STREAM:")) {
                val data = body.removePrefix("STREAM:")
                val len = if (num == 5) "9 0 R" else data.length.toString()
                w("$num 0 obj\n<< /Length $len >>\nstream\n$data\nendstream\nendobj\n")
            } else {
                w("$num 0 obj\n$body\nendobj\n")
            }
        }
        val xref = out.size() - junkPrefix.length
        w("xref\n0 10\n0000000000 65535 f \n")
        for (n in 1..9) w(String.format("%010d 00000 n \n", offsets.getValue(n)))
        w("trailer\n<< /Size 10 /Root 1 0 R >>\nstartxref\n${if (breakStartXref) 999999 else xref}\n%%EOF\n")
        return out.toByteArray()
    }

    private fun deflate(data: ByteArray): ByteArray {
        val d = Deflater()
        d.setInput(data)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    /**
     * PDF 1.5 layout: non-stream objects live in a compressed object stream (10), the
     * cross-reference data is an xref stream (11) encoded with the PNG Up predictor.
     */
    private fun buildXrefStreamPdf(): ByteArray {
        val objs = sourceObjects()
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(StandardCharsets.ISO_8859_1))
        w("%PDF-1.5\n")
        val inFile = HashMap<Int, Int>()
        for (num in listOf(5, 6)) {
            val data = objs.getValue(num).removePrefix("STREAM:")
            inFile[num] = out.size()
            w("$num 0 obj\n<< /Length ${data.length} >>\nstream\n$data\nendstream\nendobj\n")
        }
        val packed = listOf(1, 2, 3, 4, 7, 8, 9)
        val bodies = StringBuilder()
        val header = StringBuilder()
        for (num in packed) {
            header.append("$num ${bodies.length} ")
            bodies.append(objs.getValue(num)).append('\n')
        }
        val headerStr = header.toString()
        val objStmData = deflate((headerStr + bodies).toByteArray(StandardCharsets.ISO_8859_1))
        inFile[10] = out.size()
        w("10 0 obj\n<< /Type /ObjStm /N ${packed.size} /First ${headerStr.length} /Filter /FlateDecode /Length ${objStmData.size} >>\nstream\n")
        out.write(objStmData)
        w("\nendstream\nendobj\n")

        // xref rows: [type(1) field2(4) field3(2)]
        val rows = ArrayList<ByteArray>()
        fun row(type: Int, f2: Long, f3: Int) = byteArrayOf(
            type.toByte(),
            (f2 ushr 24).toByte(), (f2 ushr 16).toByte(), (f2 ushr 8).toByte(), f2.toByte(),
            (f3 ushr 8).toByte(), f3.toByte()
        )
        val xrefOffset = out.size()
        for (n in 0..11) {
            rows += when {
                n == 0 -> row(0, 0, 65535)
                n == 11 -> row(1, xrefOffset.toLong(), 0)
                n in inFile -> row(1, inFile.getValue(n).toLong(), 0)
                else -> row(2, 10, packed.indexOf(n))
            }
        }
        // PNG Up predictor encoding
        val encoded = ByteArrayOutputStream()
        var prev = ByteArray(7)
        for (r in rows) {
            encoded.write(2)
            for (i in r.indices) encoded.write((r[i] - prev[i]) and 0xFF)
            prev = r
        }
        val xrefData = deflate(encoded.toByteArray())
        w("11 0 obj\n<< /Type /XRef /Size 12 /W [1 4 2] /Root 1 0 R /Filter /FlateDecode " +
            "/DecodeParms << /Columns 7 /Predictor 12 >> /Length ${xrefData.size} >>\nstream\n")
        out.write(xrefData)
        w("\nendstream\nendobj\nstartxref\n$xrefOffset\n%%EOF\n")
        return out.toByteArray()
    }

    private fun reader(bytes: ByteArray) = PdfDocumentReader(ByteArrayPdfSource(bytes))

    private fun streamText(reader: PdfDocumentReader, obj: Any?): String {
        val stream = reader.resolve(obj as? com.frscan.app.engine.pdf.PdfObj) as PdfStream
        return String(stream.readRaw(), StandardCharsets.ISO_8859_1)
    }

    // ------------------------------------------------------------------ parser

    @Test
    fun parser_handlesStringsNamesRefsAndNesting() {
        val text = "<< /A (a\\(b\\)c\\n\\101) /B <48 65 6C6C6F> /C [1 0 R 2 -3.5 /N#20x] " +
            "/D << /E true /F null >> /G (nested (parens) ok) >>"
        val dict = PdfParser(ByteArrayPdfSource(text.toByteArray())).parseObject() as PdfDict
        assertArrayEquals("a(b)c\nA".toByteArray(), (dict["A"] as PdfString).bytes)
        assertArrayEquals("Hello".toByteArray(), (dict["B"] as PdfString).bytes)
        val arr = dict["C"] as PdfArray
        assertEquals(PdfRef(1, 0), arr.items[0])
        assertEquals(PdfNumber("2"), arr.items[1])
        assertEquals(PdfNumber("-3.5"), arr.items[2])
        assertEquals(PdfName("N#20x"), arr.items[3])
        assertEquals(PdfNull, (dict["D"] as PdfDict)["F"])
        assertArrayEquals("nested (parens) ok".toByteArray(), (dict["G"] as PdfString).bytes)
    }

    @Test
    fun parser_recoversStreamLengthWhenDeclaredLengthIsWrong() {
        val text = "<< /Length 3 >>\nstream\nABCDEFGH\nendstream"
        val s = PdfParser(ByteArrayPdfSource(text.toByteArray())).parseObject() as PdfStream
        assertEquals("ABCDEFGH", String(s.readRaw()))
    }

    // ------------------------------------------------------------------ reader

    @Test
    fun reader_classicXref_resolvesInheritedAttributesAndIndirectLength() {
        val r = reader(buildClassicPdf())
        assertFalse(r.wasRepaired)
        assertFalse(r.isEncrypted)
        assertEquals(2, r.pages.size)
        val p1 = r.pages[0]
        assertEquals(90, p1.rotate)
        assertNotNull(p1.inheritedResources)
        assertEquals(content1, streamText(r, p1.dict["Contents"]))
        assertEquals(0, r.pages[1].rotate)
    }

    @Test
    fun reader_xrefStreamWithObjectStreams_readsCompressedObjects() {
        val r = reader(buildXrefStreamPdf())
        assertFalse(r.wasRepaired)
        assertEquals(2, r.pages.size)
        assertEquals(content2, streamText(r, r.pages[1].dict["Contents"]))
        val font = r.resolveDict(PdfRef(7, 0))!!
        assertEquals("Helvetica", font.name("BaseFont"))
    }

    @Test
    fun reader_repairsBrokenStartXrefAndShiftedOffsets() {
        val broken = reader(buildClassicPdf(breakStartXref = true))
        assertTrue(broken.wasRepaired)
        assertEquals(2, broken.pages.size)

        val shifted = reader(buildClassicPdf(junkPrefix = "garbage-before-header\n"))
        assertEquals(2, shifted.pages.size)
        assertEquals(content1, streamText(shifted, shifted.pages[0].dict["Contents"]))
    }

    // ------------------------------------------------------------------ copier + writer

    private fun fakeJpeg(): ByteArray {
        // SOI + SOF0 (8 bit, 40x30, 3 components) + EOI: enough for inspectJpeg
        return byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08, 0x00, 0x1E, 0x00, 0x28, 0x03,
            0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
            0xFF.toByte(), 0xD9.toByte()
        )
    }

    private fun exportMixed(source: ByteArray, extraRotation: Int = 0): ByteArray {
        val copier = PdfPageCopier(reader(source))
        val out = ByteArrayOutputStream()
        val written = MinimalPdfWriter.writeMixedPdfStreaming(
            output = out,
            pageCount = 3,
            pageSizing = MinimalPdfWriter.PageSizing.A4,
            title = "Mixed"
        ) { idx ->
            when (idx) {
                0 -> MinimalPdfWriter.PageContent.Vector(copier, 1, 0)
                1 -> MinimalPdfWriter.PageContent.Jpeg(PdfJpegPage(fakeJpeg(), 40, 30))
                else -> MinimalPdfWriter.PageContent.Vector(copier, 0, extraRotation)
            }
        }
        assertEquals(out.size().toLong(), written)
        return out.toByteArray()
    }

    @Test
    fun copier_preservesVectorContentAndPageGeometry() {
        for (source in listOf(buildClassicPdf(), buildXrefStreamPdf())) {
            val pdf = exportMixed(source, extraRotation = 90)
            val r = reader(pdf)
            assertFalse("output xref must be valid", r.wasRepaired)
            assertEquals(3, r.pages.size)

            // Page 1 = source page 2: own landscape MediaBox, untouched drawing operators
            val first = r.pages[0]
            assertEquals(content2, streamText(r, first.dict["Contents"]))
            val media = (first.dict["MediaBox"] as PdfArray).items.map { (it as PdfNumber).asInt }
            assertEquals(listOf(0, 0, 842, 595), media)

            // Page 2 = JPEG page
            assertTrue(String(pdf, StandardCharsets.ISO_8859_1).contains("/Filter /DCTDecode"))

            // Page 3 = source page 1: inherited MediaBox/Resources made explicit, rotation added
            val third = r.pages[2]
            assertEquals(content1, streamText(r, third.dict["Contents"]))
            assertEquals(180, third.rotate)
            val thirdMedia = (r.resolve(third.dict["MediaBox"]) as PdfArray).items.map { (it as PdfNumber).asInt }
            assertEquals(listOf(0, 0, 600, 800), thirdMedia)
            val res = r.resolveDict(third.dict["Resources"])!!
            val font = r.resolveDict(r.resolveDict(res["Font"])!!["F1"])!!
            assertEquals("Helvetica", font.name("BaseFont"))

            // The link annotation keeps /P pointing at its own page; the cross-page /Dest is dropped
            val annot = r.resolveDict((r.resolve(third.dict["Annots"]) as PdfArray).items[0])!!
            assertEquals(third.ref, annot["P"])
            assertEquals(PdfNull, (annot["Dest"] as PdfArray).items[0])
        }
    }

    @Test
    fun copier_writesSharedFontOncePerExport() {
        val pdf = String(exportMixed(buildClassicPdf()), StandardCharsets.ISO_8859_1)
        assertEquals(1, Regex("/BaseFont /Helvetica").findAll(pdf).count())
    }

    @Test
    fun copier_pageSizeAndEstimate() {
        val copier = PdfPageCopier(reader(buildClassicPdf()))
        // Source page 1 is 600x800 rotated 90 -> displayed 800x600
        assertEquals(800f to 600f, copier.pageSizePoints(0))
        assertEquals(842f to 595f, copier.pageSizePoints(1))
        val estimate = copier.estimatePageBytes(0)
        assertTrue(estimate >= content1.length)
        assertTrue(estimate < 10_000)
    }

    @Test
    fun rotationNormalization() {
        assertEquals(270, PdfPageCopier.normalizeRotation(-90))
        assertEquals(0, PdfPageCopier.normalizeRotation(360))
        assertEquals(90, PdfPageCopier.normalizeRotation(450))
    }
}
