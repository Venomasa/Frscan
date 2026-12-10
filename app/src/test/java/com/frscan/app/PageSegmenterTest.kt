package com.frscan.app

import com.frscan.app.engine.PageSegmenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** The pure-Kotlin network must reproduce the training framework's output for the bundled weights. */
class PageSegmenterTest {

    private val model = File("src/main/assets/pagenet.bin")
    private val reference = File("src/test/resources/pagenet_ref.bin")

    @Test
    fun kotlinRuntime_matchesTrainingFramework() {
        val net = model.inputStream().use { PageSegmenter.load(it) }
        DataInputStream(reference.inputStream().buffered()).use { input ->
            val w = input.readInt()
            val h = input.readInt()
            assertEquals(PageSegmenter.INPUT, w)
            assertEquals(PageSegmenter.INPUT, h)
            val rgb = ByteArray(w * h * 3)
            input.readFully(rgb)
            val pixels = IntArray(w * h) { i ->
                val r = rgb[3 * i].toInt() and 0xFF
                val g = rgb[3 * i + 1].toInt() and 0xFF
                val b = rgb[3 * i + 2].toInt() and 0xFF
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            val expected = FloatArray(PageSegmenter.OUTPUT * PageSegmenter.OUTPUT) { input.readFloat() }
            val got = net.segment(pixels, w, h)
            assertEquals(expected.size, got.size)
            var worst = 0f
            for (i in got.indices) worst = max(worst, abs(got[i] - expected[i]))
            assertTrue("max difference $worst", worst < 2e-3f)
        }
    }

    @Test
    fun rejectsForeignFiles() {
        val result = runCatching { PageSegmenter.load(ByteArray(16).inputStream()) }
        assertTrue(result.isFailure)
    }
}
