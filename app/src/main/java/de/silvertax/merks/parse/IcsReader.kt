package de.silvertax.merks.parse

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Reads the appointments in a calendar file (.ics), as booking confirmations and invitations bring
 * them, and whole calendars: a year of refuse collections, matches or lessons, or all of one's own from
 * another calendar. Title, place, start and end are exactly as written, so nothing has to be guessed.
 * What is over stays out. A series becomes a series in Merks, a short one its single dates, and so does
 * one that Merks cannot repeat. Tasks with a day count as well, and when it is to remind comes along. The
 * older files of phones (.vcs) are read too. Pure Kotlin, for tests on the JVM.
 */
object IcsReader {
    /** So many dates of a file are listed, the nearest first: a year of refuse collections has a hundred. */
    const val MAX = 300

    private val START = Regex("(?im)^[\\uFEFF \\t]*BEGIN:V(?:CALENDAR|EVENT|TODO)[ \\t]*$")

    /**
     * Whether [text], or the file that begins with it, is a calendar file: it is read here, not searched for
     * dates. Some begin with a line or two of something else, or leave out the outermost pair of lines.
     */
    fun isCalendar(text: String): Boolean = START.containsMatchIn(text)

    /** What stands on one line of the file. */
    private class Prop(val name: String, val params: Map<String, String>, val value: String)

    /** What stands between "BEGIN:" and "END:". */
    private class Part(val name: String) {
        val props = ArrayList<Prop>()
        val parts = ArrayList<Part>()

        fun get(name: String): Prop? = props.firstOrNull { it.name == name }
        fun text(name: String): String = get(name)?.value.orEmpty().trim()
    }

    /** Tells the difference to UTC at a time on the wall. */
    private fun interface Clock {
        fun offset(at: LocalDateTime): ZoneOffset
    }

    /** A time as written: [at] on the [clock] it goes by, null for that of the phone; [day]: a day without a time. */
    private class Time(val at: LocalDateTime, val clock: Clock?, val day: Boolean) {
        fun here(zone: ZoneId): LocalDateTime =
            if (day || clock == null) at else at.atOffset(clock.offset(at)).atZoneSameInstant(zone).toLocalDateTime()
    }

    private class Event(
        val uid: String,
        val title: String,
        val place: String,
        val details: String,
        /** The first start, on the clock its series is reckoned by. */
        val start: LocalDateTime,
        /** From that clock to the phone's. */
        private val toPhone: (LocalDateTime) -> LocalDateTime,
        val length: Duration?,
        val allDay: Boolean,
        val rules: List<Map<String, String>>,
        /** Single dates beside or instead of the rule, on the phone's clock. */
        val more: List<LocalDateTime>,
        /** Dates left out of its series. */
        val without: Set<LocalDate>,
        /** The date of its series this one stands in for: moved, renamed or called off. */
        val insteadOf: LocalDate?,
        /** Called off, or a task that is done. */
        val cancelled: Boolean,
        /** Counts up with every change that is sent round. */
        val version: Int,
        /** When it reminds, in the numbers of [Ahead]; null when the file does not say. */
        val remind: List<Int>?,
    ) {
        fun here(at: LocalDateTime): LocalDateTime = toPhone(at)

        /** Where it is and the first line of what is written with it: what goes into the note. */
        val words: String? get() = listOf(place, firstLine(details)).filter { it.isNotEmpty() }.distinct().joinToString("\n").take(200).ifEmpty { null }
    }

    fun read(text: String, now: LocalDateTime, zone: ZoneId): PhotoFind = read(text.lineSequence(), now, zone)

