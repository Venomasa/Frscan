package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class IdCardRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

enum class IdCardTemplate {
    /** Large centered ID-1 cards filling the A4 sheet cleanly for easy reading. */
    LARGE_A4,
    /** Exact 1:1 physical ISO/IEC 7810 ID-1 print size (85.60 x 53.98 mm on A4). */
    ACTUAL_1_TO_1,
    /** ISO/IEC 7810 ID-3 Passport page (125 x 88 mm on A4). */
    PASSPORT_ID3
}

data class IdCardA4Layout(
    val frontRect: IdCardRect,
    val backRect: IdCardRect
)

object IdCardComposer {
    // ISO/IEC 7810 ID-1 card standard aspect ratio: 85.60mm x 53.98mm
    const val ID_CARD_ASPECT_RATIO = 85.60f / 53.98f
    const val PASSPORT_ASPECT_RATIO = 125.0f / 88.0f

    // 200 DPI A4 canvas (210 x 297 mm -> ~1654 x 2339 px)
    const val A4_WIDTH_PX = 1654
    const val A4_HEIGHT_PX = 2339
    private const val A4_WIDTH_MM = 210f
    private const val A4_HEIGHT_MM = 297f

    /**
     * Pure geometry layout calculator so front & back cards sit centered in the upper
     * and lower halves of an A4 sheet without overlap and preserving ISO proportions.
     */
    fun computeIdCardA4Rects(
        pageWidth: Int = A4_WIDTH_PX,
        pageHeight: Int = A4_HEIGHT_PX,
        template: IdCardTemplate = IdCardTemplate.LARGE_A4
    ): IdCardA4Layout {
        val gapBetweenCards = (pageHeight * 0.06f).toInt()
        val (cardW, cardH) = when (template) {
            IdCardTemplate.LARGE_A4 -> {
                val horizontalMargin = (pageWidth * 0.14f).toInt()
                val verticalMargin = (pageHeight * 0.08f).toInt()
                val maxCardW = pageWidth - horizontalMargin * 2
                val halfAvailableH = (pageHeight - verticalMargin * 2 - gapBetweenCards) / 2
                var w = maxCardW
                var h = (w / ID_CARD_ASPECT_RATIO).toInt()
                if (h > halfAvailableH) {
                    h = halfAvailableH
                    w = (h * ID_CARD_ASPECT_RATIO).toInt()
                }
                w to h
            }
            IdCardTemplate.ACTUAL_1_TO_1 -> {
                val w = (pageWidth * (85.60f / A4_WIDTH_MM)).roundToInt()
                val h = (pageHeight * (53.98f / A4_HEIGHT_MM)).roundToInt()
                w to h
            }
            IdCardTemplate.PASSPORT_ID3 -> {
                val w = (pageWidth * (125.0f / A4_WIDTH_MM)).roundToInt()
                val h = (pageHeight * (88.0f / A4_HEIGHT_MM)).roundToInt()
                w to h
            }
        }

        val left = (pageWidth - cardW) / 2
        val totalContentH = cardH * 2 + gapBetweenCards
        val topStart = (pageHeight - totalContentH) / 2

        val front = IdCardRect(
            left = left,
            top = topStart,
            right = left + cardW,
            bottom = topStart + cardH
        )
        val backTop = topStart + cardH + gapBetweenCards
        val back = IdCardRect(
            left = left,
            top = backTop,
            right = left + cardW,
            bottom = backTop + cardH
        )
        return IdCardA4Layout(frontRect = front, backRect = back)
    }

    /**
     * Pure fit-center helper so non-ID-1 photos fit inside [target] without stretching faces or text.
     */
    fun computeFitCenterRect(srcW: Int, srcH: Int, target: IdCardRect): IdCardRect {
        if (srcW <= 0 || srcH <= 0 || target.width <= 0 || target.height <= 0) return target
        val scale = min(target.width.toFloat() / srcW.toFloat(), target.height.toFloat() / srcH.toFloat())
        val drawW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val drawH = (srcH * scale).roundToInt().coerceAtLeast(1)
        val left = target.left + (target.width - drawW) / 2
        val top = target.top + (target.height - drawH) / 2
        return IdCardRect(left = left, top = top, right = left + drawW, bottom = top + drawH)
    }

    /**
     * Composes [frontFile] and [backFile] onto a white A4 JPEG written to [outputFile].
     * Streams one side at a time and recycles all bitmaps in finally blocks.
     * Returns true only when both sides decode and the JPEG writes successfully.
     */
    fun composeIdCardA4(
        frontFile: File,
        backFile: File,
        outputFile: File,
        template: IdCardTemplate = IdCardTemplate.LARGE_A4,
        frontRotationDeg: Int? = null,
        backRotationDeg: Int? = null
    ): Boolean {
        val canvasBitmap = Bitmap.createBitmap(A4_WIDTH_PX, A4_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(canvasBitmap)
            canvas.drawColor(Color.WHITE)

            val layout = computeIdCardA4Rects(A4_WIDTH_PX, A4_HEIGHT_PX, template)
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(45, 0, 0, 0)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }

            if (!drawCard(canvas, frontFile, layout.frontRect, bitmapPaint, borderPaint, frontRotationDeg)) return false
            if (!drawCard(canvas, backFile, layout.backRect, bitmapPaint, borderPaint, backRotationDeg)) return false

            outputFile.parentFile?.mkdirs()
            val ok = FileOutputStream(outputFile).use { out ->
                val compressed = canvasBitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
                out.flush()
                compressed
            }
            if (!ok) {
                outputFile.delete()
            }
            return ok
        } catch (t: Throwable) {
            outputFile.delete()
            throw t
        } finally {
            canvasBitmap.recycle()
        }
    }

    private fun drawCard(
        canvas: Canvas,
        file: File,
        target: IdCardRect,
        bitmapPaint: Paint,
        borderPaint: Paint,
        rotationOverride: Int?
    ): Boolean {
        val decoded = decodeSampled(file, target.width, target.height) ?: return false
        val rot = rotationOverride?.let { ((it % 360) + 360) % 360 }
            ?: if (decoded.height > decoded.width * 1.15f) 90 else 0
        val oriented = if (rot != 0) {
            try {
                ImageFilterEngine.rotateBitmap(decoded, rot)
            } finally {
                decoded.recycle()
            }
        } else {
            decoded
        }

        try {
            val fitted = computeFitCenterRect(oriented.width, oriented.height, target)
            val srcRect = Rect(0, 0, oriented.width, oriented.height)
            val dstRect = RectF(
                fitted.left.toFloat(),
                fitted.top.toFloat(),
                fitted.right.toFloat(),
                fitted.bottom.toFloat()
            )
            canvas.drawBitmap(oriented, srcRect, dstRect, bitmapPaint)
            canvas.drawRect(dstRect, borderPaint)
            return true
        } finally {
            oriented.recycle()
        }
    }

    private fun decodeSampled(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val targetLong = max(reqWidth, reqHeight)
        var inSampleSize = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w / 2 >= targetLong || h / 2 >= targetLong) {
            inSampleSize *= 2
            w /= 2
            h /= 2
        }

        val opts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }
}
