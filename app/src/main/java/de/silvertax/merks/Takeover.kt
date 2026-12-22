package de.silvertax.merks

import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** An event as the phone's calendar keeps it (CalendarContract.Events); times in milliseconds. */
data class CalEvent(
    val id: Long,
    val calendar: Long,
    val title: String,
    val start: Long,
    val end: Long? = null,
    /** Instead of an end, for a series: "P3600S", "PT1H", "P1D". */
    val duration: String? = null,
    /** Kept by the calendar at midnight UTC, whatever the time zone. */
    val allDay: Boolean = false,
    val rule: String? = null,
    /** The end of the last date of a series, when it has one. */
    val lastDate: Long? = null,
    /** A single date of the series with this id that was moved, changed or left out, */
    val changes: Long? = null,
    /** and when that date would have been. */
    val changesAt: Long? = null,
    val cancelled: Boolean = false,
    val place: String = "",
    val details: String = "",
)

/** One date of an event, as the calendar works it out (CalendarContract.Instances). */
data class CalDate(val event: Long, val begin: Long, val end: Long)

/**
 * What becomes one entry: from which calendar, under which origin ("cal:…"), with which note, and for a
 * series the dates the calendar leaves out (as day counts).
 */
data class Taken(val calendar: Long, val source: String, val parsed: Parsed, val note: String?, val without: List<Long> = emptyList())

/**
 * Takes the coming appointments of the phone's calendars over into Merks: single ones as they are, a
 * series as a series when Merks can repeat it that way. Which way that is, is read from the rule and
 * checked against the dates the calendar itself works out, so a series never shows on other days in
 * Merks than in the calendar. A weekly series on several days becomes one series per day; one that
 * Merks cannot repeat (the 1st and the 15th of each month) comes over as its dates in the coming year.
 * Pure Kotlin, for tests on the JVM.
 */
object Takeover {
    /** How far ahead the dates of a series are compared, and asked of the calendar: over a year, for a yearly one. */
    const val WINDOW_DAYS = 400L

    /** A series Merks cannot repeat comes over as its dates in this many days, at most [MAX_SINGLES] of them. */
    const val SINGLE_DAYS = 366L
    const val MAX_SINGLES = 50

    private const val DAY = 24 * 60 * 60 * 1000L
    private const val HOUR = 60 * 60 * 1000L

    private val WORKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    /** The start of the window the calendar is asked for: today's midnight. */
    fun from(now: Long, zone: ZoneId): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    fun until(now: Long, zone: ZoneId): Long = from(now, zone) + WINDOW_DAYS * DAY

    /**
     * What of [events] is still to come at [now], with [dates] (the calendar's dates of the series from
     * [from] to [until]). [untitled] is the title for an event without one.
     */
    fun plan(events: List<CalEvent>, dates: List<CalDate>, now: Long, zone: ZoneId, untitled: String): List<Taken> {
        val byEvent = dates.groupBy { it.event }.mapValues { (_, l) -> l.distinctBy { it.begin }.sortedBy { it.begin } }
        val out = ArrayList<Taken>()
        for (e in events) {
            if (e.cancelled) continue
            val rule = e.rule?.trim()?.takeIf { it.isNotEmpty() }
            if (rule == null) {
                single(e, e.start, endOf(e), now, zone, untitled, "cal:${e.id}")?.let { out += it }
            } else {
                out += series(e, rule, byEvent[e.id].orEmpty(), now, zone, untitled)
            }
        }
        return out
    }

    /** One date, unless it is over: a time span at its end (an hour without one), a whole day at its midnight. */
    private fun single(e: CalEvent, begin: Long, end: Long, now: Long, zone: ZoneId, untitled: String, source: String): Taken? {
        val p = parsed(e, begin, end, zone, untitled)
        val over = if (e.allDay) {
            (p.end ?: p.start!!).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        } else {
            if (end > begin) end else begin + HOUR
        }
        if (over <= now) return null
        return Taken(e.calendar, source, p, noteOf(e))
    }

