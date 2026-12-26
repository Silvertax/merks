package de.silvertax.merks

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The part of a widget that shows what comes next (layouts widget_next_head and widget_next_more),
 * shared by the "Up next" and the all-in-one widget. It looks like the app's list: the day in front, and
 * behind it a block in the colour of what it is.
 */
object UpNextViews {
    /**
     * What comes next at this moment, in words, with the means to measure them: worked out once for all
     * sizes of a widget.
     */
    class Moment(val ctx: Context, val next: List<Plan.Upcoming>, val now: Long) {
        internal val first = next.firstOrNull()
        private val texts = Lang.context(ctx)
        internal val heading: String = texts.getString(R.string.next_up_label)
        internal val speak: String = texts.getString(R.string.speak)

        /** What taps do: asked for once, as each of these goes through the system. */
        internal val open: PendingIntent by lazy { openApp(ctx) }
        internal val toSpeak: PendingIntent by lazy { ButtonWidget.open(ctx, Intent(ctx, RecordActivity::class.java)) }
        internal val toPhotograph: PendingIntent by lazy { ButtonWidget.open(ctx, Intent(ctx, PhotoActivity::class.java)) }
        internal val toReadFile: PendingIntent by lazy { ButtonWidget.open(ctx, PhotoActivity.pickIntent(ctx)) }

        /** What it is, or that nothing is planned. */
        internal val name: String = first?.entry?.title ?: texts.getString(R.string.next_up_none)
        internal val note: String? = first?.entry?.let { noteLine(it) }

        private fun dateOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        private val today = dateOf(now)

        /** The day something stands under, as in the list: the one it begins on, or today when it goes on since an earlier one. */
        private fun dayOf(start: Long): LocalDate = maxOf(dateOf(start), today)

        /** The day in front of it: weekday, number and month; today's number in a circle, and without the month. */
        internal class Day(val weekday: String, val number: String, val month: String?, val slot: Int)

        /** Null with nothing planned: then a calendar stands there. */
        internal val day: Day? = first?.let {
            val day = dayOf(it.start)
            val at = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            Day(Format.tileWeekday(ctx, at), Format.tileDay(at), Format.tileMonth(ctx, at).takeIf { day != today }, Appearance.slotOfDay(day))
        }

        /** What it is, for the colour of its block; null with nothing planned. */
        internal val kind: Block.Look? = first?.let { Block.look(it.entry) }

        /** The ways to say when, the longest first: beside the day, without it, and the day and the time each on its own. */
        internal val besideDay: List<String> = first?.let { Format.whens(ctx, it.entry, it.start, now, tile = true) }.orEmpty()
        internal val alone: List<String> = first?.let { Format.whens(ctx, it.entry, it.start, now, tile = false) }.orEmpty()
        internal val days: List<String> = first?.let { listOf(Format.compactDay(ctx, it.entry, it.start, now), Format.compactDay(ctx, it.entry, it.start, now, short = true)).distinct() }.orEmpty()
        internal val times: List<String> = first?.let {
            // A whole day has no time, but on a birthday someone turns 80.
            if (it.entry.allDay) listOfNotNull(Format.turning(ctx, it.entry, it.start)?.replaceFirstChar { c -> c.titlecase(Lang.locale(ctx)) })
            else listOfNotNull(Format.compactTime(ctx, it.entry, it.start), Format.startClock(ctx, it.start)).distinct()
        }.orEmpty()

        /** A following entry: its day, what it is, its time. */
        internal class After(val day: String, val title: String, val time: String?, val kind: Block.Look, val slot: Int)

        internal val after: List<After> = next.drop(1).map {
            After(Format.rowDay(ctx, it.start, now), it.entry.title, Format.rowTime(ctx, it.entry, it.start), Block.look(it.entry), Appearance.slotOfDay(dayOf(it.start)))
        }

        private val rulers = HashMap<Float?, Ruler>()

        /** Measures in the phone's print, or in a [print] of its own. */
        internal fun ruler(print: Float? = null): Ruler = rulers.getOrPut(print) { Ruler(ctx, print) }

        /** The days in front grow with the phone's print only so far, as in the app's list: the words need the room. */
        internal val dayRuler: Ruler by lazy { ruler(DAY_PRINT.takeIf { ctx.resources.configuration.fontScale > it }) }

