package com.frscan.app.data.storage

import android.util.Log
import com.frscan.app.BuildConfig

/**
 * Per-stage wall-clock timings of one import step, logged under the `FrscanTiming` tag in debug
 * builds only (release builds do no work beyond reading the clock).
 */
internal class StageTimer {
    private val laps = if (BuildConfig.DEBUG) StringBuilder() else null
    private val started = System.nanoTime()
    private var last = started

    fun lap(stage: String) {
        val sb = laps ?: return
        val now = System.nanoTime()
        if (sb.isNotEmpty()) sb.append(", ")
        sb.append(stage).append(' ').append((now - last) / 1_000_000).append(" ms")
        last = now
    }

    fun log(what: String) {
        val sb = laps ?: return
        Log.d(TAG, "$what: ${(System.nanoTime() - started) / 1_000_000} ms ($sb)")
    }

    private companion object {
        const val TAG = "FrscanTiming"
    }
}
