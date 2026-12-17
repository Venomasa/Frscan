package com.frscan.app

import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PageText
import com.frscan.app.engine.PageTextCleaner
import com.frscan.app.engine.PageTextCodec
import com.frscan.app.engine.PdfJpegPage
import com.frscan.app.engine.PdfTextLayer
import com.frscan.app.engine.TextLine
import com.frscan.app.engine.TextWord
import com.frscan.app.engine.TitleSuggester
import com.frscan.app.engine.pdf.PdfEncryptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

class PageTextTest {

    private fun word(t: String, x0: Float, y0: Float, x1: Float, y1: Float, c: Int = 90) = TextWord(t, x0, y0, x1, y1, c)

    private val sample = PageText(
        listOf(
            TextLine(listOf(word("Invoice", 0.1f, 0.05f, 0.4f, 0.11f)), paragraphStart = true),
            TextLine(listOf(word("Total:", 0.1f, 0.30f, 0.25f, 0.33f), word("1,250", 0.27f, 0.30f, 0.38f, 0.33f))),
            TextLine(listOf(word("فاتورة", 0.6f, 0.40f, 0.9f, 0.44f), word("ضريبية", 0.3f, 0.40f, 0.58f, 0.44f)), paragraphStart = true)
        )
    )

    @Test
    fun codec_roundTripsWordsBoxesAndArabic() {
        val tricky = PageText(
            listOf(
                TextLine(listOf(word("a,b\u001Fc", 0.12345f, 0f, 1f, 0.5f, 42), word("x\ny", 0f, 0f, 0.1f, 0.1f)), true),
                TextLine(emptyList())
            )
        )
        val back = PageTextCodec.decode(PageTextCodec.encode(sample))!!
        assertEquals(sample.plainText(), back.plainText())
        assertEquals(sample.lines.map { it.paragraphStart }, back.lines.map { it.paragraphStart })
        assertEquals(0.30f, back.lines[1].words[0].y0, 1e-4f)
        assertEquals(90, back.lines[2].words[1].confidence)

        val t = PageTextCodec.decode(PageTextCodec.encode(tricky))!!
        assertEquals("a,b c", t.lines[0].words[0].text)
        assertEquals("x y", t.lines[0].words[1].text)
        assertEquals(42, t.lines[0].words[0].confidence)
        assertNull(PageTextCodec.decode("something else"))
        assertNull(PageTextCodec.decode("frscan-text 1\nP\u001Fbad"))
    }

    @Test
    fun plainText_keepsLinesAndSeparatesParagraphs() {
        assertEquals("Invoice\nTotal: 1,250\n\nفاتورة ضريبية", sample.plainText())
        assertTrue(PageText(listOf(TextLine(listOf(word(" ", 0f, 0f, 1f, 1f))))).isEmpty)
    }

    @Test
    fun plainText_doesNotSpaceOutTightlyPackedFormLines() {
        // Every line its own paragraph (as Tesseract reports on forms), packed with no gaps
        val form = PageText((0 until 4).map { i ->
            val top = 0.10f + i * 0.04f
            TextLine(listOf(word("line$i", 0.1f, top, 0.5f, top + 0.03f)), paragraphStart = true)
        } + TextLine(listOf(word("after", 0.1f, 0.40f, 0.5f, 0.43f)), paragraphStart = true))
        assertEquals("line0\nline1\nline2\nline3\n\nafter", form.plainText())
    }

