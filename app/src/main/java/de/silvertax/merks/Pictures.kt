package de.silvertax.merks

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.style.ReplacementSpan
import kotlin.math.max
import kotlin.math.min

/** A disc in one colour, or in slices of several: a colour to choose, or the one chosen. */
class Disc(private val colours: List<Int>) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val slice = 360f / colours.size
        colours.forEachIndexed { i, colour ->
            paint.color = colour
            canvas.drawArc(RectF(bounds), i * slice - 90, slice, true, paint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Asked for by Android all the same")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** A [picture] in front of a name in a list, [size] px wide and high and so many before the name: at the height of the letters, whatever their size. */
class PictureSpan(private val picture: Drawable, private val size: Int, private val gap: Int) : ReplacementSpan() {
    private fun middle(paint: Paint): Int = paint.fontMetricsInt.run { (ascent + descent) / 2 }

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) {
            val middle = middle(paint)
            fm.ascent = min(fm.ascent, middle - size / 2)
            fm.descent = max(fm.descent, middle + size - size / 2)
            fm.top = min(fm.top, fm.ascent)
            fm.bottom = max(fm.bottom, fm.descent)
        }
        return size + gap
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val at = canvas.save()
        canvas.translate(x, (y + middle(paint) - size / 2).toFloat())
        picture.setBounds(0, 0, size, size)
        picture.draw(canvas)
        canvas.restoreToCount(at)
    }
}
