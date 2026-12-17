package com.frscan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A point in page coordinates normalized to 0..1 (x of width, y of height). */
data class NPoint(val x: Float, val y: Float)

enum class MarkupTool { PEN, HIGHLIGHT, ARROW, TEXT, SIGNATURE }

/**
 * Marks drawn on a page. Sizes are fractions of the page width so the on-screen preview and the
 * full-resolution result look the same.
 */
sealed interface Markup {
    data class Ink(
        val points: List<NPoint>,
        val argb: Int,
        val widthFraction: Float,
        val highlighter: Boolean = false
    ) : Markup

    data class Arrow(val from: NPoint, val to: NPoint, val argb: Int, val widthFraction: Float) : Markup

    /** [anchor] is the top-start corner of the first line. */
    data class Note(val anchor: NPoint, val text: String, val argb: Int, val sizeFraction: Float) : Markup

    /** A saved signature image; [aspect] is its height divided by its width. */
    data class Signature(
        val center: NPoint,
        val widthFraction: Float,
        val aspect: Float,
        val path: String,
        val argb: Int
    ) : Markup
}

object MarkupEngine {

    /** Arrow head wings for a shaft [fromX,fromY] -> [toX,toY] in pixels (pure, unit-tested). */
    fun arrowHead(
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        headLength: Float,
        spreadRadians: Double = Math.toRadians(28.0)
    ): FloatArray {
        val angle = atan2((toY - fromY).toDouble(), (toX - fromX).toDouble())
        val left = angle + Math.PI - spreadRadians
        val right = angle + Math.PI + spreadRadians
        return floatArrayOf(
            (toX + headLength * cos(left)).toFloat(), (toY + headLength * sin(left)).toFloat(),
            (toX + headLength * cos(right)).toFloat(), (toY + headLength * sin(right)).toFloat()
        )
    }

