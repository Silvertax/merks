package de.silvertax.merks.parse

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Period
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Reads the appointments in a calendar file (.ics), as booking confirmations and invitations bring
 * them, and whole calendars: a year of refuse collections, matches or lessons. Title, place, start and
 * end are exactly as written, so nothing has to be guessed. What is over stays out. A series becomes a
 * series in Merks, a short one its single dates, and so does one that Merks cannot repeat.
 * Pure Kotlin, for tests on the JVM.
 */
object IcsReader {
    /** So many dates of a file are listed, the nearest first: a year of refuse collections has a hundred. */
    const val MAX = 300

    /** A calendar file starts like this; a text that does is read here, not searched for dates. */
    fun isCalendar(text: String): Boolean = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("BEGIN:VCALENDAR", ignoreCase = true)

    private class Prop(val name: String, val params: Map<String, String>, val value: String)

    private class Event(
        val uid: String,
        val title: String,
        val place: String,
        val details: String,
        val start: LocalDateTime,
        val end: LocalDateTime?,
        val allDay: Boolean,
        val rule: Map<String, String>?,
        /** Dates left out of its series. */
        val without: Set<LocalDate>,
        /** The date of its series this one stands in for: moved, renamed or called off. */
        val insteadOf: LocalDate?,
        val cancelled: Boolean,
    ) {
        /** Where it is and the first line of what is written with it: what goes into the note. */
        val words: String? get() =
            listOf(place, plain(details).lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty())
                .filter { it.isNotEmpty() }.distinct().joinToString("\n").take(200).ifEmpty { null }
    }

    fun read(text: String, now: LocalDateTime, zone: ZoneId): PhotoFind {
        val all = events(text, zone)
        // One date of a series that was moved or called off comes as an event of its own: the series goes without it.
        val moved = all.filter { it.insteadOf != null && it.uid.isNotEmpty() }.groupBy({ it.uid }, { it.insteadOf!! })
        val events = all.filterNot { it.cancelled }
        val found = events.flatMap { e -> dates(e, e.without + moved[e.uid].orEmpty(), now, zone).map { e to it } }
            .sortedWith(compareBy({ it.second.day }, { it.second.time }))
        val coming = found.map { it.first }.distinct().ifEmpty { events }
        val titles = coming.map { it.title }.filter { it.isNotEmpty() }.distinct()
        val many = titles.size > 1
        // What is written with all of them goes for all; else each has its own.
        val words = coming.map { it.words }.distinct()
        val dates = found.take(MAX).map { (e, d) -> d.copy(title = e.title.ifEmpty { null }.takeIf { many }, detail = e.words.takeIf { words.size > 1 }) }
        // What the screen shows under "show the text": the events as written, readable.
        val shown = events.joinToString("\n\n") { e ->
            listOf(e.title, e.place, plain(e.details).take(300)).filter { it.isNotBlank() }.joinToString("\n")
        }
        return PhotoFind(
            titles.firstOrNull().orEmpty(), words.singleOrNull(), dates, shown.take(MAX_SHOWN), exact = true, left = found.size - dates.size,
        )
    }

    /** More than anyone reads through on the screen. */
    private const val MAX_SHOWN = 20_000

    /** [text] without the markup some calendars write into descriptions. */
    fun plain(text: String): String = text
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .trim()

    private fun events(text: String, zone: ZoneId): List<Event> {
        val out = mutableListOf<Event>()
        var props: MutableList<Prop>? = null
        var depth = 0
        for (line in unfold(text)) {
            val p = prop(line) ?: continue
            when {
                p.name == "BEGIN" && p.value.equals("VEVENT", true) -> {
                    props = mutableListOf()
                    depth = 0
                }
                props == null -> {}
                // Reminders inside an event (VALARM) have properties of their own.
                p.name == "BEGIN" -> depth++
                p.name == "END" && depth > 0 -> depth--
                p.name == "END" && p.value.equals("VEVENT", true) -> {
                    event(props, zone)?.let { out += it }
                    props = null
                }
                depth == 0 -> props += p
            }
        }
        return out
    }

