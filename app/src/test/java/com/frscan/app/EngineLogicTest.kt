package com.frscan.app

import androidx.exifinterface.media.ExifInterface
import com.frscan.app.data.repository.DocumentRepository
import com.frscan.app.data.storage.ScanFileStorage
import com.frscan.app.engine.AutoDocumentDetector
import com.frscan.app.engine.BookSplitEngine
import com.frscan.app.engine.IdCardComposer
import com.frscan.app.engine.IdCardRect
import com.frscan.app.engine.ImageFilterEngine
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
    fun keptSource_isCopiedVerbatimOnlyWhenRestoreGivesTheSamePixels() {
        val normal = ExifInterface.ORIENTATION_NORMAL
        val rot90 = ExifInterface.ORIENTATION_ROTATE_90
        val rot270 = ExifInterface.ORIENTATION_ROTATE_270
        fun keep(isJpeg: Boolean = true, raw: Int = normal, exif: Boolean = true, lock: Boolean = false,
                 fw: Int = 3000, fh: Int = 4000, dw: Int = 3000, dh: Int = 4000) =
            ScanFileStorage.canKeepSourceVerbatim(isJpeg, raw, exif, lock, fw, fh, dw, dh)
        // Plain JPEG decoded at full size (ML Kit, gallery)
        assertTrue(keep())
        assertTrue(keep(raw = ExifInterface.ORIENTATION_UNDEFINED, exif = false))
        // EXIF-rotated photo: restore applies the same turn
        assertTrue(keep(raw = rot90, fw = 4000, fh = 3000))
        // Not a JPEG, or shrunk to the storage limit
        assertFalse(keep(isJpeg = false))
        assertFalse(keep(dw = 1500, dh = 2000))
        // EXIF ignored at import but restore would apply it
        assertFalse(keep(raw = rot90, exif = false, fw = 4000, fh = 3000, dw = 4000, dh = 3000))
        // Portrait lock changed the turn (270 -> 90); restore would turn it the other way
        assertFalse(keep(raw = rot270, lock = true, fw = 4000, fh = 3000))
        assertFalse(keep(fw = 0, fh = 0))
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

    @Test
    fun illuminationAwareBw_normalizesShadowedPaperToWhiteWhileKeepingInkBlack() {
        // Shadowed white paper (lum 110 under shadow bg 118) -> pure white 255
        assertEquals(255, ImageFilterEngine.normalizeShadowPixel(lum = 110f, localBackground = 118f))
        // Bright white paper (lum 235 under bright bg 240) -> pure white 255
        assertEquals(255, ImageFilterEngine.normalizeShadowPixel(lum = 235f, localBackground = 240f))
        // Dark ink under shadow (lum 35 under shadow bg 118) -> jet black 0
        assertEquals(0, ImageFilterEngine.normalizeShadowPixel(lum = 35f, localBackground = 118f))
        // Dark ink under bright lamp (lum 50 under bright bg 240) -> jet black 0
        assertEquals(0, ImageFilterEngine.normalizeShadowPixel(lum = 50f, localBackground = 240f))
    }

    @Test
    fun lineDetector_findsTrapezoidCornersAndRejectsCounterClockwise() {
        // Perspective trapezoid (narrow top, wide bottom) of white paper on a dark desk, 400x400
        val corners = listOf(120.0 to 60.0, 280.0 to 60.0, 360.0 to 340.0, 40.0 to 340.0)
        fun inside(px: Double, py: Double): Boolean {
            var hit = false
            var j = 3
            for (i in 0 until 4) {
                val (xi, yi) = corners[i]
                val (xj, yj) = corners[j]
                if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) hit = !hit
                j = i
            }
            return hit
        }
        val rnd = java.util.Random(7)
        val px = IntArray(400 * 400) { i ->
            val v = if (inside(i % 400 + 0.5, i / 400 + 0.5)) 225 + rnd.nextInt(8) else 55 + rnd.nextInt(20)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or (v - 6)
        }
        val quad = AutoDocumentDetector.detect(px, 400, 400)
        assertTrue("Expected valid trapezoid quad", quad != null)
        assertEquals(120f / 399f, quad!!.topLeftX, 0.02f)
        assertEquals(60f / 399f, quad.topLeftY, 0.02f)
        assertEquals(280f / 399f, quad.topRightX, 0.02f)
        assertEquals(360f / 399f, quad.bottomRightX, 0.02f)
        assertEquals(40f / 399f, quad.bottomLeftX, 0.02f)
        assertEquals(340f / 399f, quad.bottomLeftY, 0.02f)

        // Counter-clockwise (mirrored) quad must now be rejected
        val mirrored = NormalizedQuad(
            topLeftX = 0.85f, topLeftY = 0.12f,
            topRightX = 0.15f, topRightY = 0.12f,
            bottomRightX = 0.15f, bottomRightY = 0.88f,
            bottomLeftX = 0.85f, bottomLeftY = 0.88f
        )
        assertFalse(AutoDocumentDetector.isValidDocumentQuad(mirrored))
    }
}
