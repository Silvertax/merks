package de.silvertax.merks

import de.silvertax.merks.parse.Ahead
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import de.silvertax.merks.parse.Yearly
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

data class Entry(
    val id: Long,
    val kind: Kind,
    val title: String,
    val raw: String,
    val start: Long?,
    val end: Long?,
    val allDay: Boolean,
    val calendarEventId: Long?,
    val created: Long,
    val done: Boolean = false,
    /** "Später erinnern": notify again at this time. */
    val snooze: Long? = null,
    val repeat: Repeat? = null,
    /** Added afterwards, e.g. what to bring; one line per addition. */
    val note: String? = null,
    /**
     * Where it was taken over from, e.g. "cal:123" for an appointment of the phone's calendar. Such an
     * entry is a copy: Merks never writes it back into the calendar it came from.
     */
    val source: String? = null,
    /**
     * When it reminds, where that was said or chosen for this one ("two hours before"): minutes before
     * its start, [Ahead.EVE] for the evening before, or a day and a time (see [Ahead.on]); empty for not at
     * all. Null: as the settings say.
     */
    val remind: List<Int>? = null,
    /** When a reminder of it was last shown, so one that came due while the phone was off can be made up for. */
    val reminded: Long? = null,
    /** How it looked in the phone's calendar when Merks last read it there, to see what was changed (see CalendarSync). */
    val calendarState: String? = null,
    /** Dates of a series that are left out ("no yoga this Monday"), as day counts (LocalDate.toEpochDay). */
    val without: List<Long> = emptyList(),
    /**
     * On a birthday, the year of birth, entered or said; 0 when it is known not to be known. Null for what is
     * no birthday, and for birthdays from before this was kept (see [Plan.birthYear]).
     */
    val born: Int? = null,
)

/**
 * When an appointment reminds before it starts; any number of them can be chosen. A whole-day
 * appointment has no hour to count back from: it reminds at 8 in the morning instead, on the day
 * itself or on the day (or week) before.
 */
enum class Lead(val minutes: Long) {
    WEEK(7 * 24 * 60L),
    DAY(24 * 60L),

    /** The evening before at 6 pm, whatever time the appointment is. */
    EVE(0),
    HOURS_2(120),
    HOUR(60),
    MIN_30(30),
    MIN_15(15),
    START(0),
    ;

    /** The same as a number, as an entry with times of its own keeps them. */
    val code: Int get() = if (this == EVE) Ahead.EVE else minutes.toInt()

    companion object {
        /** What it was before there was a choice: the evening before, and an hour ahead. */
        val DEFAULT = setOf(EVE, HOUR)

        /** What can be chosen for a whole day, a birthday above all: two weeks to three days for a present, and the day itself. */
        val DAYS = listOf(14 * Ahead.DAY, Ahead.WEEK, 3 * Ahead.DAY, Ahead.DAY, Ahead.EVE, 0)

        fun parse(text: String?): Set<Lead>? =
            text?.split(',')?.mapNotNull { name -> entries.firstOrNull { it.name == name.trim() } }?.toSet()

        fun write(leads: Set<Lead>): String = leads.sortedBy { it.ordinal }.joinToString(",") { it.name }
    }
}

/**
 * When entries without times of their own remind, as the settings say: appointments at the [usual] times,
 * [birthdays] at others, on the day (or the day, the week before) at [at] o'clock. The times are numbers as
 * in [Lead.code].
 */
class Reminding(val usual: List<Int>, val birthdays: List<Int>, val at: LocalTime = MORNING) {
    /** The same times for both, as it was before birthdays had their own. */
    constructor(leads: Set<Lead>) : this(leads.map { it.code }, wholeDay(leads.map { it.code }))

    /** At what time a whole day reminds that has no time of its own for it. */
    fun morning(birthday: Boolean): LocalTime = if (birthday) at else MORNING

