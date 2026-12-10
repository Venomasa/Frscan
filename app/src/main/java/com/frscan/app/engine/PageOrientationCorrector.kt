package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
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
        private const val TESS_LANGUAGES = "ara+eng"
        private const val TESSDATA_ASSET_DIR = "tessdata"
        private const val TESSDATA_VERSION_MARKER = ".tessdata_v1"
        private val TESSDATA_FILES = listOf("ara.traineddata", "eng.traineddata")
    }

    private val tessRoot: File get() = File(context.filesDir, "tesseract")
    private val installLock = Any()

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
            val x0 = layout.region?.get(0) ?: 0
            val y0 = layout.region?.get(1) ?: 0
            return if (layout.axis == TextAxis.VERTICAL) {
                evaluateSideways(page, layout.analysis, x0, scale)
            } else if (evaluateFlip(page, layout.analysis, y0, scale)) {
                180
            } else {
                0
            }
        }

        /**
         * Text runs down the page: decide between a 90 and a 270 degree clockwise turn. [turned]
         * analyses the sheet turned 90 degrees clockwise; its rows are page columns from [x0].
         */
        private fun evaluateSideways(page: Bitmap, turned: OrientationAnalysis, x0: Int, scale: Float): Int {
            if (turned.orientation == TextOrientation.NO_TEXT) return 0
            var confidence90: Int? = null
            var confidence270: Int? = null
            val band = turned.ocrBand
            synchronized(ocrLock) {
                val api = engine()
                if (band != null && api != null) {
                    val sample = cropColumnsTurned(page, TextBand(band.top + x0, band.bottom + x0), scale)
                    if (sample != null) {
                        try {
                            confidence90 = readConfidence(api, sample)
                            val flipped = rotate(sample, 180f)
                            try {
                                confidence270 = readConfidence(api, flipped)
                            } finally {
                                flipped.recycle()
                            }
                        } finally {
                            sample.recycle()
                        }
                    }
                }
            }
            return OcrOrientationRule.chooseSideways(confidence90, confidence270)
        }

        /** [analysis] covers the sheet as captured; its rows are page rows from [y0]. */
        private fun evaluateFlip(page: Bitmap, analysis: OrientationAnalysis, y0: Int, scale: Float): Boolean {
            when (analysis.orientation) {
                TextOrientation.UPRIGHT, TextOrientation.NO_TEXT -> return false
                TextOrientation.UPSIDE_DOWN, TextOrientation.UNSURE -> Unit
            }
            val band = analysis.ocrBand ?: return false
            // Without OCR the layout vote alone is not trusted: report-style pages (tables, bold
            // headers) can read as upside down when they are not, and a wrong flip is worse
            synchronized(ocrLock) {
                val api = engine() ?: return false
                val sample = cropSample(page, TextBand(band.top + y0, band.bottom + y0), scale) ?: return false
                try {
                    val confidenceAsIs = readConfidence(api, sample)
                    val rotated = rotate(sample, 180f)
                    val confidenceRotated = try {
                        readConfidence(api, rotated)
                    } finally {
                        rotated.recycle()
                    }
                    return OcrOrientationRule.shouldRotate180(confidenceAsIs, confidenceRotated)
                } finally {
                    sample.recycle()
                }
            }
        }

        private fun engine(): TessBaseAPI? {
            if (tessFailed) return null
            tess?.let { return it }
            return try {
                val root = ensureTessdataInstalled()
                val api = TessBaseAPI()
                if (!api.init(root.absolutePath, TESS_LANGUAGES, TessBaseAPI.OEM_LSTM_ONLY)) {
                    api.recycle()
                    tessFailed = true
                    null
                } else {
                    api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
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

    private fun readConfidence(api: TessBaseAPI, bitmap: Bitmap): Int {
        api.setImage(bitmap)
        api.getUTF8Text() // runs recognition
        val confidence = api.meanConfidence()
        api.clear()
        return confidence
    }

    /** Crops the OCR band from the full-resolution page, capped to [OCR_MAX_WIDTH] wide. */
    private fun cropSample(page: Bitmap, band: TextBand, analysisScale: Float): Bitmap? {
        val inv = 1f / analysisScale
        val top = (band.top * inv).toInt().coerceIn(0, page.height - 1)
        val bottom = (band.bottom * inv).roundToInt().coerceIn(top + 1, page.height)
        if (bottom - top < OCR_MIN_HEIGHT) return null
        val crop = Bitmap.createBitmap(page, 0, top, page.width, bottom - top)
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
     * Crops the page columns that a band of the 90-degree-turned analysis image covers and turns
     * them 90 degrees clockwise, so the sample reads as text lines; capped to [OCR_MAX_WIDTH] wide.
     */
    private fun cropColumnsTurned(page: Bitmap, band: TextBand, analysisScale: Float): Bitmap? {
        val inv = 1f / analysisScale
        val left = (band.top * inv).toInt().coerceIn(0, page.width - 1)
        val right = (band.bottom * inv).roundToInt().coerceIn(left + 1, page.width)
        if (right - left < OCR_MIN_HEIGHT) return null
        val ratio = min(1f, OCR_MAX_WIDTH.toFloat() / page.height)
        val m = Matrix().apply {
            postScale(ratio, ratio)
            postRotate(90f)
        }
        return Bitmap.createBitmap(page, left, 0, right - left, page.height, m, true)
    }

    /** Copies bundled traineddata into filesDir once (Tesseract needs real file paths). */
    private fun ensureTessdataInstalled(): File {
        synchronized(installLock) {
            val dataDir = File(tessRoot, "tessdata").apply { mkdirs() }
            val marker = File(dataDir, TESSDATA_VERSION_MARKER)
            val complete = marker.exists() && TESSDATA_FILES.all { File(dataDir, it).length() > 0L }
            if (!complete) {
                for (name in TESSDATA_FILES) {
                    val target = File(dataDir, name)
                    val tmp = File(dataDir, "$name.tmp")
                    context.assets.open("$TESSDATA_ASSET_DIR/$name").use { input ->
                        FileOutputStream(tmp).use { output -> input.copyTo(output, 64 * 1024) }
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
                marker.writeText("1")
            }
            return tessRoot
        }
    }
}