    @Test
    fun cleaner_dropsUnsureLatinNoiseOnArabicPagesOnly() {
        val ar = { t: String, c: Int -> word(t, 0.1f, 0.1f, 0.2f, 0.12f, c) }
        val arabicPage = PageText(
            listOf(
                TextLine(listOf(ar("\u200eLis\u200f", 65), ar("عقد", 92), ar("عمل", 90)), paragraphStart = true),
                TextLine(listOf(ar("dale", 82), ar("PDF", 95), ar("535055", 40), ar("2026", 88), ar("السيد", 91), ar("الأول", 90))),
                TextLine(listOf(ar("\u200eSI\u200f", 70)), paragraphStart = true),
                TextLine(listOf(ar("الشروط", 93), ar(":", 91), ar("العامة", 90), ar("للعقد", 92))),
                TextLine(listOf(ar("يعمل", 90), ar("الطرف", 92), ar("الثانى", 88), ar("تحت", 91), ar("إدارة", 90), ar("الطرف", 93), ar("الأول", 90)))
            )
        )
        val cleaned = PageTextCleaner.clean(arabicPage)
        assertEquals("عقد عمل\nPDF 2026 السيد الأول\nالشروط : العامة للعقد\nيعمل الطرف الثانى تحت إدارة الطرف الأول", cleaned.plainText())
        // The line that lost all its words passes its paragraph start on
        assertTrue(cleaned.lines[2].paragraphStart)
        assertFalse(cleaned.plainText().any { it == '\u200e' || it == '\u200f' })

        val englishPage = PageText(listOf(TextLine(listOf(ar("Invoice", 60), ar("12", 40), ar("total", 55)))))
        assertEquals("Invoice 12 total", PageTextCleaner.clean(englishPage).plainText())
    }

    @Test
    fun titleSuggester_skipsAStretchedHeadingThatLostLetters() {
        // Body words are about 0.4 heights wide per letter; the stretched heading read as a
        // three-letter word spans a box almost three times wider per letter
        val body = (0 until 12).map { i ->
            val y = 0.20f + i * 0.04f
            TextLine(listOf(word("الطرف", 0.50f, y, 0.512f, y + 0.02f), word("الثانى", 0.30f, y, 0.3144f, y + 0.02f)))
        }
        val page = PageText(
            listOf(
                TextLine(listOf(word("عسل", 0.40f, 0.04f, 0.475f, 0.07f, 77)), paragraphStart = true),
                TextLine(listOf(word("الشروط", 0.42f, 0.12f, 0.457f, 0.15f, 93)), paragraphStart = true)
            ) + body
        )
        assertEquals("الشروط", TitleSuggester.suggest(page))

        // Without a readable heading a full page gives no name rather than a body sentence
        val headless = PageText(
            listOf(TextLine(listOf(word("إنه", 0.8f, 0.07f, 0.83f, 0.10f), word("/", 0.7f, 0.07f, 0.71f, 0.09f), word("فى", 0.6f, 0.07f, 0.62f, 0.10f), word("يوم", 0.5f, 0.07f, 0.53f, 0.10f), word("قد", 0.4f, 0.07f, 0.42f, 0.10f), word("تم", 0.3f, 0.07f, 0.32f, 0.10f), word("الاتفاق", 0.2f, 0.07f, 0.26f, 0.10f), word("والتعاقد", 0.1f, 0.07f, 0.17f, 0.10f), word("بين", 0.05f, 0.07f, 0.08f, 0.10f)))) + body
        )
        assertNull(TitleSuggester.suggest(headless))
    }

    @Test
    fun titleSuggester_picksTheLargeHeadingNearTheTop() {
        assertEquals("Invoice", TitleSuggester.suggest(sample))

        // Bigger text lower down is not a title; the first of equal-size lines wins
        val page = PageText(
            listOf(
                TextLine(listOf(word("12/03/2026", 0.7f, 0.02f, 0.9f, 0.04f))),
                TextLine(listOf(word("Rental", 0.1f, 0.10f, 0.3f, 0.15f), word("Agreement", 0.32f, 0.10f, 0.6f, 0.15f))),
                TextLine(listOf(word("Annex", 0.1f, 0.18f, 0.3f, 0.228f))),
                TextLine(listOf(word("HUGE", 0.1f, 0.7f, 0.9f, 0.9f)))
            )
        )
        assertEquals("Rental Agreement", TitleSuggester.suggest(page))

        // Unsure words, numbers and punctuation are skipped
        val noisy = PageText(
            listOf(
                TextLine(listOf(word("~~##", 0.1f, 0.05f, 0.9f, 0.2f))),
                TextLine(listOf(word("Garbage", 0.1f, 0.21f, 0.9f, 0.3f, c = 20))),
                TextLine(listOf(word("عقد", 0.5f, 0.3f, 0.7f, 0.34f), word("إيجار", 0.2f, 0.3f, 0.48f, 0.34f)))
            )
        )
        assertEquals("عقد إيجار", TitleSuggester.suggest(noisy))

        val long = PageText(listOf(TextLine((1..20).map { word("Word$it", 0f, 0.1f, 0.05f, 0.15f) })))
        val s = TitleSuggester.suggest(long)!!
        assertTrue(s.length <= TitleSuggester.MAX_LENGTH)
        assertFalse(s.endsWith(" "))
        assertTrue(s.startsWith("Word1 Word2"))
        assertNull(TitleSuggester.suggest(PageText(emptyList())))
    }