    companion object {
        /** When a whole day reminds, which has no hour of its own to count back from. */
        val MORNING: LocalTime = LocalTime.of(8, 0)

        /** What [times] come to on a whole day: an hour before is the morning of the day. */
        fun wholeDay(times: Collection<Int>): List<Int> = times.map { time ->
            Ahead.dayAndMinute(time)?.let { (days, minute) -> Ahead.on(days, minute) } ?: if (time < 0) time else time / Ahead.DAY * Ahead.DAY
        }.distinct()
    }
}

/** Works out when an entry happens next and when to notify. Pure Kotlin so it can be unit-tested. */
object Plan {
    private const val MINUTE = 60 * 1000L
    private const val HOUR = 60 * MINUTE
    private const val MAX_OCCURRENCES = 20000

    /** The dates of [e] in order; with [from], those before that day may be left out, which saves counting through years of them. */
    private fun occurrences(e: Entry, zone: ZoneId, from: LocalDate? = null): Sequence<ZonedDateTime> {
        val start = e.start ?: return emptySequence()
        val base = Instant.ofEpochMilli(start).atZone(zone)
        val r = e.repeat ?: return sequenceOf(base)
        val ahead = from?.let { ChronoUnit.DAYS.between(base.toLocalDate(), it) - 1 }?.coerceAtLeast(0L) ?: 0L
        val all = if (r.unit == RepeatUnit.WORKDAY) {
            generateSequence(ahead) { it + 1 }.map { base.plusDays(it) }
                .filter { it.dayOfWeek.value <= 5 }.take(MAX_OCCURRENCES)
        } else {
            val first = when (r.unit) {
                RepeatUnit.DAY -> ahead / r.every
                RepeatUnit.WEEK -> ahead / 7 / r.every
                else -> 0L
            }
            // Always counted from the first date, so "31st of every month" does not drift.
            generateSequence(first) { it + 1 }.take(MAX_OCCURRENCES).map { k ->
                val n = k * r.every
                when (r.unit) {
                    RepeatUnit.DAY -> base.plusDays(n)
                    RepeatUnit.WEEK -> base.plusWeeks(n)
                    RepeatUnit.MONTH -> base.plusMonths(n)
                    RepeatUnit.YEAR -> base.plusYears(n)
                    RepeatUnit.WORKDAY -> base.plusDays(n)
                    RepeatUnit.NTH_WEEKDAY, RepeatUnit.LAST_WEEKDAY -> base.with(r.dayInMonth(base.toLocalDate(), n))
                }
            }
        }
        val until = r.until
        val some = if (until == null) all else all.takeWhile { !it.toLocalDate().isAfter(until) }
        return if (e.without.isEmpty()) some else some.filter { it.toLocalDate().toEpochDay() !in e.without }
    }

    /** How many days before it a birthday shows among the appointments; until then only on its own tab. */
    const val BIRTHDAY_DAYS = 7L

    /** The number of years at the occurrence on [start] of a birthday whose year of birth is known: "wird 80". Null when it is not. */
    fun turning(e: Entry, start: Long, zone: ZoneId): Int? =
        birthYear(e, zone)?.let { born -> (Instant.ofEpochMilli(start).atZone(zone).year - born).takeIf { it in 1..130 } }

    /**
     * The year of birth on a birthday, when it is known: entered or said ([Entry.born]). Where that was not
     * kept yet, from the day the series begins with, if that is long before it was added: without a year it
     * begins with the first one after that. Not for what came from a calendar, where the first year may be any.
     */
    fun birthYear(e: Entry, zone: ZoneId): Int? {
        if (!hasAge(e)) return null
        e.born?.let { return it.takeIf { year -> year > 0 } }
        if (e.raw.startsWith(Store.CALENDAR_MARK)) return null
        val first = Instant.ofEpochMilli(e.start ?: return null).atZone(zone).toLocalDate()
        val added = Instant.ofEpochMilli(e.created).atZone(zone).toLocalDate()
        return first.year.takeIf { first.isBefore(added.minusYears(1)) }
    }

    /** Whether [e] is the day someone was born, who gets a year older on it; not a wedding day or a name day. */
    fun hasAge(e: Entry): Boolean = isBirthday(e) &&
        // From a calendar of birthdays the title may be the name alone.
        (Yearly.isBirthday(e.title) || (!Yearly.mentionsDay(e.title) && listOf("geburtstag", "birthday", "kontakt", "contact").any { it in calendarOf(e) }))