    /** Start and end as Merks keeps them: a whole day at local midnight, several days ending on the last one. */
    private fun parsed(e: CalEvent, begin: Long, end: Long, zone: ZoneId, untitled: String, repeat: Repeat? = null): Parsed {
        val title = e.title.trim().ifEmpty { untitled }
        if (e.allDay) {
            val first = utcDay(begin)
            val last = if (end > begin) utcDay(end - 1) else first
            return Parsed(Kind.APPOINTMENT, title, first.atStartOfDay(), last.takeIf { it.isAfter(first) }?.atStartOfDay(), true, repeat)
        }
        return Parsed(Kind.APPOINTMENT, title, local(begin, zone), local(end, zone).takeIf { end > begin }, false, repeat)
    }

    fun utcDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

    private fun local(ms: Long, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    private fun endOf(e: CalEvent): Long = e.end ?: e.duration?.let { duration(it) }?.let { e.start + it } ?: e.start

    /** How long [e] takes, in milliseconds; 0 when the calendar does not say. */
    fun lengthOf(e: CalEvent): Long = (endOf(e) - e.start).coerceAtLeast(0L)

    /** How the series [e] repeats, when Merks can repeat it the same way as one series; else null. */
    fun repeatOf(e: CalEvent, zone: ZoneId): Repeat? {
        val r = fields(e.rule ?: return null)
        val part = parts(r, dayOf(e.start, e.allDay, zone))?.singleOrNull() ?: return null
        val finite = r.containsKey("UNTIL") || r.containsKey("COUNT")
        return part.repeat.copy(until = if (finite) lastDay(e, r, zone) ?: return null else null)
    }

    private fun fields(rule: String): Map<String, String> = rule.split(';').mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else part.substring(0, i).trim().uppercase() to part.substring(i + 1).trim().uppercase()
    }.toMap()

    /** A part of a series as Merks repeats it; [day] when a weekly series on several days is split. */
    private class Part(val repeat: Repeat, val day: DayOfWeek? = null)

    private fun series(e: CalEvent, rule: String, own: List<CalDate>, now: Long, zone: ZoneId, untitled: String): List<Taken> {
        if (own.isEmpty()) return emptyList()
        val r = fields(rule)
        val parts = parts(r, dayOf(own.first().begin, e.allDay, zone))
        val until = if (r.containsKey("UNTIL") || r.containsKey("COUNT")) lastDay(e, r, zone) else null
        val finite = r.containsKey("UNTIL") || r.containsKey("COUNT")
        if (parts != null && (!finite || until != null)) {
            // As series only when each part matches the calendar.
            val made = ArrayList<Taken>()
            var fits = true
            for (part in parts) {
                val mine = own.filter { part.day == null || dayOf(it.begin, e.allDay, zone).dayOfWeek == part.day }
                if (mine.isEmpty()) continue
                val t = asSeries(e, part, mine, own, until, zone, untitled)
                if (t == null) {
                    fits = false
                    break
                }
                made += t
            }
            if (fits && made.isNotEmpty()) return made
        }
        // As single dates: the coming year of them.
        val limit = from(now, zone) + SINGLE_DAYS * DAY
        return own.filter { it.begin < limit }
            .mapNotNull { d -> single(e, d.begin, d.end, now, zone, untitled, "cal:${e.id}@${d.begin}") }
            .take(MAX_SINGLES)
    }

