package com.frscan.app.ui.viewmodel

import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportProgressListener
import com.frscan.app.data.storage.ImportStage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the progress of the running import for the processing animation (paths only, never
 * bitmaps). A single photo is "paced": each step stays on screen for a short minimum so the user
 * can see the work happen; batches and PDFs update live with no added delay.
 */
class ImportProgressTracker {

    companion object {
        /** How long a step stays visible when pacing a single photo. */
        fun minVisibleMs(stage: ImportStage): Long = when (stage) {
            ImportStage.PREPARING -> 160L
            ImportStage.DETECTING -> 260L
            ImportStage.CROPPING -> 280L
            ImportStage.ENHANCING -> 280L
            ImportStage.ORIENTATION -> 200L
            ImportStage.COMPOSING -> 260L
            ImportStage.RENDERING_PDF -> 0L
            ImportStage.SAVING -> 200L
        }

        /**
         * Pure function (unit-tested): extra wait before replacing [shownStage], which has been on
         * screen for [elapsedMs]. Never negative; zero when not pacing.
         */
        fun pacingDelayMs(shownStage: ImportStage?, elapsedMs: Long, paced: Boolean): Long {
            if (!paced || shownStage == null) return 0L
            return (minVisibleMs(shownStage) - elapsedMs).coerceAtLeast(0L)
        }
    }

    private val _state = MutableStateFlow<ImportProgress?>(null)
    val state: StateFlow<ImportProgress?> = _state.asStateFlow()

    @Volatile
    private var shownAtMs = 0L

    fun listener(paced: Boolean) = ImportProgressListener { progress ->
        val wait = pacingDelayMs(_state.value?.stage, nowMs() - shownAtMs, paced)
        if (wait > 0L) delay(wait)
        shownAtMs = nowMs()
        _state.value = progress
    }

    /** Lets the last step (the checkmark) finish before the overlay closes. */
    suspend fun finish(paced: Boolean) {
        val wait = pacingDelayMs(_state.value?.stage, nowMs() - shownAtMs, paced)
        if (wait > 0L) delay(wait)
        _state.value = null
    }

    fun clear() {
        _state.value = null
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L
}
