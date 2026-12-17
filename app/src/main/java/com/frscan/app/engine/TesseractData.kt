package com.frscan.app.engine

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * The bundled Tesseract models (`tessdata_fast` Arabic and English), copied once from the assets
 * into private storage because Tesseract needs real file paths. Shared by the upside-down fix and
 * text recognition.
 */
object TesseractData {

    const val LANGUAGES = "ara+eng"
    private const val ASSET_DIR = "tessdata"
    private const val VERSION_MARKER = ".tessdata_v1"
    private val FILES = listOf("ara.traineddata", "eng.traineddata")
    private val lock = Any()

    /** The Tesseract data root (the folder that holds `tessdata/`), installing the models if needed. */
    fun ensureInstalled(context: Context): File {
        synchronized(lock) {
            val root = File(context.filesDir, "tesseract")
            val dataDir = File(root, "tessdata").apply { mkdirs() }
            val marker = File(dataDir, VERSION_MARKER)
            val complete = marker.exists() && FILES.all { File(dataDir, it).length() > 0L }
            if (!complete) {
                for (name in FILES) {
                    val target = File(dataDir, name)
                    val tmp = File(dataDir, "$name.tmp")
                    try {
                        context.assets.open("$ASSET_DIR/$name").use { input ->
                            FileOutputStream(tmp).use { output -> input.copyTo(output, 64 * 1024) }
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    } catch (t: Throwable) {
                        tmp.delete()
                        throw t
                    }
                }
                marker.writeText("1")
            }
            return root
        }
    }
}
