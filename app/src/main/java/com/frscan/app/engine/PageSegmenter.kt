package com.frscan.app.engine

import java.io.DataInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Small convolutional network that marks which pixels of a photo belong to the document sheet.
 * Pure Kotlin (no native code): weights come from the bundled `pagenet.bin` asset (int8 per
 * output channel with a float scale, BatchNorm already folded in) and the layer graph below
 * mirrors the training model exactly. Input is the photo squeezed to [INPUT] x [INPUT] RGB; the
 * output is a sheet probability map of [OUTPUT] x [OUTPUT]. Large layers are split by channel
 * across a few CPU cores; every channel is still computed in the same order, so the result does
 * not depend on the number of threads.
 */
class PageSegmenter private constructor(private val convs: List<Conv>) {

    private class Conv(val cout: Int, val cinPerGroup: Int, val k: Int, val w: FloatArray, val b: FloatArray)

    private class FMap(val c: Int, val h: Int, val w: Int, val v: FloatArray)

    private var next = 0
    private fun take(): Conv = convs[next++]

    /** Sheet probability (0..1) per cell, row-major [OUTPUT] x [OUTPUT]. [pixels] is ARGB. */
    @Synchronized
    fun segment(pixels: IntArray, width: Int, height: Int): FloatArray {
        val n = INPUT
        val small = if (width == n && height == n) pixels else AutoDocumentDetector.areaDownsample(pixels, width, height, n, n)
        return run(small)
    }

    private fun run(small: IntArray): FloatArray {
        next = 0
        var x = input(small)
        x = full3x3(x, take(), stride = 2, relu = true)               // stem
        x = depthwise(x, take(), stride = 1, relu = true)
        val x0 = pointwise(x, take(), relu = true)
        var y = inverted(x0, 2)
        val x1 = inverted(y, 1)
        y = inverted(x1, 2)
        val x2 = inverted(y, 1)
        y = inverted(x2, 2)
        y = inverted(y, 1)
        val x3 = inverted(y, 1)
        y = inverted(x3, 2)
        y = inverted(y, 1)
        var x4 = inverted(y, 1)
        x4 = addContext(x4, take())
        y = up(x4, x3)
        y = up(y, x2)
        y = up(y, x1)
        y = up(y, x0)
        val logits = full3x3(y, take(), stride = 1, relu = false)
        check(next == convs.size)
        return FloatArray(logits.v.size) { 1f / (1f + kotlin.math.exp(-logits.v[it])) }
    }

    private fun input(small: IntArray): FMap {
        val n = INPUT
        val v = FloatArray(3 * n * n)
        val plane = n * n
        for (i in 0 until plane) {
            val c = small[i]
            v[i] = (((c ushr 16) and 0xFF) - 127.5f) / 127.5f
            v[plane + i] = (((c ushr 8) and 0xFF) - 127.5f) / 127.5f
            v[2 * plane + i] = ((c and 0xFF) - 127.5f) / 127.5f
        }
        return FMap(3, n, n, v)
    }

    /** 1x1 expand, 3x3 depthwise, 1x1 project; residual when shape is kept. */
    private fun inverted(x: FMap, stride: Int): FMap {
        var y = pointwise(x, take(), relu = true)
        y = depthwise(y, take(), stride, relu = true)
        y = pointwise(y, take(), relu = false)
        if (stride == 1 && y.c == x.c) {
            for (i in y.v.indices) y.v[i] += x.v[i]
        }
        return y
    }

    private fun addContext(x: FMap, conv: Conv): FMap {
        val hw = x.h * x.w
        val mean = FloatArray(x.c) { c ->
            var s = 0f
            for (p in 0 until hw) s += x.v[c * hw + p]
            s / hw
        }
        for (co in 0 until conv.cout) {
            var s = conv.b[co]
            for (ci in 0 until x.c) s += conv.w[co * x.c + ci] * mean[ci]
            val add = max(0f, s)
            for (p in 0 until hw) x.v[co * hw + p] += add
        }
        return x
    }

