package com.frscan.app

import androidx.exifinterface.media.ExifInterface
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.BookSplitEngine
import com.frscan.app.engine.IdCardComposer
import com.frscan.app.engine.IdCardRect
import com.frscan.app.engine.NormalizedQuad
import com.frscan.app.engine.PdfExportEngine
import com.frscan.app.engine.PerspectiveCropEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineLogicTest {

    @Test
    fun idCardLayout_fitsInsideA4WithoutOverlapAndPreservesIsoRatio() {
        val layout = IdCardComposer.computeIdCardA4Rects(
            pageWidth = IdCardComposer.A4_WIDTH_PX,
            pageHeight = IdCardComposer.A4_HEIGHT_PX
        )
        val front = layout.frontRect
        val back = layout.backRect

        // Both inside A4 bounds
        assertTrue(front.left > 0)
        assertTrue(front.top > 0)
        assertTrue(front.right < IdCardComposer.A4_WIDTH_PX)
        assertTrue(back.bottom < IdCardComposer.A4_HEIGHT_PX)

        // Strictly stacked with gap (no overlap)
        assertTrue(back.top > front.bottom)

        // Centered horizontally and equal dimensions
        assertEquals(front.width, back.width)
        assertEquals(front.height, back.height)

        // ISO/IEC 7810 ID-1 ratio (~1.5858)
        val ratio = front.width.toFloat() / front.height.toFloat()
        assertEquals(IdCardComposer.ID_CARD_ASPECT_RATIO, ratio, 0.02f)
    }

    @Test
    fun compressionBudget_splitsTargetAcrossPagesSafely() {
        val budget1Page = PdfExportEngine.computePerPageBudgetBytes(targetKb = 500, pageCount = 1)
        val budget10Pages = PdfExportEngine.computePerPageBudgetBytes(targetKb = 500, pageCount = 10)

        assertTrue(budget1Page > 450_000L)
        assertTrue(budget10Pages in 40_000L..55_000L)

        // Even extreme page count never drops below readable floor
        val budgetExtreme = PdfExportEngine.computePerPageBudgetBytes(targetKb = 100, pageCount = 200)
        assertTrue(budgetExtreme > 0L)
    }

    @Test
    fun sanitizeFileName_preservesArabicAndStripsUnsafeCharacters() {
        assertEquals("بطاقة_الرقم_ القومي", PdfExportEngine.sanitizeFileName("بطاقة/الرقم: القومي*?"))
        assertEquals("Frscan_Document", PdfExportEngine.sanitizeFileName("   ///...   "))
    }

    @Test
    fun autoDocumentDetector_validatesQuadGeometryProperly() {
        val validTiltedPaper = NormalizedQuad(
            topLeftX = 0.12f, topLeftY = 0.10f,
            topRightX = 0.88f, topRightY = 0.14f,
            bottomRightX = 0.90f, bottomRightY = 0.86f,
            bottomLeftX = 0.10f, bottomLeftY = 0.84f
        )
        assertTrue(AutoDocumentDetector.isValidDocumentQuad(validTiltedPaper))

        val fullBleedAlreadyCropped = NormalizedQuad(
            topLeftX = 0.01f, topLeftY = 0.01f,
            topRightX = 0.99f, topRightY = 0.01f,
            bottomRightX = 0.99f, bottomRightY = 0.99f,
            bottomLeftX = 0.01f, bottomLeftY = 0.99f
        )
        assertFalse(AutoDocumentDetector.isValidDocumentQuad(fullBleedAlreadyCropped))

        val tinyNoise = NormalizedQuad(
            topLeftX = 0.40f, topLeftY = 0.40f,
            topRightX = 0.55f, topRightY = 0.40f,
            bottomRightX = 0.55f, bottomRightY = 0.55f,
            bottomLeftX = 0.40f, bottomLeftY = 0.55f
        )
        assertFalse(AutoDocumentDetector.isValidDocumentQuad(tinyNoise))

        val crossedBowtie = NormalizedQuad(
            topLeftX = 0.15f, topLeftY = 0.15f,
            topRightX = 0.85f, topRightY = 0.85f,
            bottomRightX = 0.85f, bottomRightY = 0.15f,
            bottomLeftX = 0.15f, bottomLeftY = 0.85f
        )
        assertFalse(AutoDocumentDetector.isValidDocumentQuad(crossedBowtie))
    }

    @Test
    fun portraitExifLock_preventsUpsideDown180Flip() {
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_90,
            ScanFileStorage.normalizePortraitExif(ExifInterface.ORIENTATION_ROTATE_270, lockPortrait = true)
        )
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL,
            ScanFileStorage.normalizePortraitExif(ExifInterface.ORIENTATION_ROTATE_180, lockPortrait = true)
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            ScanFileStorage.normalizePortraitExif(ExifInterface.ORIENTATION_ROTATE_270, lockPortrait = false)
        )
    }

    @Test
    fun perspectiveCrop_rejectsFlippedOrConcaveQuadsAndPreservesAspectOnClamp() {
        val valid = NormalizedQuad(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        assertTrue(PerspectiveCropEngine.isValidClockwiseConvexQuad(valid))

        // Horizontally mirrored quad (topLeft > topRight) must be rejected
        val mirrored = NormalizedQuad(0.9f, 0.1f, 0.1f, 0.1f, 0.1f, 0.9f, 0.9f, 0.9f)
        assertFalse(PerspectiveCropEngine.isValidClockwiseConvexQuad(mirrored))

        // Proportional clamp preserves 4:3 aspect ratio instead of squishing to 3200x2700
        val (w, h) = PerspectiveCropEngine.computeOutputDimensions(3600f, 2700f, maxDim = 3200)
        assertEquals(3200, w)
        assertEquals(2400, h)
    }

    @Test
    fun idCardComposer_fitCenterPreservesAspectRatioWithoutStretching() {
        val target = IdCardRect(left = 100, top = 200, right = 1100, bottom = 830) // 1000 x 630
        val squareFit = IdCardComposer.computeFitCenterRect(srcW = 1000, srcH = 1000, target = target)
        assertEquals(630, squareFit.width)
        assertEquals(630, squareFit.height)
        assertEquals(200, squareFit.top)
        assertEquals(100 + (1000 - 630) / 2, squareFit.left)
    }

    @Test
    fun bookSplitAndRepositoryHelpers_handleNanSqlWildcardsAndNegativeRotation() {
        val (first, second) = BookSplitEngine.computeSplitRects(1000, 800, splitRatio = Float.NaN, rtlOrder = true)
        assertEquals(500, first.width)
        assertEquals(500, second.width)

        assertEquals("100\\%\\_doc\\\\test", DocumentRepository.escapeSqlLikeQuery("  100%_doc\\test  "))
        assertEquals("", DocumentRepository.escapeSqlLikeQuery("   "))

        assertEquals(270, DocumentRepository.normalizeRotation(0, -90))
        assertEquals(0, DocumentRepository.normalizeRotation(270, 90))
    }
}
