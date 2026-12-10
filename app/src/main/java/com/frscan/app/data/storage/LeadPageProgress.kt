package com.frscan.app.data.storage

import com.frscan.app.engine.NormalizedQuad
import java.util.TreeSet

/**
 * Turns the step callbacks of pages processed at the same time into one steady progress stream:
 * only the earliest unfinished page is shown, so the page number never goes backwards and the
 * processing animation does not flicker between photos.
 */
class LeadPageProgress(private val listener: ImportProgressListener, private val total: Int) {

    private val unfinished = TreeSet<Int>().apply { for (i in 0 until total) add(i) }

    /** Step callback for page [index] (zero-based). */
    fun reporter(index: Int): PageStageReporter = object : PageStageReporter {
        override suspend fun report(
            stage: ImportStage,
            previewPath: String?,
            resultPreviewPath: String?,
            quad: NormalizedQuad?,
            turnDegrees: Int
        ) {
            if (isLead(index)) {
                listener.onProgress(
                    ImportProgress(index, total, stage, previewPath, resultPreviewPath, quad, turnDegrees)
                )
            }
        }
    }

    /** Page [index] is finished (stored, skipped or failed). */
    @Synchronized
    fun done(index: Int) {
        unfinished.remove(index)
    }

    @Synchronized
    private fun isLead(index: Int): Boolean = unfinished.isNotEmpty() && unfinished.first() == index
}
