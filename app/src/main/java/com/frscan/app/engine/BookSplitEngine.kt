package com.frscan.app.engine

import android.graphics.Bitmap
import kotlin.math.roundToInt

object BookSplitEngine {

    /**
     * Pure geometry calculator (unit-tested):
     * Splits a two-page book spread vertically at [splitRatio] (clamped to 20%..80%),
     * returning (firstPageRect, secondPageRect) ordered RTL (right -> left) for Arabic
     * or LTR (left -> right) for English.
     */
    fun computeSplitRects(
        width: Int,
        height: Int,
        splitRatio: Float = 0.5f,
        rtlOrder: Boolean = true
    ): Pair<IdCardRect, IdCardRect> {
        require(width >= 10 && height >= 10) { "Bitmap too small to split" }
        val safeRatio = if (splitRatio.isFinite()) splitRatio else 0.5f
        val ratio = safeRatio.coerceIn(0.2f, 0.8f)
        val splitX = (width * ratio).roundToInt().coerceIn(1, width - 1)

        val leftRect = IdCardRect(left = 0, top = 0, right = splitX, bottom = height)
        val rightRect = IdCardRect(left = splitX, top = 0, right = width, bottom = height)

        return if (rtlOrder) {
            rightRect to leftRect
        } else {
            leftRect to rightRect
        }
    }

    /**
     * Splits [source] into two newly allocated Bitmaps ordered by [rtlOrder].
     * Caller owns both returned Bitmaps and must recycle them after saving.
     */
    fun splitBitmap(
        source: Bitmap,
        splitRatio: Float = 0.5f,
        rtlOrder: Boolean = true
    ): Pair<Bitmap, Bitmap> {
        val (firstRect, secondRect) = computeSplitRects(
            width = source.width,
            height = source.height,
            splitRatio = splitRatio,
            rtlOrder = rtlOrder
        )
        val firstBmp = Bitmap.createBitmap(
            source,
            firstRect.left,
            firstRect.top,
            firstRect.width,
            firstRect.height
        )
        val secondBmp = try {
            Bitmap.createBitmap(
                source,
                secondRect.left,
                secondRect.top,
                secondRect.width,
                secondRect.height
            )
        } catch (t: Throwable) {
            firstBmp.recycle()
            throw t
        }
        return firstBmp to secondBmp
    }
}
