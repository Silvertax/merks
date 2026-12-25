package de.silvertax.merks

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import de.silvertax.merks.parse.Kind

/**
 * The part of a widget that shows what comes next (layouts widget_next_head and widget_next_more),
 * shared by the "Up next" and the all-in-one widget.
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

        /** The date tile's texts, null with nothing planned: then a calendar stands there. */
        internal val tile: List<String>? = first?.let { listOf(Format.tileWeekday(ctx, it.start), Format.tileDay(it.start), Format.tileMonth(ctx, it.start)) }

        /** The ways to say when, the longest first: beside the tile, without it, and the day and the time each on its own. */
        internal val besideTile: List<String> = first?.let { Format.whens(ctx, it.entry, it.start, now, tile = true) }.orEmpty()
        internal val alone: List<String> = first?.let { Format.whens(ctx, it.entry, it.start, now, tile = false) }.orEmpty()
        internal val days: List<String> = first?.let { listOf(Format.compactDay(ctx, it.entry, it.start, now), Format.compactDay(ctx, it.entry, it.start, now, short = true)).distinct() }.orEmpty()
        internal val times: List<String> = first?.let {
            // A whole day has no time, but on a birthday someone turns 80.
            if (it.entry.allDay) listOfNotNull(Format.turning(ctx, it.entry, it.start)?.replaceFirstChar { c -> c.titlecase(Lang.locale(ctx)) })
            else listOfNotNull(Format.compactTime(ctx, it.entry, it.start), Format.startClock(ctx, it.start)).distinct()
        }.orEmpty()

        /** A following entry: its day, what it is, its time. */
        internal class After(val day: String, val title: String, val time: String?, val slot: Int)

        internal val after: List<After> = next.drop(1).map { After(Format.rowDay(ctx, it.start, now), it.entry.title, Format.rowTime(ctx, it.entry, it.start), Appearance.slotOfDay(it.start)) }

        private val rulers = HashMap<Float?, Ruler>()

        /** Measures in the phone's print, or in a [print] of its own. */
        internal fun ruler(print: Float? = null): Ruler = rulers.getOrPut(print) { Ruler(ctx, print) }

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

    /**
     * How the part is drawn. [room]: how wide it is in dp, so that what matters is not cut short; 0 when
     * that is not known. [tile]: the date tile in front, as in the app's list; it needs width. [label]:
     * "Up next" above the title. [titleLines]: 1 or 2. [rows]: how many of the following entries are listed
     * below; [stack]: with their day above the title instead of beside it. [low]: too little height for three
     * lines, so the day and the time share one line; [oneLine]: even the title shares it. [compact]: slightly
     * smaller print. [print]: smaller than the phone's, where in that nothing would fit.
     */
    data class Look(
        val tile: Boolean,
        val label: Boolean = false,
        val titleLines: Int = 2,
        val rows: Int = 0,
        val stack: Boolean = false,
        val low: Boolean = false,
        val oneLine: Boolean = false,
        val compact: Boolean = false,
        val print: Float? = null,
        val room: Float = 0f,
    )

    /** The date tile is this wide and high at least, and this far from the texts (layout widget_next_head). */
    private const val TILE_W = 54f
    private const val TILE_H = 58f
    const val TILE_GAP = 12f

    /** What a look says, in which size, and how high it is with that. */
    private class Content(m: Moment, private val look: Look) {
        val ruler = m.ruler(look.print)
        private val room = if (look.room > 0f) look.room else 10_000f
        val tile = m.tile?.takeIf { look.tile }
        private val tileWidth = maxOf(TILE_W, tile?.let { maxOf(ruler.width(it[0], WEEKDAY), ruler.width(it[1], DAY, true), ruler.width(it[2], WEEKDAY)) + 8f } ?: 0f)
        private val column = if (look.tile) room - tileWidth - TILE_GAP else room

        // Without the tile the day goes on top, where it is looked for first; when even that is too
        // high, it shares the line with the time.
        val day: Pair<String, Float>? = m.days.takeIf { it.isNotEmpty() && !look.tile && !look.low && !look.oneLine }?.let { ruler.choose(it, SMALL, column) }

        // The note to the entry takes the line of "Up next" (the tile says it anyway), or that of the
        // first following entry: so it needs no more room than the look without it.
        val note: String?
        val label: Boolean
        val rest: List<Moment.After>

        init {
            // With nothing planned and no tile, the heading says what this is.
            val heading = day == null && !look.low && !look.oneLine && (look.label || (m.first == null && !look.tile))
            note = m.note?.takeIf { !look.low && !look.oneLine && (heading || look.rows > 0) }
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
            val whens = if (day != null) m.times else if (look.tile) m.besideTile else m.alone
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
                val head = if (!look.tile) texts else
                    maxOf(texts, TILE_H, if (tile == null) 0f else 2 * ruler.bareLine(WEEKDAY) + ruler.bareLine(DAY) + 14f)
                if (rest.isEmpty()) return head + SPARE
                val entry = if (look.stack) ruler.line(STACK_DAY) + ruler.line(ROW) else ruler.line(ROW)
                return head + 19f + rest.size * entry + (rest.size - 1) * (if (look.stack) 6f else 4f) + SPARE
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

    /** Whether the date tile leaves room for the day and the time beside it, "Morgen, 10:00". */
    internal fun roomBesideTile(m: Moment, room: Float): Boolean {
        // Of a whole day the shortest: without how old someone turns.
        val said = m.besideTile.let { if (it.size > 1 && m.first?.entry?.allDay != true) it[it.size - 2] else it.lastOrNull() } ?: return true
        return m.ruler().width(said, 13f) <= room - TILE_W - TILE_GAP
    }

    /**
     * How the following entries can be listed in [room], the best first ([Look.stack]): in one line where day
     * and time leave enough for the title, or for some words of it; else with the day above the title, and
     * where that is too high in one line after all, if at least some letters of the title are there.
     */
    internal fun lists(m: Moment, room: Float): List<Boolean> {
        val ruler = m.ruler()
        val day = maxOf(TILE_W, m.after.maxOfOrNull { ruler.width(it.day, SMALL) } ?: 0f)
        fun allHave(some: (String) -> String) = m.after.all { u ->
            val left = room - day - TILE_GAP - (u.time?.let { ruler.width(it, SMALL) + 8f } ?: 0f)
            ruler.width(u.title, ROW) <= left || ruler.width(some(u.title), ROW) <= left
        }
        return if (allHave { "Mittagessen mit" }) listOf(false) else listOfNotNull(true, false.takeIf { allHave { it.take(7) + "…" } })
    }

    /**
     * What to show where there is room for more than what comes next, from the most to the least: the
     * following entries below it, "Up next" above it.
     */
    internal fun roomy(m: Moment, base: Look): Sequence<Look> = sequence {
        // In a narrow widget there is no room for three columns.
        val lists = if (base.tile) lists(m, base.room) else listOf(true)
        for (stack in lists) for (rows in minOf(2, m.after.size) downTo 1) {
            if (base.tile) yield(base.copy(label = true, rows = rows, stack = stack))
            yield(base.copy(rows = rows, stack = stack))
        }
        if (base.tile) yield(base.copy(label = true))
        yield(base)
    }

    /** A following entry: in one line with day, title and time, or narrow with the day above the title. */
    private class Row(val row: Int, val day: Int, val title: Int, val time: Int, val stack: Int, val stackDay: Int, val stackTitle: Int)

    private val rowViews = listOf(
        Row(R.id.next_row2, R.id.next_row2_day, R.id.next_line2, R.id.next_row2_time, R.id.next_stack2, R.id.next_stack2_day, R.id.next_stack2_title),
        Row(R.id.next_row3, R.id.next_row3_day, R.id.next_line3, R.id.next_row3_time, R.id.next_stack3, R.id.next_stack3_day, R.id.next_stack3_title),
    )

    fun fill(rv: RemoteViews, m: Moment, look: Look) {
        val ctx = m.ctx
        val c = Content(m, look)
        val first = m.first

        rv.setViewVisibility(R.id.next_badge, visible(look.tile))
        if (look.tile) {
            for (id in listOf(R.id.next_badge_weekday, R.id.next_badge_day, R.id.next_badge_month)) {
                rv.setViewVisibility(id, visible(c.tile != null))
            }
            rv.setViewVisibility(R.id.next_badge_icon, visible(c.tile == null))
            // Amber for reminders, teal for appointments, as in the list (see drawable/w_badge.xml).
            rv.setBoolean(R.id.next_badge, "setEnabled", first?.entry?.kind != Kind.REMINDER)
            if (c.tile != null) {
                rv.setTextViewText(R.id.next_badge_weekday, c.tile[0])
                rv.setTextViewText(R.id.next_badge_day, c.tile[1])
                rv.setTextViewText(R.id.next_badge_month, c.tile[2])
            }
        }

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
        val stackDays = rest.map { u -> listOfNotNull(u.day, u.time).joinToString(", ").let { it to c.ruler.fit(it, STACK_DAY, false, if (look.room > 0f) look.room else 10_000f, .4f) } }
        // The day column as wide as the widest day shown ("Tomorrow"), at least as wide as the date
        // tile above, so the titles of the following entries line up.
        val density = ctx.resources.displayMetrics.density
        val dayColumn = kotlin.math.ceil(maxOf(TILE_W, rest.maxOfOrNull { c.ruler.width(it.day, SMALL) } ?: 0f) * density).toInt()
        for ((i, row) in rowViews.withIndex()) {
            val u = rest.getOrNull(i)
            rv.setViewVisibility(row.row, visible(u != null && !look.stack))
            rv.setViewVisibility(row.stack, visible(u != null && look.stack))
            if (u == null) continue
            if (look.stack) {
                rv.setTextViewText(row.stackDay, stackDays[i].first)
                rv.setTextViewText(row.stackTitle, u.title)
                continue
            }
            rv.setTextViewText(row.day, u.day)
            rv.setInt(row.day, "setMinWidth", dayColumn)
            rv.setTextViewText(row.title, u.title)
            rv.setTextViewText(row.time, u.time.orEmpty())
            rv.setViewVisibility(row.time, visible(u.time != null))
        }

        // Set each time, as the home screen may reuse the views of the last update.
        fun size(sp: Float, vararg ids: Int) = ids.forEach { c.ruler.set(rv, it, sp) }
        size(c.titleSp, R.id.next_title)
        size(c.whenText?.second ?: 14f, R.id.next_when)
        size(DAY, R.id.next_badge_day)
        size(WEEKDAY, R.id.next_badge_weekday, R.id.next_badge_month)
        size(c.day?.second ?: SMALL, R.id.next_day)
        size(SMALL, R.id.next_label, R.id.next_note)
        for ((i, row) in rowViews.withIndex()) {
            size(SMALL, row.day, row.time)
            size(ROW, row.title, row.stackTitle)
            size(stackDays.getOrNull(i)?.second ?: STACK_DAY, row.stackDay)
        }

        WidgetTheme.paint(ctx, rv) {
            // In the mixed mode each day has its own colour, the same as on the date tiles in the list.
            val day = first?.let { Appearance.slotOfDay(it.start) } ?: 0
            badge(R.id.next_badge, day)
            for (id in listOf(R.id.next_badge_weekday, R.id.next_badge_day, R.id.next_badge_month)) badgeText(id, day)
            image(R.id.next_badge_icon) { onTonal }
            text(R.id.next_label) { onSurfaceVariant }
            text(R.id.next_day, day) { accent }
            text(R.id.next_title) { onSurface }
            text(R.id.next_when, day) { accent }
            text(R.id.next_note) { onSurfaceVariant }
            background(R.id.next_divider) { outline }
            for ((i, row) in rowViews.withIndex()) {
                val its = rest.getOrNull(i)?.slot ?: 0
                text(row.day, its) { accent }
                text(row.title) { onSurface }
                text(row.time) { onSurfaceVariant }
                text(row.stackDay, its) { accent }
                text(row.stackTitle) { onSurface }
            }
        }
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
