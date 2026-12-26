package de.silvertax.merks

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.updateLayoutParams
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import java.time.LocalDate
import java.time.ZoneId
import com.google.android.material.R as M

/**
 * What stands on a day, as a calendar shows it: a block in the colour of what it is, with its title and its time
 * (see [EntryBlock]), and in front of the first one of a day the day itself (see [DayMark]). The list has them,
 * and whatever else shows entries: what was understood while speaking, what was saved, what a photo says.
 */
class Block(
    val look: Look,
    val title: CharSequence,
    /** "10:00–11:00 Uhr", in bold. */
    val time: String? = null,
    /** What else there is to know, after the time: "Ganztägig", "↻ wöchentlich". */
    val more: CharSequence? = null,
    val note: String? = null,
    /** A symbol at the end: a bell, a cake. */
    val symbol: Int? = null,
    /** With "Up next" above the title: how long until it starts. */
    val soon: String? = null,
) {
    /** What it is decides its colours. */
    enum class Look {
        NEXT, APPOINTMENT, REMINDER, BIRTHDAY, NOTE, DONE,

        /** Nothing: a day on which something can be added. */
        FREE,
    }

    companion object {
        /** What [e] looks like, unless it is the next thing or ticked off. */
        fun look(e: Entry): Look = when {
            e.start == null -> Look.NOTE
            e.kind == de.silvertax.merks.parse.Kind.REMINDER -> Look.REMINDER
            Plan.isBirthday(e) -> Look.BIRTHDAY
            else -> Look.APPOINTMENT
        }

        /** The symbol that goes with it: an appointment and a note need none. */
        fun symbol(look: Look): Int? = when (look) {
            Look.REMINDER -> R.drawable.ic_bell
            Look.BIRTHDAY -> R.drawable.ic_cake
            else -> null
        }

        /**
         * [e] as its block says it, on the date [start] (null: a note); what is not the usual is given. [near]: where
         * no heading says so, "Heute" and "Morgen" come before the time.
         */
        fun of(
            ctx: Context, e: Entry, start: Long?, look: Look = look(e), symbol: Int? = symbol(look),
            more: CharSequence? = more(ctx, e, start), note: String? = e.note, soon: String? = null, near: Boolean = false,
        ): Block {
            val word = if (near && start != null) Format.nearDay(ctx, start) else null
            val time = listOfNotNull(word, start?.let { Format.blockTime(ctx, e, it) }).joinToString(", ").ifEmpty { null }
            return Block(look, e.title, time, more, note, symbol, soon)
        }

        /** What it says after the time: "bis Mi., 23. Dez.", "Ganztägig · ↻ wöchentlich"; most have nothing more to say. */
        fun more(ctx: Context, e: Entry, start: Long?): CharSequence? {
            if (start == null) return null
            // After the time in small letters, on its own with a capital one.
            fun begin(s: String) = if (e.allDay) s.replaceFirstChar { it.titlecase(Lang.locale(ctx)) } else s
            val line = SpannableStringBuilder(begin(Format.blockLine(ctx, e, start)))
            if (e.repeat != null && !Plan.isBirthday(e)) {
                val repeat = Format.repeatText(ctx, e.repeat, start)
                if (line.isNotEmpty()) line.append(" · ")
                line.append(SymbolSpan.before(ctx, R.drawable.ic_repeat, if (line.isEmpty()) begin(repeat) else repeat))
            }
            return line
        }

        /** Mixed colours: the tone of the [day] something stands under, the same as in the widgets; null with one colour. */
        fun tone(tones: List<Appearance.Tone>, look: Look, day: LocalDate?): Appearance.Tone? =
            if (tones.size < 2 || day == null || look in listOf(Look.REMINDER, Look.DONE, Look.NOTE, Look.FREE)) null
            else tones[Math.floorMod(Appearance.slotOfDay(day), tones.size)]
    }
}

/** How much symbols and the day grow with the print: a little, as far as there is room beside the words. */
internal fun Context.grown(dp: Float): Int =
    (dp * resources.configuration.fontScale.coerceIn(1f, 1.35f) * resources.displayMetrics.density).toInt()