    /** The name of the calendar [e] was taken over from, in small letters; empty for all others. */
    private fun calendarOf(e: Entry): String =
        if (e.raw.startsWith(Store.CALENDAR_MARK)) e.raw.removePrefix(Store.CALENDAR_MARK).lowercase() else ""

    /**
     * A birthday, a wedding anniversary or another such day: once a year, all day (or a reminder on the
     * day), and named so, or taken over from a calendar of birthdays (whose titles may be just the name).
     */
    fun isBirthday(e: Entry): Boolean {
        val r = e.repeat ?: return false
        if (r.unit != RepeatUnit.YEAR || r.every != 1 || e.kind == Kind.NOTE || e.start == null) return false
        // The day itself, or a reminder that rings on it; an appointment at a time is a visit or a party.
        if (!e.allDay && e.kind != Kind.REMINDER) return false
        // Coming back every year already: naming the day anywhere is enough ("Geburtstag Mia aus Berlin").
        if (Yearly.mentionsDay(e.title)) return true
        val calendar = calendarOf(e)
        return listOf("geburtstag", "birthday", "jahrestag", "anniversar", "kontakt", "contact").any { it in calendar }
    }

    /**
     * Whether [e] shows among the appointments at [now]: everything with a date, a birthday only from
     * [BIRTHDAY_DAYS] days before it on. Notes have a list of their own.
     */
    fun inAgenda(e: Entry, now: Long, zone: ZoneId): Boolean {
        if (e.start == null) return false
        if (!isBirthday(e)) return true
        // A birthday reminder that rang and is still open counts with its date.
        val next = upcoming(e, now, zone)?.start ?: currentStart(e, now, zone) ?: return false
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return !Instant.ofEpochMilli(next).atZone(zone).toLocalDate().isAfter(today.plusDays(BIRTHDAY_DAYS))
    }

    /** The starts of [e] in order, its first date included: one for a single date, more for a series. */
    fun starts(e: Entry, zone: ZoneId): Sequence<Long> = occurrences(e, zone).map { it.toInstant().toEpochMilli() }

    /**
     * Notification times for one occurrence: at its own times when it has any (see [Entry.remind]), else as
     * the settings say ([Reminding]), a [birthday] at those for birthdays. A reminder rings on time. Empty only
     * for what never rings at all.
     */
    private fun planned(e: Entry, occ: ZonedDateTime, reminding: Reminding, birthday: Boolean): List<Long> {
        val at = occ.toInstant().toEpochMilli()
        val own = e.remind
        val chosen = when {
            e.kind == Kind.NOTE -> return emptyList()
            // A reminder rings on time, unless other times were chosen for it; one of a birthday ahead of it, too, as all birthdays do.
            e.kind == Kind.REMINDER && own.isNullOrEmpty() -> if (birthday) reminding.birthdays.filter { it == Ahead.EVE || it >= Ahead.DAY } + 0 else return listOf(at)
            own != null -> own
            birthday -> reminding.birthdays
            else -> reminding.usual
        }
        if (chosen.isEmpty()) return emptyList()
        val day = occ.toLocalDate()
        fun morning(d: LocalDate, time: LocalTime = reminding.morning(birthday)) = d.atTime(time).atZone(occ.zone).toInstant().toEpochMilli()
        // What comes every day is not announced a day ahead: that would ring every day for the next one.
        val useful = if (own == null && isDaily(e.repeat)) chosen.filter { it in 0 until Ahead.DAY } else chosen
        if (useful.isEmpty()) return listOf(shortly(e, occ, reminding, birthday))
        return useful.map { ahead ->
            val days = if (ahead > 0 && ahead % Ahead.DAY == 0) (ahead / Ahead.DAY).toLong() else 0L
            val set = Ahead.dayAndMinute(ahead)
            when {
                // At a time of its own; what has an hour by now is not announced after it has begun.
                set != null -> morning(day.minusDays(set.first.toLong()), LocalTime.of(set.second / 60, set.second % 60)).let { if (e.allDay) it else minOf(it, at) }
                ahead == Ahead.EVE -> morning(day.minusDays(1), EVENING)
                e.allDay -> morning(day.minusDays((ahead / Ahead.DAY).toLong()))
                // By the clock on the wall, also across a change to or from summer time.
                days > 0 -> occ.minusDays(days).toInstant().toEpochMilli()
                else -> at - ahead * MINUTE
            }
        }.distinct()
    }

