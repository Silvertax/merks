package de.silvertax.merks

import android.content.Context
import android.graphics.Rect
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.method.TransformationMethod
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView

/** Room for large print where there is little of it. */
object Fit {
    /**
     * Single words side by side, the tabs or the small buttons: in large print all of them only as large as
     * the longest one can be, so that none is cut or broken in the middle and they still look alike.
     */
    fun alike(views: List<TextView>) {
        val full = views.map { it.textSize }
        fun fit() {
            val share = views.indices.minOf { i ->
                val v = views[i]
                val room = v.width - v.compoundPaddingLeft - v.compoundPaddingRight
                val word = TextPaint(v.paint).apply { textSize = full[i] }.measureText(v.text.toString())
                if (room <= 0 || word <= room) 1f else room / word * 0.98f
            }
            views.forEachIndexed { i, v ->
                val size = full[i] * share
                if (kotlin.math.abs(v.textSize - size) > 0.5f) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }
        }
        views.first().addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) v.post { fit() }
        }
    }

    /** The label of a [field]: [long] where it fits into the line, else [short]; what is too long for it is cut off there. */
    fun label(field: TextInputLayout, long: Int, short: Int) {
        val res = field.resources
        // The edge of the screen and of the field, on both sides.
        val room = (res.configuration.screenWidthDp - 72) * res.displayMetrics.density
        val text = res.getString(long)
        val wide = field.editText?.paint?.measureText(text) ?: 0f
        field.hint = if (wide <= room) text else res.getString(short)
    }

    /**
     * The size in px, [full] at most, in which [text] needs no more than [lines] lines of [room] px, with every
     * word in one piece.
     */
    fun size(text: String, paint: TextPaint, full: Float, room: Int, lines: Int): Float {
        if (text.isBlank() || room <= 0) return full
        val p = TextPaint(paint)
        val words = text.split(' ', '\n').filter { it.isNotEmpty() }
        for (percent in 100 downTo 40 step 4) {
            p.textSize = full * percent / 100
            if (words.any { p.measureText(it) > room }) continue
            if (lines == 1 && p.measureText(text) > room) continue
            if (lines > 1 && StaticLayout.Builder.obtain(text, 0, text.length, p, room).build().lineCount > lines) continue
            return p.textSize
        }
        return full * .4f
    }
}

/** Shows the dialog, fitted: see [AlertDialog.open]. */
fun MaterialAlertDialogBuilder.open(): AlertDialog = create().apply { open() }

/**
 * Shows the dialog with all of its title: Android ends it after two lines, and with an entry's name in it, or in
 * large print, the question at its end was missing. And its buttons no larger than fits side by side: one below
 * the other they took the room of the list above them, and the last one was cut off.
 */
fun AlertDialog.open() {
    show()
    val most = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 22f, context.resources.displayMetrics)
    for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(which)?.let { if (it.textSize > most) it.setTextSize(TypedValue.COMPLEX_UNIT_PX, most) }
    }
    val title = findViewById<TextView>(androidx.appcompat.R.id.alertTitle) ?: return
    title.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            val layout = title.layout ?: return true
            title.viewTreeObserver.removeOnPreDrawListener(this)
            if (layout.getEllipsisCount(layout.lineCount - 1) == 0) return true
            title.ellipsize = null
            title.maxLines = Int.MAX_VALUE
            return false
        }
    })
}

/**
 * Keeps "10:00 Uhr", "1 Stunde", "wird 80" and "28. Dez." together where a line ends, so no lone "Uhr" stands on the next one. Only in what
 * is seen: the text itself stays as it is. The whole name of a month may be too long for that in large print.
 */
private object Together : TransformationMethod {
    private val GAP = Regex(
        "(?<=\\d) (?=(?:Uhr|AM|PM|pm|Tage?n?|Wochen?|Stunden?|Minuten|days?|weeks?|hours?|minutes)(?!\\p{L}))|" +
            "(?<=\\d\\.) (?=(?:Jan|Feb|März|Apr|Mai|Juni?|Juli?|Aug|Sept?|Okt|Nov|Dez)(?!\\p{L}))|(?<=wird|turns) (?=\\d)",
    )

    override fun getTransformation(source: CharSequence?, view: View?): CharSequence {
        val text = source ?: return ""
        val gaps = GAP.findAll(text).map { it.range.first }.toList()
        if (gaps.isEmpty()) return text
        return SpannableStringBuilder(text).apply { for (at in gaps) replace(at, at + 1, "\u00A0") }
    }

    override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) = Unit
}

/** Days and times in these texts stay in one piece, see [Together]. */
fun wholeTimes(vararg views: TextView) = views.forEach { it.transformationMethod = Together }

/** Keeps in mind what a text was last fitted for, as setting its size asks for another round of measuring. */
private class Fitted(private val view: TextView, private val lines: Int) {
    private val full = view.textSize
    private var last: Pair<String, Int>? = null

    fun into(room: Int) {
        val now = view.text.toString() to room
        if (now == last) return
        last = now
        val size = Fit.size(now.first, view.paint, full, room, lines)
        if (kotlin.math.abs(view.textSize - size) > .5f) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }
}

private fun View.room(widthMeasureSpec: Int, left: Int, right: Int): Int? =
    if (View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.UNSPECIFIED) null
    else View.MeasureSpec.getSize(widthMeasureSpec) - left - right

/** A line that is never cut short: too long for its place, it gets smaller. */
class OneLine @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : MaterialTextView(ctx, attrs) {
    private val fitted = Fitted(this, 1)

