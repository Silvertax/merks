package de.silvertax.merks

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.StaticLayout
import android.text.TextPaint
import android.util.SizeF
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import kotlin.math.ceil

/**
 * The room a widget has on the home screen, in dp. How high its rows are differs a lot: on a Pixel 7 Pro
 * two of them are 246 dp with the smallest display size and 139 dp with the largest, and who sets that
 * often has large print as well. So nothing here goes by rows, only by what fits, measured with [Ruler].
 */
object WidgetRoom {
    /** Android takes at most this many layouts for one widget. */
    const val MOST = 16

    /**
     * The sizes in which the home screen shows a widget, upright and sideways, as it told them; none
     * before Android 12 and from home screens that do not tell.
     */
    @Suppress("DEPRECATION")
    fun told(options: Bundle?): List<SizeF> {
        if (Build.VERSION.SDK_INT < 31 || options == null) return emptyList()
        val sizes = runCatching { options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES) }.getOrNull()
        return sizes.orEmpty().filter { it.width >= 1f && it.height >= 1f }.distinct().take(4)
    }

    /**
     * One layout for each size the home screen [told], made for exactly that room, and one for each of the
     * [steps], the most important first: with them it changes at once while the widget is being resized,
     * and fits on home screens that do not tell. The home screen takes the one that fits and comes closest.
     */
    @RequiresApi(31)
    fun views(told: List<SizeF>, steps: List<SizeF>, make: (Float, Float) -> RemoteViews): RemoteViews =
        RemoteViews((told + steps).distinct().take(MOST).associateWith { make(it.width, it.height) })
}

/**
 * Measures texts in dp as the home screen will draw them: in the phone's print, or in [print] where the
 * widget takes a smaller one, and bolder when the phone is set to bold text.
 */
internal class Ruler(private val ctx: Context, val print: Float? = null) {
    private val density = ctx.resources.displayMetrics.density
    private val metrics = if (print == null) ctx.resources.displayMetrics else
        ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { fontScale = print }).resources.displayMetrics
    private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = heavier(Typeface.create("sans-serif", Typeface.BOLD)) }
    private val medium = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = heavier(Typeface.create("sans-serif-medium", Typeface.NORMAL)) }

    /** Android 12 and newer: "Bold text" in the phone's settings makes every text heavier, so wider. */
    private fun heavier(face: Typeface): Typeface {
        if (Build.VERSION.SDK_INT < 31) return face
        val more = ctx.resources.configuration.fontWeightAdjustment
        if (more == 0 || more == Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED) return face
        return Typeface.create(face, (face.weight + more).coerceIn(1, 1000), false)
    }

    /** [sp] in pixels: from Android 14 on that is more than a multiplication. */
    private fun pixels(sp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics)

    private fun paint(sp: Float, strong: Boolean) = (if (strong) bold else medium).apply { textSize = pixels(sp) }

    private val widths = HashMap<Triple<String, Float, Boolean>, Float>()

    /** How wide [text] is in one line, and a little more: every space around it is rounded to whole pixels. */
    fun width(text: String, sp: Float, strong: Boolean = false): Float =
        widths.getOrPut(Triple(text, sp, strong)) { ceil(paint(sp, strong).measureText(text)) / density + 1.2f }

    /** How high one line is, in a view of its own. */
    fun line(sp: Float): Float = paint(sp, false).fontMetricsInt.let { (it.bottom - it.top) / density }

    /** The same without the room Android leaves above and below, as with the day in front. */
    fun bareLine(sp: Float): Float = paint(sp, false).fontMetricsInt.let { (it.descent - it.ascent) / density }

    /** How many lines [text] takes, [room] wide. */
    fun lines(text: String, sp: Float, strong: Boolean, room: Float): Int =
        if (width(text, sp, strong) <= room) 1
        else StaticLayout.Builder.obtain(text, 0, text.length, paint(sp, strong), (room * density).toInt().coerceAtLeast(1)).build().lineCount

    /** How high [text] is in at most [lines] lines [room] wide. */
    fun high(text: String, sp: Float, strong: Boolean, room: Float, lines: Int): Float {
        if (lines == 1 || width(text, sp, strong) <= room) return line(sp)
        val paint = paint(sp, strong)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, (room * density).toInt().coerceAtLeast(1))
            .setMaxLines(lines).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
        return layout.height / density
    }

    /**
     * The first of [texts], the longest first, that fits into [room], and its size (sp). Before the last and
     * shortest is taken, the one before it may be a little smaller, as it says more: "Morgen, 10:00" rather
     * than "Sa 10:00". Where even the last is too long it is made as small as needed, for it must be read.
     */
    fun choose(texts: List<String>, sp: Float, room: Float, strong: Boolean = false): Pair<String, Float> {
        texts.dropLast(1).firstOrNull { width(it, sp, strong) <= room }?.let { return it to sp }
        texts.dropLast(1).lastOrNull()?.let { text ->
            val size = fit(text, sp, strong, room, .86f)
            if (size < sp) return text to size
        }
        return texts.last() to fit(texts.last(), sp, strong, room, .3f)
    }

    /**
     * The size (sp) in which [text] fits into [room] in one line: [sp], or down to [least] of it. Where not even
     * that is enough it stays [sp], and the text is cut short.
     */
    fun fit(text: String, sp: Float, strong: Boolean, room: Float, least: Float): Float {
        var share = 1f
        while (share >= least - .001f) {
            if (width(text, sp * share, strong) <= room) return sp * share
            share -= .04f
        }
        return sp
    }

    /**
     * Sets the size of a text in dp, so that it stays as measured when the print is changed in the phone's
     * settings, until the widget is drawn anew (see [PrintWatch]): nothing is cut off in between.
     */
    fun set(rv: RemoteViews, id: Int, sp: Float) = rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, pixels(sp) / density)
}
