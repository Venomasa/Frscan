package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint

enum class PageFilterType {
    ORIGINAL,
    ENHANCED,
    BW_CRISP,
    GRAYSCALE;

    companion object {
        fun fromString(raw: String): PageFilterType {
            return entries.firstOrNull { it.name == raw } ?: ORIGINAL
        }
    }
}

object ImageFilterEngine {

    /**
     * Applies rotation (in multiples of 90 degrees) and filter in a single pass onto a new Bitmap.
     * Caller owns the returned Bitmap and is responsible for recycling it (and the input if different).
     */
    fun processBitmap(
        source: Bitmap,
        filterType: PageFilterType,
        rotationDegrees: Int
    ): Bitmap {
        val normalizedRot = ((rotationDegrees % 360) + 360) % 360

        if (filterType == PageFilterType.ORIGINAL) {
            return rotateBitmap(source, normalizedRot)
        }

        val swapDims = normalizedRot == 90 || normalizedRot == 270
        val outW = if (swapDims) source.height else source.width
        val outH = if (swapDims) source.width else source.height
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(out)
            val matrix = Matrix()
            when (normalizedRot) {
                90 -> {
                    matrix.postRotate(90f)
                    matrix.postTranslate(source.height.toFloat(), 0f)
                }
                180 -> {
                    matrix.postRotate(180f)
                    matrix.postTranslate(source.width.toFloat(), source.height.toFloat())
                }
                270 -> {
                    matrix.postRotate(270f)
                    matrix.postTranslate(0f, source.width.toFloat())
                }
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            paint.colorFilter = ColorMatrixColorFilter(colorMatrixFor(filterType))
            canvas.drawBitmap(source, matrix, paint)
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }

    fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Failed to copy bitmap")
        }
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun colorMatrixFor(filterType: PageFilterType): ColorMatrix {
        return when (filterType) {
            PageFilterType.ORIGINAL -> ColorMatrix()
            PageFilterType.ENHANCED -> {
                // Boost contrast and lift highlights slightly so paper looks crisp white
                val contrast = 1.32f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 14f
                val cm = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                val sat = ColorMatrix().apply { setSaturation(1.12f) }
                cm.postConcat(sat)
                cm
            }
            PageFilterType.GRAYSCALE -> {
                ColorMatrix().apply { setSaturation(0f) }
            }
            PageFilterType.BW_CRISP -> {
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 2.4f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 24f
                val thresholdLike = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                gray.postConcat(thresholdLike)
                gray
            }
        }
    }
}
