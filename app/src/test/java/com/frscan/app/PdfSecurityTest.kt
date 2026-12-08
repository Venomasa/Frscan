package com.frscan.app

import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.PdfImportEngine
import com.frscan.app.engine.pdf.FilePdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfPageCopier
import com.frscan.app.engine.pdf.PdfSecurityHandler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

class PdfSecurityTest {

    @Test
    fun rc4_matchesPublishedTestVectors() {
        fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }
        assertEquals("BBF316E8D940AF0AD3", hex(PdfSecurityHandler.rc4("Key".toByteArray(), "Plaintext".toByteArray())))
        assertEquals("1021BF0420", hex(PdfSecurityHandler.rc4("Wiki".toByteArray(), "pedia".toByteArray())))
        // RC4 is symmetric
        val data = ByteArray(300) { it.toByte() }
        val key = "frscan".toByteArray()
        assertArrayEquals(data, PdfSecurityHandler.rc4(key, PdfSecurityHandler.rc4(key, data)))
    }

    @Test
    fun freeSpaceGuard_keepsMarginForTheSecondCopy() {
        val margin = PdfImportEngine.MIN_FREE_BYTES_AFTER_IMPORT
        assertTrue(PdfImportEngine.hasRoomForNextPage(margin * 3, 0L))
        assertTrue(PdfImportEngine.hasRoomForNextPage(margin * 3, margin))
        assertFalse(PdfImportEngine.hasRoomForNextPage(margin * 3, margin * 2))
        assertFalse(PdfImportEngine.hasRoomForNextPage(margin, 0L))
    }

    /**
     * Real encrypted files in `app/build/pdf-samples/encrypted/` (user password "secret", owner
     * password "owner"; names starting with "ownerOnly" have no user password). Each is opened,
     * checked against wrong passwords and written as an unlocked `out_<name>` for comparison.
     */
    @Test
    fun encryptedSamples_unlockWithUserOrOwnerPassword() {
        val dir = File("build/pdf-samples/encrypted")
        val samples = dir.listFiles { f -> f.isFile && f.name.endsWith(".pdf") && !f.name.startsWith("out_") }
            ?.sortedBy { it.name }
            .orEmpty()
        assumeTrue("No encrypted samples in ${dir.absolutePath}", samples.isNotEmpty())

        for (sample in samples) {
            val ownerOnly = sample.name.startsWith("ownerOnly")
            open(sample, null).use { r ->
                assertTrue("${sample.name} should be encrypted", r.isEncrypted)
                assertEquals("${sample.name} needsPassword without a password", !ownerOnly, r.needsPassword)
            }
            if (!ownerOnly) {
                open(sample, "wrong").use { assertTrue("${sample.name} opened with a wrong password", it.needsPassword) }
            }
            open(sample, "owner").use { assertFalse("${sample.name} owner password", it.needsPassword) }

            open(sample, if (ownerOnly) null else "secret").use { reader ->
                assertFalse("${sample.name} user password", reader.needsPassword)
                val pageCount = reader.pages.size
                assertTrue(pageCount > 0)
                val copier = PdfPageCopier(reader)
                val out = File(dir, "out_${sample.name}")
                FileOutputStream(out).use { stream ->
                    MinimalPdfWriter.writeMixedPdfStreaming(
                        output = stream,
                        pageCount = pageCount,
                        pageSizing = MinimalPdfWriter.PageSizing.AUTO,
                        title = sample.nameWithoutExtension
                    ) { idx -> MinimalPdfWriter.PageContent.Vector(copier, idx, 0) }
                }
                open(out, null).use { unlocked ->
                    assertFalse("${out.name} still encrypted", unlocked.isEncrypted)
                    assertFalse("${out.name} needed repair", unlocked.wasRepaired)
                    assertEquals(pageCount, unlocked.pages.size)
                }
            }
        }
    }

    private fun open(file: File, password: String?) = PdfDocumentReader(FilePdfSource(file), password)
}
