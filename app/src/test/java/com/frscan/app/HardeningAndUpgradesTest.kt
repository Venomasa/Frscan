package com.frscan.app

import com.frscan.app.data.backup.BackupCrypto
import com.frscan.app.data.backup.BackupFormatException
import com.frscan.app.data.backup.BackupManager
import com.frscan.app.data.backup.BackupPasswordRequiredException
import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.engine.ArabicSearchNormalizer
import com.frscan.app.engine.AutoBackupPolicy
import com.frscan.app.engine.IdCardComposer
import com.frscan.app.engine.IdCardTemplate
import com.frscan.app.engine.MarkupEngine
import com.frscan.app.engine.MinimalPdfWriter
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.PageText
import com.frscan.app.engine.PageTextCleaner
import com.frscan.app.engine.PdfJpegPage
import com.frscan.app.engine.PerspectiveCropEngine
import com.frscan.app.engine.RedactEngine
import com.frscan.app.engine.SemVer
import com.frscan.app.engine.TextLine
import com.frscan.app.engine.TextWord
import com.frscan.app.engine.UpdateChecker
import com.frscan.app.engine.pdf.ByteArrayPdfSource
import com.frscan.app.engine.pdf.PdfDocumentReader
import com.frscan.app.engine.pdf.PdfEncryptor
import com.frscan.app.engine.pdf.PdfSecurityHandler
import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom

class HardeningAndUpgradesTest {

    // --- Wave 1: SemVer, UpdateChecker, RedactEngine ---

    @Test
    fun semVer_rejectsPathTraversalAndMalformedPreRelease() {
        assertNull(SemVer.parse("2.0.0-../../evil"))
        assertNull(SemVer.parse("2.0.0-alpha/beta"))
        assertNull(SemVer.parse("02.0.0"))
        assertNull(SemVer.parse("2.0.0-"))
        assertNull(SemVer.parse("2.0.0-rc..1"))
        val rc = SemVer.parse("v2.0.0-rc.1")
        val stable = SemVer.parse("v2.0.0")
        assertNotNull(rc)
        assertNotNull(stable)
        assertTrue(stable!! > rc!!)
    }

