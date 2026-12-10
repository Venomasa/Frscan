package com.frscan.app.engine

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Small convolutional network that marks which pixels of a photo belong to the document sheet.
 * Pure Kotlin (no native code): weights come from the bundled `pagenet.bin` asset (int8 per
 * output channel with a float scale, BatchNorm already folded in) and the layer graph below
 * mirrors the training model exactly. Input is the photo squeezed to [INPUT] x [INPUT] RGB; the
 * output is a sheet probability map of [OUTPUT] x [OUTPUT].
 */
class PageSegmenter private constructor(private val convs: List<Conv>) {

    private class Conv(val cout: Int, val cinPerGroup: Int, val k: Int, val w: FloatArray, val b: FloatArray)

    private class FMap(val c: Int, val h: Int, val w: Int, val v: FloatArray)

    private var next = 0
    private fun take(): Conv = convs[next++]

    /** Sheet probability (0..1) per cell, row-major [OUTPUT] x [OUTPUT]. [pixels] is ARGB. */
    @Synchronized
    fun segment(pixels: IntArray, width: Int, height: Int): FloatArray {
        next = 0
        var x = input(pixels, width, height)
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

    private fun input(pixels: IntArray, width: Int, height: Int): FMap {
        val n = INPUT
        val small = if (width == n && height == n) pixels else AutoDocumentDetector.areaDownsample(pixels, width, height, n, n)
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
        for (co in 0 until conv.cout) {
            val o = co * hw
            val bias = conv.b[co]
            for (p in 0 until hw) out[o + p] = bias
            val wo = co * cin
            for (ci in 0 until cin) {
                val wv = conv.w[wo + ci]
                if (wv == 0f) continue
                val io = ci * hw
                for (p in 0 until hw) out[o + p] += wv * x.v[io + p]
            }
            if (relu) for (p in 0 until hw) if (out[o + p] < 0f) out[o + p] = 0f
        }
        return FMap(conv.cout, x.h, x.w, out)
    }

    private fun depthwise(x: FMap, conv: Conv, stride: Int, relu: Boolean): FMap {
        val oh = (x.h - 1) / stride + 1
        val ow = (x.w - 1) / stride + 1
        val out = FloatArray(x.c * oh * ow)
        for (c in 0 until x.c) {
            val src = c * x.h * x.w
            val dst = c * oh * ow
            val wb = c * 9
            for (j in 0 until oh) {
                for (i in 0 until ow) {
                    var s = conv.b[c]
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
                    out[dst + j * ow + i] = if (relu && s < 0f) 0f else s
                }
            }
        }
        return FMap(x.c, oh, ow, out)
    }

    private fun full3x3(x: FMap, conv: Conv, stride: Int, relu: Boolean): FMap {
        val oh = (x.h - 1) / stride + 1
        val ow = (x.w - 1) / stride + 1
        val out = FloatArray(conv.cout * oh * ow)
        for (co in 0 until conv.cout) {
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
        return FMap(conv.cout, oh, ow, out)
    }

    companion object {
        const val INPUT = 224
        const val OUTPUT = 112
        private const val MAGIC = 0x50474E31 // "PGN1"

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
