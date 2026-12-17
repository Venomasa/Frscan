package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns imported pages the right way up (photos taken sideways, and pages ML Kit's document
 * scanner returns upside down) in three layers:
 *  1. [TextOrientationDetector] (pure Kotlin, ~tens of ms) looks at the detected sheet only,
 *     finds whether text runs across or down it, settles clearly upright pages and pages without
 *     text, and picks the densest text lines as an OCR sample.
 *  2. Tesseract (bundled `ara+eng` fast LSTM models) reads that sample as captured and rotated
 *     180 degrees (both sideways turns for vertical text); the page is only turned when one way
 *     reads clearly better ([OcrOrientationRule]). Without OCR nothing is turned.
 *  3. The caller stores the result non-destructively as `rotationDegrees`, so the UI can offer a
 *     one-tap undo.
 *
 * Everything runs on-device; no network access is involved.
 */
class PageOrientationCorrector(private val context: Context) {

    companion object {
        private const val ANALYSIS_MAX_DIMENSION = 1400
        private const val OCR_MAX_WIDTH = 2000
        private const val OCR_MIN_HEIGHT = 24
    }

    /**
     * Opens a session for one import batch; the OCR engine is created lazily and freed on close.
     * [OrientationSession.detectRotation] may be called from several threads at once.
     */
    fun openSession(): OrientationSession = OrientationSession()