    /** Bilinear x2 upsample of [x] (align_corners = false), concat with [skip], mix, depthwise, mix. */
    private fun up(x: FMap, skip: FMap): FMap {
        val oh = skip.h
        val ow = skip.w
        val v = FloatArray((x.c + skip.c) * oh * ow)
        val ys0 = IntArray(oh)
        val ys1 = IntArray(oh)
        val fy = FloatArray(oh)
        for (j in 0 until oh) {
            val s = max(0f, (j + 0.5f) / 2f - 0.5f)
            val i0 = min(floor(s).toInt(), x.h - 1)
            ys0[j] = i0
            ys1[j] = min(i0 + 1, x.h - 1)
            fy[j] = s - i0
        }
        val xs0 = IntArray(ow)
        val xs1 = IntArray(ow)
        val fx = FloatArray(ow)
        for (i in 0 until ow) {
            val s = max(0f, (i + 0.5f) / 2f - 0.5f)
            val i0 = min(floor(s).toInt(), x.w - 1)
            xs0[i] = i0
            xs1[i] = min(i0 + 1, x.w - 1)
            fx[i] = s - i0
        }
        val inHw = x.h * x.w
        for (c in 0 until x.c) {
            val src = c * inHw
            val dst = c * oh * ow
            for (j in 0 until oh) {
                val r0 = src + ys0[j] * x.w
                val r1 = src + ys1[j] * x.w
                val wy = fy[j]
                for (i in 0 until ow) {
                    val a = x.v[r0 + xs0[i]] + (x.v[r0 + xs1[i]] - x.v[r0 + xs0[i]]) * fx[i]
                    val b = x.v[r1 + xs0[i]] + (x.v[r1 + xs1[i]] - x.v[r1 + xs0[i]]) * fx[i]
                    v[dst + j * ow + i] = a + (b - a) * wy
                }
            }
        }
        System.arraycopy(skip.v, 0, v, x.c * oh * ow, skip.v.size)
        var y = pointwise(FMap(x.c + skip.c, oh, ow, v), take(), relu = true)
        y = depthwise(y, take(), 1, relu = true)
        return pointwise(y, take(), relu = true)
    }

    private fun pointwise(x: FMap, conv: Conv, relu: Boolean): FMap {
        val hw = x.h * x.w
        val out = FloatArray(conv.cout * hw)
        val cin = x.c
        val wt = conv.w
        val xv = x.v
        // Four output channels per pass so each input value is read once for all four
        parallel((conv.cout + 3) / 4, cin.toLong() * hw * 4) { from, to ->
            for (g in from until to) {
                val co0 = g * 4
                val n = min(4, conv.cout - co0)
                if (n < 4) {
                    for (co in co0 until co0 + n) pointwiseOne(xv, wt, conv.b[co], co, cin, hw, out, relu)
                    continue
                }
                val o0 = co0 * hw
                val o1 = o0 + hw
                val o2 = o1 + hw
                val o3 = o2 + hw
                java.util.Arrays.fill(out, o0, o1, conv.b[co0])
                java.util.Arrays.fill(out, o1, o2, conv.b[co0 + 1])
                java.util.Arrays.fill(out, o2, o3, conv.b[co0 + 2])
                java.util.Arrays.fill(out, o3, o3 + hw, conv.b[co0 + 3])
                for (ci in 0 until cin) {
                    val w0 = wt[co0 * cin + ci]
                    val w1 = wt[(co0 + 1) * cin + ci]
                    val w2 = wt[(co0 + 2) * cin + ci]
                    val w3 = wt[(co0 + 3) * cin + ci]
                    val io = ci * hw
                    for (p in 0 until hw) {
                        val v = xv[io + p]
                        out[o0 + p] += w0 * v
                        out[o1 + p] += w1 * v
                        out[o2 + p] += w2 * v
                        out[o3 + p] += w3 * v
                    }
                }
                if (relu) for (i in o0 until o3 + hw) if (out[i] < 0f) out[i] = 0f
            }
        }
        return FMap(conv.cout, x.h, x.w, out)
    }

    private fun pointwiseOne(
        xv: FloatArray, wt: FloatArray, bias: Float, co: Int, cin: Int, hw: Int, out: FloatArray, relu: Boolean
    ) {
        val o = co * hw
        java.util.Arrays.fill(out, o, o + hw, bias)
        for (ci in 0 until cin) {
            val wv = wt[co * cin + ci]
            val io = ci * hw
            for (p in 0 until hw) out[o + p] += wv * xv[io + p]
        }
        if (relu) for (p in o until o + hw) if (out[p] < 0f) out[p] = 0f
    }

    private fun depthwise(x: FMap, conv: Conv, stride: Int, relu: Boolean): FMap {
        val oh = (x.h - 1) / stride + 1
        val ow = (x.w - 1) / stride + 1
        val out = FloatArray(x.c * oh * ow)
        val xv = x.v
        val wt = conv.w
        parallel(x.c, oh.toLong() * ow * 9) { from, to ->
            for (c in from until to) {
                val src = c * x.h * x.w
                val dst = c * oh * ow
                val wb = c * 9
                val bias = conv.b[c]
                for (j in 0 until oh) {
                    val yc = j * stride
                    for (i in 0 until ow) {
                        val xc = i * stride
                        var s = bias
                        if (yc >= 1 && yc + 1 < x.h && xc >= 1 && xc + 1 < x.w) {
                            // Interior: no bounds checks
                            var r = src + (yc - 1) * x.w + xc - 1
                            s += wt[wb] * xv[r] + wt[wb + 1] * xv[r + 1] + wt[wb + 2] * xv[r + 2]
                            r += x.w
                            s += wt[wb + 3] * xv[r] + wt[wb + 4] * xv[r + 1] + wt[wb + 5] * xv[r + 2]
                            r += x.w
                            s += wt[wb + 6] * xv[r] + wt[wb + 7] * xv[r + 1] + wt[wb + 8] * xv[r + 2]
                        } else {
                            for (ky in 0 until 3) {
                                val yy = yc - 1 + ky
                                if (yy < 0 || yy >= x.h) continue
                                val row = src + yy * x.w
                                for (kx in 0 until 3) {
                                    val xx = xc - 1 + kx
                                    if (xx < 0 || xx >= x.w) continue
                                    s += wt[wb + ky * 3 + kx] * xv[row + xx]
                                }
                            }
                        }
                        out[dst + j * ow + i] = if (relu && s < 0f) 0f else s
                    }
                }
            }
        }
        return FMap(x.c, oh, ow, out)
    }