    /**
     * [part] of the series as one series in Merks, from the first of its dates [mine] on, or null when
     * Merks would show other dates than the calendar ([own]: the dates of all parts). A few dates the
     * calendar leaves out (one taken out, or moved: the moved one comes over by itself) are left out here too.
     */
    private fun asSeries(e: CalEvent, part: Part, mine: List<CalDate>, own: List<CalDate>, until: LocalDate?, zone: ZoneId, untitled: String): Taken? {
        val first = mine.first()
        val repeat = part.repeat.copy(until = until)
        val p = parsed(e, first.begin, first.end, zone, untitled, repeat)
        val entry = Entry(
            0, Kind.APPOINTMENT, p.title, "", p.start!!.atZone(zone).toInstant().toEpochMilli(),
            p.end?.atZone(zone)?.toInstant()?.toEpochMilli(), p.allDay, null, 0, repeat = repeat,
        )
        // Up to the last date the calendar named, by day for whole days (local midnight is not UTC midnight).
        val lastBegin = own.maxOf { it.begin }
        val lastDay = utcDay(lastBegin)
        val made = Plan.starts(entry, zone)
            .takeWhile { if (e.allDay) !Instant.ofEpochMilli(it).atZone(zone).toLocalDate().isAfter(lastDay) else it <= lastBegin }
            .map { key(it, e.allDay, zone, local = true) }.toList()
        val seen = mine.map { key(it.begin, e.allDay, zone, local = false) }
        if (!made.toSet().containsAll(seen)) return null
        val out = made.toSet() - seen.toSet()
        if (out.size > maxOf(2, made.size / 10)) return null
        val without = out.map { (if (it is LocalDate) it else Instant.ofEpochMilli(it as Long).atZone(zone).toLocalDate()).toEpochDay() }.sorted()
        val tag = part.day?.let { "#" + it.name.take(2) }.orEmpty()
        return Taken(e.calendar, "cal:${e.id}$tag", p, noteOf(e), without)
    }

    /** What makes two dates the same: the day for a whole day (local in Merks, UTC in the calendar), else the moment. */
    private fun key(ms: Long, allDay: Boolean, zone: ZoneId, local: Boolean): Any = when {
        !allDay -> ms
        local -> Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        else -> utcDay(ms)
    }

    private fun dayOf(ms: Long, allDay: Boolean, zone: ZoneId): LocalDate =
        if (allDay) utcDay(ms) else Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** The ways Merks can repeat what [r] says, or null when it cannot. [first] is the first date to come. */
    private fun parts(r: Map<String, String>, first: LocalDate): List<Part>? {
        val known = setOf("FREQ", "INTERVAL", "UNTIL", "COUNT", "WKST", "BYDAY", "BYMONTH", "BYMONTHDAY", "BYSETPOS")
        if (r.keys.any { it !in known }) return null
        val every = r["INTERVAL"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..1000 } ?: return null } ?: 1
        val byDay = r["BYDAY"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val byMonth = r["BYMONTH"]
        val byMonthDay = r["BYMONTHDAY"]
        // "2TU", "-1FR": the second Tuesday, the last Friday of a month; or as "TU" with BYSETPOS=2.
        if (byDay != null && (byDay.any { it.length != 2 } || r.containsKey("BYSETPOS"))) {
            if (r["FREQ"] != "MONTHLY" || byDay.size != 1 || byMonth != null || byMonthDay != null) return null
            val m = Regex("([+-]?\\d)?([A-Z]{2})").matchEntire(byDay.single()) ?: return null
            val n = (m.groupValues[1].ifEmpty { r["BYSETPOS"] })?.toIntOrNull() ?: return null
            if (weekday(m.groupValues[2]) != first.dayOfWeek) return null
            val last = first.plusDays(7).monthValue != first.monthValue
            return when {
                n == -1 && last -> listOf(Part(Repeat(RepeatUnit.LAST_WEEKDAY, every)))
                n in 1..4 && n == Repeat.nth(first) -> listOf(Part(Repeat(RepeatUnit.NTH_WEEKDAY, every)))
                else -> null
            }
        }
        if (r.containsKey("BYSETPOS")) return null
        val days = byDay?.map { weekday(it) ?: return null }?.toSet()
        return when (r["FREQ"]) {
            "DAILY" -> when {
                byMonth != null || byMonthDay != null -> null
                days == null -> listOf(Part(Repeat(RepeatUnit.DAY, every)))
                days == WORKDAYS && every == 1 -> listOf(Part(Repeat(RepeatUnit.WORKDAY, 1)))
                else -> null
            }
            "WEEKLY" -> when {
                byMonth != null || byMonthDay != null -> null
                days == null || days.size == 1 -> listOf(Part(Repeat(RepeatUnit.WEEK, every)))
                days == WORKDAYS && every == 1 -> listOf(Part(Repeat(RepeatUnit.WORKDAY, 1)))
                else -> days.sorted().map { Part(Repeat(RepeatUnit.WEEK, every), it) }
            }
            "MONTHLY" -> when {
                days != null || byMonth != null -> null
                // "The last day of the month" is what Merks makes of a series on the 31st.
                byMonthDay == "-1" && first.dayOfMonth == 31 -> listOf(Part(Repeat(RepeatUnit.MONTH, every)))
                byMonthDay != null && byMonthDay.toIntOrNull() != first.dayOfMonth -> null
                else -> listOf(Part(Repeat(RepeatUnit.MONTH, every)))
            }
            "YEARLY" -> when {
                days != null -> null
                byMonth != null && byMonth.toIntOrNull() != first.monthValue -> null
                byMonthDay == "-1" && first.monthValue == 2 && first.dayOfMonth == 29 -> listOf(Part(Repeat(RepeatUnit.YEAR, every)))
                byMonthDay != null && byMonthDay.toIntOrNull() != first.dayOfMonth -> null
                else -> listOf(Part(Repeat(RepeatUnit.YEAR, every)))
            }
            else -> null
        }
    }

