package de.silvertax.merks.parse

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Several appointments said in one go: "Morgen um 10 Zahnarzt und übermorgen um 15 Uhr Friseur",
 * "Ronny 14. Februar, Mia 3. März", "Tabletten um 8 und um 18 Uhr", "montags und mittwochs um 9 Sport".
 * Each becomes an entry of its own. A text is only taken apart where both sides have a day or a time of
 * their own; everything else that is joined ("Zahnarzt, Bonusheft mitnehmen") stays together. What only one
 * side says (what it is about, the day, "jeden Tag") counts for the other as well. Built on the rules for one
 * entry ([RuleParser], [RuleParserEn]); pure Kotlin, for tests on the JVM.
 */
object Several {
    /** More in one go is no list of appointments any more. */
    const val MOST = 12

    /** Longer than anyone says in one go: a text to keep, which is not looked through piece by piece. */
    private const val LONG = 600

    private class Words(
        /** Where one entry can end and the next begin. */
        val joint: Regex,
        /** What belongs together although it has such a joint in it: "zwischen 10 und 12 Uhr". */
        val whole: List<Regex>,
        /** "Und", "dann": a new thing is meant; after a comma it may as well be more about the same. */
        val and: Regex,
        /** Days before one month's name: "5., 12. und 19. Januar". */
        val days: Regex,
        val dayBefore: String,
        /** Times before one "Uhr": "um 8, 12 und 18 Uhr". */
        val times: Regex?,
        /** The day of a date that follows its weekday: "Montag, den 5. Januar". */
        val dateAgain: Regex,
        /** Said in front of a piece, so it is read as something to be reminded of like the others. */
        val remind: String,
        /** Parts of the day joined, a habit: "morgens und abends Tabletten", each with the hour it stands for. */
        val habit: Regex,
        val hours: Map<String, String>,
        /** One part of the day in front of a piece: "… und nachmittags zum Friseur". */
        val partFirst: Regex,
        val daily: String,
        val with: String,
        /** A piece that begins with its day or time. */
        val dateFirst: Regex,
        /** The day after the one named before: "und am nächsten Tag um 3 Friseur", and how a date is written. */
        val dayAfter: Regex,
        val date: java.time.format.DateTimeFormatter,
    )

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private const val L = "(?<![\\p{L}\\d])"
    private const val R = "(?![\\p{L}\\d])"

    private const val DE_MONTHS = "januar|februar|märz|april|mai|juni|juli|august|september|oktober|november|dezember"
    private const val EN_MONTHS =
        "january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sept?|oct|nov|dec"

    private const val DE_DAYS = "montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag"