    @Test
    fun glyphlessFont_isAWellFormedTrueTypeFile() {
        val ttf = PdfTextLayer.glyphlessFont()
        val bb = ByteBuffer.wrap(ttf)
        assertEquals(0x00010000, bb.getInt(0))
        val n = bb.getShort(4).toInt()
        assertEquals(10, n)
        // Whole-file checksum is the TrueType magic once checkSumAdjustment is set
        assertEquals(0xB1B0AFBAL, PdfTextLayer.checksum(ttf))
        val tags = ArrayList<String>()
        for (i in 0 until n) {
            val rec = 12 + 16 * i
            val tag = String(ttf, rec, 4, Charsets.US_ASCII)
            tags += tag
            val off = bb.getInt(rec + 8)
            val len = bb.getInt(rec + 12)
            assertEquals("table $tag aligned", 0, off % 4)
            assertTrue("table $tag inside the file", off + len <= ttf.size)
            assertTrue("table $tag must be non-empty", len > 0)
            if (tag != "head") {
                val sum = PdfTextLayer.checksum(ttf.copyOfRange(off, off + len))
                assertEquals("checksum of $tag", bb.getInt(rec + 4).toLong() and 0xFFFFFFFFL, sum)
            }
        }
        assertEquals(tags.sorted(), tags) // the directory must be sorted by tag
        assertEquals(listOf("OS/2", "cmap", "glyf", "head", "hhea", "hmtx", "loca", "maxp", "name", "post"), tags)
    }

    @Test
    fun toUnicode_coversEveryCodeWithValidRanges() {
        val cmap = PdfTextLayer.toUnicodeCMap()
        val ranges = Regex("<([0-9A-F]{4})> <([0-9A-F]{4})> <([0-9A-F]{4})>").findAll(cmap).toList()
        assertEquals(248, ranges.size)
        for (r in ranges) {
            val (a, b, c) = r.destructured
            assertEquals(a, c)
            assertEquals(a.substring(0, 2), b.substring(0, 2)) // only the last byte may vary
            val hi = a.substring(0, 2).toInt(16)
            assertFalse("surrogate range $a must be excluded", hi in 0xD8..0xDF)
        }
        assertFalse(cmap.contains("<0000> <00FF>"))
        assertFalse(cmap.contains("<FFFF> <FF00>"))
        Regex("(\\d+) beginbfrange").findAll(cmap).forEach { assertTrue(it.groupValues[1].toInt() <= 100) }
    }

    @Test
    fun contentOps_placeWordsInvisiblyOverTheirBoxes() {
        val ops = PdfTextLayer.contentOps(sample, drawX = 10f, drawY = 20f, drawW = 500f, drawH = 700f)
        assertTrue(ops.startsWith("BT\n3 Tr\n"))
        assertTrue(ops.endsWith("ET\n"))
        // "Invoice" at x = 10 + 0.1 * 500 = 60 with size 0.06 * 700 = 42
        assertTrue(ops, ops.contains("/FT0 42.00 Tf"))
        assertTrue(ops, ops.contains("1 0 0 1 60.00 "))
        assertTrue(ops, ops.contains("<0049006E0076006F006900630065> Tj"))
        // Arabic words use positive scale starting at x0 = 10 + 0.6 * 500 = 310 with /ActualText
        assertTrue(ops, ops.contains("1 0 0 1 310.00 "))
        assertTrue(ops, ops.contains("/Span << /ActualText <FEFF06410627062A0648063106290020> >> BDC"))
        assertTrue(ops, ops.contains("EMC\n"))
        assertEquals("", PdfTextLayer.contentOps(PageText(emptyList()), 0f, 0f, 1f, 1f))
    }

