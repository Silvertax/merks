package de.silvertax.merks

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.color.MaterialColors
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import com.google.android.material.R as M

/** What is on the days of the calendar, worked out month by month as they are looked at (see [Plan.days]). */
class Agenda(private val entries: List<Entry>, private val now: Long, private val zone: ZoneId) {
    private val months = HashMap<YearMonth, Map<LocalDate, List<Plan.Upcoming>>>()

    /** What is on [day], in its order. */
    fun on(day: LocalDate): List<Plan.Upcoming> {
        val month = YearMonth.from(day)
        return months.getOrPut(month) { Plan.days(entries, month.atDay(1), month.atEndOfMonth(), now, zone) }[day].orEmpty()
    }

    /** What makes [day] stand out: not what is there every day, nor what is ticked off. */
    fun special(day: LocalDate): List<Plan.Upcoming> = on(day).filter { !it.entry.done && !Plan.isDaily(it.entry) }

    /** What stands out and begins after [day], soonest first: so many at [most], and no later than in a year. */
    fun after(day: LocalDate, most: Int = 40): List<Plan.Upcoming> =
        generateSequence(day.plusDays(1)) { it.plusDays(1) }.takeWhile { !it.isAfter(day.plusYears(1)) }
            .flatMap { d -> special(d).filter { dayOf(it) == d } }.take(most).toList()

    /** The day [u] begins on. */
    fun dayOf(u: Plan.Upcoming): LocalDate = java.time.Instant.ofEpochMilli(u.start).atZone(zone).toLocalDate()
}

/** One day of the month: its number, in a circle when it is today or chosen, and right below it a dot for each thing on it, three at most. */
internal class DayCell(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(ctx, R.font.nunito_bold)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    /** None on a place before the first of the month. */
    var day: LocalDate? = null
        private set
    private var ground = Color.TRANSPARENT

    /** The colours of its dots. */
    var marks: List<Int> = emptyList()
        private set

    init {
        val ripple = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        setBackgroundResource(ripple.resourceId)
    }

    fun show(day: LocalDate, ground: Int, ink: Int, marks: List<Int>) {
        this.day = day
        this.ground = ground
        number.color = ink
        this.marks = marks
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val text = day?.dayOfMonth?.toString() ?: return
        val circle = minOf(width - 2 * density, height - 3 * density, context.grown(CIRCLE).toFloat())
        val x = width / 2f
        val y = height / 2f
        if (ground != Color.TRANSPARENT) {
            fill.color = ground
            canvas.drawCircle(x, y, circle / 2, fill)
        }
        // The dots within the circle as well, so that there is no doubt which day they belong to.
        number.textSize = minOf(circle * .46f, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f, resources.displayMetrics))
        canvas.drawText(text, x, y - circle * .045f - (number.ascent() + number.descent()) / 2, number)
        val dot = circle * .135f
        val step = dot * 1.5f
        marks.forEachIndexed { i, colour ->
            fill.color = colour
            canvas.drawCircle(x + (i - (marks.size - 1) / 2f) * step, y + circle * .31f, dot / 2, fill)
        }
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    companion object {
        /** How large the circle is, in dp, where there is room for it; a week is a little higher. */
        const val CIRCLE = 40f
    }
}

/** The days of one month, a week below the other, seven side by side. */
@SuppressLint("ViewConstructor")
internal class MonthGrid(ctx: Context) : ViewGroup(ctx) {
    val cells = List(31) { DayCell(ctx).also { addView(it) } }
    lateinit var month: YearMonth
        private set
    private var lead = 0

