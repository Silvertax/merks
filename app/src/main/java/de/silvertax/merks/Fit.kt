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

    // A line can end after a dash as well.
    private val BREAKS = Regex("\\s+|(?<=[-–])")

    /** The size in px, [full] at most, in which each word of [text] fits into [room]; one that is far too long is broken after all. */
    fun words(text: CharSequence, paint: TextPaint, full: Float, room: Int): Float {
        if (text.isBlank() || room <= 0) return full
        val p = TextPaint(paint).apply { textSize = full }
        val widest = text.split(BREAKS).maxOf { p.measureText(it) }
        return if (widest <= room) full else full * (room / widest * .98f).coerceAtLeast(.6f)
    }
}

/** Shows the dialog, fitted: see [AlertDialog.open]. */
fun MaterialAlertDialogBuilder.open(): AlertDialog = create().apply { open() }

/**
 * Shows the dialog with all of its title: Android ends it after two lines, and with an entry's name in it, or in
 * large print, the question at its end was missing. A long word in it stays in one piece. And its buttons no larger
 * than fits side by side: one below the other they took the room of the list above them, and the last one was cut off.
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
            val size = Fit.words(title.text, title.paint, title.textSize, layout.width)
            if (size == title.textSize && layout.getEllipsisCount(layout.lineCount - 1) == 0) return true
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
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
private class Together(private val gap: Regex) : TransformationMethod {
    override fun getTransformation(source: CharSequence?, view: View?): CharSequence {
        val text = source ?: return ""
        val gaps = gap.findAll(text).map { it.range.first }.toList()
        if (gaps.isEmpty()) return text
        return SpannableStringBuilder(text).apply { for (at in gaps) replace(at, at + 1, "\u00A0") }
    }

    override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) = Unit
}

private val TIMES = Together(
    Regex(
        "(?<=\\d) (?=(?:Uhr|AM|PM|pm|Tage?n?|Wochen?|Stunden?|Minuten|Sekunden?|Eintr(?:ag|ägen)|days?|weeks?|hours?|minutes|seconds?|entr(?:y|ies))(?!\\p{L}))|" +
            "(?<=\\d\\.) (?=(?:Jan|Feb|März|Apr|Mai|Juni?|Juli?|Aug|Sept?|Okt|Nov|Dez)(?!\\p{L}))|(?<=wird|turns) (?=\\d)",
    ),
)

/** Days and times in these texts stay in one piece, see [Together]. */
fun wholeTimes(vararg views: TextView) = views.forEach { it.transformationMethod = TIMES }

/** The same for a [text] on its way into a view of the system, as the choices of a dialog are. */
fun wholeTimes(text: String): CharSequence = TIMES.getTransformation(text, null)

private val DATES = Together(Regex("(?<=\\d\\.) (?=\\p{L})|(?<=[a-z]) (?=\\d{1,2}$)"))

/** The same for headings with a whole date in all the width of the list: "26. Dezember", "December 26". */
fun wholeDates(vararg views: TextView) = views.forEach { it.transformationMethod = DATES }

/** Keeps in mind what a text was last fitted for, as setting its size asks for another round of measuring. */
private class Fitted(private val view: TextView, private val lines: Int) {
    /** The size where there is room for it, in px. */
    var full = view.textSize
        set(value) {
            field = value
            best = value
            last = null
        }

    /** The size it can have where it stands. */
    var best = full
        private set
    private var last: Pair<String, Int>? = null

    fun into(room: Int) {
        val now = view.text.toString() to room
        if (now == last) return
        last = now
        best = Fit.size(now.first, view.paint, full, room, lines)
        view.size(best)
    }
}