    private val DE = Words(
        joint = re("\\s*[,;\\n]\\s*(?:(?:und|sowie|dann|danach|außerdem|anschließend)\\s+)*|(?<=\\p{L}{3})\\.\\s+|\\s+(?:und|sowie|dann|danach|außerdem|anschließend)\\s+(?:(?:dann|danach|außerdem)\\s+)?"),
        whole = listOf(
            re("${L}zwischen\\s+\\S+(?:\\s+uhr(?:\\s+\\d{1,2})?)?\\s+und\\s+\\S+"),
            re("$L(?:einem\\s+tag|einer\\s+stunde|eine\\s+stunde|einen\\s+tag|\\d+\\s+stunden)\\s+und\\s+"),
        ),
        and = re("$L(?:und|sowie|dann|danach|außerdem|anschließend)$R|;|\\n|\\."),
        days = re("$L((?:am|den|der|vom)\\s+)?((?:\\d{1,2}\\.\\s*(?:,|und|,\\s*und)\\s*(?:am\\s+|den\\s+)?)+)(\\d{1,2})\\.\\s+($DE_MONTHS)$R"),
        dayBefore = "am ",
        times = re("(?<!von )(?<!zwischen )$L(?:um\\s+)?((?:\\d{1,2}(?::\\d{2})?(?:\\s*uhr)?\\s*(?:,|und|,\\s*und)\\s*(?:um\\s+)?)+)(\\d{1,2}(?::\\d{2})?)\\s*uhr$R"),
        dateAgain = re("^\\s*(?:d(?:en|em|er)\\s+)?\\d{1,2}\\."),
        remind = "Erinnere mich ",
        habit = re("$L(?:(?:jeden\\s+tag|täglich)\\s+)?(?:morgens|früh|vormittags|mittags|nachmittags|abends|nachts)(?:\\s*(?:,|und|,\\s*und)\\s*(?:morgens|früh|vormittags|mittags|nachmittags|abends|nachts))+$R"),
        hours = mapOf(
            "morgens" to "um 8 Uhr", "früh" to "um 8 Uhr", "vormittags" to "um 10 Uhr", "mittags" to "um 12 Uhr",
            "nachmittags" to "um 15 Uhr", "abends" to "um 19 Uhr", "nachts" to "um 22 Uhr",
        ),
        partFirst = re("^\\s*(?:am\\s+)?(morgens|früh|vormittags?|mittags?|nachmittags?|abends?|nachts)$R(?=\\s+\\p{L})"),
        daily = "jeden Tag ",
        with = " und ",
        dateFirst = re("^\\s*(?:um|gegen|ab|am|den|in|von|vom|\\d|heute|morgen|übermorgen|nächste[nrs]?|halb|viertel|dreiviertel|$DE_DAYS)"),
        dayAfter = re("$L(?:am\\s+(?:nächsten|folgenden)\\s+tag|am\\s+tage?\\s+(?:darauf|danach)|tags\\s+darauf|(?:einen|1)\\s+tag\\s+(?:später|darauf|danach))$R"),
        date = java.time.format.DateTimeFormatter.ofPattern("'am' d.M.yyyy"),
    )
    private val EN = Words(
        joint = re("\\s*[,;\\n]\\s*(?:(?:and|then|also|after\\s+that)\\s+)*|(?<=\\p{L}{3})\\.\\s+|\\s+(?:and|then|also|after\\s+that)\\s+(?:(?:then|also)\\s+)?"),
        whole = listOf(re("${L}between\\s+\\S+(?:\\s*[ap]\\.?m\\.?)?\\s+and\\s+\\S+"), re("$L(?:an?\\s+(?:hour|day)|\\d+\\s+hours?)\\s+and\\s+")),
        and = re("$L(?:and|then|also|after\\s+that)$R|;|\\n|\\."),
        days = re("$L((?:on)\\s+)?($EN_MONTHS)\\.?\\s+((?:(?:the\\s+)?\\d{1,2}(?:st|nd|rd|th)?\\s*(?:,|and|,\\s*and)\\s*)+)((?:the\\s+)?\\d{1,2}(?:st|nd|rd|th)?)$R(?!\\s*(?::|am|pm|o'?clock|\\d))"),
        dayBefore = "on ",
        times = null,
        dateAgain = re("^\\s*(?:the\\s+)?(?:\\d{1,2}(?:st|nd|rd|th)?$R|(?:$EN_MONTHS)\\.?\\s+\\d)"),
        remind = "Remind me ",
        habit = re("$L(?:(?:every\\s+day|daily)\\s+)?(?:every\\s+|in\\s+the\\s+)?(?:mornings?|noon|afternoons?|evenings?|nights?)(?:\\s*(?:,|and|,\\s*and)\\s*(?:every\\s+|in\\s+the\\s+|at\\s+)?(?:mornings?|noon|afternoons?|evenings?|nights?))+$R"),
        hours = mapOf("morning" to "at 8 am", "noon" to "at 12 pm", "afternoon" to "at 3 pm", "evening" to "at 7 pm", "night" to "at 10 pm"),
        partFirst = re("^\\s*(?:in\\s+the\\s+|at\\s+)(morning|noon|afternoon|evening|night)$R(?=\\s+\\p{L})"),
        daily = "every day ",
        with = " and ",
        dateFirst = re("^\\s*(?:at|on|in|by|from|the\\s+day|\\d|today|tonight|tomorrow|next|noon|half|quarter|monday|tuesday|wednesday|thursday|friday|saturday|sunday)"),
        dayAfter = re("$L(?:on\\s+)?(?:the\\s+day\\s+after(?!\\s+tomorrow)|the\\s+(?:next|following)\\s+day|(?:a|one)\\s+day\\s+later)$R"),
        date = java.time.format.DateTimeFormatter.ofPattern("'on' MMMM d, yyyy", java.util.Locale.ENGLISH),
    )