    /** How high a week is, in px. */
    var week = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** Shows [month], whose first day has [lead] others before it in its week; [paint] says how each day looks. */
    fun show(month: YearMonth, lead: Int, paint: (DayCell, LocalDate) -> Unit) {
        val other = !::month.isInitialized || this.month != month
        this.month = month
        this.lead = lead
        cells.forEachIndexed { i, cell ->
            cell.visibility = if (i < month.lengthOfMonth()) VISIBLE else GONE
            if (i < month.lengthOfMonth()) paint(cell, month.atDay(i + 1))
        }
        if (other) requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        val cell = MeasureSpec.makeMeasureSpec(wide / 7, MeasureSpec.EXACTLY)
        for (c in cells) c.measure(cell, MeasureSpec.makeMeasureSpec(week, MeasureSpec.EXACTLY))
        setMeasuredDimension(wide, resolveSize(6 * week, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val wide = (r - l) / 7
        // What is left over by the division stands at both sides.
        val side = (r - l - 7 * wide) / 2
        cells.forEachIndexed { i, c ->
            val place = lead + i
            val column = if (layoutDirection == LAYOUT_DIRECTION_RTL) 6 - place % 7 else place % 7
            c.layout(side + column * wide, place / 7 * week, side + (column + 1) * wide, (place / 7 + 1) * week)
        }
    }
}

/**
 * The month as it unfolds below the header, to look ahead and to choose a day: the weekdays, and below them the days
 * of a month with a dot for what is on them. A swipe to the side, or [turn], goes on to the next month; days that
 * are over cannot be chosen, as Merks keeps nothing of them. It is empty until it is looked at for the first time.
 */
class MonthPanel @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    /** A day was tapped, or comes with the month turned to: today, or the first of that month. */
    var onChoose: (LocalDate) -> Unit = {}

    private val firstDay = WeekFields.of(Lang.locale(ctx)).firstDayOfWeek
    private var today = LocalDate.now()
    private var begin = YearMonth.from(today)
    private var chosen = today
    private var agenda = Agenda(emptyList(), 0L, ZoneId.systemDefault())
    private val tones by lazy { Appearance.tones(ctx) }

    /** How high a week is, in px. */
    var week = ctx.grown(WEEK)
        set(value) {
            if (field == value) return
            field = value
            if (childCount == 0) return
            for (g in grids) g.week = value
            fitHeight(pager.currentItem, 0f)
        }

    private val grids = mutableSetOf<MonthGrid>()
    private val pager by lazy { ViewPager2(ctx) }

    /** The month shown. */
    val month: YearMonth get() = monthAt(pager.currentItem)

    private fun monthAt(place: Int): YearMonth = begin.plusMonths(place.toLong())
    private fun placeOf(month: YearMonth): Int = ChronoUnit.MONTHS.between(begin, month).toInt()

    /** How many days of the week come before the first of [month]. */
    private fun lead(month: YearMonth): Int = Math.floorMod(month.atDay(1).dayOfWeek.value - firstDay.value, 7)
    private fun weeks(month: YearMonth): Int = (lead(month) + month.lengthOfMonth() + 6) / 7

    init {
        orientation = VERTICAL
    }

    /** The weekdays, and the months below them. */
    private fun build(ctx: Context) {
        val names = LinearLayout(ctx)
        for (i in 0L..6L) {
            val day = LocalDate.of(2024, 1, 1).with(java.time.temporal.TemporalAdjusters.nextOrSame(firstDay.plus(i)))
            names.addView(
                TextView(ctx).apply {
                    text = Format.tileWeekday(ctx, day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
                    gravity = Gravity.CENTER
                    maxLines = 1
                    includeFontPadding = false
                    typeface = ResourcesCompat.getFont(ctx, R.font.nunito_bold)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, ctx.grown(13f).toFloat())
                    setTextColor(MaterialColors.getColor(this@MonthPanel, M.attr.colorOnSurfaceVariant))
                    // Each day is read out with its weekday.
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    setPadding(0, ctx.grown(4f), 0, ctx.grown(4f))
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        addView(names, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        pager.adapter = Pages()
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            // As high as the month needs, moving along with the finger from one to the next.
            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) = fitHeight(position, positionOffset)

            override fun onPageSelected(position: Int) {
                val turned = monthAt(position)
                if (turned != YearMonth.from(chosen)) onChoose(if (turned == YearMonth.from(today)) today else turned.atDay(1))
            }
        })
        addView(pager, LayoutParams(LayoutParams.MATCH_PARENT, weeks(begin) * week))
    }

    private fun fitHeight(place: Int, on: Float) {
        val here = weeks(monthAt(place)) * week
        val high = if (on <= 0f) here else (here + (weeks(monthAt(place + 1)) * week - here) * on).toInt()
        if (pager.layoutParams.height != high) pager.updateLayoutParams { height = high }
    }

    /** Shows what is in [agenda], with [day] chosen; from another month it turns to that of the day. */
    fun show(agenda: Agenda, day: LocalDate) {
        this.agenda = agenda
        chosen = day
        if (childCount == 0) build(context)
        val now = LocalDate.now()
        if (now != today) {
            today = now
            // Another month has begun: from there on.
            if (YearMonth.from(now) != begin) {
                begin = YearMonth.from(now)
                @SuppressLint("NotifyDataSetChanged")
                pager.adapter!!.notifyDataSetChanged()
            }
        }
        val place = placeOf(YearMonth.from(day))
        if (pager.currentItem != place) {
            pager.setCurrentItem(place, isShown)
            if (!isShown) fitHeight(place, 0f)
        }
        for (g in grids) paint(g, g.month)
    }

    /** On to the next month, or back to the one before. */
    fun turn(by: Int) {
        val place = pager.currentItem + by
        if (place in 0 until MONTHS) pager.setCurrentItem(place, true)
    }

    /** The cell of [day], if its month is on the screen. */
    internal fun cell(day: LocalDate): DayCell? = grids.firstOrNull { it.month == YearMonth.from(day) }?.cells?.get(day.dayOfMonth - 1)

    private fun colour(attr: Int) = MaterialColors.getColor(this, attr)

    /** The colour of a dot: that of the blocks in the list, but as strong as so small a thing needs. */
    private fun mark(u: Plan.Upcoming, day: LocalDate): Int {
        val look = Block.look(u.entry)
        return Block.tone(tones, look, day)?.primary ?: colour(
            when (look) {
                Block.Look.REMINDER -> R.attr.merksReminderMark
                Block.Look.BIRTHDAY -> R.attr.merksBirthdayMark
                else -> M.attr.colorPrimary
            },
        )
    }

    private fun paint(grid: MonthGrid, month: YearMonth) = grid.show(month, lead(month)) { cell, day ->
        val over = day.isBefore(today)
        val there = agenda.on(day)
        cell.show(
            day,
            ground = when (day) {
                today -> colour(M.attr.colorPrimary)
                chosen -> colour(M.attr.colorPrimaryContainer)
                else -> Color.TRANSPARENT
            },
            ink = when {
                day == today -> colour(M.attr.colorOnPrimary)
                day == chosen -> colour(M.attr.colorOnPrimaryContainer)
                over -> ColorUtils.setAlphaComponent(colour(M.attr.colorOnSurfaceVariant), 0x80)
                else -> colour(M.attr.colorOnSurface)
            },
            marks = agenda.special(day).take(MOST).map { if (day == today) colour(M.attr.colorOnPrimary) else mark(it, day) },
        )
        cell.isEnabled = !over
        cell.isSelected = day == chosen
        cell.contentDescription = Format.dayText(context, day).let {
            if (over) it else if (there.isEmpty()) it + ", " + context.getString(R.string.next_up_none)
            else resources.getQuantityString(R.plurals.tab_description, there.size, it, there.size)
        }
        cell.setOnClickListener { onChoose(day) }
        cell.isClickable = !over
    }

    private class Page(val grid: MonthGrid) : RecyclerView.ViewHolder(grid)

    private inner class Pages : RecyclerView.Adapter<Page>() {
        override fun getItemCount() = MONTHS

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Page(MonthGrid(parent.context).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) })

        override fun onBindViewHolder(holder: Page, position: Int) {
            holder.grid.week = week
            paint(holder.grid, monthAt(position))
        }

        override fun onViewAttachedToWindow(holder: Page) {
            // Changed while it was kept aside.
            onBindViewHolder(holder, holder.adapterPosition.takeIf { it >= 0 } ?: return)
            grids += holder.grid
        }

        override fun onViewDetachedFromWindow(holder: Page) {
            grids -= holder.grid
        }
    }

    companion object {
        /** Ahead as far as anyone plans, fifty years. */
        private const val MONTHS = 600

        /** So many dots at most. */
        private const val MOST = 3

        /** How high a week is, in dp, where there is room for it. */
        private const val WEEK = 44f

        /** A week for the room there is: so high that something of the list below stays in sight, whatever month it is. [room]: for six weeks, in px. */
        fun weekFor(ctx: Context, room: Int): Int = (room / 6).coerceIn((36 * ctx.resources.displayMetrics.density).toInt(), ctx.grown(WEEK))
    }
}