        /** How wide the days in front are, all alike: the one of what comes next and those of the [rows] below it. */
        internal fun dayWidth(rows: Int): Float {
            val r = dayRuler
            val first = day?.let { d -> maxOf(r.width(d.weekday, WEEKDAY), r.width(d.number, DAY, true) + if (d.month == null) 2 * CIRCLE else 0f, d.month?.let { r.width(it, WEEKDAY) } ?: 0f) } ?: 0f
            return maxOf(DAY_W, first, after.take(rows).maxOfOrNull { r.width(it.day, SMALL) } ?: 0f)
        }

        /**
         * The phone's print, and where that is large, smaller ones down to the normal size, for a widget
         * so low that nothing fits in the phone's: null stands for the phone's.
         */
        internal val prints: List<Float?> by lazy {
            val own = ctx.resources.configuration.fontScale
            listOf<Float?>(null) + generateSequence(own - STEP) { it - STEP }.takeWhile { it > 1f } + listOfNotNull(1f.takeIf { own > 1f })
        }
    }

    private const val STEP = .1f
    private const val DAY_PRINT = 1.35f

    /**
     * How the part is drawn. [room]: how wide it is in dp, so that what matters is not cut short; 0 when
     * that is not known. [day]: the day in front, as in the app's list; it needs width. [label]:
     * "Up next" above the title. [titleLines]: 1 or 2. [rows]: how many of the following entries, [MOST] at most, are listed
     * below; [stack]: with their day above the title instead of in front. [low]: too little height for three
     * lines, so the day and the time share one line; [oneLine]: even the title shares it. [compact]: slightly
     * smaller print. [print]: smaller than the phone's, where in that nothing would fit. [block]: the room
     * above and below the words on their block; 0 without one, on the card itself.
     */
    data class Look(
        val day: Boolean,
        val label: Boolean = false,
        val titleLines: Int = 2,
        val rows: Int = 0,
        val stack: Boolean = false,
        val low: Boolean = false,
        val oneLine: Boolean = false,
        val compact: Boolean = false,
        val print: Float? = null,
        val block: Float = 0f,
        val room: Float = 0f,
    )

    /** The day in front is this wide at least, and this far from the block (layout widget_next_head); around today's number, its circle. */
    private const val DAY_W = 36f
    private const val DAY_GAP = 8f
    private const val CIRCLE = 5f

    /** So many entries are listed below the first at most. */
    const val MOST = 5

    /** On a block, the room at both sides of the words: beside the day; with the whole width for itself, and on the smaller ones. */
    private const val SIDE = 12f
    private const val SIDE_NARROW = 10f

    /** Between two blocks, one below the other. */
    private const val BETWEEN = 5f

    /** What a look says, in which size, and how high it is with that. */
    private class Content(m: Moment, private val look: Look) {
        val ruler = m.ruler(look.print)
        private val density = m.ctx.resources.displayMetrics.density
        private val room = if (look.room > 0f) look.room else 10_000f

        /** The days in front, and what is left for the words. */
        val dayWidth = if (look.day) m.dayWidth(if (look.stack) 0 else look.rows) else 0f
        val side = if (look.block == 0f) 0f else if (look.day) SIDE else SIDE_NARROW
        private val column = room - (if (look.day) dayWidth + DAY_GAP else 0f) - 2 * side

        /** Above and below the words of the following entries. */
        val rowBlock = if (look.block >= 6f) 5f else 3f

        // Without the day in front it goes on top, where it is looked for first; when even that is too
        // high, it shares the line with the time.
        val day: Pair<String, Float>? = m.days.takeIf { it.isNotEmpty() && !look.day && !look.low && !look.oneLine }?.let { ruler.choose(it, SMALL, column) }

        // The note to the entry takes the line of "Up next" (the day says it anyway), or that of the
        // first following entry: so it needs no more room than the look without it.
        val note: String?
        val label: Boolean
        val rest: List<Moment.After>

