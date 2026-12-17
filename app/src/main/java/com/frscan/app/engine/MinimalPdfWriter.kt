package com.frscan.app.engine

import com.frscan.app.engine.pdf.PdfObjectSink
import com.frscan.app.engine.pdf.PdfPageCopier
import com.frscan.app.engine.pdf.PdfStream
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.max

data class PdfJpegPage(
    val jpegBytes: ByteArray,
    val pixelWidth: Int,
    val pixelHeight: Int,
    /** Recognised text drawn invisibly over the image so the page is searchable (mixed writer only). */
    val text: PageText? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PdfJpegPage) return false
        return pixelWidth == other.pixelWidth &&
            pixelHeight == other.pixelHeight &&
            text == other.text &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + pixelWidth
        result = 31 * result + pixelHeight
        result = 31 * result + (text?.hashCode() ?: 0)
        return result
    }
}

internal data class JpegMetadata(
    val width: Int,
    val height: Int,
    val components: Int,
    val bitsPerComponent: Int,
    val hasAdobeApp14: Boolean
)

/**
 * Pure-Kotlin, zero-dependency PDF 1.4 streaming writer that embeds JPEG streams directly
 * using /DCTDecode in O(1) page memory without re-encoding or inflating PDF file size.
 */
object MinimalPdfWriter {

    enum class PageSizing {
        A4,
        AUTO,
        LETTER,
        LEGAL,
        A5
    }

    enum class PageMargins(val points: Float) {
        NONE(0f),
        NARROW(16f),
        STANDARD(36f)
    }

    // Standard PDF points (72 pt/inch)
    const val A4_WIDTH_PT = 595.28f
    const val A4_HEIGHT_PT = 841.89f
    const val LETTER_WIDTH_PT = 612f
    const val LETTER_HEIGHT_PT = 792f
    const val LEGAL_WIDTH_PT = 612f
    const val LEGAL_HEIGHT_PT = 1008f
    const val A5_WIDTH_PT = 419.53f
    const val A5_HEIGHT_PT = 595.28f
    private const val PDF_MAX_DIMENSION_PT = 14_400f

    private fun formatPdfCreationDate(): String {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return "D:${fmt.format(Date())}Z"
    }

    private fun randomTrailerIdHex(): String =
        UUID.randomUUID().toString().replace("-", "").uppercase(Locale.US)

    /**
     * Estimates fixed PDF object + xref overhead so compression budgeting is deterministic.
     */
    fun estimatePdfOverheadBytes(pageCount: Int): Int {
        return 340 + pageCount * 480
    }