    /** A real 400 x 560 white JPEG (the PDF only stores its bytes and size). */
    private val blank: ByteArray = javaClass.classLoader!!.getResourceAsStream("blank_page.jpg")!!.use { it.readBytes() }

    private fun writeSearchablePdf(file: File) {
        val pages = listOf(
            PdfJpegPage(blank, 400, 560, sample),
            PdfJpegPage(blank, 400, 560, null),
            PdfJpegPage(blank, 400, 560, PageText(listOf(TextLine(listOf(word("Second", 0.1f, 0.1f, 0.4f, 0.15f))))))
        )
        file.absoluteFile.parentFile?.mkdirs()
        file.outputStream().use { out ->
            MinimalPdfWriter.writeMixedPdfStreaming(out, pages.size, MinimalPdfWriter.PageSizing.A4, "Text") { i ->
                MinimalPdfWriter.PageContent.Jpeg(pages[i])
            }
        }
    }

    @Test
    fun searchablePdf_hasOneFontAndExactOffsets() {
        val file = File("build/text-layer/searchable.pdf")
        writeSearchablePdf(file)
        val bytes = file.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertEquals("font written once", 1, Regex("/Subtype /Type0").findAll(text).count())
        assertEquals(2, Regex("/Font << /FT0 \\d+ 0 R >>").findAll(text).count())
        // Every xref entry points at its object
        val start = text.substring(text.lastIndexOf("startxref\n") + 10).lineSequence().first().trim().toInt()
        val rows = text.substring(start, text.indexOf("trailer", start)).lines().drop(2).filter { it.isNotBlank() }
        for ((i, row) in rows.withIndex()) {
            if (i == 0) continue
            val off = row.substring(0, 10).toInt()
            assertTrue("object $i at $off", text.startsWith("$i 0 obj", off))
        }
    }

    private fun pdftotext(file: File, vararg extra: String): String? {
        val exe = listOf("C:/Program Files/Git/mingw64/bin/pdftotext.exe", "/usr/bin/pdftotext")
            .map(::File).firstOrNull { it.canExecute() } ?: return null
        val out = File(file.absoluteFile.parentFile, file.nameWithoutExtension + ".txt")
        out.delete()
        val p = ProcessBuilder(listOf(exe.path, "-enc", "UTF-8") + extra + listOf(file.path, out.path))
            .redirectErrorStream(true).start()
        p.inputStream.readBytes()
        p.waitFor(30, TimeUnit.SECONDS)
        return if (out.isFile) out.readText(Charsets.UTF_8) else ""
    }

    /** An independent reader (xpdf's pdftotext, when installed) finds the text, Arabic in reading order. */
    @Test
    fun searchablePdf_textIsFoundByAnotherReader() {
        val file = File("build/text-layer/searchable.pdf")
        writeSearchablePdf(file)
        val extracted = pdftotext(file)
        assumeTrue("pdftotext not installed", extracted != null)
        val pages = extracted!!.split('\u000C')
        assertTrue(extracted, pages[0].contains("Invoice"))
        assertTrue(extracted, pages[0].contains("Total: 1,250"))
        // xpdf prints right-to-left text in visual order (inside RLE marks); the layout itself
        // follows Tesseract's PDF renderer, which mirrors the text matrix for RTL words
        for (w in listOf("فاتورة", "ضريبية")) {
            assertTrue(extracted, pages[0].contains(w) || pages[0].contains(w.reversed()))
        }
        assertTrue(extracted, pages[1].isBlank())
        assertTrue(extracted, pages[2].contains("Second"))

        // Still readable after locking with a password
        val locked = File("build/text-layer/locked.pdf")
        PdfEncryptor.encrypt(file, locked, "pw-1234")
        val unlocked = pdftotext(locked, "-upw", "pw-1234")!!
        assertTrue(unlocked, unlocked.contains("Invoice") && unlocked.contains("Second"))
    }
}