    private fun weekday(v: String): DayOfWeek? = when (v.uppercase()) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }

    /**
     * The last day of a series with an end: from the calendar's own reckoning (the end of its last
     * date), else from "UNTIL". Null when neither says it.
     */
    private fun lastDay(e: CalEvent, r: Map<String, String>, zone: ZoneId): LocalDate? {
        e.lastDate?.let { last ->
            val length = endOf(e) - e.start
            val begin = last - length.coerceAtLeast(0)
            return dayOf(begin, e.allDay, zone)
        }
        val v = r["UNTIL"] ?: return null
        return try {
            when {
                v.length == 8 -> LocalDate.parse(v, java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                v.endsWith("Z") -> LocalDateTime.parse(v.dropLast(1), java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                    .atOffset(ZoneOffset.UTC).let { if (e.allDay) it.toLocalDate() else it.atZoneSameInstant(zone).toLocalDate() }
                else -> LocalDateTime.parse(v.take(15), java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")).toLocalDate()
            }
        } catch (ex: Exception) {
            null
        }
    }

    /** "P3600S", "PT1H30M", "P1D", "P2W" in milliseconds; null for what is not understood. */
    fun duration(v: String): Long? {
        val m = Regex("^\\+?P(?:(\\d+)W)?(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$").matchEntire(v.trim().uppercase()) ?: return null
        val (w, d, h, min, sec) = m.destructured
        if (listOf(w, d, h, min, sec).all { it.isEmpty() }) return null
        fun n(s: String) = s.toLongOrNull() ?: 0L
        return ((n(w) * 7 + n(d)) * 24 * 3600 + n(h) * 3600 + n(min) * 60 + n(sec)) * 1000
    }

    /** The place and the first line of the description, as a note; the calendar's markup taken out. */
    private fun noteOf(e: CalEvent): String? {
        val text = e.details
            .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return listOf(e.place.trim(), line).filter { it.isNotEmpty() }.distinct().joinToString("\n").take(200).ifEmpty { null }
    }

    /**
     * Whether [t] is in Merks already: taken over before ([sources]), or entered by hand with the same
     * title at the same time, e.g. spoken into Merks and typed into the calendar as well.
     */
    fun isThere(t: Taken, existing: List<Entry>, sources: Set<String>, zone: ZoneId): Boolean {
        if (t.source in sources) return true
        val start = t.parsed.start!!.atZone(zone).toInstant().toEpochMilli()
        val title = t.parsed.title.trim()
        return existing.any { e ->
            e.start != null && e.title.trim().equals(title, ignoreCase = true) &&
                Plan.starts(e, zone).takeWhile { it <= start }.any { it == start }
        }
    }
}
