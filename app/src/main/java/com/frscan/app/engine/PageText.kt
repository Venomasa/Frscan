package com.frscan.app.engine

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.max

/** A recognised word; the box is normalised to the page image (0..1, y down). */
data class TextWord(
    val text: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val confidence: Int
)

/** A line of words in reading order; [paragraphStart] marks the first line of a paragraph. */
data class TextLine(val words: List<TextWord>, val paragraphStart: Boolean = false)

/**
 * Text recognised on one page. Word boxes are in the reading frame: when the page image is stored
 * upside down and was read turned ([turned180]), boxes, line order and gaps follow the upright text;
 * [inImageFrame] maps them back onto the stored image (what the PDF text layer needs).
 */
data class PageText(val lines: List<TextLine>, val turned180: Boolean = false) {

    fun inImageFrame(): PageText = if (!turned180) this else PageText(
        lines.map { line ->
            line.copy(words = line.words.map { w ->
                w.copy(x0 = 1f - w.x1, y0 = 1f - w.y1, x1 = 1f - w.x0, y1 = 1f - w.y0)
            })
        },
        turned180 = false
    )

    val isEmpty: Boolean get() = lines.none { line -> line.words.any { it.text.isNotBlank() } }

    /**
     * The text as plain lines, with a blank line where a paragraph starts after a visible gap
     * (forms make nearly every line its own paragraph; a blank line after each reads badly).
     */
    fun plainText(): String {
        val heights = lines.mapNotNull { line -> line.words.takeIf { it.isNotEmpty() }?.map { it.y1 - it.y0 }?.sorted()?.let { it[it.size / 2] } }
            .sorted()
        val typical = heights.getOrNull(heights.size / 2) ?: 0f
        val sb = StringBuilder()
        var prevBottom = Float.NaN
        for (line in lines) {
            val text = line.words.joinToString(" ") { it.text }.trim()
            if (text.isEmpty()) continue
            val top = line.words.minOf { it.y0 }
            if (sb.isNotEmpty()) {
                val gap = top - prevBottom
                val spaced = typical <= 0f || prevBottom.isNaN() || gap > typical * 0.75f
                sb.append(if (line.paragraphStart && spaced) "\n\n" else "\n")
            }
            sb.append(text)
            prevBottom = line.words.maxOf { it.y1 }
        }
        return sb.toString()
    }
}

/**
 * Cleans raw recognition output (pure Kotlin, unit-tested): removes invisible direction marks,
 * and on mostly Arabic pages drops the unsure Latin and digit fragments the English model reads
 * into dotted lines, stamps and Arabic it cannot place.
 */
object PageTextCleaner {

    /** Share of letter words that must be Arabic for the page to count as Arabic. */
    private const val ARABIC_PAGE_SHARE = 0.7f
    /** On Arabic pages, Latin words below this confidence are dropped (real ones score higher). */
    private const val LATIN_ON_ARABIC_MIN = 85
    /** On Arabic pages, digit-only words below this confidence are dropped. */
    private const val DIGITS_ON_ARABIC_MIN = 70

    private val invisible = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u061C\\uFEFF]")

    private fun isArabic(c: Char) = c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'
    private fun isLatin(c: Char) = (c in 'a'..'z') || (c in 'A'..'Z')

    fun clean(text: PageText): PageText {
        val stripped = text.lines.map { line ->
            line.copy(words = line.words.mapNotNull { w ->
                val t = w.text.replace(invisible, "").trim()
                if (t.isEmpty()) null else w.copy(text = t)
            })
        }
        val all = stripped.flatMap { it.words }
        val arabic = all.count { w -> w.text.any(::isArabic) }
        val latin = all.count { w -> w.text.any(::isLatin) && w.text.none(::isArabic) }
        val arabicPage = arabic + latin > 0 && arabic >= (arabic + latin) * ARABIC_PAGE_SHARE
        val kept = if (!arabicPage) stripped else stripped.map { line ->
            line.copy(words = line.words.filter { w ->
                val t = w.text
                when {
                    t.any(::isArabic) -> true
                    t.any(::isLatin) -> w.confidence >= LATIN_ON_ARABIC_MIN
                    t.any { it.isDigit() } && t.none { it.isLetter() } -> w.confidence >= DIGITS_ON_ARABIC_MIN
                    else -> true
                }
            })
        }
        // Lines left empty go, but a paragraph start they carried moves to the next kept line
        val out = ArrayList<TextLine>()
        var carry = false
        for (line in kept) {
            if (line.words.isEmpty()) {
                carry = carry || line.paragraphStart
                continue
            }
            out += if (carry) line.copy(paragraphStart = true) else line
            carry = false
        }
        return PageText(out, text.turned180)
    }
}