        init {
            // With nothing planned and no room in front, the heading says what this is.
            val heading = day == null && !look.low && !look.oneLine && (look.label || (m.first == null && !look.day))
            // Some words of it at least: a few letters say nothing.
            note = m.note?.takeIf { !look.low && !look.oneLine && (heading || look.rows > 0) && ruler.width(it.take(8) + "…", SMALL) <= column }
            // Not where it would be cut short itself.
            label = heading && note == null && ruler.width(m.heading, SMALL) <= column
            rest = m.after.take(if (note != null && !heading) look.rows - 1 else look.rows)
        }

        private val whenSp = if (look.low || look.compact) 13f else 14f

        // With nothing planned there is no time, so there are two lines to say it.
        val titleLines = if (look.oneLine) 1 else if (m.first == null) 2 else look.titleLines
        val title: String
        val titleSp: Float

        /** When it is, and in which size (sp). */
        val whenText: Pair<String, Float>?

        init {
            val full = if (look.oneLine) 14f else if (look.low) 15f else if (look.compact) 16f else 17f
            val whens = if (day != null) m.times else if (look.day) m.besideDay else m.alone
            if (look.oneLine) {
                // In one line the time comes first, so a long title cannot push it out.
                val lines = whens.map { "$it · ${m.name}" }.ifEmpty { listOf(m.name) }
                title = lines.firstOrNull { ruler.width(it, full, true) <= column } ?: lines.last()
                titleSp = size(title, title, full)
                whenText = null
            } else {
                title = m.name
                // Over two lines at least each word in one piece.
                titleSp = size(title, if (titleLines == 1) title else title.split(' ').maxByOrNull { ruler.width(it, full, true) } ?: title, full)
                whenText = whens.takeIf { it.isNotEmpty() }?.let { ruler.choose(it, whenSp, column) }
            }
        }

        /**
         * The size of the title: a little smaller rather than cut short, so that [whole] of it is in one line. A long
         * one is cut short in full size; but a single word has to be there, and of a long one some letters.
         */
        private fun size(title: String, whole: String, full: Float): Float {
            for ((text, least) in listOf(whole to LEAST, whole to if (whole.length <= 14) .5f else 1f, title.take(6) + "…" to .5f)) {
                val size = ruler.fit(text, full, true, column, least)
                if (ruler.width(text, size, true) <= column) return size
            }
            return full
        }

        /** In dp, with a little to spare: every line and every space is rounded to whole pixels. */
        val height: Float
            get() {
                var texts = ruler.high(title, titleSp, true, column, titleLines)
                if (label) texts += ruler.line(SMALL) + 1f
                if (day != null) texts += ruler.line(SMALL)
                if (whenText != null) texts += ruler.line(whenSp) + 1f
                if (note != null) texts += ruler.line(SMALL) + 1f
                // Whole pixels, as on the screen: with several entries what is rounded adds up.
                fun whole(dp: Float) = kotlin.math.ceil(dp * density) / density
                val head = maxOf(texts + 2 * whole(look.block), if (look.day) dayHeight else 0f)
                val entry = (if (look.stack) ruler.line(STACK_DAY) + ruler.line(ROW) else ruler.line(ROW)) + 2 * whole(rowBlock)
                return head + rest.size * (whole(BETWEEN) + entry) + SPARE
            }

        /** Whether the title is cut short. */
        val cut: Boolean get() = ruler.lines(title, titleSp, true, column) > titleLines

        /** The size of the title of a following entry: a little smaller rather than cut short. */
        fun rowSp(u: Moment.After): Float {
            val left = if (look.stack) room - 2 * SIDE_NARROW else room - dayWidth - DAY_GAP - 2 * SIDE_NARROW - (u.time?.let { ruler.width(it, SMALL) + 8f } ?: 0f)
            val size = ruler.fit(u.title, ROW, false, left, .86f)
            // Some letters of it at least, however short the line.
            return if (ruler.width(u.title, size) <= left) size else ruler.fit(u.title.take(6) + "…", ROW, false, left, .5f)
        }

        private val dayHeight = m.day.let { d ->
            val r = m.dayRuler
            if (d == null) DAY_W else r.bareLine(WEEKDAY) + r.bareLine(DAY) + 2f + if (d.month == null) 2 * CIRCLE else r.bareLine(WEEKDAY)
        }
    }

    private const val SPARE = 1.5f

    // Sizes (sp) that are the same in every look.
    private const val WEEKDAY = 12f
    private const val DAY = 22f
    private const val SMALL = 13f
    private const val ROW = 14f
    private const val STACK_DAY = 12f