    @Test
    fun updateChecker_enforcesHostAllowlistSplitAbiAndPerAssetSha256() {
        assertTrue(UpdateChecker.isAllowedHttpsUrl("https://github.com/Venomasa/Frscan/releases/download/v2.0.0/app.apk"))
        assertTrue(UpdateChecker.isAllowedHttpsUrl("https://objects.githubusercontent.com/github-production-release-asset/foo.apk"))
        assertFalse(UpdateChecker.isAllowedHttpsUrl("http://github.com/Venomasa/Frscan/releases/download/v2.0.0/app.apk"))
        assertFalse(UpdateChecker.isAllowedHttpsUrl("https://evil.example.com/github.com/app.apk"))
        assertFalse(UpdateChecker.isAllowedHttpsUrl("https://github.com.evil.com/app.apk"))

        val assets = JSONArray(
            """
            [
              {"name": "Frscan-v2.0.0-armeabi-v7a.apk", "browser_download_url": "https://github.com/Venomasa/Frscan/releases/download/v2.0.0/Frscan-v2.0.0-armeabi-v7a.apk", "size": 9000000},
              {"name": "Frscan-v2.0.0-arm64-v8a.apk", "browser_download_url": "https://github.com/Venomasa/Frscan/releases/download/v2.0.0/Frscan-v2.0.0-arm64-v8a.apk", "size": 9500000},
              {"name": "Frscan-v2.0.0.apk", "browser_download_url": "https://github.com/Venomasa/Frscan/releases/download/v2.0.0/Frscan-v2.0.0.apk", "size": 11500000}
            ]
            """.trimIndent()
        )
        val arm64 = UpdateChecker.selectApkAsset(assets, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("Frscan-v2.0.0-arm64-v8a.apk", arm64?.name)
        val universal = UpdateChecker.selectApkAsset(assets, listOf("x86_64"))
        assertEquals("Frscan-v2.0.0.apk", universal?.name)

        val body = """
            Frscan-v2.0.0-arm64-v8a.apk: `aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa`
            Frscan-v2.0.0-armeabi-v7a.apk: `bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb`
        """.trimIndent()
        assertEquals(
            "a".repeat(64),
            UpdateChecker.extractSha256(body, "Frscan-v2.0.0-arm64-v8a.apk")
        )
        assertEquals(
            "b".repeat(64),
            UpdateChecker.extractSha256(body, "Frscan-v2.0.0-armeabi-v7a.apk")
        )
        assertEquals("Frscan-2.0.0.apk", UpdateChecker.safeApkFileName("2.0.0", null))
        assertEquals("Frscan_evil.apk", UpdateChecker.safeApkFileName("2.0.0", "../../Frscan/evil.apk").replace(Regex("_+"), "_"))
    }

    @Test
    fun redactEngine_outwardBoundsCoverFractionalEdges() {
        val b = RedactEngine.computeOutwardPixelBounds(
            NormalizedRect(0.105f, 0.205f, 0.305f, 0.405f),
            width = 1000,
            height = 1000,
            marginPx = 2
        )
        assertEquals(103, b[0])
        assertEquals(203, b[1])
        assertEquals(307, b[2])
        assertEquals(407, b[3])
    }

    // --- Wave 2: PerspectiveCropEngine & MarkupEngine ---

    @Test
    fun perspectiveCrop_projectiveAspectRatioAndAffineFallback() {
        // Pure axis-aligned rectangle (affine/parallel edges) -> exact Euclidean ratio 0.707 (A4)
        val a4 = PerspectiveCropEngine.estimateProjectiveAspectRatio(
            tlX = 100f, tlY = 100f,
            trX = 807f, trY = 100f,
            brX = 807f, brY = 1100f,
            blX = 100f, blY = 1100f,
            imgW = 1000f, imgH = 1200f
        )
        assertEquals(707f / 1000f, a4, 0.02f)

        // Foreshortened trapezoid: top edge narrower than bottom edge -> recovered aspect ratio
        // must stay finite and reasonable (smaller width/height than naive top-vs-side foreshortened ratio).
        val tilted = PerspectiveCropEngine.estimateProjectiveAspectRatio(
            tlX = 240f, tlY = 180f,
            trX = 760f, trY = 180f,
            brX = 900f, brY = 900f,
            blX = 100f, blY = 900f,
            imgW = 1000f, imgH = 1200f
        )
        assertTrue("Expected finite positive aspect ratio, got $tilted", tilted.isFinite() && tilted in 0.4f..1.4f)
    }

    @Test
    fun markupEngine_highlighterMultiplyColorStaysOpaquePastel() {
        val yellow = MarkupEngine.highlighterMultiplyColor(0xFFFDE047.toInt(), strength = 0.55f)
        assertEquals(0xFF, (yellow ushr 24) and 0xFF)
        val r = (yellow ushr 16) and 0xFF
        val g = (yellow ushr 8) and 0xFF
        val b = yellow and 0xFF
        assertTrue(r >= 250)
        assertTrue(g >= 235)
        assertTrue(b in 140..170)
    }

    // --- Wave 3: PDF, Encryption, Table TSV, Multi-Column, 2-Up, ID Card ---

    @Test
    fun pdfEncryptor_roundTripsArabicPasswordAndValidFreeList() {
        val tinyJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08, 0x00, 0x10, 0x00, 0x10, 0x03,
            0x01, 0x11, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
            0xFF.toByte(), 0xD9.toByte()
        )
        val plainOut = ByteArrayOutputStream()
        MinimalPdfWriter.writePdf(
            pages = listOf(PdfJpegPage(tinyJpeg, 16, 16)),
            output = plainOut,
            pageSizing = MinimalPdfWriter.PageSizing.LETTER,
            margins = MinimalPdfWriter.PageMargins.STANDARD,
            title = "Test Letter"
        )
        val plainBytes = plainOut.toByteArray()
        val plainAscii = String(plainBytes, Charsets.ISO_8859_1)
        assertTrue(plainAscii.contains("/MediaBox [0 0 612.00 792.00]"))
        assertTrue(plainAscii.contains("0000000000 65535 f"))

        // Encrypt with Arabic UTF-8 password and decrypt back via PdfDocumentReader
        val plainFile = File.createTempFile("frscan_plain_", ".pdf")
        val encFile = File.createTempFile("frscan_enc_", ".pdf")
        try {
            plainFile.writeBytes(plainBytes)
            val password = "كلمة-مرور-٢٠٢٦"
            assertTrue(PdfSecurityHandler.prepareR6Password(password).size <= 127)
            PdfEncryptor.encrypt(plainFile, encFile, password)
            val encBytes = encFile.readBytes()

            PdfDocumentReader(ByteArrayPdfSource(encBytes), password).use { reader ->
                assertEquals(1, reader.pages.size)
                assertTrue(reader.isEncrypted)
                assertFalse(reader.needsPassword)
            }
            PdfDocumentReader(ByteArrayPdfSource(encBytes), "wrong").use { reader ->
                assertTrue(reader.isEncrypted)
                assertTrue(reader.needsPassword)
            }
        } finally {
            plainFile.delete()
            encFile.delete()
        }
    }