/**
 * Decides whether a page that read poorly should be read again turned 180 degrees, and which
 * reading to keep (pure Kotlin, unit-tested). Pages left upside down (the user undid the turn, or
 * the import check was off) otherwise give a searchable PDF and copied text full of noise.
 */
object TextReadingChoice {
    /** Readings with fewer letters than this, or a lower mean word confidence, are retried turned. */
    const val RETRY_BELOW_LETTERS = 40
    const val RETRY_BELOW_CONFIDENCE = 70

    /** The turned reading must score this much higher to be kept. */
    const val TURNED_GAIN = 1.5f

    private fun letters(w: TextWord) = w.text.count { it.isLetter() }

    /** Letters weighted by word confidence: grows with real, confidently read text. */
    fun score(text: PageText): Float =
        text.lines.sumOf { line -> line.words.sumOf { w -> letters(w) * w.confidence.toDouble() / 100.0 } }.toFloat()

    fun worthRetrying(text: PageText): Boolean {
        val words = text.lines.flatMap { it.words }
        val letterCount = words.sumOf { letters(it) }
        if (letterCount < RETRY_BELOW_LETTERS) return true
        val weighted = words.sumOf { letters(it) * it.confidence.toDouble() }
        return weighted / letterCount < RETRY_BELOW_CONFIDENCE
    }

    fun preferTurned(asIs: PageText, turned: PageText): Boolean {
        val turnedScore = score(turned)
        return turnedScore >= RETRY_BELOW_LETTERS / 2f && turnedScore >= score(asIs) * TURNED_GAIN
    }
}

/** Compact text format for the recognised-text cache (pure Kotlin, unit-tested). */
object PageTextCodec {
    private const val HEADER = "frscan-text 1"
    private const val HEADER_TURNED = "frscan-text 1 r180"
    private const val SEP = '\u001F'

