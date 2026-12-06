package com.frscan.app.engine

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.max

data class PdfJpegPage(
    val jpegBytes: ByteArray,
    val pixelWidth: Int,
    val pixelHeight: Int
)

/**
 * Pure-Kotlin, zero-dependency PDF 1.4 writer that embeds JPEG streams directly
 * using /DCTDecode without re-encoding or inflating PDF file size.
 */
object MinimalPdfWriter {

    enum class PageSizing {
        A4,
        AUTO
    }

    // Standard PDF points (72 pt/inch): A4 is 210 x 297 mm -> 595.28 x 841.89 pt
    const val A4_WIDTH_PT = 595.28f
    const val A4_HEIGHT_PT = 841.89f
    private const val A4_MARGIN_PT = 16f

    /**
     * Estimates fixed PDF object overhead so compression budgeting is deterministic.
     */
    fun estimatePdfOverheadBytes(pageCount: Int): Int {
        return 320 + pageCount * 360
    }

    fun writePdf(
        output: OutputStream,
        pages: List<PdfJpegPage>,
        pageSizing: PageSizing,
        title: String = "Frscan Document"
    ): Long {
        require(pages.isNotEmpty()) { "Cannot write an empty PDF" }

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

        val totalObjects = 2 + pages.size * 3 + 1 // Catalog, Pages, (Page + Contents + Image) * N, Info
        val offsets = LongArray(totalObjects + 1)

        // Header + binary marker comment
        writeAscii("%PDF-1.4\n")
        val binaryComment = byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte())
        writeBytes(binaryComment)

        // Object 1: Catalog
        offsets[1] = offset
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // Object 2: Pages
        val kidsRefs = (0 until pages.size).joinToString(" ") { idx -> "${3 + idx * 3} 0 R" }
        offsets[2] = offset
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [$kidsRefs] /Count ${pages.size} >>\nendobj\n")

        pages.forEachIndexed { idx, page ->
            val pageObjId = 3 + idx * 3
            val contentObjId = pageObjId + 1
            val imageObjId = pageObjId + 2
            val imgName = "/Im${idx + 1}"

            val (pageW, pageH, drawW, drawH, drawX, drawY) = computePageGeometry(
                pixelW = max(1, page.pixelWidth),
                pixelH = max(1, page.pixelHeight),
                sizing = pageSizing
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
                "$imageObjId 0 obj\n<< /Type /XObject /Subtype /Image /Width ${max(1, page.pixelWidth)} /Height ${max(1, page.pixelHeight)} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${page.jpegBytes.size} >>\nstream\n"
            )
            writeBytes(page.jpegBytes)
            writeAscii("\nendstream\nendobj\n")
        }

        // Info object
        val infoObjId = totalObjects
        val safeTitle = escapePdfLiteral(title)
        offsets[infoObjId] = offset
        writeAscii("$infoObjId 0 obj\n<< /Producer (Frscan) /Title ($safeTitle) >>\nendobj\n")

        // Cross-reference table
        val xrefStart = offset
        writeAscii("xref\n0 ${totalObjects + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (id in 1..totalObjects) {
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", offsets[id]))
        }

        writeAscii(
            "trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R /Info $infoObjId 0 R >>\nstartxref\n$xrefStart\n%%EOF\n"
        )
        buffered.flush()
        return offset
    }

    private data class PageBox(
        val pageW: Float,
        val pageH: Float,
        val drawW: Float,
        val drawH: Float,
        val drawX: Float,
        val drawY: Float
    )

    private fun computePageGeometry(pixelW: Int, pixelH: Int, sizing: PageSizing): PageBox {
        return when (sizing) {
            PageSizing.AUTO -> {
                val pageW = A4_WIDTH_PT
                val pageH = pageW * (pixelH.toFloat() / pixelW.toFloat())
                PageBox(pageW, pageH, pageW, pageH, 0f, 0f)
            }
            PageSizing.A4 -> {
                // Use landscape A4 if the scanned page is clearly landscape
                val isLandscape = pixelW > pixelH * 1.1f
                val pageW = if (isLandscape) A4_HEIGHT_PT else A4_WIDTH_PT
                val pageH = if (isLandscape) A4_WIDTH_PT else A4_HEIGHT_PT

                val availW = pageW - A4_MARGIN_PT * 2f
                val availH = pageH - A4_MARGIN_PT * 2f
                val scale = minOf(availW / pixelW.toFloat(), availH / pixelH.toFloat())
                val drawW = pixelW * scale
                val drawH = pixelH * scale
                val drawX = (pageW - drawW) / 2f
                val drawY = (pageH - drawH) / 2f
                PageBox(pageW, pageH, drawW, drawH, drawX, drawY)
            }
        }
    }

    private fun escapePdfLiteral(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch.code in 32..126) {
                when (ch) {
                    '(', ')', '\\' -> sb.append('\\').append(ch)
                    else -> sb.append(ch)
                }
            }
        }
        return sb.toString().ifBlank { "Frscan Document" }
    }
}