    /**
     * What [text] says: one entry, or several, in the order they were said. Never empty. With a day chosen in the
     * calendar, [on], that is the day of all that names none: "um 10 Zahnarzt", and "Zahnarzt" for the whole of it.
     */
    fun read(text: String, now: LocalDateTime, english: Boolean, monthFirst: Boolean = RuleParserEn.monthFirstHere(), on: LocalDate? = null): List<Parsed> {
        fun one(s: String, at: LocalDateTime = now) = if (english) RuleParserEn.read(s, at, monthFirst) else RuleParser.read(s, at)
        val w = if (english) EN else DE
        val whole = one(text).let { r ->
            // Read once more with the day in it, as if it had been said. What is called a note stays one.
            if (on == null || r.daySaid || Wording.isNote(text, english)) r else one(withDay(text, on.format(w.date), english)).takeIf { it.parsed.start != null } ?: r
        }
        if (text.length > LONG) return listOf(whole.parsed)
        val core = Wording.core(text, english).text
        val plain = if (english) RuleParserEn.plainDates(core) else RuleParser.plainDates(core)
        // "Erinnere mich heute Abend daran, dass ich morgen …": two days, one entry.
        (if (english) RuleParserEn.reminded(plain, now, monthFirst) else RuleParser.reminded(plain, now))?.let { return listOf(it.parsed) }
        // When to remind belongs to all of it: "…, erinnere mich zwei Stunden vorher".
        val ahead = Ahead.take(plain, english)
        val parts = parts(daysAfter(spread(habits(ahead?.rest ?: plain, w, ::one), w, english), w, ::one), w, ::one)
        if (parts.size !in 2..MOST) return listOf(whole.parsed)

        fun asks(s: String) = if (english) RuleParserEn.asksToRemind(s) else RuleParser.asksToRemind(s)
        // "Erinnere mich …" in front is meant for all of them.
        val said = if (ahead == null && asks(plain)) parts.map { if (asks(it)) it else w.remind + it } else parts
        val read = said.map { one(it) }
        // What it is about, where only one of them says it: from the next one that does ("um 8 und um 18 Uhr
        // Tabletten"), else from the one before ("Tabletten um 8 und um 18 Uhr").
        val about = read.indices.map { i ->
            if (read[i].titleSaid) i else (i + 1 until read.size).firstOrNull { read[it].titleSaid } ?: (i - 1 downTo 0).firstOrNull { read[it].titleSaid }
        }
        if (about.any { it == null }) return listOf(whole.parsed)
        // The day of each: its own, or that of the one before ("morgen um 9 Labor und um 11 Arzt").
        val days = arrayOfNulls<LocalDate>(read.size)
        for ((i, r) in read.withIndex()) {
            days[i] = if (r.daySaid) r.parsed.start?.toLocalDate() else if (i > 0) days[i - 1] else read.drop(1).firstOrNull { it.daySaid && !it.clockSaid }?.parsed?.start?.toLocalDate() ?: on
        }
        val out = read.mapIndexed { i, r ->
            val from = about[i]!!
            val linked = read.indices.filter { about[it] == from }
            var p = r.parsed
            val day = days[i]
            if (!r.daySaid && day != null && p.start != null) {
                // Read on that morning, so "um 8" is not taken for the evening because 8 is over today.
                val fresh = one(said[i], day.atStartOfDay()).parsed
                val start = day.atTime((fresh.start ?: p.start!!).toLocalTime())
                p = p.copy(start = start, end = if (fresh.start != null && fresh.end != null) start.plus(Duration.between(fresh.start, fresh.end)) else null)
            }
            // Dates for the same thing share its time and its length: "montags und mittwochs um 9 Sport".
            if (!r.timeSaid && p.start != null) {
                val other = linked.firstOrNull { it != i && read[it].timeSaid && (from != i || !read[it].titleSaid) }?.let { read[it].parsed }
                if (other?.start != null) {
                    val start = p.start!!.toLocalDate().atTime(other.start.toLocalTime())
                    p = p.copy(start = start, allDay = false, end = other.end?.let { start.plus(Duration.between(other.start, it)) })
                }
            }
            if (from != i) {
                val other = read[from].parsed
                val kind = if (p.allDay && other.kind == Kind.REMINDER) p.kind else other.kind
                p = p.copy(title = other.title, kind = kind, end = p.end.takeIf { kind == Kind.APPOINTMENT })
            }
            // "Jeden" said once is meant for all that share what it is about.
            if (p.repeat == null) p = p.copy(repeat = linked.firstNotNullOfOrNull { read[it].parsed.repeat }?.let { rhythm(it, r) })
            p.copy(remind = ahead?.times ?: p.remind)
        }
        return together(birthdays(out, english)).distinct()
    }