    private fun event(props: List<Prop>, zone: ZoneId): Event? {
        fun get(name: String) = props.firstOrNull { it.name == name }
        val startProp = get("DTSTART") ?: return null
        val start = time(startProp, zone) ?: return null
        val end = (get("DTEND")?.let { time(it, zone) } ?: get("DURATION")?.let { d -> duration(d.value)?.let { start.plus(it) } })?.takeIf { it.isAfter(start) }
        // Some write a whole day as the hours from midnight to midnight.
        val midnight = start.toLocalTime() == LocalTime.MIDNIGHT && (end ?: start).toLocalTime() == LocalTime.MIDNIGHT
        val rule = get("RRULE")?.value?.split(';')?.mapNotNull { part ->
            part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().uppercase() to it[1].trim().uppercase() }
        }?.toMap()
        val without = props.filter { it.name == "EXDATE" }
            .flatMap { p -> p.value.split(',').mapNotNull { time(Prop(p.name, p.params, it), zone)?.toLocalDate() } }.toSet()
        return Event(
            uid = get("UID")?.value.orEmpty().trim(),
            title = get("SUMMARY")?.value.orEmpty().trim().replace(Regex("\\s+"), " ").take(80),
            place = get("LOCATION")?.value.orEmpty().trim(),
            details = get("DESCRIPTION")?.value.orEmpty().trim(),
            start = start,
            end = end,
            allDay = startProp.params["VALUE"].equals("DATE", true) || startProp.value.trim().length == 8 || midnight,
            rule = rule,
            without = without,
            insteadOf = get("RECURRENCE-ID")?.let { time(it, zone) }?.toLocalDate(),
            cancelled = get("STATUS")?.value.equals("CANCELLED", true),
        )
    }

    /** One logical line per property: continuation lines start with a space or a tab. */
    private fun unfold(text: String): List<String> =
        text.replace("\r\n", "\n").replace('\r', '\n').replace(Regex("\n[ \t]"), "").split('\n')

    private fun prop(line: String): Prop? {
        // The value starts after the first colon that is not inside quotes.
        var quoted = false
        var colon = -1
        for ((i, ch) in line.withIndex()) {
            if (ch == '"') quoted = !quoted
            if (ch == ':' && !quoted) {
                colon = i
                break
            }
        }
        if (colon <= 0) return null
        val head = line.substring(0, colon).split(';')
        val params = head.drop(1).mapNotNull { p ->
            p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].uppercase() to it[1].trim('"') }
        }.toMap()
        return Prop(head[0].trim().uppercase(), params, unescape(line.substring(colon + 1)))
    }

    private fun unescape(v: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < v.length) {
            val ch = v[i]
            if (ch == '\\' && i + 1 < v.length) {
                when (v[i + 1]) {
                    'n', 'N' -> out.append('\n')
                    else -> out.append(v[i + 1])
                }
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private val dayFormat = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val timeFormat = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** A start or end in the phone's time zone; all-day values at midnight. */
    private fun time(p: Prop, zone: ZoneId): LocalDateTime? = try {
        val v = p.value.trim()
        when {
            v.length == 8 -> LocalDate.parse(v, dayFormat).atStartOfDay()
            v.endsWith("Z") -> LocalDateTime.parse(v.dropLast(1).take(15), timeFormat).atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime()
            else -> {
                val local = LocalDateTime.parse(v.take(15), timeFormat)
                val from = p.params["TZID"]?.let { zoneOf(it) }
                if (from == null) local else local.atZone(from).withZoneSameInstant(zone).toLocalDateTime()
            }
        }
    } catch (e: Exception) {
        null
    }

    /** Outlook writes Windows names for the zones of German-speaking countries; the rest knows them by their IANA name. */
    private fun zoneOf(id: String): ZoneId? = try {
        ZoneId.of(id)
    } catch (e: Exception) {
        when {
            id.contains("W. Europe", true) || id.contains("Central Europe", true) || id.contains("Romance", true) -> ZoneId.of("Europe/Berlin")
            id.contains("GMT Standard", true) -> ZoneId.of("Europe/London")
            id.contains("UTC", true) -> ZoneOffset.UTC
            else -> null
        }
    }

    /** "PT1H30M", "P1D", "P1W"; null for what is not understood. */
    private fun duration(v: String): Duration? = try {
        val s = v.trim().uppercase()
        when {
            s.contains('T') -> Duration.parse(s)
            s.endsWith("W") -> Duration.ofDays(7L * s.removePrefix("P").removeSuffix("W").toLong())
            else -> Duration.ofDays(Period.parse(s).days.toLong())
        }
    } catch (e: Exception) {
        null
    }

    // ---- From an event to the dates on the screen ----

    /** A part of a series as Merks repeats it; [day] when a weekly series on several days is split. */
    private class Part(val repeat: Repeat, val day: DayOfWeek? = null) {
        fun fits(d: LocalDate) = day == null || d.dayOfWeek == day
    }

    /** What is to come of [e], with the days [out] left out of its series. */
    private fun dates(e: Event, out: Set<LocalDate>, now: LocalDateTime, zone: ZoneId): List<PhotoDate> {
        val rule = e.rule ?: return listOfNotNull(date(e, e.start).takeUnless { over(e, e.start, now) })
        val starts = starts(e, rule, now) ?: return listOfNotNull(date(e, e.start).takeUnless { over(e, e.start, now) })
        val count = rule["COUNT"]?.toIntOrNull()
        val until = rule["UNTIL"]?.let { untilOf(it, zone) }
        val finite = count != null || until != null
        // Dates that are over or left out count towards COUNT.
        val all = (if (count != null) starts.take(count) else starts).takeWhile { until == null || !it.isAfter(until) }
        val left = all.filterNot { it.toLocalDate() in out || over(e, it, now) }
        val parts = parts(e, rule)
        if (parts == null || (finite && left.take(PhotoReader.MAX_DATES + 1).count() <= PhotoReader.MAX_DATES)) {
            // A few dates each on their own; so are those of a series Merks cannot repeat, for the coming year.
            val some = if (finite) left else left.takeWhile { it.isBefore(now.plusYears(1)) }
            return some.take(MAX + 1).toList().ifEmpty { listOfNotNull(left.firstOrNull()) }.map { date(e, it) }
        }
        // As a series in Merks, from the next date on.
        return parts.mapNotNull { part ->
            val own = left.filter { part.fits(it.toLocalDate()) }
            val next = own.firstOrNull() ?: return@mapNotNull null
            val last = if (finite) own.last().toLocalDate() else null
            if (last == next.toLocalDate()) return@mapNotNull date(e, next)
            val gaps = out.filter { it.isAfter(next.toLocalDate()) && (last == null || it.isBefore(last)) && part.fits(it) }.sorted()
            date(e, next).copy(repeat = part.repeat.copy(until = last), without = gaps)
        }
    }

    /** The ways Merks can repeat what [rule] says, or null when it cannot. */
    private fun parts(e: Event, rule: Map<String, String>): List<Part>? {
        val first = e.start.toLocalDate()
        val every = every(rule)
        val byDay = byDay(rule)
        val days = byDay.map { it.second }.distinct().sorted()
        val monthDay = rule["BYMONTHDAY"]
        // What the start says already ("on the 3rd of December") limits nothing.
        val sameDay = monthDay == null || monthDay.toIntOrNull() == first.dayOfMonth || (monthDay == "-1" && first.dayOfMonth == 31)
        val sameMonth = rule["BYMONTH"] == null || (rule["FREQ"] == "YEARLY" && rule["BYMONTH"]?.toIntOrNull() == first.monthValue)
        if (!sameDay || !sameMonth) return null
        return when (rule["FREQ"]) {
            "DAILY" -> when {
                days.isEmpty() -> listOf(Part(Repeat(RepeatUnit.DAY, every)))
                every == 1 && days == WORKDAYS -> listOf(Part(Repeat(RepeatUnit.WORKDAY, 1)))
                every == 1 -> days.map { Part(Repeat(RepeatUnit.WEEK, 1), it) }
                else -> null
            }
            "WEEKLY" -> when {
                days.size <= 1 -> listOf(Part(Repeat(RepeatUnit.WEEK, every)))
                every == 1 && days == WORKDAYS -> listOf(Part(Repeat(RepeatUnit.WORKDAY, 1)))
                else -> days.map { Part(Repeat(RepeatUnit.WEEK, every), it) }
            }
            "MONTHLY" -> if (byDay.isEmpty()) listOf(Part(Repeat(RepeatUnit.MONTH, every))) else {
                val (n, day) = byDay.singleOrNull() ?: return null
                val at = n ?: rule["BYSETPOS"]?.toIntOrNull()
                when {
                    day != first.dayOfWeek -> null
                    at == -1 && first.plusDays(7).month != first.month -> listOf(Part(Repeat(RepeatUnit.LAST_WEEKDAY, every)))
                    at in 1..4 && at == Repeat.nth(first) -> listOf(Part(Repeat(RepeatUnit.NTH_WEEKDAY, every)))
                    else -> null
                }
            }
            "YEARLY" -> if (byDay.isEmpty()) listOf(Part(Repeat(RepeatUnit.YEAR, every))) else null
            else -> null
        }
    }

    private val WORKDAYS = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    private fun every(rule: Map<String, String>): Int = rule["INTERVAL"]?.toIntOrNull()?.coerceIn(1, 1000) ?: 1

    /** "MO", "2TU", "-1FR": a weekday, and which one of the month, when it is said. */
    private fun byDay(rule: Map<String, String>): List<Pair<Int?, DayOfWeek>> = rule["BYDAY"]?.split(',')?.mapNotNull { v ->
        val m = Regex("([+-]?\\d{1,2})?([A-Z]{2})").matchEntire(v.trim()) ?: return@mapNotNull null
        weekday(m.groupValues[2])?.let { m.groupValues[1].toIntOrNull() to it }
    }.orEmpty()

    private fun weekday(v: String): DayOfWeek? = when (v) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }

    /** The moment "UNTIL" names, in the phone's time; a day until its end. In UTC as a rule, whatever the start is in. */
    private fun untilOf(v: String, zone: ZoneId): LocalDateTime? = try {
        val t = v.trim()
        when {
            t.length == 8 -> LocalDate.parse(t, dayFormat).atTime(LocalTime.MAX)
            t.endsWith("Z") -> LocalDateTime.parse(t.dropLast(1).take(15), timeFormat).atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime()
            else -> LocalDateTime.parse(t.take(15), timeFormat)
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The starts of the series [e] by its [rule], in order, as far as twenty years ahead of [now] and
     * without a look at "COUNT" and "UNTIL"; null when the rule says something unknown here.
     */
    private fun starts(e: Event, rule: Map<String, String>, now: LocalDateTime): Sequence<LocalDateTime>? {
        val known = setOf("FREQ", "INTERVAL", "UNTIL", "COUNT", "WKST", "BYDAY", "BYMONTH", "BYMONTHDAY", "BYSETPOS")
        if (rule.keys.any { it !in known }) return null
        val first = e.start.toLocalDate()
        val every = every(rule).toLong()
        val byDay = byDay(rule)
        val days = byDay.map { it.second }.distinct().sorted()
        val months = rule["BYMONTH"]?.split(',')?.mapNotNull { it.trim().toIntOrNull()?.takeIf { m -> m in 1..12 } }.orEmpty().sorted()
        val monthDays = rule["BYMONTHDAY"]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
        val places = rule["BYSETPOS"]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()

        fun inMonth(m: YearMonth): List<LocalDate> {
            val named = when {
                monthDays.isNotEmpty() -> monthDays.map { if (it > 0) it else m.lengthOfMonth() + 1 + it }.filter { it in 1..m.lengthOfMonth() }
                    .map { m.atDay(it) }.filter { days.isEmpty() || it.dayOfWeek in days }
                byDay.isNotEmpty() -> byDay.flatMap { (n, day) ->
                    val own = (1..m.lengthOfMonth()).map { m.atDay(it) }.filter { it.dayOfWeek == day }
                    if (n == null) own else listOfNotNull(own.getOrNull(if (n > 0) n - 1 else own.size + n))
                }
                // A month without the 31st has no such date.
                else -> listOfNotNull(first.dayOfMonth.takeIf { it <= m.lengthOfMonth() }?.let { m.atDay(it) })
            }.distinct().sorted()
            return if (places.isEmpty()) named else places.mapNotNull { named.getOrNull(if (it > 0) it - 1 else named.size + it) }.distinct().sorted()
        }

        val end = now.toLocalDate().plusYears(20)
        val periods: Sequence<List<LocalDate>> = when (rule["FREQ"]) {
            "DAILY" -> generateSequence(first) { it.plusDays(every) }.takeWhile { it.isBefore(end) }
                .map { d -> listOf(d).filter { (days.isEmpty() || it.dayOfWeek in days) && (months.isEmpty() || it.monthValue in months) } }
            "WEEKLY" -> generateSequence(first.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) { it.plusWeeks(every) }.takeWhile { it.isBefore(end) }
                .map { monday -> days.ifEmpty { listOf(first.dayOfWeek) }.map { monday.plusDays(it.value - 1L) }.filter { months.isEmpty() || it.monthValue in months } }
            "MONTHLY" -> generateSequence(YearMonth.from(first)) { it.plusMonths(every) }.takeWhile { it.atDay(1).isBefore(end) }
                .map { if (months.isEmpty() || it.monthValue in months) inMonth(it) else emptyList() }
            // "The second Sunday" of a year is no date anybody means; of a month it is.
            "YEARLY" -> if (byDay.isNotEmpty() && months.isEmpty()) return null else {
                generateSequence(first.year) { it + every.toInt() }.takeWhile { it < end.year }
                    .map { y -> months.ifEmpty { listOf(first.monthValue) }.flatMap { inMonth(YearMonth.of(y, it)) } }
            }
            else -> return null
        }
        return periods.flatMap { it.asSequence() }.filter { !it.isBefore(first) }.map { it.atTime(e.start.toLocalTime()) }
    }

    private fun over(e: Event, start: LocalDateTime, now: LocalDateTime): Boolean {
        val length = e.end?.let { Duration.between(e.start, it) } ?: Duration.ZERO
        return if (e.allDay) {
            // All-day ends are the day after; a stay is over when its last day is.
            val last = start.toLocalDate().plusDays((length.toDays() - 1).coerceAtLeast(0))
            last.isBefore(now.toLocalDate())
        } else {
            start.plus(length).isBefore(now) || (length.isZero && start.isBefore(now))
        }
    }

    private fun date(e: Event, start: LocalDateTime): PhotoDate {
        val length = e.end?.let { Duration.between(e.start, it) }
        val source = listOf(e.title, e.place).filter { it.isNotEmpty() }.joinToString(", ").take(100)
        if (e.allDay) {
            val days = e.end?.let { ChronoUnit.DAYS.between(e.start.toLocalDate(), it.toLocalDate()) } ?: 1
            val last = start.toLocalDate().plusDays(days - 1).takeIf { days > 1 }
            return PhotoDate(start.toLocalDate(), lastDay = last, source = source)
        }
        val end = length?.let { start.plus(it) }
        // Until the night after is still one evening; longer than a day, it ends on another one.
        val last = end?.toLocalDate()?.takeIf { length >= Duration.ofDays(1) }
        return PhotoDate(start.toLocalDate(), start.toLocalTime(), end?.toLocalTime(), last, source = source)
    }
}