    /** The same line by line, for files of any size: what is over is dropped along the way. */
    fun read(lines: Sequence<String>, now: LocalDateTime, zone: ZoneId): PhotoFind {
        val file = parts(lines, now.toLocalDate())
        val zones = HashMap<Map<String, Part>, Zones>()
        val all = newest(file.items.mapNotNull { (p, own) -> event(p, zones.getOrPut(own) { Zones(own, zone) }, zone) })
        // One date of a series that was moved or called off comes as an event of its own: the series goes without it.
        val moved = all.filter { it.insteadOf != null && it.uid.isNotEmpty() }.groupBy { it.uid }
        val series = all.filter { it.insteadOf == null && it.uid.isNotEmpty() }.associateBy { it.uid }
        // Moved first and left out later on.
        fun dropped(e: Event) = series[e.uid]?.let { s -> e.insteadOf in s.without && e.version < s.version } ?: false
        val events = all.filterNot { it.cancelled || it.insteadOf != null && dropped(it) }
        val found = events.flatMap { e -> dates(e, e.without + if (e.insteadOf == null) moved[e.uid].orEmpty().map { it.insteadOf!! } else emptyList(), now, zone).map { e to it } }
            // Twice in the file, as when two calendars were put into one: once is enough, the one that says when to remind.
            .groupBy { (e, d) -> e.title to d.copy(remind = null) }.values.map { same -> same.find { it.second.remind != null } ?: same.first() }
            .sortedWith(compareBy({ it.second.day }, { it.second.time }))
        val coming = found.map { it.first }.distinct().ifEmpty { events }
        val titles = coming.map { it.title }.filter { it.isNotEmpty() }.distinct()
        val many = titles.size > 1
        // What is written with all of them goes for all; else each has its own.
        val words = coming.map { it.words }.distinct()
        val dates = found.take(MAX).map { (e, d) -> d.copy(title = e.title.ifEmpty { null }.takeIf { many }, detail = e.words.takeIf { words.size > 1 }) }
        // What the screen shows under "show the text": the events as written, readable.
        val shown = StringBuilder()
        for (e in coming) {
            if (shown.length > MAX_SHOWN) break
            if (shown.isNotEmpty()) shown.append("\n\n")
            shown.append(listOf(e.title, e.place, plain(e.details).take(300)).filter { it.isNotBlank() }.joinToString("\n"))
        }
        return PhotoFind(
            titles.firstOrNull().orEmpty(), words.singleOrNull(), dates, shown.toString().take(MAX_SHOWN),
            exact = true, left = found.size - dates.size, over = if (found.isEmpty()) all.size + file.over else 0,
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

    /** The first line of [text] with words in it; invitations to video calls begin with one drawn of dashes. */
    fun firstLine(text: String): String =
        plain(text).lineSequence().map { it.trim() }.firstOrNull { line -> line.any { it.isLetterOrDigit() } }.orEmpty()

    // ---- From the lines to the events ----

    /**
     * The lines of the file [input], put together again where they were folded. That is done before its bytes
     * become letters: many programs fold after so many bytes, and cut an "ü" in two by it.
     */
    fun lines(input: InputStream): Sequence<String> {
        val from = input.buffered()
        from.mark(8)
        val head = ByteArray(4).let { it.copyOf(from.read(it).coerceAtLeast(0)) }
        from.reset()
        Letters.utf16(head)?.let { return from.reader(it).buffered().lineSequence() }
        return sequence {
            val held = ByteArrayOutputStream()
            val some = ByteArray(64 * 1024)
            // A line is over only when the next one does not begin with a space.
            var over = false
            var cr = false
            // Long enough: the rest is left out, but no letter is cut in two.
            var full = false
            while (true) {
                val n = from.read(some)
                if (n < 0) break
                for (i in 0 until n) {
                    val b = some[i].toInt()
                    if (b == LF && cr) {
                        cr = false
                        continue
                    }
                    cr = b == CR
                    if (over) {
                        over = false
                        if (b == SPACE || b == TAB) continue
                        yield(Letters.line(held.toByteArray()))
                        held.reset()
                        full = false
                    }
                    if (b == LF || b == CR) {
                        over = true
                    } else if (!full) {
                        full = held.size() >= MAX_LINE && b and 0xC0 != 0x80
                        if (!full) held.write(b)
                    }
                }
            }
            if (held.size() > 0) yield(Letters.line(held.toByteArray()))
        }
    }

    private const val LF = 10
    private const val CR = 13
    private const val SPACE = 32
    private const val TAB = 9

    private class Parts {
        /** Each with the time zones described in the calendar it is in: a file can hold several of them. */
        val items = ArrayList<Pair<Part, Map<String, Part>>>()

        /** So many were left out along the way, as they are over. */
        var over = 0
    }

    /** The time zones a calendar describes, by their names. One is the same only as itself: it still grows while others look at it. */
    private class Described : HashMap<String, Part>() {
        override fun equals(other: Any?) = this === other
        override fun hashCode() = System.identityHashCode(this)
    }

    private val ITEMS = setOf("VEVENT", "VTODO")
    private val TIMES = setOf("DTSTART", "DTEND", "DUE", "RDATE", "EXDATE", "RECURRENCE-ID")

    /** The older files say it in words of their own. */
    private val WHOLE_DAY = setOf("X-MICROSOFT-CDO-ALLDAYEVENT", "X-ALLDAY", "X-FUNAMBOL-ALLDAY")
    private val OLDER_ALARMS = setOf("DALARM", "AALARM")
    private val KNOWN = TIMES + WHOLE_DAY + setOf(
        "BEGIN", "END", "UID", "SUMMARY", "LOCATION", "DESCRIPTION", "DURATION", "RRULE", "STATUS", "SEQUENCE", "COMPLETED",
        "TZID", "TZOFFSETFROM", "TZOFFSETTO", "X-LIC-LOCATION", "ACTION", "TRIGGER",
    ) + OLDER_ALARMS

    private fun parts(lines: Sequence<String>, today: LocalDate): Parts {
        val out = Parts()
        val open = ArrayDeque<Part>()
        var zones = Described()
        fun close() {
            val p = open.removeLast()
            when (p.name) {
                in ITEMS -> if (longOver(p, today)) out.over++ else out.items += p to zones
                "VTIMEZONE" -> name(p.text("TZID"))?.let { zones[it] = p }
                "STANDARD", "DAYLIGHT", "VALARM" -> open.lastOrNull()?.let { it.parts += p }
            }
        }
        for (line in unfolded(lines)) {
            val p = prop(line) ?: continue
            when (p.name) {
                "BEGIN" -> {
                    val name = p.value.trim().uppercase()
                    // One that was not closed ends where the next one begins.
                    if (name in ITEMS) while (open.any { it.name in ITEMS }) close()
                    if (name == "VCALENDAR") zones = Described()
                    open.addLast(Part(name))
                }
                "END" -> {
                    val name = p.value.trim().uppercase()
                    if (open.any { it.name == name }) {
                        while (open.last().name != name) close()
                        close()
                    }
                }
                else -> open.lastOrNull()?.let { it.props += p }
            }
        }
        // The file may be cut off: what was read until there counts.
        while (open.isNotEmpty()) close()
        return out
    }

    /**
     * Whether [p] is plainly over, whatever clock it goes by: of the thousands of events in an old calendar
     * only what may still come is kept.
     */
    private fun longOver(p: Part, today: LocalDate): Boolean {
        if (p.props.any { it.name == "RRULE" || it.name == "RDATE" || it.name == "RECURRENCE-ID" || it.name == "DURATION" }) return false
        val last = p.props.filter { it.name == "DTSTART" || it.name == "DTEND" || it.name == "DUE" }.map { digits(it.value)?.toLocalDate() ?: return false }.maxOrNull() ?: return false
        return last.isBefore(today.minusDays(2))
    }

    /** Longer than any line that is of use: pictures sent along run to millions of signs. */
    private const val MAX_LINE = 20_000

    /** One line per property: continuation lines start with a space or a tab; in the older files, the line before ends with "=". */
    private fun unfolded(lines: Sequence<String>): Sequence<String> = sequence {
        val held = StringBuilder()
        var any = false
        var quoted = false
        for (raw in lines) {
            val line = raw.trimEnd('\r')
            if (any && quoted && held.endsWith("=")) {
                held.setLength(held.length - 1)
                held.append(line)
                continue
            }
            if (any && (line.startsWith(' ') || line.startsWith('\t'))) {
                if (held.length < MAX_LINE) held.append(line, 1, line.length)
                continue
            }
            if (any) yield(held.toString())
            held.setLength(0)
            held.append(line)
            any = true
            quoted = isQuoted(line)
        }
        if (any) yield(held.toString())
    }

    private fun isQuoted(line: String) = line.indexOf(':').let { it > 0 && line.substring(0, it).contains("QUOTED-PRINTABLE", ignoreCase = true) }

    private fun prop(line: String): Prop? {
        val first = line.indexOfFirst { it == ':' || it == ';' }
        if (first <= 0) return null
        val name = line.substring(0, first).trim(' ', '\t', '\uFEFF').uppercase()
        if (name !in KNOWN) return null
        // The value starts after the first colon that is not inside quotes.
        var quoted = false
        var colon = -1
        for (i in first until line.length) {
            if (line[i] == '"') quoted = !quoted
            if (line[i] == ':' && !quoted) {
                colon = i
                break
            }
        }
        if (colon < 0) colon = line.indexOf(':', first)
        if (colon < 0) return null
        // "TZID=(UTC+01:00) Berlin" without quotes: then it is the last one.
        if (name in TIMES && digits(line.substring(colon + 1).substringBefore(',').substringBefore('/')) == null) {
            val last = line.lastIndexOf(':')
            if (digits(line.substring(last + 1).substringBefore(',').substringBefore('/')) != null) colon = last
        }
        val params = HashMap<String, String>()
        for (p in line.substring(first, colon).split(';')) {
            val i = p.indexOf('=')
            if (i > 0) params[p.substring(0, i).trim().uppercase()] = p.substring(i + 1).trim().trim('"') else if (p.isNotBlank()) params[p.trim().uppercase()] = ""
        }
        val value = line.substring(colon + 1)
        val coded = params["ENCODING"].equals("QUOTED-PRINTABLE", true) || "QUOTED-PRINTABLE" in params
        return Prop(name, params, unescape(if (coded) decoded(value, params["CHARSET"]) else value))
    }

    /** "M=C3=BCll": how the older files write what is not plain English. */
    private fun decoded(value: String, charset: String?): String {
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val code = if (value[i] == '=' && i + 2 < value.length) value.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) {
                bytes.write(code)
                i += 3
            } else {
                // One "=" by itself only said that the line goes on.
                if (value[i] != '=') bytes.write(value[i].toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        val named = charset?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
        return if (named == null || named == Charsets.UTF_8) Letters.line(bytes.toByteArray()) else String(bytes.toByteArray(), named)
    }

    private fun unescape(v: String): String {
        if ('\\' !in v) return v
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

    /** Of the versions of one event sent round one after the other, the last. Some files give all of their events the same number: those all stay. */
    private fun newest(events: List<Event>): List<Event> = events.groupBy { it.uid to it.insteadOf }.values.flatMap { same ->
        val last = same.maxOf { it.version }
        if (same[0].uid.isEmpty()) same else same.filter { it.version == last }
    }

    private fun event(p: Part, zones: Zones, zone: ZoneId): Event? {
        fun time(name: String) = p.get(name)?.let { time(it, it.value, zones) }
        // A task has the day it is due, and maybe one from which on it can be done.
        val start = (if (p.name == "VTODO") time("DUE") else null) ?: time("DTSTART") ?: return null
        val end = if (p.name == "VTODO") null else time("DTEND") ?: p.get("DURATION")?.let { d -> duration(d.value)?.let { Time(start.at.plus(it), start.clock, start.day) } }
        val here = start.here(zone)
        val length = end?.here(zone)?.let { Duration.between(here, it) }?.takeIf { it > Duration.ZERO }
        // Some calendars copy the rule into the single date that was moved: that one does not repeat.
        val rules = if (p.get("RECURRENCE-ID") != null) emptyList() else p.props.filter { it.name == "RRULE" }.mapNotNull { rule(it.value) }
        // Some write a whole day as the hours from midnight to midnight, or to a minute before it: here, or where it was written.
        fun midnights(from: LocalDateTime, to: LocalDateTime?) = from.toLocalTime() == LocalTime.MIDNIGHT &&
            (to == null || !to.isAfter(from) || to.toLocalTime() == LocalTime.MIDNIGHT || to.toLocalTime() >= LocalTime.of(23, 59))
        val said = p.props.any { it.name in WHOLE_DAY && it.value.trim().uppercase() in setOf("TRUE", "SET", "1") }
        val there = { t: Time -> t.at }
        val at = { t: Time -> t.here(zone) }
        // How the times of an event of whole days are looked at; null for one with times.
        val days = when {
            start.day -> there
            midnights(here, end?.here(zone)) -> at
            midnights(start.at, end?.at) || said && start.at.toLocalTime() == LocalTime.MIDNIGHT -> there
            said -> at
            else -> null
        }
        val look = days ?: at
        fun all(name: String) = p.props.filter { it.name == name }.flatMap { d -> d.value.split(',', ';').mapNotNull { time(d, it.substringBefore('/'), zones)?.let(look) } }
        val status = p.text("STATUS").uppercase()
        val details = p.text("DESCRIPTION").take(2_000)
        val (first, toPhone) = if (days != null) days(start).toLocalDate().atStartOfDay() to { t: LocalDateTime -> t } else reckoning(start, here, rules, zone)
        return Event(
            uid = p.text("UID"),
            title = p.text("SUMMARY").replace(Regex("\\s+"), " ").take(80).ifEmpty { firstLine(details).take(80) },
            place = p.text("LOCATION"),
            details = details,
            start = first,
            toPhone = toPhone,
            length = if (days == null) length else end?.let { wholeDays(days(start), days(it)) },
            allDay = days != null,
            rules = rules,
            more = all("RDATE").map { if (days == null) it else it.toLocalDate().atStartOfDay() },
            without = all("EXDATE").map { it.toLocalDate() }.toSet(),
            insteadOf = time("RECURRENCE-ID")?.let(look)?.toLocalDate(),
            cancelled = status == "CANCELLED" || p.name == "VTODO" && (status == "COMPLETED" || p.get("COMPLETED") != null),
            version = p.text("SEQUENCE").toIntOrNull() ?: 0,
            remind = reminders(p, look(start), end?.let(look), days != null, rules.isEmpty() && p.get("RDATE") == null, zones, zone),
        )
    }

    /**
     * When the alarms of [p] ring, which lasts from [start] to [end], in the numbers of [Ahead]: so many minutes
     * before it, of a whole day on which day and at what time. A moment said outright counts for a [single] date
     * only. Null without any, or with ones that are sent by mail.
     */
    private fun reminders(
        p: Part, start: LocalDateTime, end: LocalDateTime?, allDay: Boolean, single: Boolean, zones: Zones, zone: ZoneId,
    ): List<Int>? {
        fun outright(d: Prop, value: String) = time(d, value, zones)?.here(zone)?.let { ahead(it, start, allDay, outright = true) }
        val alarms = p.parts.filter { it.name == "VALARM" && it.text("ACTION").uppercase() !in setOf("EMAIL", "NONE") }.mapNotNull { a ->
            val t = a.get("TRIGGER") ?: return@mapNotNull null
            val length = duration(t.value) ?: return@mapNotNull if (single) outright(t, t.value) else null
            val from = if (t.params["RELATED"].equals("END", true)) end ?: start else start
            if (length.abs() > Duration.ofDays(400)) null else ahead(from.plus(length), start, allDay)
        }
        val older = p.props.filter { it.name in OLDER_ALARMS && single }.mapNotNull { outright(it, it.value.substringBefore(';')) }
        return Ahead.sorted(alarms + older).take(MAX_ALARMS).ifEmpty { null }
    }

    private const val MAX_ALARMS = 5

    /**
     * The alarm [at] for what begins at [start], as Merks counts it. For a whole day nobody is to be woken: what
     * would ring in the night, as a quarter of an hour before midnight does, comes the evening before at six, or in
     * the morning. What begins at an hour counts back from it, unless a moment was said [outright] that is hours
     * away: "the day before at nine", not "1515 minutes before".
     */
    private fun ahead(at: LocalDateTime, start: LocalDateTime, allDay: Boolean, outright: Boolean = false): Int? {
        // Some mean "none" by a day in 1976.
        if (at.isBefore(start.minusYears(1)) || at.isAfter(start.plusYears(1))) return null
        val days = ChronoUnit.DAYS.between(at.toLocalDate(), start.toLocalDate()).toInt()
        val minute = at.hour * 60 + at.minute
        if (!allDay) {
            val before = ((Duration.between(at, start).seconds + 59) / 60).toInt().coerceAtLeast(0)
            return if (outright && before > 4 * 60 && before % Ahead.DAY != 0) Ahead.on(days, minute, wholeDay = false) else before
        }
        return when {
            days < 0 -> null
            minute < 5 * 60 -> days * Ahead.DAY
            minute >= 22 * 60 -> Ahead.on(days, 18 * 60)
            else -> Ahead.on(days, minute)
        }
    }

    /** The whole days from the midnight [from] until [to]: until a minute before midnight counts as until midnight. */
    private fun wholeDays(from: LocalDateTime, to: LocalDateTime): Duration? {
        val last = if (to.toLocalTime() >= LocalTime.of(23, 59)) to.toLocalDate().plusDays(1) else to.toLocalDate()
        return Duration.ofDays(ChronoUnit.DAYS.between(from.toLocalDate(), last)).takeIf { it > Duration.ZERO }
    }

    /**
     * On which clock the dates of an event are reckoned, and how to get from it to the phone's. A series goes by
     * the clock of the place it was made for: the one at nine in New York is at three here, and for some weeks of
     * the year at two. A series given in UTC is the exception: it was written so by an app that did not mind the
     * summer time, and is meant at the same time of day all year.
     */
    private fun reckoning(start: Time, here: LocalDateTime, rules: List<Map<String, String>>, zone: ZoneId): Pair<LocalDateTime, (LocalDateTime) -> LocalDateTime> {
        val clock = start.clock ?: return start.at to { t -> t }
        if (rules.isEmpty()) return here to { t -> t }
        if (clock !== UTC) return start.at to { t -> Time(t, clock, false).here(zone) }
        // Its weekdays may be those there or those here.
        fun fits(day: LocalDate) = rules.all { r -> byDay(r).let { days -> days.isEmpty() || days.any { it.second == day.dayOfWeek } } }
        if (fits(here.toLocalDate()) || !fits(start.at.toLocalDate())) return here to { t -> t }
        val shift = Duration.between(start.at, here)
        return start.at to { t -> t.plus(shift) }
    }

    // ---- Times and time zones ----

    private val UTC = Clock { ZoneOffset.UTC }

    private val DIGITS = Regex("(\\d{4})-?(\\d{2})-?(\\d{2})(?:[T ](\\d{2}):?(\\d{2})(?::?(\\d{2})(?:[.,]\\d+)?)?)?\\s*(Z|[+-]\\d{2}:?\\d{2})?", RegexOption.IGNORE_CASE)

    /** The numbers of a time as written: "20261224T103000Z", or as some have it "2026-12-24T10:30". */
    private fun digits(v: String): LocalDateTime? = DIGITS.matchEntire(v.trim())?.let(::digits)

    private fun digits(m: MatchResult): LocalDateTime? {
        fun n(i: Int) = m.groupValues[i].ifEmpty { "0" }.toInt()
        return try {
            // Midnight at the end of the day, which some write as 24 o'clock.
            if (n(4) == 24 && n(5) == 0) LocalDate.of(n(1), n(2), n(3)).plusDays(1).atStartOfDay()
            // A leap second is none here.
            else LocalDateTime.of(n(1), n(2), n(3), n(4), n(5), n(6).coerceAtMost(59))
        } catch (e: java.time.DateTimeException) {
            null
        }
    }

    private fun time(p: Prop, value: String, zones: Zones): Time? {
        val m = DIGITS.matchEntire(value.trim()) ?: return null
        val at = digits(m) ?: return null
        val end = m.groupValues[7].uppercase()
        return when {
            m.groupValues[4].isEmpty() || p.params["VALUE"].equals("DATE", true) -> Time(at.toLocalDate().atStartOfDay(), null, true)
            end == "Z" -> Time(at, UTC, false)
            end.isNotEmpty() -> Time(at, ZoneOffset.of(end).let { offset -> Clock { offset } }, false)
            else -> Time(at, name(p.params["TZID"].orEmpty())?.let { zones.clock(it) }, false)
        }
    }

    /** A time zone's name as it is looked up: without the odd signs that some write in it and at its ends. */
    private fun name(id: String): String? = id.replace("\\", "").trim(' ', '\t', '"', ':', ';').ifEmpty { null }

    /** The clocks a file names, looked up once each; [own]: those it describes itself. */
    private class Zones(private val own: Map<String, Part>, private val zone: ZoneId) {
        private val found = HashMap<String, Clock?>()

        /**
         * The clock meant with [id]: a place the phone knows ("Europe/Berlin", also with something in front of it),
         * else as the file describes it, else by the names Windows gives them. Null when nobody knows, or it is the
         * phone's: then the time is taken as it stands.
         */
        fun clock(id: String): Clock? = found.getOrPut(id) {
            place(id) ?: own[id]?.let { z -> place(z.text("X-LIC-LOCATION")) ?: OwnZone.of(z) } ?: windows(id) ?: known(id) ?: written(id)
        }

        private fun place(id: String): Clock? {
            val parts = id.split('/').filter { it.isNotEmpty() }
            // "/citadel.org/20210210_1/Europe/Berlin", "America/Argentina/Buenos_Aires"
            for (n in 3 downTo 2) if (parts.size >= n) known(parts.takeLast(n).joinToString("/"))?.let { return it }
            return null
        }

        private fun known(id: String): Clock? = try {
            ZoneId.of(id).rules.let { rules -> Clock { rules.getOffset(it) } }
        } catch (e: java.time.DateTimeException) {
            null
        }

        private fun windows(id: String): Clock? = WINDOWS.entries.firstOrNull { id.contains(it.key, ignoreCase = true) }?.let { known(it.value) }

        /** "(UTC+01:00) Amsterdam, Berlin, Bern" says the winter time there; where that is as here, so is the summer time. */
        private fun written(id: String): Clock? {
            val m = Regex("\\((?:UTC|GMT)([+-]\\d{2}:\\d{2})?\\).*|.*/UTC", RegexOption.IGNORE_CASE).matchEntire(id) ?: return null
            val offset = m.groupValues[1].let { if (it.isEmpty()) ZoneOffset.UTC else runCatching { ZoneOffset.of(it) }.getOrNull() ?: return null }
            return if (offset == zone.rules.getStandardOffset(java.time.Instant.now()) && m.groupValues[1].isNotEmpty()) null else Clock { offset }
        }
    }

    /** Outlook's names for the time zones, for files that do not say themselves what they mean by them. Longer ones first where one is part of another. */
    private val WINDOWS = linkedMapOf(
        "W. Europe Standard Time" to "Europe/Berlin",
        "Central European Standard Time" to "Europe/Warsaw",
        "Central Europe Standard Time" to "Europe/Budapest",
        "Romance Standard Time" to "Europe/Paris",
        "GMT Standard Time" to "Europe/London",
        "Greenwich Standard Time" to "Africa/Abidjan",
        "E. Europe Standard Time" to "Europe/Chisinau",
        "FLE Standard Time" to "Europe/Helsinki",
        "GTB Standard Time" to "Europe/Athens",
        "Turkey Standard Time" to "Europe/Istanbul",
        "Russian Standard Time" to "Europe/Moscow",
        "Israel Standard Time" to "Asia/Jerusalem",
        "South Africa Standard Time" to "Africa/Johannesburg",
        "Egypt Standard Time" to "Africa/Cairo",
        "Arabian Standard Time" to "Asia/Dubai",
        "Arab Standard Time" to "Asia/Riyadh",
        "India Standard Time" to "Asia/Kolkata",
        "SE Asia Standard Time" to "Asia/Bangkok",
        "China Standard Time" to "Asia/Shanghai",
        "Singapore Standard Time" to "Asia/Singapore",
        "Taipei Standard Time" to "Asia/Taipei",
        "Tokyo Standard Time" to "Asia/Tokyo",
        "Korea Standard Time" to "Asia/Seoul",
        "W. Australia Standard Time" to "Australia/Perth",
        "AUS Central Standard Time" to "Australia/Darwin",
        "Cen. Australia Standard Time" to "Australia/Adelaide",
        "AUS Eastern Standard Time" to "Australia/Sydney",
        "E. Australia Standard Time" to "Australia/Brisbane",
        "New Zealand Standard Time" to "Pacific/Auckland",
        "Hawaiian Standard Time" to "Pacific/Honolulu",
        "Alaskan Standard Time" to "America/Anchorage",
        "Pacific SA Standard Time" to "America/Santiago",
        "SA Pacific Standard Time" to "America/Bogota",
        "Pacific Standard Time" to "America/Los_Angeles",
        "US Mountain Standard Time" to "America/Phoenix",
        "Mountain Standard Time" to "America/Denver",
        "Canada Central Standard Time" to "America/Regina",
        "Central Standard Time (Mexico)" to "America/Mexico_City",
        "Central Standard Time" to "America/Chicago",
        "Eastern Standard Time" to "America/New_York",
        "Atlantic Standard Time" to "America/Halifax",
        "Newfoundland Standard Time" to "America/St_Johns",
        // The same as people read them: "(UTC+01:00) Amsterdam, Berlin, Bern, Rome, Stockholm, Vienna".
        "Amsterdam, Berlin" to "Europe/Berlin",
        "Edinburgh, Lisbon, London" to "Europe/London",
        "Lissabon, London" to "Europe/London",
        "Eastern Time (US" to "America/New_York",
        "Central Time (US" to "America/Chicago",
        "Mountain Time (US" to "America/Denver",
        "Pacific Time (US" to "America/Los_Angeles",
        "Argentina Standard Time" to "America/Argentina/Buenos_Aires",
        "E. South America Standard Time" to "America/Sao_Paulo",
    )

    /** A time zone as the file describes it, under whatever name: since when which offset holds, summer and winter. */
    private class OwnZone(private val changes: List<Change>) : Clock {
        class Change(val from: LocalDateTime, val rule: Map<String, String>?, val dates: List<LocalDateTime>, val before: ZoneOffset, val then: ZoneOffset) {
            private val until = rule?.get("UNTIL")?.let { digits(it) }

            /** When it last came about until [at]. */
            fun last(at: LocalDateTime): LocalDateTime? {
                val single = (dates + from).filter { !it.isAfter(at) }.maxOrNull()
                if (rule == null || single == null) return single
                val year = minOf(at.year, until?.year ?: at.year)
                val every = (year downTo year - every(rule)).firstNotNullOfOrNull { y ->
                    if ((y - from.year) % every(rule) != 0) null else inYear(rule, from.toLocalDate(), y).map { it.atTime(from.toLocalTime()) }
                        .filter { !it.isAfter(at) && !it.isBefore(from) && (until == null || !it.toLocalDate().isAfter(until.toLocalDate())) }.maxOrNull()
                }
                return maxOf(single, every ?: single)
            }
        }

        override fun offset(at: LocalDateTime): ZoneOffset =
            changes.mapNotNull { c -> c.last(at)?.let { it to c.then } }.maxByOrNull { it.first }?.second ?: changes.minBy { it.from }.before

        companion object {
            fun of(p: Part): OwnZone? = p.parts.mapNotNull { c ->
                val then = offsetOf(c.text("TZOFFSETTO")) ?: return@mapNotNull null
                val from = digits(c.text("DTSTART")) ?: return@mapNotNull null
                val dates = c.props.filter { it.name == "RDATE" }.flatMap { r -> r.value.split(',').mapNotNull { digits(it) } }
                Change(from, c.get("RRULE")?.let { rule(it.value) }?.takeIf { it["FREQ"] == "YEARLY" }, dates, offsetOf(c.text("TZOFFSETFROM")) ?: then, then)
            }.ifEmpty { null }?.let { OwnZone(it) }

            /** "+0100", "-0330", "+005328". */
            private fun offsetOf(v: String): ZoneOffset? = Regex("([+-]?)(\\d{2}):?(\\d{2}):?(\\d{2})?").matchEntire(v.trim())?.let { m ->
                val (sign, h, min, s) = m.destructured
                val total = h.toInt() * 3600 + min.toInt() * 60 + (s.toIntOrNull() ?: 0)
                runCatching { ZoneOffset.ofTotalSeconds(if (sign == "-") -total else total) }.getOrNull()
            }
        }
    }

    private val LENGTH = Regex("([+-]?)P" + listOf("W", "D").joinToString("") { "(?:([+-]?\\d{1,9})$it)?" } + "(?:T" + listOf("H", "M", "S").joinToString("") { "(?:([+-]?\\d{1,9})$it)?" } + ")?")

    /** "PT1H30M", "P1D", "-P1W", and as some write it, "-P1W6DT15H" or "PT-15M"; null for what is not understood. */
    private fun duration(v: String): Duration? {
        val m = LENGTH.matchEntire(v.trim().uppercase())?.groupValues ?: return null
        if (m.drop(2).all { it.isEmpty() }) return null
        val (weeks, days, hours, minutes, seconds) = m.drop(2).map { it.toLongOrNull() ?: 0L }
        val length = Duration.ofSeconds((((weeks * 7 + days) * 24 + hours) * 60 + minutes) * 60 + seconds)
        return if (m[1] == "-") length.negated() else length
    }

    // ---- Rules of series ----

    private fun rule(v: String): Map<String, String>? {
        if ('=' !in v) return olderRule(v)
        return v.split(';').mapNotNull { part ->
            part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().uppercase() to it[1].trim().uppercase() }
        }.toMap().ifEmpty { null }
    }

    /** "W1 MO WE #0", "D2 #10", "MP1 1+ TU #0", "MD1 15 #0", "YM1 12 20301224T000000": the rules of the older files, in the words of today's. */
    private fun olderRule(v: String): Map<String, String>? {
        val words = v.trim().uppercase().split(Regex("\\s+"))
        val (unit, every) = Regex("(D|W|MP|MD|YM|YD)(\\d{1,3})").matchEntire(words[0])?.destructured ?: return null
        val out = hashMapOf("INTERVAL" to every)
        val rest = words.drop(1).toMutableList()
        // How often, 0 for good, or until when; without either it is twice.
        val times = rest.firstOrNull { it.startsWith("#") }?.drop(1)?.toIntOrNull()
        val until = rest.firstOrNull { it.length >= 8 && digits(it) != null }
        if (until != null) out["UNTIL"] = until else if (times != 0) out["COUNT"] = (times ?: 2).toString()
        rest.removeAll { it.startsWith("#") || it == until }
        out["FREQ"] = when (unit) {
            "D" -> "DAILY".also { if (rest.isNotEmpty()) return null }
            "W" -> "WEEKLY".also { if (rest.isNotEmpty()) out["BYDAY"] = rest.joinToString(",") }
            "MP" -> "MONTHLY".also {
                var at = ""
                val days = ArrayList<String>()
                for (w in rest) if (w.length == 2 && w[0].isDigit()) at = (if (w[1] == '-') "-" else "") + w[0] else days += at + w
                if (days.isNotEmpty()) out["BYDAY"] = days.joinToString(",")
            }
            "MD" -> "MONTHLY".also { if (rest.isNotEmpty()) out["BYMONTHDAY"] = rest.joinToString(",") { if (it == "LD") "-1" else it.trimEnd('+') } }
            "YM" -> "YEARLY".also { if (rest.isNotEmpty()) out["BYMONTH"] = rest.joinToString(",") }
            else -> "YEARLY".also { if (rest.isNotEmpty()) return null }
        }
        return out
    }

    private fun every(rule: Map<String, String>): Int = rule["INTERVAL"]?.toIntOrNull()?.coerceIn(1, 1000) ?: 1

    /** "MO", "2TU", "-1FR": a weekday, and which one of the month, when it is said. */
    private fun byDay(rule: Map<String, String>): List<Pair<Int?, DayOfWeek>> = rule["BYDAY"]?.split(',')?.mapNotNull { v ->
        val m = Regex("([+-]?\\d{1,2})?([A-Z]{2})").matchEntire(v.trim()) ?: return@mapNotNull null
        weekday(m.groupValues[2])?.let { m.groupValues[1].toIntOrNull() to it }
    }.orEmpty()

    private fun numbers(rule: Map<String, String>, name: String): List<Int> = rule[name]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()

    private fun months(rule: Map<String, String>): List<Int> = numbers(rule, "BYMONTH").filter { it in 1..12 }.sorted()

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

    /** The days [rule] names in the month [m], for a series that began on [first]. */
    private fun inMonth(rule: Map<String, String>, first: LocalDate, m: YearMonth): List<LocalDate> {
        val byDay = byDay(rule)
        val days = byDay.map { it.second }
        val monthDays = numbers(rule, "BYMONTHDAY")
        val places = numbers(rule, "BYSETPOS")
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

    /** The same for the [year]. */
    private fun inYear(rule: Map<String, String>, first: LocalDate, year: Int): List<LocalDate> =
        // "On the 1st" of a year without a month is one of every month.
        months(rule).ifEmpty { if (rule["BYMONTHDAY"] == null) listOf(first.monthValue) else (1..12).toList() }.flatMap { inMonth(rule, first, YearMonth.of(year, it)) }

    /** The moment "UNTIL" names, in the phone's time; a day until its end. In UTC as a rule, whatever the start is in. */
    private fun untilOf(v: String, e: Event, zone: ZoneId): LocalDateTime? {
        val m = DIGITS.matchEntire(v.trim()) ?: return null
        val at = digits(m) ?: return null
        val here = if (m.groupValues[7].isEmpty()) null else Time(at, UTC, false).here(zone)
        return when {
            // The last of the whole days may be named by its midnight here, written in UTC.
            e.allDay -> (here?.takeIf { it.toLocalTime() == LocalTime.MIDNIGHT } ?: at).toLocalDate().atTime(LocalTime.MAX)
            m.groupValues[4].isEmpty() -> at.toLocalDate().atTime(LocalTime.MAX)
            else -> here ?: e.here(at)
        }
    }

    /**
     * The starts of the series [e] by its [rule], in order, as far as twenty years ahead of [now] and
     * without a look at "COUNT" and "UNTIL"; null when the rule says something unknown here.
     */
    private fun starts(e: Event, rule: Map<String, String>, now: LocalDateTime): Sequence<LocalDateTime>? {
        val first = e.start.toLocalDate()
        // Some say once more at what hour, minute and second it begins.
        fun same(name: String, own: Int) = rule[name].let { it == null || e.allDay || it.toIntOrNull() == own }
        if (!same("BYHOUR", e.start.hour) || !same("BYMINUTE", e.start.minute) || !same("BYSECOND", e.start.second)) return null
        if (rule.keys.any { it !in RULE_WORDS && !it.startsWith("X-") }) return null
        val every = every(rule).toLong()
        val byDay = byDay(rule)
        val days = byDay.map { it.second }.distinct().sorted()
        val months = months(rule)
        val monthDays = numbers(rule, "BYMONTHDAY")
        val end = now.toLocalDate().plusYears(20)
        fun fits(d: LocalDate) = (days.isEmpty() || d.dayOfWeek in days) && (months.isEmpty() || d.monthValue in months) &&
            (monthDays.isEmpty() || d.dayOfMonth in monthDays || d.dayOfMonth - d.lengthOfMonth() - 1 in monthDays)
        // Weeks begin on Monday unless said otherwise; it matters for every other week.
        val monday = weekday(rule["WKST"].orEmpty()) ?: DayOfWeek.MONDAY
        val periods: Sequence<List<LocalDate>> = when (rule["FREQ"]) {
            "DAILY" -> generateSequence(first) { it.plusDays(every) }.takeWhile { it.isBefore(end) }.map { d -> listOf(d).filter { fits(it) } }
            "WEEKLY" -> generateSequence(first.with(TemporalAdjusters.previousOrSame(monday))) { it.plusWeeks(every) }.takeWhile { it.isBefore(end) }
                .map { week -> (0L..6L).map { week.plusDays(it) }.filter { if (days.isEmpty()) it.dayOfWeek == first.dayOfWeek && fits(it) else fits(it) } }
            "MONTHLY" -> generateSequence(YearMonth.from(first)) { it.plusMonths(every) }.takeWhile { it.atDay(1).isBefore(end) }
                .map { if (months.isEmpty() || it.monthValue in months) inMonth(rule, first, it) else emptyList() }
            // "The second Sunday" of a year is no date anybody means; of a month it is.
            "YEARLY" -> if (byDay.isNotEmpty() && months.isEmpty()) return null else {
                generateSequence(first.year) { it + every.toInt() }.takeWhile { it < end.year }.map { y -> inYear(rule, first, y) }
            }
            else -> return null
        }
        return periods.flatMap { it.asSequence() }.filter { !it.isBefore(first) }.map { it.atTime(e.start.toLocalTime()) }
    }

    private val RULE_WORDS = setOf(
        "FREQ", "INTERVAL", "UNTIL", "COUNT", "WKST", "BYDAY", "BYMONTH", "BYMONTHDAY", "BYSETPOS", "BYHOUR", "BYMINUTE", "BYSECOND",
    )

    // ---- From an event to the dates on the screen ----

    /** One way Merks repeats; [day] when a weekly series on several days is split. */
    private class Way(val repeat: Repeat, val day: DayOfWeek? = null) {
        fun fits(d: LocalDate) = day == null || d.dayOfWeek == day
    }

    /** What is to come of [e], with the days [out] left out of its series. */
    private fun dates(e: Event, out: Set<LocalDate>, now: LocalDateTime, zone: ZoneId): List<PhotoDate> {
        // The start is always one of them, also when the rule names other days: Easter this year, and then what it comes to.
        val ruled = e.rules.any { rule -> starts(e, rule, now).let { it == null || it.firstOrNull() == e.start } }
        val single = (listOfNotNull(e.here(e.start).takeUnless { ruled }) + e.more).filterNot { it.toLocalDate() in out || over(e, it, now) }
        return (e.rules.flatMap { series(e, it, out, now, zone) } + single.map { date(e, it) }).distinct()
    }

    private fun series(e: Event, rule: Map<String, String>, out: Set<LocalDate>, now: LocalDateTime, zone: ZoneId): List<PhotoDate> {
        val starts = starts(e, rule, now) ?: return listOf(e.here(e.start)).filterNot { it.toLocalDate() in out || over(e, it, now) }.map { date(e, it) }
        val count = rule["COUNT"]?.toIntOrNull()?.takeIf { it > 0 }?.let { if (starts.firstOrNull() == e.start) it else it - 1 }
        val until = rule["UNTIL"]?.let { untilOf(it, e, zone) }
        val finite = count != null || until != null
        // Dates that are over or left out count towards COUNT.
        val all = (if (count != null) starts.take(count) else starts).map { e.here(it) }.takeWhile { until == null || !it.isAfter(until) }
        val left = all.filterNot { it.toLocalDate() in out || over(e, it, now) }
        if (!finite || left.take(PhotoReader.MAX_DATES + 1).count() > PhotoReader.MAX_DATES) ways(e, rule)?.let { ways ->
            // As a series in Merks, from the next date on.
            val made = ways.map { way -> asSeries(e, way, left.filter { way.fits(it.toLocalDate()) }, out, finite, zone) }
            if (made.all { it != null }) return made.flatMap { it!! }
        }
        // A few dates each on their own; so are those of a series Merks cannot repeat, for the coming year.
        val some = if (finite) left else left.takeWhile { it.isBefore(now.plusYears(1)) }
        return some.take(MAX + 1).toList().ifEmpty { listOfNotNull(left.firstOrNull()) }.map { date(e, it) }
    }

    /**
     * The dates [own] as a series in Merks, or null when Merks would show them on other days or at other times,
     * as one that goes by the clock of another country; empty when none is to come.
     */
    private fun asSeries(e: Event, way: Way, own: Sequence<LocalDateTime>, out: Set<LocalDate>, finite: Boolean, zone: ZoneId): List<PhotoDate>? {
        val next = own.firstOrNull() ?: return emptyList()
        val first = next.toLocalDate()
        val last = if (finite) own.last().toLocalDate() else null
        if (last == first) return listOf(date(e, next))
        // As far ahead as it takes to see the summer and the winter time, and a yearly one come back.
        val far = minOf(first.plusDays(LOOK_DAYS), last ?: LocalDate.MAX)
        val near = own.takeWhile { !it.toLocalDate().isAfter(far) }.toList()
        // Half past two at night is not there, or twice, when the clocks change: that is no other time.
        val time = next.toLocalTime()
        if (near.any { it.toLocalTime() != time && zone.rules.getValidOffsets(it.toLocalDate().atTime(time)).size == 1 }) return null
        val days = near.map { it.toLocalDate() }.toSet()
        val made = way.repeat.days(first).takeWhile { !it.isAfter(far) }.toSet()
        // The 31st is the last day of a shorter month in Merks, which is as good.
        val end = way.repeat.unit == RepeatUnit.MONTH && first.dayOfMonth > 28 || way.repeat.unit == RepeatUnit.YEAR && first.monthValue == 2 && first.dayOfMonth == 29
        val extra = if (end) emptySet() else made - days - out
        if (!made.containsAll(days) || extra.size > maxOf(2, made.size / 10)) return null
        val gaps = (extra + out.filter { it.isAfter(first) && (last == null || it.isBefore(last)) && way.fits(it) }).sorted()
        return listOf(date(e, next).copy(repeat = way.repeat.copy(until = last), without = gaps))
    }

    private const val LOOK_DAYS = 400L

    /** The ways Merks can repeat what [rule] says, or null when it cannot. */
    private fun ways(e: Event, rule: Map<String, String>): List<Way>? {
        // The day it falls on here: a call at eight in the evening in New York is tomorrow at two.
        val first = e.here(e.start).toLocalDate()
        val same = first == e.start.toLocalDate()
        val every = every(rule)
        val byDay = byDay(rule)
        val days = byDay.map { it.second }.distinct().sorted()
        val monthDay = rule["BYMONTHDAY"]
        if (!same && (days.isNotEmpty() || monthDay != null)) return null
        // What the start says already ("on the 3rd of December") limits nothing.
        val sameDay = monthDay == null || monthDay.toIntOrNull() == first.dayOfMonth || (monthDay == "-1" && first.dayOfMonth == 31)
        val sameMonth = rule["BYMONTH"] == null || (rule["FREQ"] == "YEARLY" && rule["BYMONTH"]?.toIntOrNull() == first.monthValue)
        if (!sameDay || !sameMonth) return null
        return when (rule["FREQ"]) {
            "DAILY" -> when {
                days.isEmpty() -> listOf(Way(Repeat(RepeatUnit.DAY, every)))
                every == 1 && days == WORKDAYS -> listOf(Way(Repeat(RepeatUnit.WORKDAY, 1)))
                every == 1 -> days.map { Way(Repeat(RepeatUnit.WEEK, 1), it) }
                else -> null
            }
            "WEEKLY" -> when {
                days.size <= 1 -> listOf(Way(Repeat(RepeatUnit.WEEK, every)))
                every == 1 && days == WORKDAYS -> listOf(Way(Repeat(RepeatUnit.WORKDAY, 1)))
                else -> days.map { Way(Repeat(RepeatUnit.WEEK, every), it) }
            }
            "MONTHLY" -> if (byDay.isEmpty()) listOf(Way(Repeat(RepeatUnit.MONTH, every))) else {
                val (n, day) = byDay.singleOrNull() ?: return null
                val at = n ?: rule["BYSETPOS"]?.toIntOrNull()
                when {
                    day != first.dayOfWeek -> null
                    at == -1 && first.plusDays(7).month != first.month -> listOf(Way(Repeat(RepeatUnit.LAST_WEEKDAY, every)))
                    at in 1..4 && at == Repeat.nth(first) -> listOf(Way(Repeat(RepeatUnit.NTH_WEEKDAY, every)))
                    else -> null
                }
            }
            "YEARLY" -> if (byDay.isEmpty()) listOf(Way(Repeat(RepeatUnit.YEAR, every))) else null
            else -> null
        }
    }

    private val WORKDAYS = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    private fun over(e: Event, start: LocalDateTime, now: LocalDateTime): Boolean {
        val length = e.length ?: Duration.ZERO
        return if (e.allDay) {
            // All-day ends are the day after; a stay is over when its last day is.
            start.toLocalDate().plusDays((length.toDays() - 1).coerceAtLeast(0)).isBefore(now.toLocalDate())
        } else {
            start.plus(length).isBefore(now) || (length.isZero && start.isBefore(now))
        }
    }

    private fun date(e: Event, start: LocalDateTime): PhotoDate = whenItIs(e, start).copy(remind = e.remind)

    private fun whenItIs(e: Event, start: LocalDateTime): PhotoDate {
        val source = listOf(e.title, e.place).filter { it.isNotEmpty() }.joinToString(", ").take(100)
        if (e.allDay) {
            val days = e.length?.toDays() ?: 1
            return PhotoDate(start.toLocalDate(), lastDay = start.toLocalDate().plusDays(days - 1).takeIf { days > 1 }, source = source)
        }
        val length = e.length ?: return PhotoDate(start.toLocalDate(), start.toLocalTime(), source = source)
        val end = start.plus(length)
        // Until the night after is still one evening; longer than a day, it ends on another one.
        val last = end.toLocalDate().takeIf { length >= Duration.ofDays(1) }
        return PhotoDate(start.toLocalDate(), start.toLocalTime(), end.toLocalTime(), last, source = source)
    }
}