    private fun full3x3(x: FMap, conv: Conv, stride: Int, relu: Boolean): FMap {
        val oh = (x.h - 1) / stride + 1
        val ow = (x.w - 1) / stride + 1
        val out = FloatArray(conv.cout * oh * ow)
        parallel(conv.cout, oh.toLong() * ow * x.c * 9) { from, to ->
            for (co in from until to) {
                val dst = co * oh * ow
                for (j in 0 until oh) {
                    for (i in 0 until ow) {
                        var s = conv.b[co]
                        for (ci in 0 until x.c) {
                            val src = ci * x.h * x.w
                            val wb = (co * x.c + ci) * 9
                            for (ky in 0 until 3) {
                                val yy = j * stride - 1 + ky
                                if (yy < 0 || yy >= x.h) continue
                                val row = src + yy * x.w
                                for (kx in 0 until 3) {
                                    val xx = i * stride - 1 + kx
                                    if (xx < 0 || xx >= x.w) continue
                                    s += conv.w[wb + ky * 3 + kx] * x.v[row + xx]
                                }
                            }
                        }
                        out[dst + j * ow + i] = if (relu && s < 0f) 0f else s
                    }
                }
            }
        }
        return FMap(conv.cout, oh, ow, out)
    }

    /**
     * Runs [body] over 0 until [count] in contiguous chunks, on the pool when the layer is big
     * enough ([costPerItem] multiply-adds per item) to be worth it; the caller runs one chunk.
     */
    private inline fun parallel(count: Int, costPerItem: Long, crossinline body: (Int, Int) -> Unit) {
        val threads = min(THREADS, count)
        if (threads <= 1 || count * costPerItem < PARALLEL_MIN_WORK) {
            body(0, count)
            return
        }
        val latch = CountDownLatch(threads - 1)
        var failure: Throwable? = null
        val chunk = (count + threads - 1) / threads
        for (t in 1 until threads) {
            val from = t * chunk
            val to = min(count, from + chunk)
            pool.execute {
                try {
                    if (from < to) body(from, to)
                } catch (e: Throwable) {
                    synchronized(latch) { failure = e }
                } finally {
                    latch.countDown()
                }
            }
        }
        body(0, min(count, chunk))
        latch.await()
        synchronized(latch) { failure }?.let { throw it }
    }

    companion object {
        const val INPUT = 224
        const val OUTPUT = 112
        private const val MAGIC = 0x50474E31 // "PGN1"

        /** Worker threads (including the caller); phones have 4-8 cores, some of them slow. */
        private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

        /** Layers below this many multiply-adds run on the calling thread only. */
        private const val PARALLEL_MIN_WORK = 400_000L

        private val pool: ExecutorService by lazy {
            Executors.newFixedThreadPool(max(1, THREADS - 1)) { r ->
                Thread(r, "pagenet").apply { isDaemon = true }
            }
        }

        /**
         * Reads weights written by the training exporter: magic, layer count, then per layer
         * cout, cinPerGroup, k, int8 weights, per-channel float scales and float biases.
         */
        fun load(stream: InputStream): PageSegmenter {
            DataInputStream(stream.buffered()).use { input ->
                require(input.readInt() == MAGIC) { "not a page segmenter model" }
                val count = input.readInt()
                val convs = ArrayList<Conv>(count)
                repeat(count) {
                    val cout = input.readInt()
                    val cin = input.readInt()
                    val k = input.readInt()
                    val per = cin * k * k
                    val q = ByteArray(cout * per)
                    input.readFully(q)
                    val scale = FloatArray(cout) { input.readFloat() }
                    val bias = FloatArray(cout) { input.readFloat() }
                    val w = FloatArray(q.size) { i -> q[i] * scale[i / per] }
                    convs += Conv(cout, cin, k, w, bias)
                }
                return PageSegmenter(convs)
            }
        }
    }
}