    /** With none of its times left: a quarter of an hour ahead, or when it starts; a whole day in its morning. */
    private fun shortly(e: Entry, occ: ZonedDateTime, reminding: Reminding, birthday: Boolean): Long {
        if (e.allDay) return occ.toLocalDate().atTime(reminding.morning(birthday)).atZone(occ.zone).toInstant().toEpochMilli()
        val at = occ.toInstant().toEpochMilli()
        return (at - HOUR / 4).let { if (it > e.created) it else at }
    }

    /** What is left of the [planned] times of one occurrence: entered at short notice, without those before that. */
    private fun alerts(e: Entry, occ: ZonedDateTime, planned: List<Long>, reminding: Reminding, birthday: Boolean): List<Long> =
        planned.filter { it > e.created }.ifEmpty { listOf(shortly(e, occ, reminding, birthday)) }

    /** When "the evening before" is. */
    private val EVENING = LocalTime.of(18, 0)

    private fun isDaily(r: Repeat?) = r != null && (r.unit == RepeatUnit.WORKDAY || (r.unit == RepeatUnit.DAY && r.every == 1))

    /** Whether [e] is on every day, or every working day. */
    fun isDaily(e: Entry): Boolean = isDaily(e.repeat)

    /** The next moment to notify, or null when nothing is left. */
    fun nextTrigger(e: Entry, now: Long, reminding: Reminding, zone: ZoneId): Long? {
        if (e.done) return null
        val birthday = isBirthday(e)
        var next: Long? = null
        for (occ in occurrences(e, zone)) {
            val planned = planned(e, occ, reminding, birthday)
            // Two weeks ahead in a series of every week, a later date comes before this one: on until none can any more.
            if (planned.isEmpty() || next != null && planned.min() >= next) break
            val soonest = alerts(e, occ, planned, reminding, birthday).filter { it > now }.minOrNull() ?: continue
            next = minOf(next ?: soonest, soonest)
        }
        return listOfNotNull(next, e.snooze?.takeIf { it > now }).minOrNull()
    }

    fun nextTrigger(e: Entry, now: Long, leads: Set<Lead>, zone: ZoneId): Long? = nextTrigger(e, now, Reminding(leads), zone)

    /** How long ago a reminder may have come due and still be made up for; one of a series only for half a day. */
    private const val MISSED_FOR = 7 * 24 * HOUR
    private const val MISSED_IN_SERIES = 12 * HOUR

    /**
     * When a reminder of [e] came due that was never shown, because the phone was off or the app was
     * stopped: the last one after [since] that still matters. Not for an appointment that is over.
     */
    fun missed(e: Entry, now: Long, reminding: Reminding, zone: ZoneId, since: Long): Long? {
        if (e.done || e.kind == Kind.NOTE || e.start == null) return null
        // A clock set back since then must not hide what comes due now.
        val after = maxOf(since, e.created, e.reminded?.takeIf { it <= now } ?: Long.MIN_VALUE)
        var found = e.snooze?.takeIf { it in after + 1..now }
        val birthday = isBirthday(e)
        for (occ in occurrences(e, zone)) {
            val planned = planned(e, occ, reminding, birthday)
            // The dates after it come due later still.
            if (planned.none { it <= now }) break
            if (e.kind == Kind.APPOINTMENT && over(e, occ) <= now) continue
            alerts(e, occ, planned, reminding, birthday).filter { it in after + 1..now }.maxOrNull()?.let { if (it > (found ?: Long.MIN_VALUE)) found = it }
        }
        return found?.takeIf { now - it <= if (e.repeat != null && e.kind == Kind.REMINDER) MISSED_IN_SERIES else MISSED_FOR }
    }

