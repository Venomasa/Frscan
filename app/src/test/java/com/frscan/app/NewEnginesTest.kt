package com.frscan.app

import com.frscan.app.engine.BookSplitEngine
import com.frscan.app.engine.NormalizedRect
import com.frscan.app.engine.RedactStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewEnginesTest {

    @Test
    fun normalizedRect_clampsSwapsAndValidatesArea() {
        val reversed = NormalizedRect(
            left = 0.8f,
            top = 1.2f,
            right = -0.1f,
            bottom = 0.3f,
            style = RedactStyle.PIXELATE
        ).normalized()

        assertEquals(0.0f, reversed.left, 0.0001f)
        assertEquals(0.8f, reversed.right, 0.0001f)
        assertEquals(0.3f, reversed.top, 0.0001f)
        assertEquals(1.0f, reversed.bottom, 0.0001f)
        assertEquals(RedactStyle.PIXELATE, reversed.style)
        assertTrue(reversed.isUsable())

        val tinyTap = NormalizedRect(0.5f, 0.5f, 0.505f, 0.505f)
        assertFalse(tinyTap.isUsable())
    }

    @Test
    fun bookSplitEngine_ordersRtlAndLtrCorrectlyAndClampsRatio() {
        val (rtlFirst, rtlSecond) = BookSplitEngine.computeSplitRects(
            width = 2000,
            height = 1400,
            splitRatio = 0.5f,
            rtlOrder = true
        )
        // RTL: right page is first (1000..2000), left page is second (0..1000)
        assertEquals(1000, rtlFirst.left)
        assertEquals(2000, rtlFirst.right)
        assertEquals(0, rtlSecond.left)
        assertEquals(1000, rtlSecond.right)
        assertEquals(2000, rtlFirst.width + rtlSecond.width)

        val (ltrFirst, ltrSecond) = BookSplitEngine.computeSplitRects(
            width = 2000,
            height = 1400,
            splitRatio = 0.05f, // Clamped to 0.2f -> 400px
            rtlOrder = false
        )
        assertEquals(0, ltrFirst.left)
        assertEquals(400, ltrFirst.right)
        assertEquals(400, ltrSecond.left)
        assertEquals(2000, ltrSecond.right)
    }
}