    @Test
    fun pdfWriter_twoUpCombinesThreePagesIntoTwoLandscapeSheets() {
        val tinyJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08, 0x00, 0x20, 0x00, 0x10, 0x03,
            0x01, 0x11, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
            0xFF.toByte(), 0xD9.toByte()
        )
        val out = ByteArrayOutputStream()
        MinimalPdfWriter.writeTwoUpPdfStreaming(
            pageCount = 3,
            pageProvider = { PdfJpegPage(tinyJpeg, 16, 32) },
            output = out,
            pageSizing = MinimalPdfWriter.PageSizing.A4,
            margins = MinimalPdfWriter.PageMargins.NARROW,
            title = "Two Up"
        )
        val pdfBytes = out.toByteArray()
        PdfDocumentReader(ByteArrayPdfSource(pdfBytes)).use { reader ->
            assertEquals(2, reader.pages.size)
        }
        val ascii = String(pdfBytes, Charsets.ISO_8859_1)
        assertTrue("Expected landscape A4 MediaBox", ascii.contains("/MediaBox [0 0 841.89 595.28]"))
    }

    @Test
    fun pdfWriter_inspectJpegHandlesLateApp14AndRejectsNon8Bit() {
        // 8-bit 4-component SOF0 (length = 8 + 4*3 = 20 = 0x14) followed by Adobe APP14 before SOS
        val lateApp14 = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(), 0x00, 0x14, 0x08, 0x00, 0x20, 0x00, 0x10, 0x04,
            0x01, 0x11, 0x00, 0x02, 0x11, 0x00, 0x03, 0x11, 0x00, 0x04, 0x11, 0x00,
            0xFF.toByte(), 0xEE.toByte(), 0x00, 0x0E,
            'A'.code.toByte(), 'd'.code.toByte(), 'o'.code.toByte(), 'b'.code.toByte(), 'e'.code.toByte(),
            0x00, 0x64, 0x00, 0x00, 0x00, 0x00, 0x02,
            0xFF.toByte(), 0xDA.toByte()
        )
        val meta = MinimalPdfWriter.inspectJpeg(lateApp14)
        assertNotNull(meta)
        assertEquals(16, meta!!.width)
        assertEquals(32, meta.height)
        assertEquals(4, meta.components)
        assertTrue(meta.hasAdobeApp14)

        // 12-bit 3-component SOF1 (length = 8 + 3*3 = 17 = 0x11) should be rejected
        val twelveBit = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC1.toByte(), 0x00, 0x11, 0x0C, 0x00, 0x20, 0x00, 0x10, 0x03,
            0x01, 0x11, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
            0xFF.toByte(), 0xD9.toByte()
        )
        assertNull(MinimalPdfWriter.inspectJpeg(twelveBit))
    }

    @Test
    fun pageText_detectsTablesAndFormatsTsvAndCleansArabicDigits() {
        val page = PageText(
            lines = listOf(
                TextLine(
                    listOf(
                        TextWord("Item", 0.05f, 0.10f, 0.14f, 0.13f, 95),
                        TextWord("Qty", 0.45f, 0.10f, 0.52f, 0.13f, 95),
                        TextWord("Price", 0.78f, 0.10f, 0.88f, 0.13f, 95)
                    )
                ),
                TextLine(
                    listOf(
                        TextWord("Paper", 0.05f, 0.16f, 0.16f, 0.19f, 95),
                        TextWord("2", 0.45f, 0.16f, 0.48f, 0.19f, 95),
                        TextWord("50.00", 0.78f, 0.16f, 0.88f, 0.19f, 95)
                    )
                ),
                TextLine(
                    listOf(
                        TextWord("Ink", 0.05f, 0.22f, 0.12f, 0.25f, 95),
                        TextWord("1", 0.45f, 0.22f, 0.48f, 0.25f, 95),
                        TextWord("120.00", 0.78f, 0.22f, 0.90f, 0.25f, 95)
                    )
                )
            )
        )
        assertTrue(page.looksTabular())
        val tsv = page.toTableTsv()
        assertEquals("Item\tQty\tPrice\nPaper\t2\t50.00\nInk\t1\t120.00", tsv)

        // Arabic-Indic low-confidence noise digits are dropped on an Arabic page while high-confidence
        // digits and Arabic letters stay intact.
        val arabicPage = PageText(
            lines = listOf(
                TextLine(
                    listOf(
                        TextWord("فاتورة", 0.1f, 0.1f, 0.2f, 0.13f, 92),
                        TextWord("العميل", 0.25f, 0.1f, 0.35f, 0.13f, 90),
                        TextWord("١٢٣", 0.4f, 0.1f, 0.45f, 0.13f, 88),
                        TextWord("٤٥", 0.5f, 0.1f, 0.55f, 0.13f, 30)
                    )
                )
            )
        )
        val cleaned = PageTextCleaner.clean(arabicPage)
        assertEquals("فاتورة العميل ١٢٣", cleaned.plainText())
    }

    @Test
    fun idCardComposer_templatesRespectPhysicalProportions() {
        val large = IdCardComposer.computeIdCardA4Rects(template = IdCardTemplate.LARGE_A4)
        val actual = IdCardComposer.computeIdCardA4Rects(template = IdCardTemplate.ACTUAL_1_TO_1)
        val passport = IdCardComposer.computeIdCardA4Rects(template = IdCardTemplate.PASSPORT_ID3)

        // 1:1 physical ID-1 (85.6mm / 210mm * 1654px ~= 674px) must be smaller than Large A4
        assertTrue(actual.frontRect.width in 660..690)
        assertTrue(actual.frontRect.width < large.frontRect.width)
        assertTrue(passport.frontRect.width in 970..1000)
        // Front and back never overlap
        assertTrue(actual.frontRect.bottom < actual.backRect.top)
        assertTrue(passport.frontRect.bottom < passport.backRect.top)
    }

    // --- Wave 4: ArabicSearchNormalizer, Room v5 SQL, BackupCrypto, AutoBackupPolicy ---

    @Test
    fun arabicSearchNormalizer_unifiesFormsAndBuildsSafeFtsPrefixQuery() {
        assertEquals("احمد ابراهيم فاتوره 2026", ArabicSearchNormalizer.normalize("أَحْمَد إبرَاهِيم فَاتُورَة ٢٠٢٦"))
        assertEquals("علي", ArabicSearchNormalizer.normalize("على"))
        assertEquals("فاتوره* 2026* اصل*", ArabicSearchNormalizer.toFtsPrefixQuery("فاتورة \"٢٠٢٦\" (أصل) OR NOT"))
        assertEquals("", ArabicSearchNormalizer.toFtsPrefixQuery("   \"\" --- ***   "))
    }

    @Test
    fun roomMigration4To5_containsCompositeIndexesFtsTriggersAndTags() {
        val sql = FrscanDatabase.MIGRATION_4_5_SQL.joinToString("\n")
        assertTrue(sql.contains("index_documents_deletedAt_isPinned_updatedAt"))
        assertTrue(sql.contains("CREATE VIRTUAL TABLE IF NOT EXISTS `page_ocr_fts` USING FTS4"))
        assertTrue(sql.contains("room_fts_content_sync_page_ocr_fts_AFTER_INSERT"))
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS `tags`"))
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS `document_tags`"))
    }

    @Test
    fun backupCrypto_roundTripsMultiChunkRejectsWrongPasswordAndTamper() {
        // 150 KB spans 3 x 64 KB chunks
        val payload = ByteArray(150_000) { i -> (i * 31 + 7).toByte() }
        val encBuf = ByteArrayOutputStream()
        BackupCrypto.encryptingOutputStream(encBuf, "Secret-Pass-١٢٣", SecureRandom(), iterations = 15_000).use { out ->
            out.write(payload)
        }
        val cipherBytes = encBuf.toByteArray()
        assertTrue(BackupCrypto.isEncryptedHeader(cipherBytes))

        // Valid decrypt matches byte-for-byte
        val decrypted = BackupCrypto.decryptingInputStream(ByteArrayInputStream(cipherBytes), "Secret-Pass-١٢٣").use {
            it.readBytes()
        }
        assertArrayEquals(payload, decrypted)

        // Wrong password throws BackupPasswordRequiredException(wrongPassword = true)
        var wrongPwdCaught = false
        try {
            BackupCrypto.decryptingInputStream(ByteArrayInputStream(cipherBytes), "wrong-password").use { it.readBytes() }
        } catch (e: BackupPasswordRequiredException) {
            wrongPwdCaught = e.wrongPassword
        }
        assertTrue("Expected BackupPasswordRequiredException(wrongPassword=true)", wrongPwdCaught)

        // Truncation after first chunk must fail (final-chunk AAD flag protection)
        val truncated = cipherBytes.copyOf(BackupCrypto.HEADER_LEN + 1 + 4 + 65536 + 16)
        var truncCaught = false
        try {
            BackupCrypto.decryptingInputStream(ByteArrayInputStream(truncated), "Secret-Pass-١٢٣").use { it.readBytes() }
        } catch (_: BackupFormatException) {
            truncCaught = true
        }
        assertTrue("Expected truncation to throw BackupFormatException", truncCaught)
    }

    @Test
    fun backupManager_allowsSignatureEntryAndRejectsTraversal() {
        assertTrue(BackupManager.isSafeEntryName("manifest.json"))
        assertTrue(BackupManager.isSafeEntryName("signature.png"))
        assertTrue(BackupManager.isSafeEntryName("files/42.jpg"))
        assertTrue(BackupManager.isSafeEntryName("pdf/7.pdf"))
        assertFalse(BackupManager.isSafeEntryName("../secret.txt"))
        assertFalse(BackupManager.isSafeEntryName("files/../0.jpg"))
    }

    @Test
    fun autoBackupPolicy_handlesSafDuplicateCopySuffixes() {
        val names = listOf(
            "Frscan-auto-backup-2026-03-14-0905.zip",
            "Frscan-auto-backup-2026-03-14-0905 (1).zip",
            "Frscan-auto-backup-2026-03-13-0905.zip",
            "Frscan-auto-backup-2026-03-12-0905.zip",
            "MyManualBackup.zip"
        )
        // Keeps the 3 newest: 03-14 (1), 03-14, 03-13 -> deletes 03-12 only, never MyManualBackup.zip
        assertEquals(
            listOf("Frscan-auto-backup-2026-03-12-0905.zip"),
            AutoBackupPolicy.toDelete(names, keep = 3)
        )
    }
}