/** One entry: its title and time on a block in the colour of what it is, as in a calendar. */
class EntryBlock @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) :
    MaterialCardView(ctx, attrs, M.attr.materialCardViewFilledStyle) {
    private val density = resources.displayMetrics.density

    /** A round tick at the end, for what goes with one tap. */
    val tick: MaterialButton

    /** On a sheet or a dialog, whose ground is not that of the screens. */
    var over = false

    init {
        inflate(ctx, R.layout.entry_block, this)
        cardElevation = 0f
        strokeWidth = 0
        radius = ROUND * density
        tick = findViewById(R.id.note_done)
        wholeTimes(findViewById(R.id.entry_time), findViewById(R.id.sub))
    }

    /** In a list without days, a tile among others: round corners at both ends of them, slight ones between. */
    fun among(first: Boolean, last: Boolean) {
        val round = 24 * density
        val slight = 6 * density
        shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setTopLeftCornerSize(if (first) round else slight).setTopRightCornerSize(if (first) round else slight)
            .setBottomLeftCornerSize(if (last) round else slight).setBottomRightCornerSize(if (last) round else slight)
            .build()
    }

    /** Shows [b], in the [tone] of its day where colours are mixed. [short]: with little room for its lines, so all in one size. */
    fun show(b: Block, tone: Appearance.Tone? = null, short: Boolean = false) {
        fun colour(attr: Int) = MaterialColors.getColor(this, attr)
        val (ground, ink) = when (b.look) {
            Block.Look.NEXT -> tone?.let { it.primary to it.onPrimary } ?: (colour(M.attr.colorPrimary) to colour(M.attr.colorOnPrimary))
            Block.Look.APPOINTMENT -> tone?.let { it.container to it.onContainer } ?: (colour(M.attr.colorPrimaryContainer) to colour(M.attr.colorOnPrimaryContainer))
            Block.Look.REMINDER -> colour(M.attr.colorSecondaryContainer) to colour(M.attr.colorOnSecondaryContainer)
            Block.Look.BIRTHDAY -> tone?.let { it.container to it.onContainer } ?: (colour(R.attr.merksBirthday) to colour(R.attr.merksOnBirthday))
            Block.Look.NOTE -> colour(RowGroup.ground(context, over = over)) to colour(M.attr.colorOnSurface)
            Block.Look.DONE -> colour(M.attr.colorSurfaceContainer) to colour(M.attr.colorOnSurfaceVariant)
            Block.Look.FREE -> android.graphics.Color.TRANSPARENT to colour(M.attr.colorOnSurfaceVariant)
        }
        setCardBackgroundColor(ground)
        strokeColor = colour(M.attr.colorOutlineVariant)
        strokeWidth = if (b.look == Block.Look.FREE) density.toInt() else 0
        // On the strong colour of what comes next everything is as clear as can be; elsewhere the lesser words step back.
        val quiet = if (b.look == Block.Look.NEXT || b.look == Block.Look.DONE) ink else ColorUtils.setAlphaComponent(ink, 0xD0)

        val next = b.look == Block.Look.NEXT
        findViewById<View>(R.id.hero_head).visibility = if (next) VISIBLE else GONE
        if (next) {
            findViewById<TextView>(R.id.hero_label).setTextColor(ink)
            findViewById<TextView>(R.id.hero_countdown).run {
                text = b.soon
                visibility = if (b.soon == null) GONE else VISIBLE
                setTextColor(ink)
                backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 0x33))
            }
        }
        val large = next && !short
        // A note is all text: in the plain print, unless it has a text of its own below.
        val plain = b.look == Block.Look.FREE || (b.look == Block.Look.NOTE && b.note.isNullOrBlank())
        findViewById<TextView>(R.id.title).run {
            text = b.title
            style(if (large) M.attr.textAppearanceTitleLarge else if (plain) M.attr.textAppearanceBodyLarge else M.attr.textAppearanceTitleMedium)
            setTextColor(ink)
            // A note is all text: more of it is read right here. Short lines hold less, so there are more of them.
            maxLines = (if (b.look == Block.Look.NOTE) 6 else 3) + (if (short) 2 else 0)
            paintFlags = if (b.look == Block.Look.DONE) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
        findViewById<TextView>(R.id.entry_time).run {
            text = b.time
            visibility = if (b.time == null) GONE else VISIBLE
            setTextColor(ink)
        }
        findViewById<TextView>(R.id.sub).run {
            text = b.more
            visibility = if (b.more.isNullOrEmpty()) GONE else VISIBLE
            setTextColor(quiet)
        }
        val note = b.note?.takeIf { it.isNotBlank() }
        findViewById<View>(R.id.note_row).visibility = if (note == null) GONE else VISIBLE
        findViewById<TextView>(R.id.entry_note).run {
            text = note
            maxLines = if (next && short) 3 else 4
            setTextColor(quiet)
        }
        findViewById<ImageView>(R.id.note_symbol).run {
            imageTintList = ColorStateList.valueOf(quiet)
            visibility = if (b.look == Block.Look.NOTE) GONE else VISIBLE
        }
        // At the end of the last line of the two, so that the title has the room.
        val line = b.time != null || !b.more.isNullOrEmpty()
        findViewById<View>(R.id.when_row).visibility = if (line) VISIBLE else GONE
        for ((id, here) in listOf(R.id.kind_symbol to line, R.id.title_symbol to !line)) findViewById<ImageView>(id).run {
            visibility = if (b.symbol == null || !here) GONE else VISIBLE
            b.symbol?.let { setImageResource(it) }
            imageTintList = ColorStateList.valueOf(quiet)
        }
        tick.iconTint = ColorStateList.valueOf(ink)
        tick.strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 0x80))
    }

    private fun TextView.style(attr: Int) {
        val look = TypedValue()
        context.theme.resolveAttribute(attr, look, true)
        TextViewCompat.setTextAppearance(this, look.resourceId)
    }

    private companion object {
        /** How round the corners are, in dp. */
        const val ROUND = 16f
    }
}