    fun missed(e: Entry, now: Long, leads: Set<Lead>, zone: ZoneId, since: Long): Long? = missed(e, now, Reminding(leads), zone, since)

    /** One thing coming up: the entry and the start of the occurrence that counts. */
    data class Upcoming(val entry: Entry, val start: Long)

    /** How many days an all-day entry lasts beyond its first one ("vom 20. bis 23." has three). */
    fun extraDays(e: Entry, zone: ZoneId): Long {
        val start = e.start ?: return 0
        val end = e.end ?: return 0
        if (!e.allDay || end <= start) return 0
        val first = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(first, last).coerceIn(0, 365)
    }

    /** Whether what goes on from [start] to [end] is on both days: a night out from 10 to 1 is not, a congress until Sunday is. */
    fun daysApart(start: ZonedDateTime, end: ZonedDateTime): Boolean =
        end.toLocalDate() != start.toLocalDate() && !end.isBefore(start.plusHours(18))

    /** The last day the occurrence [occ] of [e] is on. */
    private fun lastDay(e: Entry, occ: ZonedDateTime): LocalDate {
        if (e.allDay) return occ.toLocalDate().plusDays(extraDays(e, occ.zone))
        if (e.kind != Kind.APPOINTMENT || e.start == null || e.end == null || e.end <= e.start) return occ.toLocalDate()
        val end = occ.plus(java.time.Duration.ofMillis(e.end - e.start))
        // Until midnight is not on the next day.
        return if (daysApart(occ, end)) end.minusNanos(1).toLocalDate() else occ.toLocalDate()
    }