    /** Pixel rectangle of a signature placed on a [width] x [height] page (pure, unit-tested). */
    fun signatureRect(sig: Markup.Signature, width: Float, height: Float): FloatArray {
        val w = sig.widthFraction * width
        val h = w * sig.aspect
        val cx = sig.center.x * width
        val cy = sig.center.y * height
        return floatArrayOf(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /** True when a stroke is long enough to keep (a single tap still leaves a dot). */
    fun isUsableArrow(from: NPoint, to: NPoint): Boolean = hypot(to.x - from.x, to.y - from.y) >= 0.02f

    /**
     * Converts a highlighter color into an opaque pastel tint for [PorterDuff.Mode.MULTIPLY].
     * Android's MULTIPLY multiplies alpha too (leaving transparent holes on ARGB_8888 bitmaps
     * that turn muddy/dark on JPEG export), so keeping alpha at 0xFF and lightening RGB towards
     * white preserves crisp dark text with vibrant translucent-looking highlights.
     */
    internal fun highlighterMultiplyColor(argb: Int, strength: Float = 0.55f): Int {
        val s = strength.coerceIn(0f, 1f)
        val r = (255 - ((255 - ((argb ushr 16) and 0xFF)) * s).roundToInt()).coerceIn(0, 255)
        val g = (255 - ((255 - ((argb ushr 8) and 0xFF)) * s).roundToInt()).coerceIn(0, 255)
        val b = (255 - ((255 - (argb and 0xFF)) * s).roundToInt()).coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Returns a new bitmap with [markups] painted onto a copy of [source]. */
    fun render(source: Bitmap, markups: List<Markup>, loadSignature: (String) -> Bitmap?): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Failed to allocate bitmap for markup")
        val loaded = HashMap<String, Bitmap?>()
        return try {
            draw(Canvas(out), out.width.toFloat(), out.height.toFloat(), markups) { path ->
                loaded.getOrPut(path) { loadSignature(path) }
            }
            out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        } finally {
            loaded.values.forEach { if (it != null && !it.isRecycled) it.recycle() }
        }
    }

    /** Draws [markups] on [canvas] covering a [width] x [height] page (shared by preview and result). */
    fun draw(canvas: Canvas, width: Float, height: Float, markups: List<Markup>, signature: (String) -> Bitmap?) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (m in markups) {
            when (m) {
                is Markup.Ink -> {
                    if (m.points.isEmpty()) continue
                    stroke.color = if (m.highlighter) highlighterMultiplyColor(m.argb) else m.argb
                    stroke.strokeWidth = (m.widthFraction * width).coerceAtLeast(1f)
                    stroke.strokeCap = if (m.highlighter) Paint.Cap.SQUARE else Paint.Cap.ROUND
                    stroke.xfermode = if (m.highlighter) PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) else null
                    if (m.points.size == 1) {
                        val p = m.points[0]
                        canvas.drawPoint(p.x * width, p.y * height, stroke)
                    } else {
                        val path = Path()
                        val first = m.points[0]
                        path.moveTo(first.x * width, first.y * height)
                        for (i in 1 until m.points.size) {
                            val prev = m.points[i - 1]
                            val cur = m.points[i]
                            // Midpoint quadratic smoothing
                            path.quadTo(
                                prev.x * width, prev.y * height,
                                (prev.x + cur.x) / 2f * width, (prev.y + cur.y) / 2f * height
                            )
                        }
                        val last = m.points.last()
                        path.lineTo(last.x * width, last.y * height)
                        canvas.drawPath(path, stroke)
                    }
                    stroke.xfermode = null
                    stroke.strokeCap = Paint.Cap.ROUND
                }
                is Markup.Arrow -> {
                    stroke.color = m.argb
                    stroke.strokeWidth = (m.widthFraction * width).coerceAtLeast(1f)
                    val fx = m.from.x * width
                    val fy = m.from.y * height
                    val tx = m.to.x * width
                    val ty = m.to.y * height
                    canvas.drawLine(fx, fy, tx, ty, stroke)
                    val head = arrowHead(fx, fy, tx, ty, headLength = stroke.strokeWidth * 4.5f + width * 0.01f)
                    val headPath = Path().apply {
                        moveTo(head[0], head[1])
                        lineTo(tx, ty)
                        lineTo(head[2], head[3])
                    }
                    canvas.drawPath(headPath, stroke)
                }
                is Markup.Note -> {
                    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = m.argb
                        textSize = (m.sizeFraction * width).coerceAtLeast(6f)
                        isFakeBoldText = false
                    }
                    val margin = (width * 0.02f).coerceAtLeast(4f)
                    val minBoxW = (width * 0.25f).coerceAtLeast(32f)
                    val anchorX = (m.anchor.x * width).coerceIn(margin, (width - margin).coerceAtLeast(margin))
                    val anchorY = (m.anchor.y * height).coerceIn(margin, (height - margin).coerceAtLeast(margin))
                    val availW = (width - anchorX - margin).coerceAtLeast(minBoxW).coerceAtMost((width - 2 * margin).coerceAtLeast(1f))
                    val drawX = min(anchorX, (width - margin - availW).coerceAtLeast(margin))
                    val layout = StaticLayout.Builder
                        .obtain(m.text, 0, m.text.length, textPaint, availW.roundToInt().coerceAtLeast(1))
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .build()
                    val clampedY = anchorY.coerceAtMost((height - margin - layout.height).coerceAtLeast(margin))
                    canvas.save()
                    canvas.translate(drawX, clampedY)
                    layout.draw(canvas)
                    canvas.restore()
                }
                is Markup.Signature -> {
                    val bmp = signature(m.path) ?: continue
                    if (bmp.isRecycled) continue
                    val r = signatureRect(m, width, height)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        colorFilter = PorterDuffColorFilter(m.argb, PorterDuff.Mode.SRC_IN)
                    }
                    canvas.drawBitmap(bmp, null, RectF(r[0], r[1], r[2], r[3]), paint)
                }
            }
        }
    }

    /**
     * Renders signature strokes (normalized to a [padWidth] x [padHeight] pad) into a transparent,
     * tightly cropped bitmap with black ink. Returns null when nothing was drawn.
     */
    fun renderSignature(strokes: List<List<NPoint>>, padWidth: Float, padHeight: Float, outWidth: Int = 1200): Bitmap? {
        val points = strokes.flatten()
        if (points.isEmpty()) return null
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val pxW = ((maxX - minX) * padWidth).coerceAtLeast(1f)
        val pxH = ((maxY - minY) * padHeight).coerceAtLeast(1f)
        val strokeWidth = outWidth * 0.012f
        val margin = strokeWidth * 2f
        val maxOutHeight = outWidth * 2
        val scale = min((outWidth - 2 * margin) / pxW, (maxOutHeight - 2 * margin) / pxH)
        val actualWidth = (pxW * scale + 2 * margin).roundToInt().coerceIn(16, outWidth)
        val actualHeight = (pxH * scale + 2 * margin).roundToInt().coerceIn(16, maxOutHeight)
        val bmp = Bitmap.createBitmap(actualWidth, actualHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.strokeWidth = strokeWidth
            color = 0xFF000000.toInt()
        }
        fun px(p: NPoint) = (p.x - minX) * padWidth * scale + margin
        fun py(p: NPoint) = (p.y - minY) * padHeight * scale + margin
        for (s in strokes) {
            if (s.isEmpty()) continue
            if (s.size == 1) {
                canvas.drawPoint(px(s[0]), py(s[0]), paint)
                continue
            }
            val path = Path()
            path.moveTo(px(s[0]), py(s[0]))
            for (i in 1 until s.size) {
                val prev = s[i - 1]
                val cur = s[i]
                path.quadTo(px(prev), py(prev), (px(prev) + px(cur)) / 2f, (py(prev) + py(cur)) / 2f)
            }
            path.lineTo(px(s.last()), py(s.last()))
            canvas.drawPath(path, paint)
        }
        return bmp
    }
}