    /** [text] with the day [said] in it, behind what it is about: "Trag Zahnarzt um 10 am 8.1.2027 ein". */
    private fun withDay(text: String, said: String, english: Boolean): String {
        val core = Wording.core(text, english).text
        return text.replaceFirst(core, core.trimEnd('.', ',', ';', '!', ' ') + " " + said)
    }

    /** Next to a birthday, a name with a day is one too: "Geburtstag Ronny 14. Februar und Mia 3. März". */
    private fun birthdays(all: List<Parsed>, english: Boolean): List<Parsed> {
        if (all.none { it.repeat?.unit == RepeatUnit.YEAR && Yearly.mentionsDay(it.title) }) return all
        return all.map { p ->
            val name = p.title.replace(Regex("\\s+(?:hat|has)$"), "")
            val words = name.split(' ')
            val isName = words.size in 1..3 && words.all { it.firstOrNull()?.isUpperCase() == true && it.none { c -> c.isDigit() } }
            if (!p.allDay || p.repeat != null || p.end != null || !isName) p
            else p.copy(title = if (english) "$name's birthday" else "Geburtstag $name", repeat = Repeat(RepeatUnit.YEAR, 1))
        }
    }

    /** How [r] repeats where another one said [repeat]: a weekday weekly, a date monthly or yearly, a time alone as it is. */
    private fun rhythm(repeat: Repeat, r: Reading): Repeat? = when {
        r.weekday -> repeat.takeIf { it.unit == RepeatUnit.WEEK }
        r.daySaid -> repeat.takeIf { it.unit == RepeatUnit.MONTH || it.unit == RepeatUnit.YEAR }
        else -> repeat
    }

    /** Whole days in a row for the same thing are one stay: "Samstag und Sonntag Flohmarkt". */
    private fun together(all: List<Parsed>): List<Parsed> {
        val out = mutableListOf<Parsed>()
        for (p in all) {
            val last = out.lastOrNull()
            if (last != null && last.allDay && p.allDay && p.kind == Kind.APPOINTMENT && last.title == p.title && p.repeat == null && last.repeat == null && p.end == null &&
                (last.end ?: last.start!!).plusDays(1) == p.start
            ) {
                out[out.size - 1] = last.copy(end = p.start)
            } else {
                out += p
            }
        }
        return out
    }

    /** "Morgens und abends Tabletten" as "jeden Tag um 8 Uhr und um 19 Uhr Tabletten", unless a day is named. */
    private fun habits(text: String, w: Words, one: (String) -> Reading): String {
        val m = w.habit.find(text) ?: return text
        val times = Regex("\\p{L}+").findAll(m.value).mapNotNull { w.hours[it.value.lowercase()] ?: w.hours[it.value.lowercase().removeSuffix("s")] }.toList()
        if (times.size < 2) return text
        val rest = text.replaceRange(m.range, " ")
        val day = one(rest).let { it.daySaid || it.parsed.repeat != null }
        return text.replaceRange(m.range, (if (day) "" else w.daily) + times.joinToString(w.with))
    }

    /** "Morgen um 10 Zahnarzt und am nächsten Tag um 3 Friseur": the day after what was said just before, as a date. */
    private fun daysAfter(said: String, w: Words, one: (String) -> Reading): String {
        var text = said
        for (n in 1..MOST) {
            val m = w.dayAfter.find(text) ?: break
            val before = parts(text.substring(0, m.range.first), w, one).lastOrNull { it.isNotBlank() }?.let(one) ?: break
            val day = before.parsed.start?.takeIf { before.daySaid || before.timeSaid } ?: break
            text = text.replaceRange(m.range, day.toLocalDate().plusDays(1).format(w.date))
        }
        return text
    }

