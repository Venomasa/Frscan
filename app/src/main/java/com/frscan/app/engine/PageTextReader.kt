package com.frscan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Text recognition for whole pages with the bundled Tesseract models (Arabic and English, on the
 * device, no network). Results are cached per page image and version, so copying text, naming a
 * document and exporting a searchable PDF read each page only once.
 */
class PageTextReader(private val context: Context) {

    companion object {
        /** Long side the page is read at: enough for body text, bounded for speed and memory. */
        private const val READ_MAX_DIMENSION = 2600
        private const val CACHE_DIR = "page_text"
        /** Words Tesseract is less sure of than this are dropped (mostly noise on photos and lines). */
        private const val MIN_WORD_CONFIDENCE = 30
        /** Cached pages kept; the oldest are dropped beyond this (text is re-read on demand). */
        private const val MAX_CACHED_PAGES = 400
    }

    private val cacheDir: File get() = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }

    private fun cacheFile(imagePath: String, version: Long): File {
        val digest = MessageDigest.getInstance("SHA-1").digest("$imagePath|$version".toByteArray())
        return File(cacheDir, digest.joinToString("") { "%02x".format(it) } + ".txt")
    }

    /** The cached text of [imagePath] at [version], or null when it has not been read yet. */
    fun cached(imagePath: String, version: Long): PageText? = runCatching {
        val f = cacheFile(imagePath, version)
        if (f.isFile) PageTextCodec.decode(f.readText()) else null
    }.getOrNull()

    /**
     * Reads one page in the background. Cancelling the caller stops the recognition early
     * instead of letting it run on unseen.
     */
    suspend fun readOnce(imagePath: String, version: Long): PageText? {
        return withContext(Dispatchers.IO) {
            cached(imagePath, version)?.let { return@withContext it }
            val session = openSession()
            try {
                coroutineScope {
                    val work = async { session.read(imagePath, version) }
                    try {
                        work.await()
                    } catch (e: CancellationException) {
                        session.stop()
                        throw e
                    }
                }
            } finally {
                session.close()
            }
        }
    }

    /** Opens a reading session; the OCR engine is created on first use and freed on close. */
    fun openSession(): Session = Session()

    private fun trimCache() {
        val files = cacheDir.listFiles() ?: return
        if (files.size <= MAX_CACHED_PAGES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_CACHED_PAGES).forEach { it.delete() }
    }

    inner class Session : Closeable {
        private var api: TessBaseAPI? = null
        private var failed = false
        @Volatile
        private var stopped = false

        /**
         * Reads the page image at [imagePath] ([version] is its last-change time). Returns null
         * when the image cannot be decoded or the OCR engine cannot start.
         */
        @Synchronized
        fun read(imagePath: String, version: Long): PageText? {
            cached(imagePath, version)?.let { return it }
            if (stopped) return null
            val engine = engine() ?: return null
            val bitmap = decode(imagePath) ?: return null
            var turned: Bitmap? = null
            val text = try {
                val asIs = recognize(engine, bitmap)
                // A page stored upside down reads as noise: try it the other way up
                if (!stopped && TextReadingChoice.worthRetrying(asIs)) {
                    val other = Bitmap.createBitmap(
                        bitmap, 0, 0, bitmap.width, bitmap.height,
                        Matrix().apply { postRotate(180f) }, true
                    )
                    turned = other
                    bitmap.recycle() // keep one full-size page in memory
                    val otherText = recognize(engine, other)
                    if (!stopped && TextReadingChoice.preferTurned(asIs, otherText)) otherText.copy(turned180 = true) else asIs
                } else {
                    asIs
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
                turned?.recycle()
            }
            // A stopped recognition saw only part of the page: never keep that as the page's text
            if (stopped) return null
            runCatching {
                val f = cacheFile(imagePath, version)
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(PageTextCodec.encode(text))
                if (!tmp.renameTo(f)) tmp.delete()
                trimCache()
            }
            return text
        }

        /** Stops a recognition running on another thread; later reads in this session return null. */
        fun stop() {
            stopped = true
            runCatching { api?.stop() }
        }

        private fun engine(): TessBaseAPI? {
            if (failed) return null
            api?.let { return it }
            return try {
                val root = TesseractData.ensureInstalled(context)
                val created = TessBaseAPI()
                if (!created.init(root.absolutePath, TesseractData.LANGUAGES, TessBaseAPI.OEM_LSTM_ONLY)) {
                    created.recycle()
                    failed = true
                    null
                } else {
                    created.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                    api = created
                    created
                }
            } catch (_: Throwable) {
                failed = true
                null
            }
        }

        @Synchronized
        override fun close() {
            api?.let { runCatching { it.recycle() } }
            api = null
        }
    }

    private fun recognize(api: TessBaseAPI, bitmap: Bitmap): PageText {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        api.setImage(bitmap)
        // Runs layout analysis and recognition; unlike getUTF8Text it can be stopped
        api.getHOCRText(0)
        val lines = ArrayList<TextLine>()
        val it = api.resultIterator
        try {
            if (it != null) {
                it.begin()
                var words = ArrayList<TextWord>()
                var paragraph = false
                do {
                    if (it.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) {
                        if (words.isNotEmpty()) {
                            lines += TextLine(words, paragraph)
                            words = ArrayList()
                            paragraph = false
                        }
                        // Kept until a line with readable words takes it, even if this line has none
                        if (it.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_PARA)) paragraph = true
                    }
                    val text = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                    val box = it.getBoundingBox(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    val conf = it.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD).roundToInt()
                    if (!text.isNullOrEmpty() && box != null && box.size == 4 && conf >= MIN_WORD_CONFIDENCE) {
                        words += TextWord(
                            text,
                            (box[0] / w).coerceIn(0f, 1f), (box[1] / h).coerceIn(0f, 1f),
                            (box[2] / w).coerceIn(0f, 1f), (box[3] / h).coerceIn(0f, 1f),
                            conf
                        )
                    }
                } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                if (words.isNotEmpty()) lines += TextLine(words, paragraph)
            }
        } finally {
            it?.delete()
            api.clear()
        }
        return PageTextCleaner.clean(PageText(lines))
    }

    private fun decode(path: String): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= READ_MAX_DIMENSION) sample *= 2
        val raw = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return@runCatching null
        val long = max(raw.width, raw.height)
        if (long <= READ_MAX_DIMENSION) return@runCatching raw
        val s = READ_MAX_DIMENSION.toFloat() / long
        val scaled = Bitmap.createScaledBitmap(raw, max(1, (raw.width * s).roundToInt()), max(1, (raw.height * s).roundToInt()), true)
        if (scaled !== raw) raw.recycle()
        scaled
    }.getOrNull()
}
