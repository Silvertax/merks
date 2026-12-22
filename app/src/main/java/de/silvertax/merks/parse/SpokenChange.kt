package de.silvertax.merks.parse

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * A change to an entry, said in one go: another day or time ("auf Montag um 10", "eine Stunde
 * später"), another name ("heißt Fenster putzen"), something for its note ("Notiz: Eimer mitnehmen"),
 * how often it comes back ("jedes Jahr", "nur einmal"), another kind ("als Erinnerung"), when it ends
 * ("bis 12 Uhr", "dauert zwei Stunden") or reminds ("erinnere mich zwei Stunden vorher"), or that it is off
 * ("löschen", "fällt diese Woche aus"). What is not said stays as it was: "um 10" keeps the day, "auf
 * Montag" keeps the time. Words that say none of these are the new name. Read with the built-in rules;
 * pure Kotlin, for tests on the JVM.
 */
object SpokenChange {
    /**
     * The entry after the change, and what happens to its note. [remove]: it is to be deleted; with
     * [oneDate], of a series only one date ("fällt diese Woche aus"): the next one, or the one on [day].
     */
    data class Result(
        val entry: Parsed, val addNote: String? = null, val clearNote: Boolean = false,
        val remove: Boolean = false, val oneDate: Boolean = false, val day: LocalDate? = null,
    )

    private class Words(
        val lead: Regex,
        val never: Regex,
        val clearNote: Regex,
        val addNote: Regex,
        val bring: Regex,
        val rename: List<Regex>,
        val once: Regex,
        val allDay: Regex,
        val asReminder: Regex,
        val asAppointment: Regex,
        val asNote: Regex,
        val remind: Regex,
        val shift: Regex,
        val halfHour: Regex,
        val later: Regex,
        val numbers: Map<String, Long>,
        val fallbacks: Set<String>,
        /** The whole entry goes; or, of a series, one date falls away. */
        val delete: Regex,
        val off: Regex,
        /** "Bis 12 Uhr", "geht bis Freitag": when it ends, not when it is. */
        val until: Regex,
        val lasts: Regex,
    )

    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val DE = Words(
        lead = r("^(?:(?:bitte|ähm?|also|nein|doch|lieber|ach|okay|ok|ja|so|dann|und|naja|oh)\\b[\\s,.!]*)+"),
        never = r("^(?:egal|vergiss\\s+(?:es|das)|nichts|doch\\s+nichts|abbrechen|stopp?|lass\\s+(?:es|mal|gut\\s+sein)|schon\\s+gut|passt\\s+(?:so|schon))$"),
        clearNote = r(
            "\\b(?:notiz|anmerkung)\\s+(?:löschen|entfernen|weg|weglassen)\\b|\\b(?:lösch|entfern)e?\\s+(?:die\\s+)?(?:notiz|anmerkung)\\b|" +
                "\\b(?:ohne|keine)\\s+notiz\\b",
        ),
        addNote = r("^(?:notiz|anmerkung|hinweis|zusatz|dazu|ergänze?|ergänzung|hinzufügen|füge?(?:\\s+noch)?\\s+hinzu|noch\\s+dazu)\\s*[:,.]?\\s+(.+)$"),
        bring = r("\\b(?:mitbringen|mitnehmen|einpacken|nicht\\s+vergessen|dabei\\s*haben)\\b"),
        rename = listOf(
            r("^(?:(?:es|das|er|sie)\\s+)?heißt(?:\\s+(?:jetzt|eigentlich|richtig|doch))?\\s*[:,]?\\s+(.+)$"),
            r("^(?:(?:es|das|er|sie)\\s+)?soll(?:\\s+(?:jetzt|lieber|doch))?\\s+(.+?)\\s+heißen$"),
            r("^(?:nenn|benenn)e?\\s+(?:es|das|ihn|sie|den\\s+termin|die\\s+erinnerung|die\\s+notiz)\\s+(?:um\\s+(?:in|zu)\\s+)?(.+)$"),
            r("^umbenennen(?:\\s+(?:in|zu))?\\s*[:,]?\\s+(.+)$"),
            r("^(?:neuer\\s+)?(?:name|titel)\\s*[:,]?\\s+(.+)$"),
            r("^ändere?\\s+(?:den\\s+)?(?:namen|titel)\\s+(?:in|zu|auf)\\s+(.+)$"),
            // "Nicht Zahnart, sondern Zahnarzt": the word understood wrongly, put right.
            r("^(?:nicht|kein|keine)\\s+.+?[\\s,]+sondern\\s+(.+)$"),
        ),
        once = r(
            "\\b(?:nicht\\s+mehr\\s+wiederholen|nicht\\s+wiederholen|keine\\s+wiederholung|ohne\\s+wiederholung|" +
                "nur\\s+(?:noch\\s+)?einmal|einmalig|keine\\s+serie)\\b",
        ),
        allDay = r("\\b(?:ganztägig|den\\s+ganzen\\s+tag|ohne\\s+(?:uhr)?zeit|keine\\s+uhrzeit|uhrzeit\\s+(?:weg|löschen|entfernen))\\b"),
        asReminder = r(
            "\\b(?:als\\s+erinnerung|mache?(?:\\s+(?:daraus|draus|das|es))?\\s+(?:eine\\s+)?erinnerung(?:\\s+(?:da)?raus)?|" +
                "erinnerung\\s+(?:da)?raus(?:\\s+machen)?)\\b",
        ),
        asAppointment = r(
            "\\b(?:als\\s+termin|mache?(?:\\s+(?:daraus|draus|das|es))?\\s+(?:einen\\s+)?termin(?:\\s+(?:da)?raus)?|" +
                "termin\\s+(?:da)?raus(?:\\s+machen)?)\\b",
        ),
        asNote = r(
            "\\b(?:als\\s+notiz|ohne\\s+datum|kein\\s+datum|datum\\s+(?:weg|löschen|entfernen)|" +
                "mache?(?:\\s+(?:daraus|draus|das|es))?\\s+(?:eine\\s+)?notiz(?:\\s+(?:da)?raus)?|notiz\\s+(?:da)?raus(?:\\s+machen)?)\\b",
        ),
        remind = r("\\berinner"),
        shift = r(
            "\\b(\\d+|eine[nmrs]?|ein|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf|fünfzehn|zwanzig|dreißig|" +
                "vierzig|fünfundvierzig|anderthalb|eineinhalb)\\s+(minuten?|min|stunden?|std|tagen?|tage|wochen?|monaten?|monate)\\s+" +
                "(später|früher|eher|vorher|nach\\s+hinten|nach\\s+vorne?|zurück)\\b",
        ),
        halfHour = r("\\b(?:eine\\s+)?halbe\\s+stunde\\s+(später|früher|eher|vorher|nach\\s+hinten|nach\\s+vorne?)\\b"),
        later = r("^(?:später|nach\\s+hinten)$"),
        numbers = mapOf(
            "ein" to 1, "eine" to 1, "einen" to 1, "einem" to 1, "einer" to 1, "eines" to 1, "zwei" to 2, "drei" to 3, "vier" to 4,
            "fünf" to 5, "sechs" to 6, "sieben" to 7, "acht" to 8, "neun" to 9, "zehn" to 10, "elf" to 11, "zwölf" to 12,
            "fünfzehn" to 15, "zwanzig" to 20, "dreißig" to 30, "vierzig" to 40, "fünfundvierzig" to 45,
        ),
        fallbacks = setOf("Termin", "Erinnerung"),
        delete = r(
            "^(?:(?:den|die|das)\\s+)?(?:(?:ganzen?\\s+)?(?:termin|erinnerung|notiz|eintrag|serie|alle|alles|es|das)\\s+)?(?:bitte\\s+)?(?:(?:kann|soll)\\s+)?(?:wieder\\s+|ganz\\s+|komplett\\s+)?" +
                "(?:löschen|entfernen|streichen|weg|weg\\s+damit|raus)$|" +
                "^(?:lösch|entfern|streich)e?(?:\\s+(?:bitte|es|das|ihn|sie|(?:den|die|das|diesen|diese|dieses)\\s+(?:ganzen?\\s+)?(?:termin|erinnerung|notiz|eintrag|serie)|alles|alle))*$|" +
                "^(?:(?:das|es)\\s+)?(?:hat\\s+sich\\s+erledigt|brauche?\\s+ich\\s+nicht\\s+mehr)$",
        ),
        off = r("\\b(?:fällt|fallen|ist|wurde|wird|sind)\\b.*\\b(?:aus|abgesagt|ausgefallen|weg)$|^(?:.*\\s)?(?:absagen|abgesagt|ausfallen|überspringen|auslassen)$|^(?:diese|nächste|kommende)\\s+woche\\s+nicht$"),
        until = r("^(?:(?:(?:es|das|er|der\\s+termin)\\s+)?(?:geht|dauert|ist)\\s+)?(?:nur\\s+)?bis\\s+(.+)$"),
        lasts = r("^(?:(?:es|das|er|der\\s+termin)\\s+)?(?:dauert|geht|für)\\s+(.+)$"),
    )

    private val EN = Words(
        lead = r("^(?:(?:please|uh|um|no|actually|rather|oh|ok|okay|well|so|then|and|instead)\\b[\\s,.!]*)+"),
        never = r("^(?:never\\s*mind|nothing|cancel|stop|forget\\s+(?:it|that)|leave\\s+it|it'?s\\s+fine|that'?s\\s+fine)$"),
        clearNote = r("\\b(?:delete|remove|clear)\\s+(?:the\\s+)?note\\b|\\bno\\s+note\\b|\\bwithout\\s+(?:a\\s+|the\\s+)?note\\b"),
        addNote = r("^(?:note|add\\s+a\\s+note|add\\s+to\\s+the\\s+note|also\\s+note)\\s*[:,.]?\\s+(.+)$"),
        bring = r("\\b(?:bring|take\\s+along|don'?t\\s+forget|do\\s+not\\s+forget|pack)\\b"),
        rename = listOf(
            r("^(?:(?:it(?:'s|\\s+is)|this\\s+is)\\s+)?(?:called|named)\\s+(.+)$"),
            r("^(?:call|name|rename)\\s+(?:it|this)(?:\\s+to)?\\s+(.+)$"),
            r("^rename(?:\\s+to)?\\s*[:,]?\\s+(.+)$"),
            r("^(?:new\\s+)?(?:name|title)\\s*[:,]?\\s+(.+)$"),
            r("^change\\s+(?:the\\s+)?(?:name|title)\\s+to\\s+(.+)$"),
            r("^not\\s+.+?[\\s,]+but\\s+(.+)$"),
        ),
        once = r(
            "\\b(?:(?:don'?t|do\\s+not|no\\s+longer|stop)\\s+repeat(?:ing)?|no\\s+repeat(?:s|ing)?|not\\s+repeating|" +
                "just\\s+once|only\\s+once|one[-\\s]time|no\\s+series)\\b",
        ),
        allDay = r("\\b(?:all[-\\s]day|the\\s+whole\\s+day|no\\s+time|without\\s+(?:a\\s+)?time|remove\\s+the\\s+time)\\b"),
        asReminder = r("\\b(?:as\\s+a\\s+reminder|make\\s+(?:it|this)\\s+a\\s+reminder|reminder\\s+instead)\\b"),
        asAppointment = r("\\b(?:as\\s+an\\s+appointment|make\\s+(?:it|this)\\s+an\\s+appointment|appointment\\s+instead)\\b"),
        asNote = r("\\b(?:as\\s+a\\s+note|make\\s+(?:it|this)\\s+a\\s+note|without\\s+(?:a\\s+)?date|no\\s+date|remove\\s+the\\s+date)\\b"),
        remind = r("\\bremind"),
        shift = r(
            "\\b(\\d+|an?|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|forty|forty[-\\s]five)\\s+" +
                "(minutes?|mins?|hours?|hrs?|days?|weeks?|months?)\\s+(later|earlier|sooner)\\b",
        ),
        halfHour = r("\\bhalf\\s+an\\s+hour\\s+(later|earlier|sooner)\\b"),
        later = r("^later$"),
        numbers = mapOf(
            "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
            "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20,
            "thirty" to 30, "forty" to 40, "forty-five" to 45, "forty five" to 45,
        ),
        fallbacks = setOf("Appointment", "Reminder"),
        delete = r(
            "^(?:delete|remove|erase)(?:\\s+(?:it|this|that|all|(?:the|this)\\s+(?:whole\\s+)?(?:appointment|reminder|note|entry|series)|please))*$|" +
                "^cancel\\s+(?:it|this|(?:the|this)\\s+(?:whole\\s+)?(?:appointment|reminder|series))$|^(?:i\\s+)?(?:don['’]?t|do\\s+not)\\s+need\\s+(?:it|this|that)(?:\\s+any\\s?more)?$",
        ),
        off = r("^(?:.*\\s)?(?:is\\s+|was\\s+)?(?:cancell?ed|called\\s+off)(?:\\s+(?:this|next)\\s+week)?$|^(?:it(?:['’]s|\\s+is)\\s+)?off(?:\\s+(?:this|next)\\s+week|\\s+(?:on\\s+)?\\p{L}+day)?$|^skip\\b.*$|^not\\s+(?:this|next)\\s+week$"),
        until = r("^(?:(?:it|this)\\s+)?(?:(?:goes|lasts|runs|is)\\s+)?(?:only\\s+)?(?:until|till|til)\\s+(.+)$"),
        lasts = r("^(?:(?:it|this)\\s+)?(?:lasts|takes|for)\\s+(.+)$"),
    )

    /** A first capital and no stray punctuation, as a title or a note. */
    private fun tidy(s: String): String =
        s.replace(Regex("\\s+"), " ").trim(' ', ',', '.', ';', ':', '!', '?', '-').replaceFirstChar { it.uppercase() }

    /**
     * [text] as a change of [current], which holds the date it is at now (for a series, its next one).
     * Null when it changes nothing.
     */
    fun read(text: String, current: Parsed, now: LocalDateTime, english: Boolean, monthFirst: Boolean = false): Result? {
        val w = if (english) EN else DE
        val said = w.lead.replace(text.trim().trim('.', '!', '?', ' ', ','), "").trim()
        // "Ach, egal": nothing is to change.
        if (said.isEmpty() || w.never.matches(said)) return null
        if (w.clearNote.containsMatchIn(said)) return if (current.kind == Kind.NOTE) null else Result(current, clearNote = true)
        if (w.delete.matches(said)) return Result(current, remove = true)
        if (w.off.containsMatchIn(said)) {
            // "Fällt am 11. Januar aus": that date; "diese Woche" or nothing: the next one.
            val day = (if (english) RuleParserEn.read(said, now, monthFirst) else RuleParser.read(said, now)).takeIf { it.daySaid }?.parsed?.start?.toLocalDate()
            return Result(current, remove = true, oneDate = true, day = day)
        }
        // "Erinnere mich zwei Stunden vorher": when to remind, and maybe another time as well ("um 10, erinnere mich …").
        if (current.start != null && current.kind != Kind.NOTE) Ahead.take(said, english)?.let { ahead ->
            val more = if (ahead.rest.any { it.isLetterOrDigit() }) read(ahead.rest, current, now, english, monthFirst) else null
            // What is left over of the words for it is no new name.
            val base = more?.entry?.takeIf { it.title == current.title && it.kind == current.kind && !more.remove } ?: current
            return base.copy(remind = ahead.times).takeIf { it != current }?.let { Result(it) }
        }
        ending(said, w, current, now, english, monthFirst)?.let { return it }

        var rest = said
        fun cut(r: Regex): MatchResult? {
            val m = r.find(rest) ?: return null
            rest = (rest.substring(0, m.range.first) + " " + rest.substring(m.range.last + 1)).trim().trim(',', ' ')
            return m
        }
        val kindSaid = when {
            cut(w.asNote) != null -> Kind.NOTE
            cut(w.asReminder) != null -> Kind.REMINDER
            cut(w.asAppointment) != null -> Kind.APPOINTMENT
            else -> null
        }
        // Something for the note: all that follows the word for it.
        if (kindSaid == null) {
            w.addNote.matchEntire(rest)?.let { m ->
                val added = tidy(m.groupValues[1])
                if (added.isNotEmpty() && current.kind != Kind.NOTE) return Result(current, addNote = added)
            }
        }
        var named = false
        for (r in w.rename) {
            val m = r.matchEntire(rest) ?: continue
            rest = m.groupValues[1].trim()
            named = true
            break
        }
        val once = cut(w.once) != null
        val allDay = cut(w.allDay) != null
        val shift = cut(w.halfHour)?.let { m -> Shift(30, ChronoUnit.MINUTES, w.later.matches(m.groupValues[1].trim())) }
            ?: cut(w.shift)?.let { m -> shiftOf(w, m) }
        // "Erinnere mich …" makes it a reminder; in a new name it is just a word.
        val remind = !named && w.remind.containsMatchIn(rest)

        val reading = if (rest.any { it.isLetterOrDigit() }) {
            if (english) RuleParserEn.read(rest, now, monthFirst) else RuleParser.read(rest, now)
        } else {
            null
        }
        val p = reading?.parsed
        val daySaid = reading?.daySaid == true
        val timeSaid = reading?.timeSaid == true
        val anything = daySaid || timeSaid || p?.repeat != null || shift != null || once || allDay || kindSaid != null || remind

        // Words that say none of it are the new name; what is to be brought along is for the note.
        if (!named && !anything) {
            if (w.bring.containsMatchIn(said) && current.kind != Kind.NOTE) return Result(current, addNote = tidy(said))
            val title = tidy(said)
            return if (title.isEmpty() || title == current.title) null else Result(current.copy(title = title))
        }

        val title = when {
            !named -> current.title
            p == null -> tidy(rest).ifEmpty { current.title }
            p.kind == Kind.NOTE -> tidy(rest)
            // Only a day and a time after "heißt": the name stays.
            p.title in w.fallbacks && !rest.contains(p.title, ignoreCase = true) -> current.title
            else -> p.title
        }.ifEmpty { current.title }

        var kind = kindSaid ?: if (remind) Kind.REMINDER else current.kind
        var start = current.start
        var end = current.end
        var whole = current.allDay
        var repeat = current.repeat
        if (p?.start != null && (daySaid || timeSaid)) {
            val ps = p.start
            val clock = if (current.allDay || current.start == null) null else current.start.toLocalTime()
            val length = if (!current.allDay && current.start != null && current.end != null) Duration.between(current.start, current.end) else null
            val days = if (current.allDay && current.start != null && current.end != null) {
                ChronoUnit.DAYS.between(current.start.toLocalDate(), current.end.toLocalDate())
            } else {
                0L
            }
            when {
                daySaid && timeSaid -> {
                    start = ps
                    end = p.end ?: length?.let { ps.plus(it) }
                    whole = false
                }
                daySaid -> {
                    val d = ps.toLocalDate()
                    when {
                        // Several days said ("vom 3. bis 5. März").
                        p.allDay && p.end != null -> {
                            start = d.atStartOfDay()
                            end = p.end
                            whole = true
                        }
                        // Another day keeps the time and the length.
                        clock != null -> {
                            start = d.atTime(clock)
                            end = length?.let { d.atTime(clock).plus(it) }
                            whole = false
                        }
                        else -> {
                            start = d.atStartOfDay()
                            end = if (days > 0) d.plusDays(days).atStartOfDay() else null
                            whole = true
                        }
                    }
                }
                else -> {
                    // Another time keeps the day. "Um 8" on another day than today is read from that
                    // day's morning, so it is not taken for the evening because 8 is over today.
                    val d = current.start?.toLocalDate() ?: ps.toLocalDate()
                    val q = if (d == now.toLocalDate()) p else {
                        val early = d.atStartOfDay()
                        (if (english) RuleParserEn.read(rest, early, monthFirst) else RuleParser.read(rest, early)).parsed.takeIf { it.start != null } ?: p
                    }
                    val at = d.atTime(q.start!!.toLocalTime())
                    start = at
                    end = q.end?.let { d.atTime(it.toLocalTime()) }?.takeIf { it.isAfter(at) } ?: length?.let { at.plus(it) }
                    whole = false
                }
            }
            // A note that gets a date becomes an appointment.
            if (kind == Kind.NOTE && kindSaid == null) kind = Kind.APPOINTMENT
        }
        if (shift != null && start != null && !(whole && shift.unit.isTimeBased)) {
            start = shift.applyTo(start)
            end = end?.let { shift.applyTo(it) }
        }
        when {
            once -> repeat = null
            p?.repeat != null -> {
                repeat = p.repeat
                // A note that is to come back: from the day the rhythm says, today when it says none.
                if (start == null && p.start != null) {
                    start = p.start
                    whole = p.allDay
                    if (kind == Kind.NOTE && kindSaid == null) kind = Kind.APPOINTMENT
                }
            }
        }
        if (allDay && start != null) {
            start = start.toLocalDate().atStartOfDay()
            end = end?.takeIf { whole }
            whole = true
            if (kind == Kind.REMINDER) kind = Kind.APPOINTMENT
        }
        when {
            kind == Kind.NOTE -> {
                start = null
                end = null
                whole = false
                repeat = null
            }
            // Without a day, nothing to be at or to ring at: it stays a note.
            start == null -> kind = current.kind
            kind == Kind.REMINDER -> {
                // A reminder rings at a time: 9 in the morning when there is none.
                if (whole) start = start.toLocalDate().atTime(LocalTime.of(9, 0))
                whole = false
                end = null
            }
        }
        val after = Parsed(kind, title, start, end, whole, repeat.takeIf { start != null }, current.remind.takeIf { start != null })
        return if (after == current) null else Result(after)
    }

    /** "Bis 12 Uhr", "bis Freitag", "dauert zwei Stunden": when it ends; null when [said] is nothing of the kind. */
    private fun ending(said: String, w: Words, current: Parsed, now: LocalDateTime, english: Boolean, monthFirst: Boolean): Result? {
        val start = current.start ?: return null
        if (current.kind != Kind.APPOINTMENT) return null
        w.until.matchEntire(said)?.let { m ->
            // Read from the start on: "bis 12" is the next 12 o'clock after it.
            val words = m.groupValues[1]
            val at = (if (english) "at " else "um ") + words
            val r = if (english) RuleParserEn.read(words, start, monthFirst) else RuleParser.read(words, start)
            if (r.daySaid && !r.clockSaid && !r.titleSaid && current.allDay) {
                val last = r.parsed.start!!.toLocalDate()
                return if (last.isAfter(start.toLocalDate())) Result(current.copy(end = last.atStartOfDay())) else null
            }
            val t = if (r.clockSaid) r else if (english) RuleParserEn.read(at, start, monthFirst) else RuleParser.read(at, start)
            if (current.allDay || !t.clockSaid || t.daySaid || t.titleSaid) return null
            var end = start.toLocalDate().atTime(t.parsed.start!!.toLocalTime())
            // "Von 14 bis 4": in the afternoon too.
            if (!end.isAfter(start) && end.hour in 1..11 && end.plusHours(12).isAfter(start)) end = end.plusHours(12)
            if (!end.isAfter(start)) end = end.plusDays(1)
            return Result(current.copy(end = end))
        }
        w.lasts.matchEntire(said)?.let { m ->
            if (current.allDay) return null
            val minutes = (if (english) RuleParserEn.lengthOf(m.groupValues[1]) else RuleParser.lengthOf(m.groupValues[1])) ?: return null
            return Result(current.copy(end = start.plusMinutes(minutes.toLong())))
        }
        return null
    }

    private class Shift(val amount: Long, val unit: ChronoUnit, val later: Boolean) {
        fun applyTo(t: LocalDateTime): LocalDateTime = if (later) t.plus(amount, unit) else t.minus(amount, unit)
    }

    private fun shiftOf(w: Words, m: MatchResult): Shift? {
        val word = m.groupValues[1].lowercase()
        val unit = m.groupValues[2].lowercase()
        val later = w.later.matches(m.groupValues[3].trim())
        val u = when {
            unit.startsWith("min") -> ChronoUnit.MINUTES
            unit.startsWith("stund") || unit.startsWith("std") || unit.startsWith("hour") || unit.startsWith("hr") -> ChronoUnit.HOURS
            unit.startsWith("tag") || unit.startsWith("day") -> ChronoUnit.DAYS
            unit.startsWith("woche") || unit.startsWith("week") -> ChronoUnit.WEEKS
            else -> ChronoUnit.MONTHS
        }
        // "anderthalb Stunden": an hour and a half.
        if (word == "anderthalb" || word == "eineinhalb") {
            return if (u == ChronoUnit.HOURS) Shift(90, ChronoUnit.MINUTES, later) else null
        }
        val n = word.toLongOrNull() ?: w.numbers[word.replace('-', ' ')] ?: w.numbers[word] ?: return null
        return if (n in 1..1000) Shift(n, u, later) else null
    }
}