/** Sets the size of the print, in px, if it is another one. */
private fun TextView.size(px: Float) {
    if (kotlin.math.abs(textSize - px) > .5f) setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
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

/** A text of several lines with each of its words in one piece: where one is longer than the line, all of it gets a little smaller. */
class WholeWords @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : MaterialTextView(ctx, attrs) {
    private var full = textSize
    private var last: Pair<String, Int>? = null

    override fun setTextAppearance(resId: Int) {
        super.setTextAppearance(resId)
        full = textSize
        last = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        room(widthMeasureSpec, compoundPaddingLeft, compoundPaddingRight)?.let { room ->
            // As it is seen: with what is kept together, see [Together].
            val seen = transformationMethod?.getTransformation(text, this) ?: text
            val now = seen.toString() to room
            if (now != last) {
                last = now
                size(Fit.words(seen, paint, full, room))
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** A large button: its words on two lines at most (or on one, as maxLines says) and none broken; for that, very large print gets a little smaller. */
class FitButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : MaterialButton(ctx, attrs) {
    private val fitted = Fitted(this, if (maxLines == 1) 1 else 2)

    /** The size its words can have in the room they have, in px. */
    val best: Float get() = fitted.best

    /** Its words as large as [px], or as there is room for. */
    fun large(px: Float) {
        fitted.full = px
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        room(widthMeasureSpec, compoundPaddingLeft, compoundPaddingRight)?.let { fitted.into(it) }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Large buttons one below the other: where one of them has to get smaller for its words, all of them do. */
class ButtonStack @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    init {
        orientation = VERTICAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val shown = (0 until childCount).mapNotNull { getChildAt(it) as? FitButton }.filter { it.visibility != GONE }
        val size = shown.minOfOrNull { it.best } ?: return
        if (shown.all { kotlin.math.abs(it.textSize - size) <= .5f }) return
        shown.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, size) }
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
 * What there is to read, the first child, and the buttons that go with it, the second: the buttons at the bottom, in
 * sight, and all of the height above them for the words. Low and wide, as with the phone held sideways, both
 * stand side by side instead, as there the buttons left nothing for the words. Either one scrolls where it is too much.
 */
class WordsAndButtons @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ViewGroup(ctx, attrs) {
    private var beside = false

    private fun shows(v: View): Boolean =
        v.visibility == VISIBLE && (v !is ViewGroup || (0 until v.childCount).any { shows(v.getChildAt(it)) })

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val words = getChildAt(0)
        val buttons = getChildAt(1)
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        val high = MeasureSpec.getSize(heightMeasureSpec)
        fun exactly(px: Int) = MeasureSpec.makeMeasureSpec(px, MeasureSpec.EXACTLY)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        beside = wide >= 560 * density && high < 480 * density && shows(buttons)
        if (beside) {
            buttons.measure(exactly(wide * 2 / 5), MeasureSpec.makeMeasureSpec(high, MeasureSpec.AT_MOST))
            words.measure(exactly(wide - buttons.measuredWidth), exactly(high))
        } else {
            buttons.measure(exactly(wide), free)
            var room = buttons.measuredHeight
            // The words keep two fifths of the height, if they need them.
            if (room > high * 3 / 5) {
                words.measure(exactly(wide), free)
                room = minOf(room, maxOf(high * 3 / 5, high - words.measuredHeight))
            }
            buttons.measure(exactly(wide), exactly(room))
            words.measure(exactly(wide), exactly(high - room))
        }
        setMeasuredDimension(wide, high)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val words = getChildAt(0)
        val buttons = getChildAt(1)
        val top = b - t - buttons.measuredHeight
        if (!beside) {
            words.layout(0, 0, words.measuredWidth, words.measuredHeight)
            buttons.layout(0, top, buttons.measuredWidth, b - t)
        } else if (layoutDirection == LAYOUT_DIRECTION_RTL) {
            buttons.layout(0, top, buttons.measuredWidth, b - t)
            words.layout(buttons.measuredWidth, 0, r - l, b - t)
        } else {
            words.layout(0, 0, words.measuredWidth, b - t)
            buttons.layout(words.measuredWidth, top, r - l, b - t)
        }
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

/**
 * The ways in on the main screen, "Speak" first and the group of the others second: in one line where there is room
 * for both, "Speak" at its end, where the thumb is, its microphone beside the word or, like the symbols of the
 * others, above it. Where even that does not fit, in large print or on a small phone, "Speak" gets all of the line
 * and the others one below it, instead of losing their words. In the details of an entry the same for "Change by
 * voice" and what else can be done with it.
 */
class SpeakBar @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ViewGroup(ctx, attrs) {
    private enum class Way { BESIDE, ABOVE, BELOW }

    private val density = resources.displayMetrics.density
    private val gap = (8 * density).toInt()
    private var way = Way.BESIDE
    private val speak get() = getChildAt(0) as FitButton
    private val others get() = getChildAt(1)

    /** The size of the word as the print is set, whatever it had to be since. */
    private fun word(sp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun choose(room: Int): Way {
        fun wide(sp: Float) = TextPaint(speak.paint).apply { textSize = word(sp) }.measureText(speak.text.toString())
        val left = room - gap - others.measuredWidth
        return when {
            wide(BESIDE_SP) + (26 + 8 + 2 * 15) * density <= left -> Way.BESIDE
            wide(ABOVE_SP) + 2 * 12 * density <= left -> Way.ABOVE
            else -> Way.BELOW
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        fun exactly(px: Int) = MeasureSpec.makeMeasureSpec(px, MeasureSpec.EXACTLY)
        others.measure(free, free)
        val alone = others.visibility == GONE
        val now = if (alone) Way.BELOW else choose(room)
        if (now != way || speak.tag == null) {
            way = now
            speak.tag = now
            val above = now == Way.ABOVE
            speak.iconGravity = if (above) MaterialButton.ICON_GRAVITY_TEXT_TOP else MaterialButton.ICON_GRAVITY_TEXT_START
            speak.iconPadding = ((if (above) 3 else if (now == Way.BESIDE) 8 else 12) * density).toInt()
            speak.iconSize = ((if (now == Way.BELOW) 28 else 26) * density).toInt()
            speak.setPadding((12 * density).toInt(), 0, ((if (above) 12 else 15) * density).toInt(), 0)
            speak.large(word(if (above) ABOVE_SP else if (now == Way.BESIDE) BESIDE_SP else BELOW_SP))
        }
        val high: Int
        if (way == Way.BELOW) {
            speak.measure(exactly(room), free)
            others.measure(exactly(room), free)
            high = speak.measuredHeight + if (alone) 0 else gap + others.measuredHeight
        } else {
            // What is left over goes to both.
            val needed = others.measuredWidth
            speak.measure(free, free)
            val left = room - gap - needed - speak.measuredWidth
            high = maxOf(others.measuredHeight, speak.measuredHeight)
            others.measure(exactly(needed + maxOf(0, left / 2)), exactly(high))
            speak.measure(exactly(room - gap - others.measuredWidth), exactly(high))
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), high + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        fun View.at(x: Int, y: Int) = layout(x, y, x + measuredWidth, y + measuredHeight)
        if (way == Way.BELOW) {
            speak.at(paddingLeft, paddingTop)
            others.at(paddingLeft, paddingTop + speak.measuredHeight + gap)
        } else {
            others.at(paddingLeft, paddingTop)
            speak.at(paddingLeft + others.measuredWidth + gap, paddingTop)
        }
    }

    private companion object {
        const val BESIDE_SP = 18f
        const val ABOVE_SP = 17f
        const val BELOW_SP = 20f
    }
}

/** Lines, the first child, and right behind them their sign, the second, beside the last of the lines: the day in the header with its arrow. */
class WordsAndSign @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ViewGroup(ctx, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val words = getChildAt(0)
        val sign = getChildAt(1)
        measureChild(sign, free, free)
        val around = paddingLeft + paddingRight + sign.measuredWidth
        // Once only: the words get smaller for the room they are given, and asked twice they would do so over and over.
        val room = room(widthMeasureSpec, around, 0)
        words.measure(if (room == null) free else MeasureSpec.makeMeasureSpec(maxOf(0, room), MeasureSpec.AT_MOST), free)
        val high = maxOf(words.measuredHeight, sign.measuredHeight) + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(around + words.measuredWidth, widthMeasureSpec), resolveSize(maxOf(high, suggestedMinimumHeight), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val mirrored = layoutDirection == LAYOUT_DIRECTION_RTL
        fun View.at(start: Int, top: Int) = (if (mirrored) r - l - start - measuredWidth else start).let { layout(it, top, it + measuredWidth, top + measuredHeight) }
        val words = getChildAt(0)
        words.at(paddingStart, (b - t - words.measuredHeight) / 2)
        val last = (words as? ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.lastOrNull { it.visibility != GONE } }
        val middle = words.top + (if (last == null) words.height / 2 else (last.top + last.bottom) / 2)
        val sign = getChildAt(1)
        sign.at(paddingStart + words.measuredWidth, middle - sign.measuredHeight / 2)
    }
}

/** A heading and what goes with it at the other end of its line; below it where there is no room for both. */
open class HeadRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ButtonRow(ctx, attrs) {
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
