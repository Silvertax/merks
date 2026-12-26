package de.silvertax.merks

import android.content.Context
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Question
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Answers to a question said or typed like a new entry ("Was steht morgen an?"), from what is in Merks:
 * nothing is saved, and nothing leaves the phone.
 */
object Answers {
    /**
     * [heading] says what was found, or that nothing was; [lines] the entries, soonest first, in words, and [found]
     * the entries themselves, each with its date (null for a note); [more] how many there are besides those.
     */
    data class Answer(val heading: String, val lines: List<String>, val found: List<Pair<Entry, Long?>> = emptyList(), val more: String? = null) {
        val text get() = (listOf(heading) + lines).joinToString("\n")
    }

    private const val MOST = 10

    /** The answer to [text], or null when it is no question. */
    fun to(ctx: Context, text: String, now: Long = System.currentTimeMillis()): Answer? {
        val zone = ZoneId.systemDefault()
        val q = Question.read(text, LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone), english = !Lang.isGerman(ctx)) ?: return null
        val c = Lang.context(ctx)
        val all = Db(ctx).all()
        val found = when {
            q.words.isNotEmpty() -> byName(q, all, now, zone)
            q.next -> Plan.nextUp(all, now, zone, limit = 1).map { it.entry to it.start }
            else -> byDay(q, all, now, zone)
        }
        if (found.isEmpty()) return Answer(nothing(ctx, q), emptyList())
        val oneDay = q.words.isEmpty() && q.from != null && q.from == q.to
        val named = found.take(MOST)
        val lines = named.map { (e, start) -> line(ctx, e, start, oneDay) }
        val more = (found.size - MOST).takeIf { it > 0 }?.let { c.resources.getQuantityString(R.plurals.answer_more, it, it) }
        val heading = if (oneDay) Format.dayText(ctx, q.from!!) + ":" else c.getString(R.string.answer_found)
        return Answer(heading, lines + listOfNotNull(more), named, more)
    }

    /** What is about the words asked for, best first; dates still to come, or a note when no date has them. */
    private fun byName(q: Question, all: List<Entry>, now: Long, zone: ZoneId): List<Pair<Entry, Long?>> {
        val open = all.filter { !it.done }
        val dated = open.mapNotNull { e -> (Plan.upcoming(e, now, zone)?.start ?: Plan.currentStart(e, now, zone))?.let { e to it } }
        fun score(e: Entry) = q.matches(e.title + " " + e.note.orEmpty())
        val best = dated.maxOfOrNull { score(it.first) } ?: 0
        if (best > 0) return dated.filter { score(it.first) == best }.sortedBy { it.second }.let { if (q.next) it.take(1) else it }
        val notes = open.filter { it.kind == Kind.NOTE && score(it) > 0 }
        val top = notes.maxOfOrNull { score(it) } ?: return emptyList()
        return notes.filter { score(it) == top }.map { it to null }
    }

    /** What is on the days asked about; a series with each of its dates there. */
    private fun byDay(q: Question, all: List<Entry>, now: Long, zone: ZoneId): List<Pair<Entry, Long?>> {
        val from = q.from ?: return emptyList()
        // "Welche Termine habe ich?": all there are, within reason.
        val until = q.to ?: from.plusYears(2)
        val begin = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = until.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return all.filter { !it.done && it.start != null }.flatMap { e ->
            val length = if (e.allDay) Plan.extraDays(e, zone) * 24 * 60 * 60 * 1000 + 1 else maxOf(1L, (e.end ?: e.start!!) - e.start!!)
            Plan.starts(e, zone).takeWhile { it < end }.filter { it + length > begin }
                // Without an end to the days asked about, a series counts once.
                .let { if (q.to == null) it.filter { s -> s >= now || Plan.upcoming(e, now, zone)?.start == s }.take(1) else it }
                .map { e to it }.toList()
        }.sortedWith(compareBy({ it.second }, { it.first.title.lowercase() }))
    }

    /** "10:00–10:45 Uhr Zahnarzt" when the day is said above, else "Mi., 23. Dez., 10:00 Uhr: Zahnarzt". */
    private fun line(ctx: Context, e: Entry, start: Long?, oneDay: Boolean): String {
        if (start == null) return e.title
        val single = e.copy(repeat = null)
        // How old someone turns, then what goes with it.
        val note = listOfNotNull(Format.turning(ctx, e, start), e.note?.lines()?.firstOrNull { it.isNotBlank() }?.trim())
            .joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }
        return when {
            !oneDay -> Format.whenText(ctx, single, start) + ": " + e.title + note
            e.allDay -> e.title + note
            else -> Format.clockText(ctx, single, start) + " " + e.title + note
        }
    }

    private fun nothing(ctx: Context, q: Question): String {
        val c = Lang.context(ctx)
        return when {
            q.words.isNotEmpty() -> c.getString(R.string.answer_none)
            q.from != null && q.from == q.to -> c.getString(R.string.answer_none_day, Format.dayText(ctx, q.from))
            q.from != null && q.to != null -> c.getString(R.string.answer_none_range, Format.dayAndMonth(ctx, q.from), Format.dayAndMonth(ctx, q.to))
            else -> c.getString(R.string.answer_none_next)
        }
    }
}
