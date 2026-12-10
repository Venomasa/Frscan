package com.frscan.app.engine

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Runs independent pieces of pure computation (for example one projection angle each) on a few
 * cores. Results come back in input order, so callers decide exactly as they would sequentially.
 */
internal object ParallelWork {

    private val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private val pool: ExecutorService by lazy {
        Executors.newFixedThreadPool(kotlin.math.max(1, threads - 1)) { r ->
            Thread(r, "frscan-work").apply { isDaemon = true }
        }
    }

    /** [block] for 0 until [count], in order; the calling thread takes a share of the work. */
    fun <T> map(count: Int, block: (Int) -> T): List<T> {
        if (count <= 1 || threads <= 1) return List(count) { block(it) }
        val chunks = kotlin.math.min(threads, count)
        val per = (count + chunks - 1) / chunks
        val results = arrayOfNulls<Any?>(count)
        val futures = ArrayList<Future<*>>(chunks - 1)
        for (c in 1 until chunks) {
            val from = c * per
            val to = kotlin.math.min(count, from + per)
            if (from < to) futures += pool.submit { for (i in from until to) results[i] = block(i) }
        }
        for (i in 0 until kotlin.math.min(count, per)) results[i] = block(i)
        for (f in futures) f.get()
        @Suppress("UNCHECKED_CAST")
        return results.asList() as List<T>
    }
}