    /** "Am 5., 12. und 19. Januar" as three dates; "24. und 25. Dezember" too, which [together] joins again. */
    private fun spread(said: String, w: Words, english: Boolean): String = w.days.replace(
        // "Um 8, 12 und 18 Uhr": each with its own "Uhr".
        w.times?.replace(said) { m -> (Regex("\\d{1,2}(?::\\d{2})?").findAll(m.groupValues[1]).map { it.value } + m.groupValues[2]).joinToString(" und ") { "um $it Uhr" } } ?: said,
    ) { m ->
        val number = Regex("\\d{1,2}(?:st|nd|rd|th)?")
        if (english) {
            val month = m.groupValues[2]
            (number.findAll(m.groupValues[3]) + number.findAll(m.groupValues[4])).joinToString(" and ") { w.dayBefore + month + " " + it.value }
        } else {
            val month = m.groupValues[4]
            (Regex("\\d{1,2}").findAll(m.groupValues[2]).map { it.value } + m.groupValues[3]).joinToString(" und ") { w.dayBefore + it + ". " + month }
        }
    }

    /** [text] in pieces that each have a day or a time; what has none goes with the piece before it. */
    private fun parts(text: String, w: Words, one: (String) -> Reading): List<String> {
        val kept = w.whole.flatMap { r -> r.findAll(text).map { it.range } }
        val joints = w.joint.findAll(text).filter { j -> kept.none { it.first <= j.range.first && j.range.first <= it.last } }.toList()
        if (joints.isEmpty()) return listOf(text)
        val pieces = mutableListOf<String>()
        var from = 0
        var current = ""
        var joint = ""
        fun add(said: String) {
            if (said.isBlank()) return
            if (current.isEmpty()) {
                current = said
                return
            }
            // "Morgen Vormittag Fenster putzen und nachmittags zum Friseur": another time of the same day.
            val piece = w.partFirst.find(said)?.takeIf { (pieces.isNotEmpty() || one(current).let { it.daySaid || it.clockSaid }) && !one(said).timeSaid }?.let { m ->
                val part = m.groupValues[1].lowercase()
                (w.hours[part] ?: w.hours[part + "s"])?.let { said.replaceRange(m.range, it) }
            } ?: said
            // Without a day or a time of its own it goes with what was before, whatever that is.
            val next = one(piece)
            if (!next.daySaid && !next.timeSaid) {
                current += joint + piece
                return
            }
            if (apart(one(current), next, current, piece, joint, w)) {
                pieces += current
                current = piece
            } else {
                current += joint + piece
            }
        }
        for (j in joints) {
            add(text.substring(from, j.range.first))
            joint = j.value
            from = j.range.last + 1
        }
        add(text.substring(from))
        if (current.isNotEmpty()) pieces += current
        return pieces
    }

    /** Whether [b] after [a] is another entry, or more about the same one. */
    private fun apart(a: Reading, b: Reading, first: String, second: String, joint: String, w: Words): Boolean {
        if (!(a.daySaid || a.timeSaid) || !(b.daySaid || b.timeSaid)) return false
        val and = w.and.containsMatchIn(joint)
        // "Montag, den 5. Januar", "Dienstag, 5.1.": the weekday and its date.
        if (!and && a.weekday && !a.timeSaid && w.dateAgain.containsMatchIn(second) && b.parsed.start?.dayOfWeek == a.parsed.start?.dayOfWeek) return false
        // "Heute, Dienstag": the same day said twice.
        if (!and && !a.titleSaid && b.weekday && a.daySaid && !a.timeSaid && b.parsed.start?.dayOfWeek == a.parsed.start?.dayOfWeek) return false
        // One has the day and the other the time: two halves of one, unless "und" joins two things with names.
        val halves = (a.daySaid && !a.clockSaid && b.clockSaid && !b.daySaid) || (a.clockSaid && !a.daySaid && b.daySaid && !b.clockSaid)
        // "Morgen Zahnarzt und um 11 Friseur" is two things, "Samstag Hochzeit von Anna und Tom, 13 Uhr" one.
        if (halves) return and && a.titleSaid && b.titleSaid && w.dateFirst.containsMatchIn(second)
        // "Morgen früh, 8 Uhr": the time again, by the clock.
        if (!and && a.timeSaid && !a.clockSaid && !b.daySaid && !(a.titleSaid && b.titleSaid)) return false
        return true
    }
}