    init {
        maxLines = 1
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        room(widthMeasureSpec, compoundPaddingLeft, compoundPaddingRight)?.let { fitted.into(it) }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** A large button: its words on two lines at most and none broken; for that, very large print gets a little smaller. */
class FitButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : MaterialButton(ctx, attrs) {
    private val fitted = Fitted(this, 2)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        room(widthMeasureSpec, compoundPaddingLeft, compoundPaddingRight)?.let { fitted.into(it) }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** The bar on top of a screen, with all of its title: in large print it ended in "…". */
class TitleBar @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : MaterialToolbar(ctx, attrs) {
    private var full = 0f
    private var last: Pair<String, Int>? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val now = title?.toString().orEmpty() to MeasureSpec.getSize(widthMeasureSpec)
        val view = (0 until childCount).map { getChildAt(it) }.firstOrNull { it is TextView && it.text.toString() == now.first } as TextView?
        if (view != null && now != last) {
            last = now
            if (full == 0f) full = view.textSize else view.setTextSize(TypedValue.COMPLEX_UNIT_PX, full)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val room = view.measuredWidth - view.compoundPaddingLeft - view.compoundPaddingRight
            val size = Fit.size(now.first, view.paint, full, room, 1)
            if (size < full) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/**
 * The frame of a screen. Before anything in it is measured, it says how high the room for it is, in dp: without
 * the bars of the phone, which from Android 15 on count as part of the screen (65 dp of it on a Pixel 7 Pro, 90
 * with the three buttons).
 */
class RoomLayout @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    /** Told the height, at the beginning and whenever it changes. */
    var onRoom: ((Float) -> Unit)? = null
    private var told = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && height > 0 && height != told) {
            told = height
            onRoom?.invoke(height / resources.displayMetrics.density)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/**
 * Buttons side by side at the end of the line, as many as fit; the others in a line below them (large print, a
 * small phone), instead of squeezing the last one until its word breaks.
 */
open class ButtonRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ViewGroup(ctx, attrs) {
    private val lines = mutableListOf<List<View>>()

    private val View.around get() = layoutParams as MarginLayoutParams
    private val View.wide get() = measuredWidth + around.leftMargin + around.rightMargin
    private val View.high get() = measuredHeight + around.topMargin + around.bottomMargin

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        lines.clear()
        val room = room(widthMeasureSpec, paddingLeft, paddingRight) ?: Int.MAX_VALUE
        var line = mutableListOf<View>()
        val shown = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        for (child in shown) {
            measureChildWithMargins(child, widthMeasureSpec, kept(child, shown), heightMeasureSpec, 0)
            if (line.isNotEmpty() && line.sumOf { it.wide } + child.wide > room) {
                lines += line
                line = mutableListOf()
            }
            line += child
        }
        if (line.isNotEmpty()) lines += line
        val width = (lines.maxOfOrNull { l -> l.sumOf { it.wide } } ?: 0) + paddingLeft + paddingRight
        val height = lines.sumOf { l -> l.maxOf { it.high } } + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    /** The width a [child] has to leave to those beside it, instead of taking all of the line when it is long. */
    protected open fun kept(child: View, shown: List<View>): Int = 0

    /** Where in the [line], [wide] of [room], the child [i] of [count] begins, from the start of the line. */
    protected open fun shift(line: Int, i: Int, count: Int, wide: Int, room: Int): Int = room - wide

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val room = width - paddingLeft - paddingRight
        val mirrored = layoutDirection == LAYOUT_DIRECTION_RTL
        var y = paddingTop
        lines.forEachIndexed { n, line ->
            val high = line.maxOf { it.high }
            val wide = line.sumOf { it.wide }
            var x = 0
            line.forEachIndexed { i, child ->
                val at = x + shift(n, i, line.size, wide, room)
                val left = paddingLeft + (if (mirrored) room - at - child.wide else at) + child.around.leftMargin
                val top = y + (high - child.high) / 2 + child.around.topMargin
                child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
                x += child.wide
            }
            y += high
        }
    }

    override fun generateLayoutParams(attrs: AttributeSet?) = MarginLayoutParams(context, attrs)
    override fun generateLayoutParams(p: LayoutParams?) = MarginLayoutParams(p)
    override fun generateDefaultLayoutParams() = MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    override fun checkLayoutParams(p: LayoutParams?) = p is MarginLayoutParams
}

/** A heading and what goes with it at the other end of its line; below it where there is no room for both. */
class HeadRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ButtonRow(ctx, attrs) {
    override fun shift(line: Int, i: Int, count: Int, wide: Int, room: Int): Int = if (i > 0 && i == count - 1) room - wide else 0
}

/**
 * A day and what goes with it at the other end of the line, its time or a cross to take it off: there also when
 * it needs a line of its own, so that the times stand below each other. A cross alone always stays beside the
 * day, whose words take two lines for it if they have to.
 */
class PartsRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ButtonRow(ctx, attrs) {
    /** On a line of its own what goes with it stands below the first words instead: how old someone gets, below the day. */
    var below = false

    override fun kept(child: View, shown: List<View>): Int {
        val last = shown.last()
        if (child === last) return 0
        last.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        return if (last.measuredWidth <= 64 * resources.displayMetrics.density) last.measuredWidth else 0
    }

    override fun shift(line: Int, i: Int, count: Int, wide: Int, room: Int): Int =
        if (if (line > 0) !below else i > 0 && i == count - 1) room - wide else 0
}
