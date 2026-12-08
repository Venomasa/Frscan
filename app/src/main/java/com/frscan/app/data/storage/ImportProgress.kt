package com.frscan.app.data.storage

import com.frscan.app.engine.NormalizedQuad

/** Visible steps of an import, shown by the processing animation. */
enum class ImportStage {
    /** Reading the photo / scanner page. */
    PREPARING,
    /** Looking for the document edges. */
    DETECTING,
    /** Straightening the page to the detected corners ([ImportProgress.quad]). */
    CROPPING,
    /** Applying the Enhanced filter ([ImportProgress.resultPreviewPath] shows the result). */
    ENHANCING,
    /** Checking whether the page is upside down. */
    ORIENTATION,
    /** Rendering a page of an imported PDF. */
    RENDERING_PDF,
    /** Combining the two sides of an ID card. */
    COMPOSING,
    /** Writing the page files. */
    SAVING
}

/**
 * Progress of the page currently being imported. Carries file paths only (small preview JPEGs in
 * the cache), never bitmaps, so it can live in ViewModel state.
 */
data class ImportProgress(
    /** Zero-based index of the current page. */
    val index: Int,
    val total: Int,
    val stage: ImportStage,
    val previewPath: String? = null,
    val resultPreviewPath: String? = null,
    /** Detected document corners, normalized to [previewPath]. */
    val quad: NormalizedQuad? = null,
    /** Clockwise turn (0, 90, 180, 270) the orientation check decided for this page. */
    val turnDegrees: Int = 0
)

/** Receives import progress; suspending so the UI can pace a single-photo animation. */
fun interface ImportProgressListener {
    suspend fun onProgress(progress: ImportProgress)
}

/** Per-page step callback used by [ScanFileStorage]; the repository adds page index and total. */
interface PageStageReporter {
    suspend fun report(
        stage: ImportStage,
        previewPath: String?,
        resultPreviewPath: String? = null,
        quad: NormalizedQuad? = null,
        turnDegrees: Int = 0
    )
}

/**
 * Pure function (unit-tested): overall progress 0..1 for the batch bar, counting finished pages
 * plus how far the current page has come.
 */
fun ImportProgress.overallFraction(): Float {
    if (total <= 0) return 0f
    val within = when (stage) {
        ImportStage.PREPARING -> 0.1f
        ImportStage.DETECTING -> 0.25f
        ImportStage.CROPPING -> 0.45f
        ImportStage.COMPOSING -> 0.6f
        ImportStage.ENHANCING -> 0.7f
        ImportStage.ORIENTATION -> 0.85f
        ImportStage.RENDERING_PDF, ImportStage.SAVING -> 1f
    }
    return ((index.coerceIn(0, total) + within) / total).coerceIn(0f, 1f)
}
