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
     * Applies rotation (in multiples of 90 degrees) and filter non-destructively onto a new Bitmap.
     * Caller owns the returned Bitmap and is responsible for recycling it (and the input if different).
     */
    fun processBitmap(
        source: Bitmap,
        filterType: PageFilterType,
        rotationDegrees: Int
    ): Bitmap {
        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        val rotated = if (normalizedRot != 0) {
            rotateBitmap(source, normalizedRot)
        } else {
            source
        }

        if (filterType == PageFilterType.ORIGINAL) {
            return if (rotated === source) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                rotated
            }
        }

        val out = try {
            Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        } finally {
            // If we created an intermediate rotated bitmap, wait until draw completes before recycling
        }

        try {
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            paint.colorFilter = ColorMatrixColorFilter(colorMatrixFor(filterType))
            canvas.drawBitmap(rotated, 0f, 0f, paint)
        } finally {
            if (rotated !== source) {
                rotated.recycle()
            }
        }

        return out
    }

    fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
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
