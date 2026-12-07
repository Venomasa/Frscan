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
 * Fixes pages that Google ML Kit's document scanner returns upside down (notably Arabic pages)
 * in three layers:
 *  1. [TextOrientationDetector] (pure Kotlin, ~tens of ms) settles clearly upright pages and
 *     pages without text, and picks the densest text lines as an OCR sample.
 *  2. Tesseract (bundled `ara+eng` fast LSTM models) reads that sample as captured and rotated
 *     180 degrees; the page is only flipped when the rotated sample reads clearly better
 *     ([OcrOrientationRule]).
 *  3. The caller stores the result non-destructively as `rotationDegrees = 180`, so the UI can
 *     offer a one-tap undo.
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

    /** Opens a session for one import batch; the OCR engine is created lazily and freed on close. */
    fun openSession(): OrientationSession = OrientationSession()

    inner class OrientationSession : Closeable {
        private var tess: TessBaseAPI? = null
        private var tessFailed = false

        /**
         * Returns true when [page] (as decoded, upright pixels) should be displayed rotated 180 degrees.
         * Never throws: any failure keeps the page exactly as the scanner returned it.
         */
        fun shouldRotate180(page: Bitmap): Boolean {
            return runCatching { evaluate(page) }.getOrDefault(false)
        }

        private fun evaluate(page: Bitmap): Boolean {
            val scale = min(1f, ANALYSIS_MAX_DIMENSION.toFloat() / max(page.width, page.height))
            val w = max(1, (page.width * scale).roundToInt())
            val h = max(1, (page.height * scale).roundToInt())
            val small = if (scale < 1f) Bitmap.createScaledBitmap(page, w, h, true) else page
            val analysis = try {
                val pixels = IntArray(w * h)
                small.getPixels(pixels, 0, w, 0, 0, w, h)
                val lum = IntArray(w * h)
                for (i in pixels.indices) {
                    val c = pixels[i]
                    lum[i] = (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
                }
                TextOrientationDetector.analyzeLuminance(lum, w, h)
            } finally {
                if (small !== page) small.recycle()
            }

            when (analysis.orientation) {
                TextOrientation.UPRIGHT, TextOrientation.NO_TEXT -> return false
                TextOrientation.UPSIDE_DOWN, TextOrientation.UNSURE -> Unit
            }
            val band = analysis.ocrBand ?: return false

            val api = engine() ?: return analysis.isStrongUpsideDown
            val sample = cropSample(page, band, scale) ?: return false
            try {
                val confidenceAsIs = readConfidence(api, sample)
                val rotated = rotate180(sample)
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

        override fun close() {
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

    private fun rotate180(source: Bitmap): Bitmap {
        val m = Matrix().apply { postRotate(180f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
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