    /** A title or a word is made smaller by at most this much to fit; beyond that it is cut short in full size. */
    const val LEAST = .78f

    /** How high (dp) the part is with this [look]. */
    internal fun height(m: Moment, look: Look): Float = Content(m, look).height

    /** Whether the day in front leaves room for the day and the time beside it, "Morgen, 10:00". */
    internal fun roomBesideDay(m: Moment, room: Float): Boolean {
        // Of a whole day the shortest: without how old someone turns.
        val said = m.besideDay.let { if (it.size > 1 && m.first?.entry?.allDay != true) it[it.size - 2] else it.lastOrNull() } ?: return true
        return m.ruler().width(said, 13f) <= room - m.dayWidth(0) - DAY_GAP - 2 * SIDE
    }

    /**
     * How the following entries can be listed in [room], the best first ([Look.stack]): in one line where day
     * and time leave enough for the title, or for some words of it; else with the day above the title, and
     * where that is too high in one line after all, if at least some letters of the title are there.
     */
    internal fun lists(m: Moment, room: Float): List<Boolean> {
        val ruler = m.ruler()
        val day = m.dayWidth(m.after.size)
        fun allHave(some: (String) -> String) = m.after.all { u ->
            val left = room - day - DAY_GAP - 2 * SIDE_NARROW - (u.time?.let { ruler.width(it, SMALL) + 8f } ?: 0f)
            ruler.width(u.title, ROW) <= left || ruler.width(some(u.title), ROW) <= left
        }
        return if (allHave { "Mittagessen mit" }) listOf(false) else listOfNotNull(true, false.takeIf { allHave { it.take(7) + "…" } })
    }

    /**
     * What to show where there is room for more than what comes next, from the most to the least: the
     * following entries below it, "Up next" above it. [bare]: with nothing in front and nothing below, the
     * words need no block, as the card itself is one.
     */
    internal fun roomy(m: Moment, base: Look, bare: Boolean = false): Sequence<Look> = sequence {
        // In a narrow widget there is no room for the day in front.
        val lists = if (base.day) lists(m, base.room) else listOf(true)
        for (stack in lists) for (rows in minOf(MOST, m.after.size) downTo 1) {
            if (base.day) yieldAll(onBlock(base.copy(label = true, rows = rows, stack = stack)))
            yieldAll(onBlock(base.copy(rows = rows, stack = stack)))
        }
        if (base.day) yieldAll(onBlock(base.copy(label = true)))
        if (bare && !base.day) yield(base) else yieldAll(onBlock(base))
    }

    /** [look] on a block, with more and with less room around its words: what it says counts more than that. */
    private fun onBlock(look: Look): Sequence<Look> = sequenceOf(8f, 6f, 4f).map { look.copy(block = it) }

    /** The same where there is little height, and last without a block, where not even the smallest one fits; of lines this short the words need all. */
    internal fun close(look: Look): Sequence<Look> =
        (if (!look.day && look.room < 110f) sequenceOf(0f) else sequenceOf(6f, 4f, 3f, 0f)).map { look.copy(block = it) }

    /** The first of [looks] that [fits] and says all of the title; where none does, simply the first that fits. */
    internal fun best(m: Moment, looks: Sequence<Look>, fits: (Look) -> Boolean): Look? {
        var first: Look? = null
        for (look in looks) if (fits(look)) {
            if (!Content(m, look).cut) return look
            if (first == null) first = look
        }
        return first
    }

    /** A following entry: its day in front of its block with title and time, or narrow a block with the day above the title. */
    private class Row(val row: Int, val day: Int, val block: Int, val title: Int, val time: Int, val stack: Int, val stackDay: Int, val stackTitle: Int)