/**
 * The day in front of what is on it: its weekday, small, above its number; today's number in a circle. Always as
 * wide, whatever the day, so that the blocks behind it stand below each other.
 */
class DayMark @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private val weekday: TextView
    private val number: TextView
    private val month: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        inflate(ctx, R.layout.day_mark, this)
        weekday = findViewById(R.id.badge_weekday)
        number = findViewById(R.id.badge_day)
        month = findViewById(R.id.badge_month)
        for (small in listOf(weekday, month)) small.setTextSize(TypedValue.COMPLEX_UNIT_PX, ctx.grown(13f).toFloat())
        number.setTextSize(TypedValue.COMPLEX_UNIT_PX, ctx.grown(23f).toFloat())
        val circle = ctx.grown(CIRCLE)
        number.updateLayoutParams {
            width = circle
            height = circle
        }
    }

    /** Null keeps its place empty: the day stands at the first block already. [named]: with its month below, where no heading says that. */
    fun show(day: LocalDate?, named: Boolean = false) {
        visibility = if (day == null) INVISIBLE else VISIBLE
        if (day == null) return
        val start = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        weekday.text = Format.tileWeekday(context, start)
        number.text = Format.tileDay(start)
        month.text = Format.tileMonth(context, start)
        month.visibility = if (named) VISIBLE else GONE
        val today = day == LocalDate.now()
        // Only today needs all of the circle; with the month below, the three stand closer together.
        val close = named && !today
        number.updateLayoutParams<MarginLayoutParams> {
            height = context.grown(if (close) 32f else CIRCLE)
            topMargin = if (close) -context.grown(2f) else 0
            bottomMargin = topMargin
        }
        weekday.setTextColor(MaterialColors.getColor(this, if (today) M.attr.colorPrimary else M.attr.colorOnSurfaceVariant))
        number.setTextColor(MaterialColors.getColor(this, if (today) M.attr.colorOnPrimary else M.attr.colorOnSurface))
        number.backgroundTintList = ColorStateList.valueOf(if (today) MaterialColors.getColor(this, M.attr.colorPrimary) else android.graphics.Color.TRANSPARENT)
    }

    companion object {
        private const val CIRCLE = 38f

        /** How wide it is. */
        fun width(ctx: Context): Int = ctx.grown(CIRCLE)
    }
}

