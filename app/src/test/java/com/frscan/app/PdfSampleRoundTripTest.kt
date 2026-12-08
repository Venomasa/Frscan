package com.frscan.app

import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PdfJpegPage
import com.frscan.app.engine.pdf.FilePdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfPageCopier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * Real-file check for the vector export path. Drop PDFs into `app/build/pdf-samples/` (for
 * example ones made from SVG drawings); each is copied page by page into a new PDF together with
 * one JPEG page, written as `out_<name>` next to it so an external tool can compare renders.
 * Skipped when the folder holds no samples, so normal test runs need no files.
 */
class PdfSampleRoundTripTest {

    private val samplesDir = File("build/pdf-samples")

    @Test
    fun samplePdfs_copyEveryPageAsVector() {
        val samples = samplesDir.listFiles { f -> f.isFile && f.name.endsWith(".pdf") && !f.name.startsWith("out_") }
            ?.sortedBy { it.name }
            .orEmpty()
        assumeTrue("No sample PDFs in ${samplesDir.absolutePath}", samples.isNotEmpty())

        val jpeg = tinyJpeg()
        for (sample in samples) {
            PdfDocumentReader(FilePdfSource(sample)).use { reader ->
                assertFalse("${sample.name} is encrypted", reader.isEncrypted)
                val pageCount = reader.pages.size
                val copier = PdfPageCopier(reader)
                val out = File(samplesDir, "out_${sample.name}")
                FileOutputStream(out).use { stream ->
                    MinimalPdfWriter.writeMixedPdfStreaming(
                        output = stream,
                        pageCount = pageCount + 1,
                        pageSizing = MinimalPdfWriter.PageSizing.A4,
                        title = sample.nameWithoutExtension
                    ) { idx ->
                        if (idx < pageCount) {
                            // Page 1 also gets a user rotation of 90 to exercise /Rotate
                            MinimalPdfWriter.PageContent.Vector(copier, idx, if (idx == 0) 90 else 0)
                        } else {
                            MinimalPdfWriter.PageContent.Jpeg(jpeg)
                        }
                    }
                }
                // Our own reader must accept the result with every page present
                PdfDocumentReader(FilePdfSource(out)).use { written ->
                    assertFalse("${out.name} needed repair", written.wasRepaired)
                    assertEquals(pageCount + 1, written.pages.size)
                }
            }
        }
    }

    /** Uses `page.jpg` from the samples folder (a real JPEG made by the sample script). */
    private fun tinyJpeg(): PdfJpegPage {
        val file = File(samplesDir, "page.jpg")
        assumeTrue("Missing ${file.absolutePath}", file.isFile)
        val bytes = file.readBytes()
        return PdfJpegPage(bytes, readJpegSize(bytes).first, readJpegSize(bytes).second)
    }

    /** Width and height from the first SOF marker. */
    private fun readJpegSize(bytes: ByteArray): Pair<Int, Int> {
        var i = 2
        while (i + 9 < bytes.size) {
            if (bytes[i].toInt() and 0xFF != 0xFF) { i++; continue }
            val marker = bytes[i + 1].toInt() and 0xFF
            val len = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
            if (marker in 0xC0..0xC3) {
                val h = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                val w = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
                return w to h
            }
            i += 2 + len
        }
        error("No SOF marker")
    }
}