    private val rowViews = listOf(
        Row(R.id.next_row2, R.id.next_row2_day, R.id.next_row2_block, R.id.next_line2, R.id.next_row2_time, R.id.next_stack2, R.id.next_stack2_day, R.id.next_stack2_title),
        Row(R.id.next_row3, R.id.next_row3_day, R.id.next_row3_block, R.id.next_line3, R.id.next_row3_time, R.id.next_stack3, R.id.next_stack3_day, R.id.next_stack3_title),
        Row(R.id.next_row4, R.id.next_row4_day, R.id.next_row4_block, R.id.next_line4, R.id.next_row4_time, R.id.next_stack4, R.id.next_stack4_day, R.id.next_stack4_title),
        Row(R.id.next_row5, R.id.next_row5_day, R.id.next_row5_block, R.id.next_line5, R.id.next_row5_time, R.id.next_stack5, R.id.next_stack5_day, R.id.next_stack5_title),
        Row(R.id.next_row6, R.id.next_row6_day, R.id.next_row6_block, R.id.next_line6, R.id.next_row6_time, R.id.next_stack6, R.id.next_stack6_day, R.id.next_stack6_title),
    )

    /** Fills it in with [look]. [ground]: the view it is on, where the words have no block of their own but that is one itself. */
    fun fill(rv: RemoteViews, m: Moment, look: Look, ground: Int? = null) {
        val ctx = m.ctx
        val c = Content(m, look)
        val density = ctx.resources.displayMetrics.density
        fun px(dp: Float) = Math.round(dp * density)
        // Everything is set each time, as the home screen may reuse the views of the last update.
        fun around(id: Int, side: Float, above: Float) = rv.setViewPadding(id, px(side), px(above), px(side), px(above))

        val day = m.day
        rv.setViewVisibility(R.id.next_badge, visible(look.day))
        if (look.day) {
            val today = day != null && day.month == null
            rv.setViewVisibility(R.id.next_badge_weekday, visible(day != null))
            rv.setViewVisibility(R.id.next_badge_day, visible(day != null))
            rv.setViewVisibility(R.id.next_badge_month, visible(day?.month != null))
            rv.setViewVisibility(R.id.next_badge_icon, visible(day == null))
            rv.setTextViewText(R.id.next_badge_weekday, day?.weekday.orEmpty())
            rv.setTextViewText(R.id.next_badge_day, day?.number.orEmpty())
            rv.setTextViewText(R.id.next_badge_month, day?.month.orEmpty())
            // As wide as the days below it, so that the blocks begin in one line; today's number in a circle.
            rv.setInt(R.id.next_badge_weekday, "setMinWidth", kotlin.math.ceil(c.dayWidth * density).toInt())
            rv.setInt(R.id.next_badge_day, "setMinWidth", if (today) px(m.dayRuler.bareLine(DAY) + 2 * CIRCLE) else 0)
            around(R.id.next_badge_day, if (today) CIRCLE else 0f, if (today) CIRCLE else 0f)
            rv.setInt(R.id.next_badge_day, "setBackgroundResource", if (today) R.drawable.w_today else 0)
        }

        around(R.id.next_texts, c.side, look.block)
        rv.setInt(R.id.next_texts, "setBackgroundResource", if (look.block > 0f) blockShape(m.kind, large = true) else 0)
        rv.setViewVisibility(R.id.next_day, visible(c.day != null))
        if (c.day != null) rv.setTextViewText(R.id.next_day, c.day.first)
        rv.setViewVisibility(R.id.next_label, visible(c.label))
        rv.setTextViewText(R.id.next_label, m.heading)
        rv.setViewVisibility(R.id.next_note, visible(c.note != null))
        rv.setTextViewText(R.id.next_note, c.note.orEmpty())
        rv.setTextViewText(R.id.next_title, c.title)
        rv.setInt(R.id.next_title, "setMaxLines", c.titleLines)
        rv.setTextViewText(R.id.next_when, c.whenText?.first.orEmpty())
        rv.setViewVisibility(R.id.next_when, visible(c.whenText != null))

        val rest = c.rest
        rv.setViewVisibility(R.id.next_more, visible(rest.isNotEmpty()))
        // Above the title, the day and the time have the whole width: a little smaller where that is not enough.
        val stackRoom = if (look.room > 0f) look.room - 2 * SIDE_NARROW else 10_000f
        for ((i, row) in rowViews.withIndex()) {
            val u = rest.getOrNull(i)
            rv.setViewVisibility(row.row, visible(u != null && !look.stack))
            rv.setViewVisibility(row.stack, visible(u != null && look.stack))
            if (u == null) continue
            val block = if (look.stack) row.stack else row.block
            around(block, SIDE_NARROW, c.rowBlock)
            rv.setInt(block, "setBackgroundResource", blockShape(u.kind, large = false))
            if (look.stack) {
                val said = listOfNotNull(u.day, u.time).joinToString(", ")
                rv.setTextViewText(row.stackDay, said)
                c.ruler.set(rv, row.stackDay, c.ruler.fit(said, STACK_DAY, false, stackRoom, .4f))
                rv.setTextViewText(row.stackTitle, u.title)
                c.ruler.set(rv, row.stackTitle, c.rowSp(u))
                continue
            }
            rv.setTextViewText(row.day, u.day)
            m.dayRuler.set(rv, row.day, SMALL)
            rv.setInt(row.day, "setMinWidth", kotlin.math.ceil(c.dayWidth * density).toInt())
            rv.setTextViewText(row.title, u.title)
            c.ruler.set(rv, row.title, c.rowSp(u))
            rv.setTextViewText(row.time, u.time.orEmpty())
            c.ruler.set(rv, row.time, SMALL)
            rv.setViewVisibility(row.time, visible(u.time != null))
        }

        fun size(sp: Float, vararg ids: Int) = ids.forEach { c.ruler.set(rv, it, sp) }
        size(c.titleSp, R.id.next_title)
        size(c.whenText?.second ?: 14f, R.id.next_when)
        size(c.day?.second ?: SMALL, R.id.next_day)
        size(SMALL, R.id.next_label, R.id.next_note)
        m.dayRuler.set(rv, R.id.next_badge_day, DAY)
        for (id in listOf(R.id.next_badge_weekday, R.id.next_badge_month)) m.dayRuler.set(rv, id, WEEKDAY)

        WidgetTheme.paint(ctx, rv) {
            val today = day != null && day.month == null
            text(R.id.next_badge_weekday) { if (today) accent else onSurfaceVariant }
            text(R.id.next_badge_day) { if (today) onPrimary else onSurface }
            background(R.id.next_badge_day) { primary }
            text(R.id.next_badge_month) { onSurfaceVariant }
            image(R.id.next_badge_icon) { onSurfaceVariant }
            // In the mixed mode each day has its own colour, the same as in the list.
            val slot = day?.slot ?: 0
            val on = look.block > 0f || ground != null
            if (look.block > 0f) block(R.id.next_texts, m.kind, slot) else if (ground != null) block(ground, m.kind, slot)
            if (on) {
                ink(m.kind, slot, R.id.next_title, R.id.next_when)
                ink(m.kind, slot, R.id.next_label, R.id.next_day, R.id.next_note, quiet = true)
            } else {
                text(R.id.next_title) { onSurface }
                for (id in listOf(R.id.next_when, R.id.next_day)) text(id, slot) { accent }
                for (id in listOf(R.id.next_label, R.id.next_note)) text(id) { onSurfaceVariant }
            }
            for ((row, u) in rowViews.zip(rest)) {
                block(if (look.stack) row.stack else row.block, u.kind, u.slot)
                ink(u.kind, u.slot, if (look.stack) row.stackTitle else row.title)
                ink(u.kind, u.slot, if (look.stack) row.stackDay else row.time, quiet = true)
                if (!look.stack) text(row.day) { onSurfaceVariant }
            }
        }
    }

    /** The shape of a block; before Android 12 it has its colour, afterwards that comes from the app's look (see WidgetTheme). */
    private fun blockShape(kind: Block.Look?, large: Boolean): Int = when (kind) {
        null -> R.drawable.w_block_none
        Block.Look.REMINDER -> if (large) R.drawable.w_block_reminder else R.drawable.w_block_reminder_small
        Block.Look.BIRTHDAY -> if (large) R.drawable.w_block_birthday else R.drawable.w_block_birthday_small
        else -> if (large) R.drawable.w_block else R.drawable.w_block_small
    }

    /** The note to an entry in one line, or null without one. */
    internal fun noteLine(e: Entry): String? =
        e.note?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString(" · ")?.takeIf { it.isNotEmpty() }

    private fun visible(yes: Boolean) = if (yes) View.VISIBLE else View.GONE

    /** A tap on the widget opens the list, on what is coming up. */
    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 1, MainActivity.tabIntent(ctx, MainActivity.Tab.AGENDA),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