    /**
     * What is on each day from [from] to [to], as a calendar has it: each with the start of the date that is meant.
     * A series with every one of its dates, something over several days on each of them, a birthday however far off
     * it is. Days that are over have nothing, and today has what the list has: a series only what of it is still to
     * come. On a day first what has no time, then by the clock, last what is ticked off.
     */
    fun days(entries: List<Entry>, from: LocalDate, to: LocalDate, now: Long, zone: ZoneId): Map<LocalDate, List<Upcoming>> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = maxOf(from, today)
        val found = HashMap<LocalDate, MutableList<Upcoming>>()
        for (e in entries) {
            if (e.start == null || e.kind == Kind.NOTE || (e.done && e.repeat != null)) continue
            fun add(occ: ZonedDateTime) {
                // What began yesterday evening and still goes on is there today, too.
                val last = minOf(lastDay(e, occ).let { if (over(e, occ) > now) maxOf(it, today) else it }, to)
                var day = maxOf(occ.toLocalDate(), first)
                while (!day.isAfter(last)) {
                    found.getOrPut(day) { mutableListOf() } += Upcoming(e, occ.toInstant().toEpochMilli())
                    day = day.plusDays(1)
                }
            }
            // A reminder put off is there at its new time.
            val putOff = e.snooze?.takeIf { it > now && e.kind == Kind.REMINDER && !e.done }
            if (putOff != null) add(Instant.ofEpochMilli(putOff).atZone(zone))
            if (putOff != null && e.repeat == null) continue
            val base = Instant.ofEpochMilli(e.start).atZone(zone)
            val length = ChronoUnit.DAYS.between(base.toLocalDate(), lastDay(e, base))
            for (occ in occurrences(e, zone, first.minusDays(length))) {
                if (occ.toLocalDate().isAfter(to)) break
                if (e.repeat == null || over(e, occ) > now) add(occ)
            }
        }
        for ((day, all) in found) {
            val begins = day.atStartOfDay(zone).toInstant().toEpochMilli()
            all.sortWith(compareBy({ it.entry.done }, { !it.entry.allDay && it.start >= begins }, { it.start }, { it.entry.title.lowercase() }))
        }
        return found
    }

    /** Until when an occurrence counts as coming up: its end, the end of its day, or an hour after it began. */
    private fun over(e: Entry, occ: ZonedDateTime): Long {
        val at = occ.toInstant().toEpochMilli()
        return when {
            e.kind == Kind.REMINDER -> at
            e.allDay -> occ.toLocalDate().plusDays(1 + extraDays(e, occ.zone)).atStartOfDay(occ.zone).toInstant().toEpochMilli()
            e.end != null && e.start != null && e.end > e.start -> at + (e.end - e.start)
            else -> at + HOUR
        }
    }

    /** How long a reminder that was ticked off stays in the list after its time, in case it was ticked by mistake. */
    const val REMINDER_GRACE = 60 * 60 * 1000L

    /** A reminder that is not ticked off stays to the end of the day it rang on, and at least this long. */
    private const val OPEN_FOR = 12 * HOUR

    /** Until when an occurrence stays in the list although its time is over. */
    private fun keptUntil(e: Entry, occ: ZonedDateTime): Long {
        fun endOfDay(ms: Long) = Instant.ofEpochMilli(ms).atZone(occ.zone).toLocalDate().plusDays(1).atStartOfDay(occ.zone).toInstant().toEpochMilli()
        val at = over(e, occ)
        if (e.done) return if (e.kind == Kind.REMINDER) at + REMINDER_GRACE else at
        if (e.kind == Kind.REMINDER) {
            // From when it rang: later than its time when it was put off, made up for, or entered late.
            val rang = maxOf(at, e.created, e.reminded ?: at)
            return maxOf(endOfDay(rang), rang + OPEN_FOR)
        }
        // Entered with a time that was over already: seen on that day, rather than gone without a word.
        return if (e.created >= at) endOfDay(e.created) else at
    }

    /**
     * Whether [e] belongs to the past: a single appointment whose time is over, a reminder ticked off, or
     * not touched for a day (see [keptUntil]), or a series past its last date. Notes and endless series never are.
     */
    fun isPast(e: Entry, now: Long, zone: ZoneId): Boolean {
        if (e.start == null || e.kind == Kind.NOTE || (e.repeat != null && e.repeat.until == null)) return false
        if ((e.snooze ?: Long.MIN_VALUE) > now) return false
        return occurrences(e, zone).none { keptUntil(e, it) > now }
    }

    /** Whether the time of [e] is over although it is not ticked off: a reminder that rang, or something entered too late. */
    fun isOver(e: Entry, now: Long, zone: ZoneId): Boolean =
        !e.done && e.kind != Kind.NOTE && e.start != null && upcoming(e, now, zone) == null

    /** The occurrence of [e] that is next or still going on at [now], or null. Notes and done entries have none. */
    fun upcoming(e: Entry, now: Long, zone: ZoneId): Upcoming? {
        if (e.done || e.kind == Kind.NOTE || e.start == null) return null
        // A snoozed reminder stays on the list until its new time.
        e.snooze?.takeIf { it > now && e.kind == Kind.REMINDER }?.let { return Upcoming(e, it) }
        for (occ in occurrences(e, zone)) {
            if (over(e, occ) > now) return Upcoming(e, occ.toInstant().toEpochMilli())
        }
        return null
    }

    /** What comes next, soonest first. */
    fun nextUp(entries: List<Entry>, now: Long, zone: ZoneId, limit: Int = 3): List<Upcoming> {
        val all = entries.mapNotNull { upcoming(it, now, zone) }.sortedBy { it.start }
        // An all-day entry that has begun would stay on top all day and hide what happens at a time.
        // So it is shown first only while nothing with a time is near or going on.
        val (allDayNow, rest) = all.partition { it.entry.allDay && it.start <= now }
        val (pressing, later) = rest.partition { pressing(it, now) }
        return (pressing + allDayNow + later).take(limit)
    }

    /** How long before its time an appointment or reminder takes the place of an all-day entry in "Up next". */
    const val SOON = 2 * 60 * 60 * 1000L

    private fun pressing(u: Upcoming, now: Long) = !u.entry.allDay && u.start - now <= SOON

    /**
     * When the "next up" display has to be drawn again: when one of the shown things is over,
     * when the next one starts, and at midnight, when "tomorrow" turns into "today".
     */
    fun nextChange(entries: List<Entry>, now: Long, zone: ZoneId): Long {
        val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        var next = midnight
        val coming = entries.mapNotNull { upcoming(it, now, zone) }
        for (u in coming) {
            val e = u.entry
            val occ = Instant.ofEpochMilli(u.start).atZone(zone)
            val end = if (e.snooze != null && u.start == e.snooze) u.start else over(e, occ)
            if (end in (now + 1) until next) next = end
            if (u.start in (now + 1) until next) next = u.start
        }
        // And when something with a time comes near enough to take the place of an all-day entry.
        val allDay = coming.filter { it.entry.allDay }.map { it.start to over(it.entry, Instant.ofEpochMilli(it.start).atZone(zone)) }
        for (u in coming) {
            if (u.entry.allDay) continue
            val at = u.start - SOON
            if (at in (now + 1) until next && allDay.any { (from, until) -> at in from until until }) next = at
        }
        return next
    }

    /** The parts of the list, in their order: what rang and is still open, what is going on today, tomorrow, ... */
    enum class Section { OPEN, OVER, TODAY, TOMORROW, THIS_WEEK, NEXT_WEEK, LATER, NOTES, DONE }

    /**
     * Where an entry goes in the list. [start] is the date shown for it; something that began before
     * today and still goes on counts as today. Weeks begin on [firstDay].
     */
    fun section(e: Entry, start: Long?, now: Long, zone: ZoneId, firstDay: java.time.DayOfWeek): Section {
        if (e.done) return Section.DONE
        if (start == null) return Section.NOTES
        if (isOver(e, now, zone)) return if (e.kind == Kind.REMINDER) Section.OPEN else Section.OVER
        val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val week = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(firstDay))
        return when {
            !day.isAfter(today) -> Section.TODAY
            day == today.plusDays(1) -> Section.TOMORROW
            day.isBefore(week.plusWeeks(1)) -> Section.THIS_WEEK
            day.isBefore(week.plusWeeks(2)) -> Section.NEXT_WEEK
            else -> Section.LATER
        }
    }

    /** How long an appointment without an end counts as taking, for overlaps. */
    private const val ASSUMED_LENGTH = HOUR

    /**
     * Other appointments with a time that overlap [e] (from its start to its end, or an hour), each with
     * the start of the occurrence that overlaps, soonest first. Only appointments with a time count:
     * not all-day entries, reminders, notes, what is ticked off, nor [e] itself. A series counts with
     * its occurrence at that time.
     */
    fun overlaps(e: Entry, others: List<Entry>, zone: ZoneId): List<Pair<Entry, Long>> {
        val from = e.start ?: return emptyList()
        if (e.kind != Kind.APPOINTMENT || e.allDay) return emptyList()
        val until = e.end?.takeIf { it > from } ?: (from + ASSUMED_LENGTH)
        return others.asSequence()
            .filter { it.id != e.id && it.kind == Kind.APPOINTMENT && !it.allDay && !it.done && it.start != null }
            .mapNotNull { o ->
                val length = (o.end?.takeIf { it > o.start!! } ?: (o.start!! + ASSUMED_LENGTH)) - o.start!!
                if (o.repeat == null) return@mapNotNull (o to o.start!!).takeIf { (_, at) -> at < until && at + length > from }
                // Not from the beginning: a daily series has hundreds of dates behind it, and this is asked for every date of a calendar.
                occurrences(o, zone, Instant.ofEpochMilli(from - length).atZone(zone).toLocalDate()).map { it.toInstant().toEpochMilli() }
                    .takeWhile { it < until }
                    .firstOrNull { it + length > from }
                    ?.let { o to it }
            }
            .sortedBy { it.second }
            .toList()
    }

    /** Start of the occurrence that matters now: the first one today or later, else the last one. */
    fun currentStart(e: Entry, now: Long, zone: ZoneId): Long? {
        val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var last: ZonedDateTime? = null
        for (occ in occurrences(e, zone)) {
            last = occ
            if (!occ.toLocalDate().isBefore(today)) break
        }
        return last?.toInstant()?.toEpochMilli()
    }
}
