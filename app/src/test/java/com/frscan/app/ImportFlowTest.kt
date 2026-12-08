package com.frscan.app

import com.frscan.app.data.db.FrscanDatabase
import com.frscan.app.data.prefs.ImportCleanMode
import com.frscan.app.data.prefs.ImportCleanMode.Companion.rememberedAutoClean
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportStage
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.data.storage.overallFraction
import com.frscan.app.engine.CompressionPreset
import com.frscan.app.engine.ExportFormat
import com.frscan.app.engine.ExportOptions
import com.frscan.app.engine.PageFilterType
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.ui.viewmodel.ImportProgressTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportFlowTest {

    @Test
    fun migration2to3_onlyAddsNullableColumns() {
        val sql = FrscanDatabase.MIGRATION_2_3_SQL
        assertEquals(3, sql.size)
        assertTrue(sql.all { it.startsWith("ALTER TABLE `pages` ADD COLUMN") })
        assertTrue(sql.none { it.contains("NOT NULL") || it.contains("DROP") })
        assertTrue(sql.any { it.contains("`sourcePath` TEXT") })
        assertTrue(sql.any { it.contains("`pdfSourcePath` TEXT") })
        assertTrue(sql.any { it.contains("`pdfPageIndex` INTEGER") })
    }

    @Test
    fun pdfSourceGc_keepsReferencedAndRecentFiles() {
        val now = 100L * 60 * 60 * 1000
        val old = now - ScanFileStorage.ORPHAN_DIR_MIN_AGE_MS - 1
        val referenced = setOf("/s/a.pdf")
        assertFalse(ScanFileStorage.isUnreferencedPdfSource("/s/a.pdf", referenced, old, now))
        assertTrue(ScanFileStorage.isUnreferencedPdfSource("/s/b.pdf", referenced, old, now))
        // A PDF stored moments ago may belong to an import still running
        assertFalse(ScanFileStorage.isUnreferencedPdfSource("/s/b.pdf", referenced, now - 1000, now))
    }

    @Test
    fun importCleanMode_storedValuesAndRememberedChoice() {
        assertEquals(ImportCleanMode.ASK, ImportCleanMode.fromStored(null))
        assertEquals(ImportCleanMode.ASK, ImportCleanMode.fromStored("garbage"))
        assertEquals(ImportCleanMode.AUTO_CLEAN, ImportCleanMode.fromStored("AUTO_CLEAN"))
        assertEquals(ImportCleanMode.AS_IS, ImportCleanMode.fromStored("AS_IS"))
        assertNull(ImportCleanMode.ASK.rememberedAutoClean())
        assertEquals(true, ImportCleanMode.AUTO_CLEAN.rememberedAutoClean())
        assertEquals(false, ImportCleanMode.AS_IS.rememberedAutoClean())
    }

    @Test
    fun pacing_onlyDelaysPacedImportsAndNeverNegative() {
        val min = ImportProgressTracker.minVisibleMs(ImportStage.DETECTING)
        assertEquals(min - 100, ImportProgressTracker.pacingDelayMs(ImportStage.DETECTING, 100, paced = true))
        assertEquals(0L, ImportProgressTracker.pacingDelayMs(ImportStage.DETECTING, min + 50, paced = true))
        assertEquals(0L, ImportProgressTracker.pacingDelayMs(ImportStage.DETECTING, 0, paced = false))
        assertEquals(0L, ImportProgressTracker.pacingDelayMs(null, 0, paced = true))
        assertEquals(0L, ImportProgressTracker.minVisibleMs(ImportStage.RENDERING_PDF))
        // A paced auto-clean photo stays short: under three seconds of minimum display time
        val autoCleanSteps = listOf(
            ImportStage.PREPARING, ImportStage.DETECTING, ImportStage.CROPPING,
            ImportStage.ENHANCING, ImportStage.SAVING
        )
        assertTrue(autoCleanSteps.sumOf { ImportProgressTracker.minVisibleMs(it) } < 3000L)
    }

    @Test
    fun overallFraction_growsAcrossPagesAndStaysInRange() {
        val first = ImportProgress(0, 4, ImportStage.PREPARING).overallFraction()
        val firstDone = ImportProgress(0, 4, ImportStage.SAVING).overallFraction()
        val last = ImportProgress(3, 4, ImportStage.SAVING).overallFraction()
        assertTrue(first in 0f..firstDone)
        assertEquals(0.25f, firstDone, 1e-6f)
        assertEquals(1f, last, 1e-6f)
        assertEquals(0f, ImportProgress(0, 0, ImportStage.SAVING).overallFraction(), 0f)
        assertEquals(1f, ImportProgress(9, 4, ImportStage.SAVING).overallFraction(), 0f)
    }

    @Test
    fun vectorExport_onlyForUntouchedPdfPagesWithinBudget() {
        val original = ExportOptions(preset = CompressionPreset.ORIGINAL)
        val balanced = ExportOptions(preset = CompressionPreset.BALANCED)
        val f = PageFilterType.ORIGINAL

        assertTrue(PdfExportEngine.shouldExportAsVector(true, f, original, null, 50_000_000L))
        assertFalse(PdfExportEngine.shouldExportAsVector(false, f, original, null, 10L))
        // A filter changes the page look: it must export the filtered image
        assertFalse(PdfExportEngine.shouldExportAsVector(true, PageFilterType.ENHANCED, original, null, 10L))
        // Watermarks are drawn into the image
        assertFalse(
            PdfExportEngine.shouldExportAsVector(
                true, f, original.copy(watermarkEnabled = true, watermarkText = "COPY"), null, 10L
            )
        )
        // A blank watermark text means no watermark
        assertTrue(
            PdfExportEngine.shouldExportAsVector(
                true, f, original.copy(watermarkEnabled = true, watermarkText = " "), null, 10L
            )
        )
        assertFalse(PdfExportEngine.shouldExportAsVector(true, f, original.copy(format = ExportFormat.JPG), null, 10L))
        // Balanced keeps small vector pages, rasterizes huge ones (scanned PDFs)
        assertTrue(PdfExportEngine.shouldExportAsVector(true, f, balanced, null, 200_000L))
        assertFalse(
            PdfExportEngine.shouldExportAsVector(
                true, f, balanced, null, PdfExportEngine.BALANCED_VECTOR_MAX_BYTES + 1
            )
        )
        // Target-size presets: vector only when the copy fits the per-page budget
        val target = ExportOptions(preset = CompressionPreset.UNDER_1MB)
        assertTrue(PdfExportEngine.shouldExportAsVector(true, f, target, 300_000L, 120_000L))
        assertFalse(PdfExportEngine.shouldExportAsVector(true, f, target, 300_000L, 400_000L))
    }
}