/**
 * Entries one below the other, each behind its day as in the list, the day at the first of its blocks: what was
 * understood, saved or found. Those without a day, notes, are tiles without one.
 */
class BlockList @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    /** One of them; [said] is what is read out for it. */
    class Item(val day: LocalDate?, val block: Block, val tone: Appearance.Tone? = null, val said: String = block.title.toString())

    var items: List<Item> = emptyList()
        private set

    /** On a sheet or a dialog, whose ground is not that of the screens. */
    var over = false

    private val density = resources.displayMetrics.density
    private val short = resources.configuration.let { it.screenWidthDp / it.fontScale < 340 }

    init {
        orientation = VERTICAL
    }

    fun show(all: List<Item>) {
        items = all
        visibility = if (all.isEmpty()) GONE else VISIBLE
        while (childCount > all.size) removeViewAt(childCount - 1)
        val dated = all.any { it.day != null }
        all.forEachIndexed { i, item ->
            val row = getChildAt(i) ?: android.view.LayoutInflater.from(context).inflate(R.layout.block_row, this, false).also { addView(it) }
            val newDay = i == 0 || all[i - 1].day != item.day
            row.findViewById<DayMark>(R.id.badge).run { if (dated) show(item.day.takeIf { newDay }, named = true) else visibility = GONE }
            row.findViewById<EntryBlock>(R.id.card).run {
                over = this@BlockList.over
                if (!dated) among(first = i == 0, last = i == all.size - 1)
                show(item.block, item.tone, short)
                contentDescription = item.said
                androidx.core.view.ViewCompat.setScreenReaderFocusable(this, true)
            }
            row.updateLayoutParams<MarginLayoutParams> { topMargin = ((if (i == 0) 0 else if (!dated) 3 else if (newDay) 10 else 4) * density).toInt() }
        }
    }

    companion object {
        /** [e] on its date [start], or as a note without one, for such a list. */
        fun item(ctx: Context, e: Entry, start: Long?, tones: List<Appearance.Tone>, block: Block = Block.of(ctx, e, start, near = true)): Item {
            val day = start?.let { java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
            val said = listOf(e.title, Format.whenText(ctx, e, start), block.note.orEmpty()).filter { it.isNotBlank() }.joinToString(", ")
            return Item(day, block, Block.tone(tones, block.look, day), said)
        }
    }
}

/** "Up next", and how long until it starts at the other end of the line. Where there is no room for both, that alone: it says enough. */
class NextHead @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : HeadRow(ctx, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val label = getChildAt(0)
        val soon = getChildAt(1)
        for (v in listOf(label, soon)) v.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val gap = (label.layoutParams as MarginLayoutParams).run { leftMargin + rightMargin }
        val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val both = soon.visibility == GONE || label.measuredWidth + gap + soon.measuredWidth <= room
        val shown = if (both) VISIBLE else GONE
        if (label.visibility != shown) label.visibility = shown
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Words side by side as far as they fit, the others in a line below: the time, and what else there is to know. */
class WordRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ButtonRow(ctx, attrs) {
    override fun shift(line: Int, i: Int, count: Int, wide: Int, room: Int): Int = 0
}

/** A small symbol within a text, as high as its letters and in their colour: the arrows of a series. */
class SymbolSpan(private val symbol: Drawable) : ReplacementSpan() {
    private fun size(paint: Paint) = (paint.textSize * 1.1f).toInt()

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = size(paint)

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val size = size(paint)
        val middle = y + (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2
        symbol.setBounds(0, 0, size, size)
        symbol.setTint(paint.color)
        canvas.save()
        canvas.translate(x, middle - size / 2f)
        symbol.draw(canvas)
        canvas.restore()
    }

    companion object {
        /** [text] with the symbol [icon] in front. */
        fun before(ctx: Context, icon: Int, text: String): CharSequence {
            val symbol = ContextCompat.getDrawable(ctx, icon)?.mutate() ?: return text
            // In place of a character that is no space, and kept with the word after it: at the end of a line it would be gone.
            return SpannableStringBuilder("\uFFFC\u00A0").apply {
                setSpan(SymbolSpan(symbol), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(text)
            }
        }
    }
}
