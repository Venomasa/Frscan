package com.frscan.app.engine

import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.min

/**
 * Shared bounded CPU thread pool for independent pure-Kotlin work (image bands, projections,
 * dewarp strips). Awaits all worker futures even when the calling slice throws, so callers can
 * safely recycle buffers or bitmaps in their own finally blocks without racing background workers.
 */
internal object ParallelWork {

    val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private val pool: ExecutorService by lazy {
        Executors.newFixedThreadPool(max(1, threads - 1)) { r ->
            Thread(r, "frscan-work").apply { isDaemon = true }
        }
    }

    /** Runs [work] across disjoint row ranges `[0, total)` on up to [threads] cores. */
    fun runBands(total: Int, minBandRows: Int = 64, work: (from: Int, to: Int) -> Unit) {
        if (total <= 0) return
        val bands = min(threads, max(1, total / minBandRows))
        if (bands <= 1) {
            work(0, total)
            return
        }
        val per = (total + bands - 1) / bands
        val futures = ArrayList<Future<*>>(bands - 1)
        for (b in 1 until bands) {
            val from = b * per
            val to = min(total, from + per)
            if (from < to) futures += pool.submit { work(from, to) }
        }
        var firstError: Throwable? = null
        try {
            work(0, min(total, per))
        } catch (t: Throwable) {
            firstError = t
        } finally {
            for (f in futures) {
                try {
                    f.get()
                } catch (e: ExecutionException) {
                    if (firstError == null) firstError = e.cause ?: e
                } catch (t: Throwable) {
                    if (firstError == null) firstError = t
                }
            }
        }
        firstError?.let { throw it }
    }

    /** [block] for 0 until [count], in order; the calling thread takes a share of the work. */
    fun <T> map(count: Int, block: (Int) -> T): List<T> {
        if (count <= 1 || threads <= 1) return List(count) { block(it) }
        val chunks = min(threads, count)
        val per = (count + chunks - 1) / chunks
        val results = arrayOfNulls<Any?>(count)
        val futures = ArrayList<Future<*>>(chunks - 1)
        for (c in 1 until chunks) {
            val from = c * per
            val to = min(count, from + per)
            if (from < to) futures += pool.submit { for (i in from until to) results[i] = block(i) }
        }
        var firstError: Throwable? = null
        try {
            for (i in 0 until min(count, per)) results[i] = block(i)
        } catch (t: Throwable) {
            firstError = t
        } finally {
            for (f in futures) {
                try {
                    f.get()
                } catch (e: ExecutionException) {
                    if (firstError == null) firstError = e.cause ?: e
                } catch (t: Throwable) {
                    if (firstError == null) firstError = t
                }
            }
        }
        firstError?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return results.asList() as List<T>
    }
}