    inner class OrientationSession : Closeable {
        private var tess: TessBaseAPI? = null
        private var tessFailed = false

        /** Several pages of one import may be checked at once; the OCR engine reads one at a time. */
        private val ocrLock = Any()

        /**
         * Returns the clockwise rotation (0, 90, 180 or 270) that shows [page] (decoded, upright
         * pixels as stored) the right way up. Never throws: any failure keeps the page as captured.
         * [findSheet] false skips the sheet search for pages Auto-clean has already cropped (or
         * found no sheet in): the text is then judged on the whole page.
         */
        fun detectRotation(page: Bitmap, findSheet: Boolean = true): Int {
            return runCatching { evaluate(page, findSheet) }.getOrDefault(0)
        }

        private fun evaluate(page: Bitmap, findSheet: Boolean): Int {
            val scale = min(1f, ANALYSIS_MAX_DIMENSION.toFloat() / max(page.width, page.height))
            val w = max(1, (page.width * scale).roundToInt())
            val h = max(1, (page.height * scale).roundToInt())
            val small = if (scale < 1f) Bitmap.createScaledBitmap(page, w, h, true) else page
            var sheet: NormalizedQuad? = null
            val lum = try {
                val pixels = IntArray(w * h)
                small.getPixels(pixels, 0, w, 0, 0, w, h)
                // Uncropped photos: judge the text on the sheet only, not the desk around it
                if (findSheet) sheet = AutoDocumentDetector.detect(pixels, w, h)
                IntArray(w * h) { i ->
                    val c = pixels[i]
                    (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
                }
            } finally {
                if (small !== page) small.recycle()
            }
            val layout = TextOrientationDetector.pageLayout(lum, w, h, sheet)
            val region = layout.region
            val x0 = region?.get(0) ?: 0
            val y0 = region?.get(1) ?: 0
            val x1 = region?.get(2) ?: w
            val y1 = region?.get(3) ?: h
            return if (layout.axis == TextAxis.VERTICAL) {
                evaluateSideways(page, layout.analysis, x0, y0, y1, scale)
            } else if (evaluateFlip(page, layout.analysis, y0, x0, x1, scale)) {
                180
            } else {
                0
            }
        }

        /**
         * Text runs down the page: decide between a 90 and a 270 degree clockwise turn. [turned]
         * analyses the sheet turned 90 degrees clockwise; its rows are page columns from [x0].
         */
        private fun evaluateSideways(
            page: Bitmap,
            turned: OrientationAnalysis,
            x0: Int,
            y0: Int,
            y1: Int,
            scale: Float
        ): Int {
            if (turned.orientation == TextOrientation.NO_TEXT) return 0
            var confidence90: Int? = null
            var confidence270: Int? = null
            var letters90 = 0
            var letters270 = 0
            val band = turned.ocrBand
            synchronized(ocrLock) {
                val api = engine()
                if (band != null && api != null) {
                    val sample = cropColumnsTurned(page, TextBand(band.top + x0, band.bottom + x0), y0, y1, scale)
                    if (sample != null) {
                        try {
                            val read90 = readSample(api, sample)
                            confidence90 = read90.confidence
                            letters90 = read90.letters
                            val flipped = rotate(sample, 180f)
                            try {
                                val read270 = readSample(api, flipped)
                                confidence270 = read270.confidence
                                letters270 = read270.letters
                            } finally {
                                flipped.recycle()
                            }
                        } finally {
                            sample.recycle()
                        }
                    }
                }
            }
            return OcrOrientationRule.chooseSideways(confidence90, confidence270, letters90, letters270)
        }

        /** [analysis] covers the sheet as captured; its rows are page rows from [y0]. */
        private fun evaluateFlip(
            page: Bitmap,
            analysis: OrientationAnalysis,
            y0: Int,
            x0: Int,
            x1: Int,
            scale: Float
        ): Boolean {
            when (analysis.orientation) {
                TextOrientation.UPRIGHT, TextOrientation.NO_TEXT -> return false
                TextOrientation.UPSIDE_DOWN, TextOrientation.UNSURE -> Unit
            }
            val band = analysis.ocrBand ?: return false
            // Without OCR the layout vote alone is not trusted: report-style pages (tables, bold
            // headers) can read as upside down when they are not, and a wrong flip is worse
            synchronized(ocrLock) {
                val api = engine() ?: return false
                val sample = cropSample(page, TextBand(band.top + y0, band.bottom + y0), x0, x1, scale) ?: return false
                try {
                    val asIs = readSample(api, sample)
                    val rotated = rotate(sample, 180f)
                    val turned = try {
                        readSample(api, rotated)
                    } finally {
                        rotated.recycle()
                    }
                    return OcrOrientationRule.shouldRotate180(asIs.confidence, turned.confidence, turned.letters)
                } finally {
                    sample.recycle()
                }
            }
        }

        private fun engine(): TessBaseAPI? {
            if (tessFailed) return null
            tess?.let { return it }
            return try {
                val root = TesseractData.ensureInstalled(context)
                val api = TessBaseAPI()
                if (!api.init(root.absolutePath, TesseractData.LANGUAGES, TessBaseAPI.OEM_LSTM_ONLY)) {
                    api.recycle()
                    tessFailed = true
                    null
                } else {
                    api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                    api.setVariable("user_defined_dpi", "300")
                    tess = api
                    api
                }
            } catch (_: Throwable) {
                tessFailed = true
                null
            }
        }

        override fun close() = synchronized(ocrLock) {
            tess?.let { runCatching { it.recycle() } }
            tess = null
        }
    }

    private class OcrRead(val confidence: Int, val letters: Int)

    private fun readSample(api: TessBaseAPI, bitmap: Bitmap): OcrRead {
        api.setImage(bitmap)
        val text = api.getUTF8Text().orEmpty() // runs recognition
        val confidence = api.meanConfidence()
        api.clear()
        return OcrRead(confidence, text.count { it.isLetter() })
    }

    /** Crops the OCR band inside [x0]..[x1] from the full-resolution page, capped to [OCR_MAX_WIDTH] wide. */
    private fun cropSample(page: Bitmap, band: TextBand, x0: Int, x1: Int, analysisScale: Float): Bitmap? {
        val inv = 1f / analysisScale
        val top = (band.top * inv).toInt().coerceIn(0, page.height - 1)
        val bottom = (band.bottom * inv).roundToInt().coerceIn(top + 1, page.height)
        val left = (x0 * inv).toInt().coerceIn(0, page.width - 1)
        val right = (x1 * inv).roundToInt().coerceIn(left + 1, page.width)
        if (bottom - top < OCR_MIN_HEIGHT || right - left < OCR_MIN_HEIGHT) return null
        val crop = Bitmap.createBitmap(page, left, top, right - left, bottom - top)
        if (crop.width <= OCR_MAX_WIDTH) {
            return if (crop === page) page.copy(Bitmap.Config.ARGB_8888, false) else crop
        }
        val ratio = OCR_MAX_WIDTH.toFloat() / crop.width
        val scaled = Bitmap.createScaledBitmap(
            crop,
            OCR_MAX_WIDTH,
            max(1, (crop.height * ratio).roundToInt()),
            true
        )
        if (scaled !== crop && crop !== page) crop.recycle()
        return scaled
    }

    private fun rotate(source: Bitmap, degrees: Float): Bitmap {
        val m = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    /**
     * Crops the page columns inside [y0]..[y1] that a band of the 90-degree-turned analysis image
     * covers and turns them 90 degrees clockwise, so the sample reads as text lines; capped to [OCR_MAX_WIDTH] wide.
     */
    private fun cropColumnsTurned(page: Bitmap, band: TextBand, y0: Int, y1: Int, analysisScale: Float): Bitmap? {
        val inv = 1f / analysisScale
        val left = (band.top * inv).toInt().coerceIn(0, page.width - 1)
        val right = (band.bottom * inv).roundToInt().coerceIn(left + 1, page.width)
        val top = (y0 * inv).toInt().coerceIn(0, page.height - 1)
        val bottom = (y1 * inv).roundToInt().coerceIn(top + 1, page.height)
        if (right - left < OCR_MIN_HEIGHT || bottom - top < OCR_MIN_HEIGHT) return null
        val cropH = bottom - top
        val ratio = min(1f, OCR_MAX_WIDTH.toFloat() / cropH)
        val m = Matrix().apply {
            postScale(ratio, ratio)
            postRotate(90f)
        }
        return Bitmap.createBitmap(page, left, top, right - left, cropH, m, true)
    }
}