    fun encode(text: PageText): String {
        val sb = StringBuilder(if (text.turned180) HEADER_TURNED else HEADER).append('\n')
        for (line in text.lines) {
            sb.append(if (line.paragraphStart) 'P' else 'L')
            for (w in line.words) {
                val clean = w.text.replace(SEP, ' ').replace('\n', ' ').replace('\r', ' ')
                sb.append(SEP).append(
                    String.format(Locale.US, "%.4f,%.4f,%.4f,%.4f,%d,", w.x0, w.y0, w.x1, w.y1, w.confidence)
                ).append(clean)
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    /** Null when [raw] is not in this format. */
    fun decode(raw: String): PageText? {
        val rows = raw.split('\n')
        val header = rows.firstOrNull()
        if (header != HEADER && header != HEADER_TURNED) return null
        val lines = ArrayList<TextLine>()
        for (row in rows.drop(1)) {
            if (row.isEmpty()) continue
            val parts = row.split(SEP)
            val words = ArrayList<TextWord>(parts.size - 1)
            for (p in parts.drop(1)) {
                val f = p.split(',', limit = 6)
                if (f.size < 6) return null
                words += TextWord(
                    f[5],
                    f[0].toFloatOrNull() ?: return null,
                    f[1].toFloatOrNull() ?: return null,
                    f[2].toFloatOrNull() ?: return null,
                    f[3].toFloatOrNull() ?: return null,
                    f[4].toIntOrNull() ?: return null
                )
            }
            lines += TextLine(words, parts[0] == "P")
        }
        return PageText(lines, turned180 = header == HEADER_TURNED)
    }
}

/** Suggests a document name from the text of its first page (pure Kotlin, unit-tested). */
object TitleSuggester {

    /** Longest suggested name, in characters. */
    const val MAX_LENGTH = 48

    /**
     * The most heading-like line: among lines in the top part of the page with enough letters,
     * the one with the tallest words (titles are usually printed larger), the earliest on ties.
     * Falls back to the first readable line anywhere. On a full page only a short line clearly
     * taller than the body text counts. Null when nothing fits.
     *
     * Lines whose words are far wider than their letters account for are skipped: decorative
     * headings stretched with kashida (common on Arabic forms) come back from recognition with
     * letters missing, and a wrong name is worse than the next best line.
     */
    fun suggest(text: PageText): String? {
        data class Candidate(val text: String, val height: Float, val top: Float, val words: Int)
        val pageSpread = text.lines.flatMap { it.words }.mapNotNull(::spread).sorted()
            .takeIf { it.size >= MIN_WORDS_FOR_SPREAD }?.let { it[it.size / 2] }
        val candidates = text.lines.mapNotNull { line ->
            // Unsure words and stray punctuation (dotted fill-in lines, slashes) never make a name
            val words = line.words.filter { w -> w.confidence >= 45 && w.text.any { it.isLetterOrDigit() } }
            if (words.isEmpty()) return@mapNotNull null
            if (pageSpread != null) {
                val spreads = words.mapNotNull(::spread).sorted()
                if (spreads.isNotEmpty() && spreads[spreads.size / 2] > pageSpread * MAX_SPREAD_RATIO) return@mapNotNull null
            }
            val joined = clean(words.joinToString(" ") { it.text })
            val letters = joined.count { it.isLetter() }
            if (letters < 3 || letters < joined.count { !it.isWhitespace() } / 2) return@mapNotNull null
            // Heights from words with letters: digits, dots and short marks have boxes of their own size
            val heights = (words.filter { w -> w.text.count { it.isLetter() } >= 2 }.ifEmpty { words })
                .map { it.y1 - it.y0 }.sorted()
            Candidate(joined, heights[heights.size / 2], words.minOf { it.y0 }, words.size)
        }
        if (candidates.isEmpty()) return null
        if (candidates.size >= MIN_LINES_FOR_BODY) {
            // A full page: only a short line clearly taller than the body text is a heading, and
            // with none (or none readable) it is better to suggest nothing than a body sentence
            val body = candidates.map { it.height }.sorted()[candidates.size / 2]
            val headings = candidates.filter {
                it.top <= 0.45f && it.words <= MAX_HEADING_WORDS && it.height >= body * MIN_HEADING_SCALE
            }
            if (headings.isEmpty()) return null
            val tallest = headings.maxOf { it.height }
            return shorten(headings.filter { it.height >= tallest * 0.9f }.minBy { it.top }.text)
        }
        val top = candidates.filter { it.top <= 0.45f }
        val pick = if (top.isNotEmpty()) {
            val tallest = top.maxOf { it.height }
            // Within 10 % of the tallest counts as the same size: then the earliest wins
            top.filter { it.height >= tallest * 0.9f }.minBy { it.top }
        } else {
            candidates.minBy { it.top }
        }
        return shorten(pick.text)
    }

    /** Readable lines from which a page's body text height is trusted. */
    private const val MIN_LINES_FOR_BODY = 6
    /** Most words in a heading. */
    private const val MAX_HEADING_WORDS = 8
    /** How much taller than the body text a heading is, at least. */
    private const val MIN_HEADING_SCALE = 1.4f

    /** Fewest measurable words before the page's typical letter width is trusted. */
    private const val MIN_WORDS_FOR_SPREAD = 10
    /** A line whose words are this many times wider per letter than usual lost letters. */
    private const val MAX_SPREAD_RATIO = 2.5f

    /** Box width per letter, in box heights (null for words too short to measure). */
    private fun spread(w: TextWord): Float? {
        val letters = w.text.count { it.isLetter() }
        val h = w.y1 - w.y0
        if (letters < 2 || h <= 0f) return null
        return (w.x1 - w.x0) / (h * letters)
    }

    private fun clean(raw: String): String =
        raw.replace(Regex("\\s+"), " ")
            .trim { it.isWhitespace() || it in ".,;:-_|*#•·'\"()[]{}<>/\\،؛" }

    private fun shorten(text: String): String {
        if (text.length <= MAX_LENGTH) return text
        val cut = text.take(MAX_LENGTH)
        val space = cut.lastIndexOf(' ')
        return (if (space >= MAX_LENGTH / 2) cut.substring(0, space) else cut).trimEnd()
    }
}

/**
 * Invisible text layer that makes an image page searchable and selectable (pure Kotlin,
 * unit-tested), the way OCR tools do it: every word is drawn in render mode 3 (no paint) with a
 * tiny embedded font that has no visible glyphs, stretched over the word's box. Characters are
 * written as their UTF-16 code units through Identity-H, and the ToUnicode map gives them back
 * unchanged, so copied and searched text is the recognised text, Arabic included.
 */
object PdfTextLayer {

    /** Resource name of the font inside a page. */
    const val FONT_NAME = "/FT0"

    /** Advance of every glyph, in thousandths of the font size. */
    private const val ADVANCE = 500

    /**
     * Content-stream operators drawing [text] invisibly over an image drawn at
     * ([drawX], [drawY]) with size [drawW] x [drawH] points. Empty when there is no text.
     */
    fun contentOps(text: PageText, drawX: Float, drawY: Float, drawW: Float, drawH: Float): String {
        if (text.isEmpty) return ""
        val sb = StringBuilder("BT\n3 Tr\n")
        // Boxes must sit on the stored image, also for a page that was read turned
        for (line in text.inImageFrame().lines) {
            val words = line.words.filter { it.text.isNotBlank() && it.x1 > it.x0 && it.y1 > it.y0 }
            for ((i, w) in words.withIndex()) {
                // A trailing space keeps words apart when the text is copied
                val chars = if (i < words.lastIndex) w.text + " " else w.text
                val width = (w.x1 - w.x0) * drawW
                val size = max(1f, (w.y1 - w.y0) * drawH)
                val natural = chars.length * ADVANCE / 1000f * size
                val scale = (100f * width / natural).coerceIn(1f, 10_000f)
                // Baseline a little above the box bottom, where descenders end
                val y = drawY + (1f - w.y1) * drawH + size * 0.18f
                // Right-to-left words advance leftwards from the box's right edge, like shaped
                // Arabic in other PDFs, so readers put the characters back in reading order
                val rtl = w.text.any { isRightToLeft(it) }
                val x = drawX + (if (rtl) w.x1 else w.x0) * drawW
                sb.append(
                    String.format(
                        Locale.US, "%s %.2f Tf\n%.2f Tz\n%d 0 0 1 %.2f %.2f Tm\n<",
                        FONT_NAME, size, scale, if (rtl) -1 else 1, x, y
                    )
                )
                for (ch in chars) sb.append(String.format(Locale.US, "%04X", ch.code))
                sb.append("> Tj\n")
            }
        }
        sb.append("ET\n")
        return sb.toString()
    }

    internal fun isRightToLeft(ch: Char): Boolean = when (Character.getDirectionality(ch)) {
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
        else -> false
    }

    /**
     * The font as PDF objects. [ids] are five object numbers: Type0 font, CIDFont, font
     * descriptor, embedded font file, ToUnicode map; a sixth for the CID-to-glyph map. Returns
     * pairs of (object number, object body bytes including any stream).
     */
    fun fontObjects(ids: IntArray): List<Pair<Int, ByteArray>> {
        require(ids.size == 6)
        val (type0, cid, desc, file, toUni) = ids
        val gidMap = ids[5]
        val ttf = glyphlessFont()
        val cmap = deflate(toUnicodeCMap().toByteArray(Charsets.US_ASCII))
        // Every character code maps to glyph 1 (empty, 500 wide)
        val map = ByteArray(65536 * 2) { if (it % 2 == 1) 1 else 0 }
        val mapZ = deflate(map)
        fun dict(s: String) = s.toByteArray(Charsets.US_ASCII)
        fun stream(head: String, data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(data.size + head.length + 32)
            out.write(dict("$head\nstream\n"))
            out.write(data)
            out.write(dict("\nendstream"))
            return out.toByteArray()
        }
        return listOf(
            type0 to dict(
                "<< /Type /Font /Subtype /Type0 /BaseFont /GlyphLessFont /Encoding /Identity-H " +
                    "/DescendantFonts [$cid 0 R] /ToUnicode $toUni 0 R >>"
            ),
            cid to dict(
                "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLessFont " +
                    "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
                    "/FontDescriptor $desc 0 R /DW $ADVANCE /CIDToGIDMap $gidMap 0 R >>"
            ),
            desc to dict(
                "<< /Type /FontDescriptor /FontName /GlyphLessFont /Flags 5 /FontBBox [0 -200 500 800] " +
                    "/ItalicAngle 0 /Ascent 800 /Descent -200 /CapHeight 800 /StemV 80 /FontFile2 $file 0 R >>"
            ),
            file to stream("<< /Length ${ttf.size} /Length1 ${ttf.size} >>", ttf),
            toUni to stream("<< /Length ${cmap.size} /Filter /FlateDecode >>", cmap),
            gidMap to stream("<< /Length ${mapZ.size} /Filter /FlateDecode >>", mapZ)
        )
    }

    /** CMap giving every 2-byte code back as the same UTF-16 code unit. */
    internal fun toUnicodeCMap(): String {
        val sb = StringBuilder()
        sb.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
        sb.append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
        sb.append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
        sb.append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
        // A bfrange may only vary in its last byte: one range per high byte, at most 100 per block
        for (block in 0 until 256 step 100) {
            val end = minOf(256, block + 100)
            sb.append(end - block).append(" beginbfrange\n")
            for (hi in block until end) {
                val h = String.format(Locale.US, "%02X", hi)
                sb.append("<${h}00> <${h}FF> <${h}00>\n")
            }
            sb.append("endbfrange\n")
        }
        sb.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        return sb.toString()
    }

    private fun deflate(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size / 8 + 64)
        DeflaterOutputStream(out, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(data) }
        return out.toByteArray()
    }

    /** A minimal TrueType font with two empty glyphs, 500 units wide on a 1000-unit em. */
    internal fun glyphlessFont(): ByteArray {
        val name = "GlyphLessFont"
        val tables = sortedMapOf<String, ByteArray>()
        tables["cmap"] = be {
            u16(0); u16(1); u16(3); u16(1); u32(12)
            // Format 4 with only the terminating segment
            u16(4); u16(24); u16(0); u16(2); u16(2); u16(0); u16(0)
            u16(0xFFFF); u16(0); u16(0xFFFF); u16(1); u16(0)
        }
        tables["glyf"] = ByteArray(0)
        tables["head"] = be {
            u32(0x00010000); u32(0x00010000); u32(0); u32(0x5F0F3CF5L)
            u16(0x000B); u16(1000)
            u32(0); u32(0); u32(0); u32(0) // created, modified
            u16(0); u16(-200); u16(500); u16(800)
            u16(0); u16(3); u16(2); u16(0); u16(0)
        }
        tables["hhea"] = be {
            u32(0x00010000); u16(800); u16(-200); u16(0); u16(ADVANCE)
            u16(0); u16(0); u16(ADVANCE); u16(1); u16(0); u16(0)
            u16(0); u16(0); u16(0); u16(0); u16(0); u16(2)
        }
        tables["hmtx"] = be { u16(ADVANCE); u16(0); u16(ADVANCE); u16(0) }
        tables["loca"] = be { u16(0); u16(0); u16(0) }
        tables["maxp"] = be {
            u32(0x00010000); u16(2)
            repeat(13) { u16(if (it == 4) 2 else 0) } // maxZones = 2
        }
        tables["name"] = be {
            u16(0); u16(1); u16(18)
            u16(3); u16(1); u16(0x409); u16(1); u16(name.length * 2); u16(0)
            for (ch in name) u16(ch.code)
        }
        tables["post"] = be {
            u32(0x00030000); u32(0); u16(-100); u16(50); u32(1)
            u32(0); u32(0); u32(0); u32(0)
        }
        val n = tables.size
        var pow = 1
        var log = 0
        while (pow * 2 <= n) { pow *= 2; log++ }
        val dirSize = 12 + 16 * n
        var offset = dirSize
        val offsets = HashMap<String, Int>()
        for ((tag, data) in tables) {
            offsets[tag] = offset
            offset += (data.size + 3) and 3.inv()
        }
        val font = ByteArray(offset)
        fun put32(at: Int, v: Long) {
            font[at] = (v ushr 24).toByte(); font[at + 1] = (v ushr 16).toByte()
            font[at + 2] = (v ushr 8).toByte(); font[at + 3] = v.toByte()
        }
        fun put16(at: Int, v: Int) {
            font[at] = (v ushr 8).toByte(); font[at + 1] = v.toByte()
        }
        put32(0, 0x00010000)
        put16(4, n); put16(6, pow * 16); put16(8, log); put16(10, n * 16 - pow * 16)
        var rec = 12
        for ((tag, data) in tables) {
            for (k in 0 until 4) font[rec + k] = tag[k].code.toByte()
            put32(rec + 4, checksum(data))
            put32(rec + 8, offsets[tag]!!.toLong())
            put32(rec + 12, data.size.toLong())
            System.arraycopy(data, 0, font, offsets[tag]!!, data.size)
            rec += 16
        }
        // head.checkSumAdjustment makes the whole font sum to 0xB1B0AFBA
        put32(offsets["head"]!! + 8, (0xB1B0AFBAL - checksum(font)) and 0xFFFFFFFFL)
        return font
    }

    internal fun checksum(data: ByteArray): Long {
        var sum = 0L
        var i = 0
        while (i < data.size) {
            var v = 0L
            for (k in 0 until 4) v = (v shl 8) or (if (i + k < data.size) (data[i + k].toLong() and 0xFF) else 0L)
            sum = (sum + v) and 0xFFFFFFFFL
            i += 4
        }
        return sum
    }

    private class BigEndian {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write((v ushr 8) and 0xFF); out.write(v and 0xFF) }
        fun u32(v: Long) { u16(((v ushr 16) and 0xFFFF).toInt()); u16((v and 0xFFFF).toInt()) }
        fun u32(v: Int) = u32(v.toLong() and 0xFFFFFFFFL)
    }

    private fun be(block: BigEndian.() -> Unit): ByteArray = BigEndian().apply(block).out.toByteArray()
}
