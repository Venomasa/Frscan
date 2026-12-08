package com.frscan.app

import com.frscan.app.data.backup.BackupManager
import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.prefs.DocumentSort
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.engine.DocumentSorting
import com.frscan.app.engine.Markup
import com.frscan.app.engine.MarkupEngine
import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.NPoint
import com.frscan.app.engine.PdfJpegPage
import com.frscan.app.engine.pdf.FilePdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfEncryptor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.hypot

class V170FeaturesTest {

    private fun writeSamplePdf(file: File, title: String) {
        val jpeg1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val jpeg2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x03, 0x04, 0x05, 0xFF.toByte(), 0xD9.toByte())
        FileOutputStream(file).use { out ->
            MinimalPdfWriter.writePdf(
                output = out,
                pages = listOf(
                    PdfJpegPage(jpegBytes = jpeg1, pixelWidth = 1200, pixelHeight = 1600),
                    PdfJpegPage(jpegBytes = jpeg2, pixelWidth = 1600, pixelHeight = 1100)
                ),
                pageSizing = MinimalPdfWriter.PageSizing.A4,
                title = title
            )
        }
    }

    @Test
    fun pdfEncryptor_locksAndOpensOnlyWithThePassword() {
        val dir = File("build/v170-test").apply { mkdirs() }
        val plain = File(dir, "plain.pdf")
        val locked = File(dir, "locked.pdf")
        writeSamplePdf(plain, "Secret Title Marker")

        val written = PdfEncryptor.encrypt(plain, locked, "pass word 1")
        assertEquals(locked.length(), written)

        val raw = String(locked.readBytes(), StandardCharsets.ISO_8859_1)
        assertTrue(raw.contains("/V 5") && raw.contains("/R 6") && raw.contains("/AESV3"))
        assertFalse("title must not be readable without the password", raw.contains("Secret Title Marker"))

        PdfDocumentReader(FilePdfSource(locked), null).use {
            assertTrue(it.isEncrypted)
            assertTrue(it.needsPassword)
        }
        PdfDocumentReader(FilePdfSource(locked), "wrong").use { assertTrue(it.needsPassword) }
        PdfDocumentReader(FilePdfSource(locked), "pass word 1").use {
            assertFalse(it.needsPassword)
            assertEquals(2, it.pages.size)
        }
    }

    /**
     * Encrypts every sample in `app/build/v170-test/real/` (if any) as `locked_<name>` so an
     * outside reader can compare the pages; also checks the page count survives with the password.
     */
    @Test
    fun pdfEncryptor_realSamplesKeepTheirPages() {
        val dir = File("build/v170-test/real")
        val samples = dir.listFiles { f -> f.isFile && f.name.endsWith(".pdf") && !f.name.startsWith("locked_") }
            ?.sortedBy { it.name }
            .orEmpty()
        assumeTrue("No samples in ${dir.absolutePath}", samples.isNotEmpty())
        for (sample in samples) {
            val out = File(dir, "locked_${sample.name}")
            PdfEncryptor.encrypt(sample, out, "secret")
            val plainPages = PdfDocumentReader(FilePdfSource(sample)).use { it.pages.size }
            PdfDocumentReader(FilePdfSource(out), null).use { assertTrue(sample.name, it.needsPassword) }
            PdfDocumentReader(FilePdfSource(out), "secret").use {
                assertFalse(sample.name, it.needsPassword)
                assertEquals(sample.name, plainPages, it.pages.size)
            }
        }
    }

    @Test
    fun pdfEncryptor_refusesAlreadyEncryptedInput() {
        val dir = File("build/v170-test").apply { mkdirs() }
        val plain = File(dir, "plain2.pdf")
        val locked = File(dir, "locked2.pdf")
        writeSamplePdf(plain, "Doc")
        PdfEncryptor.encrypt(plain, locked, "a")
        val again = runCatching { PdfEncryptor.encrypt(locked, File(dir, "locked3.pdf"), "b") }
        assertTrue(again.isFailure)
    }

    @Test
    fun pdfEncryptor_encryptedLengthMatchesAesCbcWithIv() {
        assertEquals(32L, PdfEncryptor.encryptedLength(0))
        assertEquals(32L, PdfEncryptor.encryptedLength(15))
        assertEquals(48L, PdfEncryptor.encryptedLength(16))
        assertEquals(48L, PdfEncryptor.encryptedLength(31))
    }

    @Test
    fun trashDaysLeft_roundsUpAndStopsAtZero() {
        val day = 24L * 60L * 60L * 1000L
        val deletedAt = 1_000_000L
        assertEquals(30, DocumentRepository.trashDaysLeft(deletedAt, deletedAt))
        assertEquals(30, DocumentRepository.trashDaysLeft(deletedAt, deletedAt + 1))
        assertEquals(29, DocumentRepository.trashDaysLeft(deletedAt, deletedAt + day))
        assertEquals(1, DocumentRepository.trashDaysLeft(deletedAt, deletedAt + 30 * day - 1))
        assertEquals(0, DocumentRepository.trashDaysLeft(deletedAt, deletedAt + 30 * day))
        assertEquals(0, DocumentRepository.trashDaysLeft(deletedAt, deletedAt + 40 * day))
    }

    private fun doc(id: Long, title: String, created: Long, updated: Long, pinned: Boolean = false) =
        DocumentWithMeta(
            id = id, title = title, folderId = null, createdAt = created, updatedAt = updated,
            isIdCard = false, pageCount = 1, coverThumbPath = null, coverUpdatedAt = 0L, isPinned = pinned
        )

    @Test
    fun documentSorting_pinnedFirstThenChosenOrder() {
        val docs = listOf(
            doc(1, "beta", created = 10, updated = 50),
            doc(2, "Alpha", created = 30, updated = 20),
            doc(3, "gamma", created = 20, updated = 40, pinned = true),
            doc(4, "delta", created = 5, updated = 10)
        )
        fun ids(sort: DocumentSort, sizes: Map<Long, Long> = emptyMap()) =
            DocumentSorting.sort(docs, sort, sizes, Locale.ENGLISH).map { it.id }

        assertEquals(listOf(3L, 1L, 2L, 4L), ids(DocumentSort.UPDATED))
        assertEquals(listOf(3L, 2L, 1L, 4L), ids(DocumentSort.NAME))
        assertEquals(listOf(3L, 4L, 1L, 2L), ids(DocumentSort.OLDEST))
        assertEquals(listOf(3L, 2L, 4L, 1L), ids(DocumentSort.SIZE, mapOf(1L to 5L, 2L to 900L, 4L to 60L)))
    }

    @Test
    fun documentSort_fromStoredFallsBackToUpdated() {
        assertEquals(DocumentSort.NAME, DocumentSort.fromStored("NAME"))
        assertEquals(DocumentSort.UPDATED, DocumentSort.fromStored(null))
        assertEquals(DocumentSort.UPDATED, DocumentSort.fromStored("bogus"))
    }

    @Test
    fun arrowHead_wingsSitBehindTheTipAtHeadLength() {
        val wings = MarkupEngine.arrowHead(0f, 0f, 100f, 0f, headLength = 20f)
        // both wings are behind the tip (x < 100) and mirror each other across the shaft
        assertTrue(wings[0] < 100f && wings[2] < 100f)
        assertEquals(wings[0], wings[2], 0.001f)
        assertEquals(-wings[1], wings[3], 0.001f)
        assertEquals(20f, hypot(wings[0] - 100f, wings[1]), 0.01f)
        assertEquals(20f, hypot(wings[2] - 100f, wings[3]), 0.01f)
    }

    @Test
    fun signatureRect_isCenteredAndKeepsAspect() {
        val sig = Markup.Signature(
            center = NPoint(0.5f, 0.25f), widthFraction = 0.4f, aspect = 0.5f, path = "x", argb = 0
        )
        val r = MarkupEngine.signatureRect(sig, 1000f, 2000f)
        assertArrayEquals(floatArrayOf(300f, 400f, 700f, 600f), r, 0.001f)
        assertTrue(MarkupEngine.isUsableArrow(NPoint(0f, 0f), NPoint(0.1f, 0f)))
        assertFalse(MarkupEngine.isUsableArrow(NPoint(0.5f, 0.5f), NPoint(0.505f, 0.5f)))
    }

    @Test
    fun backupEntryNames_rejectPathTraversal() {
        assertTrue(BackupManager.isSafeEntryName("manifest.json"))
        assertTrue(BackupManager.isSafeEntryName("files/12.jpg"))
        assertTrue(BackupManager.isSafeEntryName("pdf/3.pdf"))
        assertFalse(BackupManager.isSafeEntryName("../files/1.jpg"))
        assertFalse(BackupManager.isSafeEntryName("files/../../x.jpg"))
        assertFalse(BackupManager.isSafeEntryName("/files/1.jpg"))
        assertFalse(BackupManager.isSafeEntryName("files/1.jpg.exe"))
        assertFalse(BackupManager.isSafeEntryName("files\\1.jpg"))
    }

    @Test
    fun migration3to4_addsColumnsWithoutTouchingData() {
        val sql = FrscanDatabase.MIGRATION_3_4_SQL
        assertEquals(2, sql.size)
        assertTrue(sql.all { it.startsWith("ALTER TABLE `documents` ADD COLUMN") })
        assertTrue(sql[0].contains("`isPinned` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(sql[1].contains("`deletedAt` INTEGER"))
        assertFalse(sql.any { it.contains("DROP ", ignoreCase = true) || it.contains("DELETE FROM", ignoreCase = true) })
    }
}