    /**
     * Pure-Kotlin JPEG SOF0/SOF2 + Adobe APP14 parser (unit-tested).
     * Returns null if [bytes] does not contain a standard JPEG SOF marker.
     */
    internal fun inspectJpeg(bytes: ByteArray): JpegMetadata? {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
            return null
        }
        var i = 2
        var hasAdobeApp14 = false
        var sofWidth = 0
        var sofHeight = 0
        var sofComponents = 0
        var sofPrecision = 0
        while (i + 1 < bytes.size) {
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) != 0xFF) i++
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) i++
            if (i >= bytes.size) break

            val marker = bytes[i].toInt() and 0xFF
            i++
            if (marker == 0xD9 || marker == 0xDA) break // EOI or SOS
            if (marker in 0xD0..0xD7 || marker == 0x01) continue // Standalone markers

            if (i + 1 >= bytes.size) break
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (segLen < 2 || i + segLen > bytes.size) break

            if (marker == 0xEE && segLen >= 7) {
                // Check for "Adobe" signature in APP14 (may appear before or after SOF)
                if (bytes[i + 2].toInt() == 'A'.code &&
                    bytes[i + 3].toInt() == 'd'.code &&
                    bytes[i + 4].toInt() == 'o'.code &&
                    bytes[i + 5].toInt() == 'b'.code &&
                    bytes[i + 6].toInt() == 'e'.code
                ) {
                    hasAdobeApp14 = true
                }
            }

            // PDF /DCTDecode supports only 8-bit Baseline (SOF0), Extended Sequential (SOF1), and Progressive (SOF2)
            val isSupportedSof = marker == 0xC0 || marker == 0xC1 || marker == 0xC2
            if (isSupportedSof && sofWidth == 0 && segLen >= 8) {
                val precision = bytes[i + 2].toInt() and 0xFF
                val height = ((bytes[i + 3].toInt() and 0xFF) shl 8) or (bytes[i + 4].toInt() and 0xFF)
                val width = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                val components = bytes[i + 7].toInt() and 0xFF
                if (precision == 8 && width > 0 && height > 0 && components in listOf(1, 3, 4)) {
                    sofWidth = width
                    sofHeight = height
                    sofComponents = components
                    sofPrecision = precision
                }
            }
            i += segLen
        }
        return if (sofWidth > 0) {
            JpegMetadata(
                width = sofWidth,
                height = sofHeight,
                components = sofComponents,
                bitsPerComponent = sofPrecision,
                hasAdobeApp14 = hasAdobeApp14
            )
        } else {
            null
        }
    }

    /**
     * Encodes PDF string values preserving full Unicode (including Arabic) using PDF UTF-16BE
     * hex strings (<FEFF...>) whenever non-ASCII characters are present, and standard ASCII
     * literal strings (...) for pure ASCII titles.
     */
    internal fun formatPdfTextString(raw: String, fallback: String = "Frscan Document"): String {
        val cleaned = raw.replace(Regex("[\\u0000-\\u001F]"), "").trim()
        val effective = cleaned.ifBlank { fallback }
        val isPureAscii = effective.all { it.code in 32..126 }
        if (isPureAscii) {
            val sb = StringBuilder(effective.length + 4)
            sb.append('(')
            for (ch in effective) {
                when (ch) {
                    '(', ')', '\\' -> sb.append('\\').append(ch)
                    else -> sb.append(ch)
                }
            }
            sb.append(')')
            return sb.toString()
        }
        val utf16Bytes = effective.toByteArray(StandardCharsets.UTF_16BE)
        val hex = StringBuilder(utf16Bytes.size * 2 + 6)
        hex.append("<FEFF")
        val digits = "0123456789ABCDEF"
        for (b in utf16Bytes) {
            val v = b.toInt() and 0xFF
            hex.append(digits[v ushr 4])
            hex.append(digits[v and 0x0F])
        }
        hex.append('>')
        return hex.toString()
    }

    fun writePdf(
        output: OutputStream,
        pages: List<PdfJpegPage>,
        pageSizing: PageSizing,
        title: String = "Frscan Document",
        margins: PageMargins = PageMargins.NARROW
    ): Long {
        return writePdfStreaming(
            output = output,
            pageCount = pages.size,
            pageSizing = pageSizing,
            title = title,
            margins = margins
        ) { idx -> pages[idx] }
    }

    /**
     * Streams a multi-page PDF directly to [output], invoking [pageProvider] one page at a time
     * so peak heap usage remains O(1) page regardless of document length.
     */
    fun writePdfStreaming(
        output: OutputStream,
        pageCount: Int,
        pageSizing: PageSizing,
        title: String = "Frscan Document",
        margins: PageMargins = PageMargins.NARROW,
        pageProvider: (pageIndex: Int) -> PdfJpegPage
    ): Long {
        require(pageCount > 0) { "Cannot write an empty PDF" }

        val buffered = BufferedOutputStream(output, 16 * 1024)
        var offset = 0L

        fun writeAscii(text: String) {
            val bytes = text.toByteArray(StandardCharsets.US_ASCII)
            buffered.write(bytes)
            offset += bytes.size
        }

        fun writeBytes(bytes: ByteArray) {
            buffered.write(bytes)
            offset += bytes.size
        }

        val totalObjects = 2 + pageCount * 3 + 1 // Catalog, Pages, (Page + Contents + Image) * N, Info
        val offsets = LongArray(totalObjects + 1)

        // Header + binary marker comment
        writeAscii("%PDF-1.4\n")
        val binaryComment = byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte())
        writeBytes(binaryComment)

        // Object 1: Catalog
        offsets[1] = offset
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // Object 2: Pages
        val kidsRefs = (0 until pageCount).joinToString(" ") { idx -> "${3 + idx * 3} 0 R" }
        offsets[2] = offset
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [$kidsRefs] /Count $pageCount >>\nendobj\n")

        for (idx in 0 until pageCount) {
            val page = pageProvider(idx)
            val pageObjId = 3 + idx * 3
            val contentObjId = pageObjId + 1
            val imageObjId = pageObjId + 2
            val imgName = "/Im${idx + 1}"

            val jpegMeta = inspectJpeg(page.jpegBytes)
            val imgWidth = max(1, jpegMeta?.width ?: page.pixelWidth)
            val imgHeight = max(1, jpegMeta?.height ?: page.pixelHeight)
            val bpc = jpegMeta?.bitsPerComponent ?: 8
            val (colorSpace, decodeEntry) = when (jpegMeta?.components) {
                1 -> "/DeviceGray" to ""
                4 -> "/DeviceCMYK" to if (jpegMeta.hasAdobeApp14) " /Decode [1 0 1 0 1 0 1 0]" else ""
                else -> "/DeviceRGB" to ""
            }

            val (pageW, pageH, drawW, drawH, drawX, drawY) = computePageGeometry(
                pixelW = imgWidth,
                pixelH = imgHeight,
                sizing = pageSizing,
                margins = margins
            )

            val contentStream = String.format(
                Locale.US,
                "q\n%.2f 0 0 %.2f %.2f %.2f cm\n%s Do\nQ\n",
                drawW, drawH, drawX, drawY, imgName
            )
            val contentBytes = contentStream.toByteArray(StandardCharsets.US_ASCII)

            // Page object
            offsets[pageObjId] = offset
            writeAscii(
                String.format(
                    Locale.US,
                    "%d 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.2f %.2f] /Resources << /XObject << %s %d 0 R >> >> /Contents %d 0 R >>\nendobj\n",
                    pageObjId, pageW, pageH, imgName, imageObjId, contentObjId
                )
            )

            // Contents stream object
            offsets[contentObjId] = offset
            writeAscii("$contentObjId 0 obj\n<< /Length ${contentBytes.size} >>\nstream\n")
            writeBytes(contentBytes)
            writeAscii("\nendstream\nendobj\n")

            // Image XObject (raw JPEG pass-through via /DCTDecode)
            offsets[imageObjId] = offset
            writeAscii(
                "$imageObjId 0 obj\n<< /Type /XObject /Subtype /Image /Width $imgWidth /Height $imgHeight /ColorSpace $colorSpace$decodeEntry /BitsPerComponent $bpc /Filter /DCTDecode /Length ${page.jpegBytes.size} >>\nstream\n"
            )
            writeBytes(page.jpegBytes)
            writeAscii("\nendstream\nendobj\n")
        }

        // Info object with full Unicode / Arabic title support
        val infoObjId = totalObjects
        val encodedTitle = formatPdfTextString(title)
        offsets[infoObjId] = offset
        writeAscii(
            "$infoObjId 0 obj\n<< /Producer (Frscan) /Title $encodedTitle /Creator (Frscan) /CreationDate (${formatPdfCreationDate()}) >>\nendobj\n"
        )

        // Cross-reference table
        val xrefStart = offset
        writeAscii("xref\n0 ${totalObjects + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (id in 1..totalObjects) {
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", offsets[id]))
        }

        val docId = randomTrailerIdHex()
        writeAscii(
            "trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R /Info $infoObjId 0 R /ID [<$docId> <$docId>] >>\nstartxref\n$xrefStart\n%%EOF\n"
        )
        buffered.flush()
        return offset
    }

    /**
     * Streams a 2-up PDF (two scanned pages side-by-side on each landscape sheet) in O(1) memory,
     * ideal for printing receipts, handouts, or saving paper.
     */
    fun writeTwoUpPdfStreaming(
        output: OutputStream,
        pageCount: Int,
        pageSizing: PageSizing,
        title: String = "Frscan Document",
        margins: PageMargins = PageMargins.NARROW,
        pageProvider: (pageIndex: Int) -> PdfJpegPage
    ): Long {
        require(pageCount > 0) { "Cannot write an empty PDF" }
        val sheetCount = (pageCount + 1) / 2
        val (baseW, baseH) = standardSheetPortrait(pageSizing)
        // Landscape sheet so two portrait scans sit side-by-side naturally
        val sheetW = baseH
        val sheetH = baseW
        val margin = margins.points.coerceAtLeast(12f)
        val gutter = 12f
        val slotW = (sheetW - margin * 2f - gutter) / 2f
        val slotH = sheetH - margin * 2f

        val buffered = BufferedOutputStream(output, 16 * 1024)
        var offset = 0L
        val offsets = HashMap<Int, Long>()
        var nextNum = 3
        fun writeAscii(text: String) {
            val bytes = text.toByteArray(StandardCharsets.US_ASCII)
            buffered.write(bytes)
            offset += bytes.size
        }
        fun writeBytes(bytes: ByteArray) {
            buffered.write(bytes)
            offset += bytes.size
        }

        writeAscii("%PDF-1.7\n")
        writeBytes(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
        offsets[1] = offset
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        var textFont = 0
        fun ensureTextFont(): Int {
            if (textFont != 0) return textFont
            val ids = IntArray(6) { nextNum++ }
            for ((num, body) in PdfTextLayer.fontObjects(ids)) {
                offsets[num] = offset
                writeAscii("$num 0 obj\n")
                writeBytes(body)
                writeAscii("\nendobj\n")
            }
            textFont = ids[0]
            return textFont
        }

        val kids = ArrayList<Int>(sheetCount)
        for (sheet in 0 until sheetCount) {
            val firstIdx = sheet * 2
            val secondIdx = firstIdx + 1
            val pair = if (secondIdx < pageCount) {
                listOf(pageProvider(firstIdx), pageProvider(secondIdx))
            } else {
                listOf(pageProvider(firstIdx))
            }

            val pageObjId = nextNum++
            val contentObjId = nextNum++
            kids += pageObjId

            val xObjEntries = StringBuilder()
            val contentBuilder = StringBuilder()
            var hasText = false
            val imageObjects = ArrayList<Triple<Int, PdfJpegPage, JpegMetadata?>>(pair.size)

            pair.forEachIndexed { slot, page ->
                val imgId = nextNum++
                val imgName = "/Im$slot"
                val meta = inspectJpeg(page.jpegBytes)
                val imgW = max(1, meta?.width ?: page.pixelWidth)
                val imgH = max(1, meta?.height ?: page.pixelHeight)
                imageObjects += Triple(imgId, page, meta)
                xObjEntries.append("$imgName $imgId 0 R ")

                val scale = minOf(slotW / imgW.toFloat(), slotH / imgH.toFloat())
                val drawW = imgW * scale
                val drawH = imgH * scale
                val slotOriginX = margin + slot * (slotW + gutter)
                val drawX = slotOriginX + (slotW - drawW) / 2f
                val drawY = margin + (slotH - drawH) / 2f

                contentBuilder.append(
                    String.format(Locale.US, "q\n%.2f 0 0 %.2f %.2f %.2f cm\n%s Do\nQ\n", drawW, drawH, drawX, drawY, imgName)
                )
                val textOps = page.text?.let { PdfTextLayer.contentOps(it, drawX, drawY, drawW, drawH) }.orEmpty()
                if (textOps.isNotEmpty()) {
                    hasText = true
                    contentBuilder.append(textOps)
                }
            }

            val fontRes = if (hasText) " /Font << ${PdfTextLayer.FONT_NAME} ${ensureTextFont()} 0 R >>" else ""
            offsets[pageObjId] = offset
            writeAscii(
                String.format(
                    Locale.US,
                    "%d 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.2f %.2f] /Resources << /XObject << %s>>%s >> /Contents %d 0 R >>\nendobj\n",
                    pageObjId, sheetW, sheetH, xObjEntries.toString(), fontRes, contentObjId
                )
            )
            val rawContent = contentBuilder.toString().toByteArray(StandardCharsets.US_ASCII)
            offsets[contentObjId] = offset
            if (hasText) {
                val zipped = PdfTextLayer.deflateBytes(rawContent)
                writeAscii("$contentObjId 0 obj\n<< /Filter /FlateDecode /Length ${zipped.size} >>\nstream\n")
                writeBytes(zipped)
            } else {
                writeAscii("$contentObjId 0 obj\n<< /Length ${rawContent.size} >>\nstream\n")
                writeBytes(rawContent)
            }
            writeAscii("\nendstream\nendobj\n")

            for ((imgId, page, meta) in imageObjects) {
                val imgW = max(1, meta?.width ?: page.pixelWidth)
                val imgH = max(1, meta?.height ?: page.pixelHeight)
                val bpc = meta?.bitsPerComponent ?: 8
                val (colorSpace, decodeEntry) = when (meta?.components) {
                    1 -> "/DeviceGray" to ""
                    4 -> "/DeviceCMYK" to if (meta.hasAdobeApp14) " /Decode [1 0 1 0 1 0 1 0]" else ""
                    else -> "/DeviceRGB" to ""
                }
                offsets[imgId] = offset
                writeAscii(
                    "$imgId 0 obj\n<< /Type /XObject /Subtype /Image /Width $imgW /Height $imgH /ColorSpace $colorSpace$decodeEntry /BitsPerComponent $bpc /Filter /DCTDecode /Length ${page.jpegBytes.size} >>\nstream\n"
                )
                writeBytes(page.jpegBytes)
                writeAscii("\nendstream\nendobj\n")
            }
        }

        offsets[2] = offset
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [${kids.joinToString(" ") { "$it 0 R" }}] /Count ${kids.size} >>\nendobj\n")

        val infoObjId = nextNum++
        offsets[infoObjId] = offset
        writeAscii(
            "$infoObjId 0 obj\n<< /Producer (Frscan) /Title ${formatPdfTextString(title)} /Creator (Frscan) /CreationDate (${formatPdfCreationDate()}) >>\nendobj\n"
        )
        writeXrefAndTrailer(nextNum, offsets, infoObjId, offset, ::writeAscii)
        buffered.flush()
        return offset
    }

    /** One page of a mixed export: either a JPEG image page or an original (vector) PDF page. */
    sealed interface PageContent {
        class Jpeg(val page: PdfJpegPage) : PageContent
        class Vector(val copier: PdfPageCopier, val pageIndex: Int, val extraRotation: Int) : PageContent
    }

    /**
     * Streams a PDF that mixes JPEG image pages with original vector pages copied from imported
     * PDFs ([PdfPageCopier]). Object numbers are allocated on the fly and the page tree is written
     * last, so peak memory stays at one page. Vector pages keep their own page size (no margins).
     */
    fun writeMixedPdfStreaming(
        output: OutputStream,
        pageCount: Int,
        pageSizing: PageSizing,
        title: String = "Frscan Document",
        margins: PageMargins = PageMargins.NARROW,
        pageProvider: (pageIndex: Int) -> PageContent
    ): Long {
        require(pageCount > 0) { "Cannot write an empty PDF" }

        val buffered = BufferedOutputStream(output, 16 * 1024)
        var offset = 0L
        val offsets = HashMap<Int, Long>()
        var nextNum = 3 // 1 = Catalog, 2 = Pages

        fun writeAscii(text: String) {
            val bytes = text.toByteArray(StandardCharsets.US_ASCII)
            buffered.write(bytes)
            offset += bytes.size
        }

        fun writeBytes(bytes: ByteArray) {
            buffered.write(bytes)
            offset += bytes.size
        }

        val sink = object : PdfObjectSink {
            override fun allocate(): Int = nextNum++

            override fun writeObject(num: Int, body: ByteArray) {
                offsets[num] = offset
                writeAscii("$num 0 obj\n")
                writeBytes(body)
                writeAscii("\nendobj\n")
            }

            override fun writeStreamObject(num: Int, dictBytes: ByteArray, stream: PdfStream) {
                offsets[num] = offset
                writeAscii("$num 0 obj\n")
                writeBytes(dictBytes)
                writeAscii("\nstream\n")
                val counting = object : OutputStream() {
                    override fun write(b: Int) {
                        buffered.write(b)
                        offset++
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        buffered.write(b, off, len)
                        offset += len
                    }
                }
                stream.source.copyTo(counting, stream.dataPos, stream.dataLength)
                writeAscii("\nendstream\nendobj\n")
            }
        }

        writeAscii("%PDF-1.7\n")
        writeBytes(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        offsets[1] = offset
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // The invisible-text font, written once before the first page that needs it
        var textFont = 0
        fun ensureTextFont(): Int {
            if (textFont != 0) return textFont
            val ids = IntArray(6) { sink.allocate() }
            for ((num, body) in PdfTextLayer.fontObjects(ids)) {
                offsets[num] = offset
                writeAscii("$num 0 obj\n")
                writeBytes(body)
                writeAscii("\nendobj\n")
            }
            textFont = ids[0]
            return textFont
        }

        val kids = ArrayList<Int>(pageCount)
        for (idx in 0 until pageCount) {
            when (val content = pageProvider(idx)) {
                is PageContent.Vector -> {
                    kids += content.copier.copyPage(content.pageIndex, content.extraRotation, parentNum = 2, sink = sink)
                }
                is PageContent.Jpeg -> {
                    val page = content.page
                    val pageObjId = sink.allocate()
                    val contentObjId = sink.allocate()
                    val imageObjId = sink.allocate()
                    kids += pageObjId
                    val jpegMeta = inspectJpeg(page.jpegBytes)
                    val imgWidth = max(1, jpegMeta?.width ?: page.pixelWidth)
                    val imgHeight = max(1, jpegMeta?.height ?: page.pixelHeight)
                    val bpc = jpegMeta?.bitsPerComponent ?: 8
                    val (colorSpace, decodeEntry) = when (jpegMeta?.components) {
                        1 -> "/DeviceGray" to ""
                        4 -> "/DeviceCMYK" to if (jpegMeta.hasAdobeApp14) " /Decode [1 0 1 0 1 0 1 0]" else ""
                        else -> "/DeviceRGB" to ""
                    }
                    val (pageW, pageH, drawW, drawH, drawX, drawY) = computePageGeometry(imgWidth, imgHeight, pageSizing, margins)
                    val textOps = page.text?.let { PdfTextLayer.contentOps(it, drawX, drawY, drawW, drawH) }.orEmpty()
                    val fontRes = if (textOps.isNotEmpty()) " /Font << ${PdfTextLayer.FONT_NAME} ${ensureTextFont()} 0 R >>" else ""
                    val rawContentBytes = (
                        String.format(
                            Locale.US,
                            "q\n%.2f 0 0 %.2f %.2f %.2f cm\n/Im0 Do\nQ\n",
                            drawW, drawH, drawX, drawY
                        ) + textOps
                        ).toByteArray(StandardCharsets.US_ASCII)

                    offsets[pageObjId] = offset
                    writeAscii(
                        String.format(
                            Locale.US,
                            "%d 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.2f %.2f] /Resources << /XObject << /Im0 %d 0 R >>%s >> /Contents %d 0 R >>\nendobj\n",
                            pageObjId, pageW, pageH, imageObjId, fontRes, contentObjId
                        )
                    )
                    offsets[contentObjId] = offset
                    if (textOps.isNotEmpty()) {
                        val compressed = PdfTextLayer.deflateBytes(rawContentBytes)
                        writeAscii("$contentObjId 0 obj\n<< /Filter /FlateDecode /Length ${compressed.size} >>\nstream\n")
                        writeBytes(compressed)
                    } else {
                        writeAscii("$contentObjId 0 obj\n<< /Length ${rawContentBytes.size} >>\nstream\n")
                        writeBytes(rawContentBytes)
                    }
                    writeAscii("\nendstream\nendobj\n")
                    offsets[imageObjId] = offset
                    writeAscii(
                        "$imageObjId 0 obj\n<< /Type /XObject /Subtype /Image /Width $imgWidth /Height $imgHeight /ColorSpace $colorSpace$decodeEntry /BitsPerComponent $bpc /Filter /DCTDecode /Length ${page.jpegBytes.size} >>\nstream\n"
                    )
                    writeBytes(page.jpegBytes)
                    writeAscii("\nendstream\nendobj\n")
                }
            }
        }

        offsets[2] = offset
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [${kids.joinToString(" ") { "$it 0 R" }}] /Count ${kids.size} >>\nendobj\n")

        val infoObjId = sink.allocate()
        offsets[infoObjId] = offset
        writeAscii(
            "$infoObjId 0 obj\n<< /Producer (Frscan) /Title ${formatPdfTextString(title)} /Creator (Frscan) /CreationDate (${formatPdfCreationDate()}) >>\nendobj\n"
        )

        writeXrefAndTrailer(nextNum, offsets, infoObjId, offset, ::writeAscii)
        buffered.flush()
        return offset
    }

    private fun writeXrefAndTrailer(
        size: Int,
        offsets: Map<Int, Long>,
        infoObjId: Int,
        xrefStart: Long,
        writeAscii: (String) -> Unit
    ) {
        val freeNums = (1 until size).filter { it !in offsets }
        val nextFree = HashMap<Int, Int>(freeNums.size + 1)
        if (freeNums.isEmpty()) {
            nextFree[0] = 0
        } else {
            nextFree[0] = freeNums.first()
            for (i in freeNums.indices) {
                nextFree[freeNums[i]] = if (i + 1 < freeNums.size) freeNums[i + 1] else 0
            }
        }
        writeAscii("xref\n0 $size\n")
        writeAscii(String.format(Locale.US, "%010d 65535 f \n", nextFree[0] ?: 0))
        for (id in 1 until size) {
            val off = offsets[id]
            if (off != null) {
                writeAscii(String.format(Locale.US, "%010d 00000 n \n", off))
            } else {
                writeAscii(String.format(Locale.US, "%010d 00001 f \n", nextFree[id] ?: 0))
            }
        }
        val docId = randomTrailerIdHex()
        writeAscii("trailer\n<< /Size $size /Root 1 0 R /Info $infoObjId 0 R /ID [<$docId> <$docId>] >>\nstartxref\n$xrefStart\n%%EOF\n")
    }

    private fun standardSheetPortrait(sizing: PageSizing): Pair<Float, Float> = when (sizing) {
        PageSizing.LETTER -> LETTER_WIDTH_PT to LETTER_HEIGHT_PT
        PageSizing.LEGAL -> LEGAL_WIDTH_PT to LEGAL_HEIGHT_PT
        PageSizing.A5 -> A5_WIDTH_PT to A5_HEIGHT_PT
        PageSizing.A4, PageSizing.AUTO -> A4_WIDTH_PT to A4_HEIGHT_PT
    }

    private data class PageBox(
        val pageW: Float,
        val pageH: Float,
        val drawW: Float,
        val drawH: Float,
        val drawX: Float,
        val drawY: Float
    )

    private fun computePageGeometry(
        pixelW: Int,
        pixelH: Int,
        sizing: PageSizing,
        margins: PageMargins = PageMargins.NARROW
    ): PageBox {
        if (sizing == PageSizing.AUTO) {
            // Keep short edge at A4 width so both portrait receipts and wide landscapes have sensible print scale
            var pageW: Float
            var pageH: Float
            if (pixelW > pixelH) {
                pageH = A4_WIDTH_PT
                pageW = pageH * (pixelW.toFloat() / pixelH.toFloat())
                if (pageW > PDF_MAX_DIMENSION_PT) {
                    val scale = PDF_MAX_DIMENSION_PT / pageW
                    pageW = PDF_MAX_DIMENSION_PT
                    pageH = (pageH * scale).coerceAtLeast(36f)
                }
            } else {
                pageW = A4_WIDTH_PT
                pageH = pageW * (pixelH.toFloat() / pixelW.toFloat())
                if (pageH > PDF_MAX_DIMENSION_PT) {
                    val scale = PDF_MAX_DIMENSION_PT / pageH
                    pageH = PDF_MAX_DIMENSION_PT
                    pageW = (pageW * scale).coerceAtLeast(36f)
                }
            }
            return PageBox(pageW, pageH, pageW, pageH, 0f, 0f)
        }

        val (portraitW, portraitH) = standardSheetPortrait(sizing)
        val isLandscape = pixelW > pixelH * 1.1f
        val pageW = if (isLandscape) portraitH else portraitW
        val pageH = if (isLandscape) portraitW else portraitH

        val margin = margins.points
        val availW = (pageW - margin * 2f).coerceAtLeast(36f)
        val availH = (pageH - margin * 2f).coerceAtLeast(36f)
        val scale = minOf(availW / pixelW.toFloat(), availH / pixelH.toFloat())
        val drawW = pixelW * scale
        val drawH = pixelH * scale
        val drawX = (pageW - drawW) / 2f
        val drawY = (pageH - drawH) / 2f
        return PageBox(pageW, pageH, drawW, drawH, drawX, drawY)
    }
}
