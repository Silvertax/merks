package de.silvertax.merks.parse

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/**
 * A question about what Merks knows already, said or typed like a new entry: "Wann muss ich zum
 * Zahnarzt?", "Was steht morgen an?", "Habe ich am Freitag schon was vor?". It is answered, not saved.
 *
 * [words]: what is looked for by name, empty for anything. [from] and [to]: the days asked about, both
 * included; null when no day was named, and with [next] just the next thing to come.
 */
data class Question(val words: List<String>, val from: LocalDate? = null, val to: LocalDate? = null, val next: Boolean = false) {
    /** Whether [title] (or its note) is about what was asked for: how many of the words it holds. */
    fun matches(title: String): Int {
        val there = split(title)
        return words.count { w -> there.any { t -> t == w || (w.length >= 4 && t.length >= 4 && (t.startsWith(w) || w.startsWith(t) || t.endsWith(w) || w.endsWith(t))) } }
    }

    companion object {
        /** "?" at the end settles it; without it, as speech recognition leaves it out, the words at the front do. */
        fun read(text: String, now: LocalDateTime, english: Boolean): Question? {
            val said = text.trim().replace(Regex("\\s+"), " ")
            val rules = if (english) English else German
            // Longer than a question is a memo that begins like one ("Was ich morgen mitbringen muss: …").
            if (said.isEmpty() || said.contains(':') || said.split(' ').size > 14) return null
            val plain = said.trimEnd('?', '.', '!', ' ').replace(rules.politely, "")
            val whens = rules.whens.find(plain)
            val whats = if (whens == null) rules.whats.firstNotNullOfOrNull { it.find(plain) } else null
            val lead = whens ?: whats ?: return null
            val rest = plain.substring(lead.range.last + 1).trim()
            val today = now.toLocalDate()
            val days = rules.days(rest.ifEmpty { plain }, now) ?: rules.days(plain, now)
            val words = split(rest).filter { it !in rules.idle && it.length >= 2 && !it.all(Char::isDigit) }
                // The day asked about is no name to look for.
                .filter { w -> days == null || w !in rules.dayWords }
            val next = rules.next.containsMatchIn(plain)
            return when {
                // "Wann …?" asks for something by its name, or for the next thing at all.
                whens != null -> when {
                    words.isNotEmpty() -> Question(words, next = next)
                    next || rules.any.containsMatchIn(plain) -> Question(emptyList(), next = true)
                    else -> null
                }
                days != null -> Question(emptyList(), days.first, days.second)
                next -> Question(emptyList(), next = true)
                // "Welche Termine habe ich?": everything to come.
                rules.any.containsMatchIn(plain) -> Question(emptyList(), today, null)
                else -> null
            }
        }

        private fun split(text: String) = text.lowercase().split(Regex("[^\\p{L}\\d]+")).filter { it.isNotEmpty() }
    }

    private interface Rules {
        /** "Sag mir bitte, …" in front. */
        val politely: Regex

        /** "Wann …?" */
        val whens: Regex

        /** "Was steht … an?", "Habe ich … was vor?", "Welche Termine …?" */
        val whats: List<Regex>

        /** Words that say nothing about what is looked for. */
        val idle: Set<String>
        val dayWords: Set<String>

        /** The next thing to come. */
        val next: Regex

        /** Appointments in general, not one by its name. */
        val any: Regex

        fun days(text: String, now: LocalDateTime): Pair<LocalDate, LocalDate>?
    }

    private object German : Rules {
        override val politely = Regex("^(?:hey |hallo |ok(?:ay)? )?(?:merks[, ]+)?(?:(?:sag(?:e)?|zeig(?:e)?) mir[ ,]*(?:(?:bitte|mal|doch|noch)[ ,]+)*|wei(?:ß|ss)t du[ ,]+)?", RegexOption.IGNORE_CASE)
        override val whens = rx("^(?:wann|um wie ?viel uhr|an welchem tag|zu welcher uhrzeit)\\b")
        override val whats = listOf(
            // "Was steht morgen an", "Was habe ich am Freitag vor", "Was ist diese Woche los"
            rx("^was (?:steht|liegt|ist|habe? ich|hab ich|gibt es|gibt's|kommt|mache ich|muss ich)(?=.*\\b(?:an|vor|los|geplant|eingetragen|nächste[nrs]?|heute|morgen|übermorgen|woche|wochenende|tag|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag|machen|tun)\\b)"),
            rx("^(?:habe?|hab) ich\\b(?=.*\\b(?:was|etwas|termin|termine|einen|frei|zeit|vor|los)\\b)"),
            rx("^(?:welche|welchen|welcher|wie viele|wieviele) (?:termine?|geburtstage?|erinnerungen)\\b"),
            rx("^(?:steht|ist|liegt|gibt es) (?=.*\\b(?:was|etwas|termine?)\\b)(?=.*\\b(?:an|los|heute|morgen|übermorgen|woche|wochenende|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag)\\b)"),
            rx("^wer hat\\b(?=.*\\bgeburtstag\\b)"),
        )
        override val next = rx("\\b(?:nächster|nächste|nächsten|nächstes) (?:termin|erinnerung)|\\bals nächstes\\b|\\bnächstes mal\\b")
        override val any = rx("\\btermine?\\b|\\bgeburtstage?\\b|\\berinnerung(?:en)?\\b")
        override val idle = setOf(
            "ich", "habe", "hab", "haben", "hat", "muss", "soll", "sollte", "will", "wollte", "ist", "sind", "war", "bin", "wird", "werden", "wäre", "wir", "sie", "er", "es", "man", "du",
            "mein", "meine", "meiner", "meinen", "meinem", "meines", "unser", "unsere", "unseren", "dein", "sein", "ihr", "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer",
            "zu", "zum", "zur", "beim", "bei", "im", "in", "am", "an", "um", "mit", "auf", "für", "von", "vom", "ins", "nach", "und", "oder", "denn", "eigentlich", "nochmal", "noch", "mal", "schon", "wieder", "jetzt", "da", "dort", "hin",
            "termin", "termine", "erinnerung", "nächster", "nächste", "nächsten", "nächstes", "nächstem", "uhr", "tag", "uhrzeit", "findet", "statt", "kommt", "geht", "gehe", "gehen", "los", "fahre", "fahren", "kann", "darf", "mir", "mich", "uns",
            "fällig", "dran", "steht", "stehen", "vor", "geplant", "eingetragen", "was", "etwas", "wieviel", "viel", "wie", "sein", "bitte", "genau", "fängt", "beginnt", "machen", "gemacht",
        )
        override val dayWords = setOf(
            "heute", "morgen", "übermorgen", "woche", "wochenende", "monat", "nächste", "diese", "kommende", "kommenden", "diesen", "dieser", "diesem",
            "montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag", "sonnabend", "sonntag",
        )

        override fun days(text: String, now: LocalDateTime): Pair<LocalDate, LocalDate>? {
            val today = now.toLocalDate()
            val t = text.lowercase()
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return when {
                rx("\\b(?:über)?nächste[nr]? woche\\b|\\bkommende[nr]? woche\\b").containsMatchIn(t) ->
                    monday.plusWeeks(if ("übernächste" in t) 2 else 1).let { it to it.plusDays(6) }
                rx("\\b(?:diese[r]?|der) woche\\b").containsMatchIn(t) -> today to monday.plusDays(6)
                rx("\\bwochenende\\b").containsMatchIn(t) -> {
                    val saturday = monday.plusDays(5).let { if (rx("\\bnächste[ns]? wochenende\\b").containsMatchIn(t) && today.dayOfWeek >= DayOfWeek.SATURDAY) it.plusWeeks(1) else it }
                    (if (saturday.isBefore(today)) today else saturday) to saturday.plusDays(1)
                }
                rx("\\bdiesen monat\\b").containsMatchIn(t) -> today to today.with(TemporalAdjusters.lastDayOfMonth())
                rx("\\bnächsten monat\\b").containsMatchIn(t) -> today.plusMonths(1).withDayOfMonth(1).let { it to it.with(TemporalAdjusters.lastDayOfMonth()) }
                else -> month(t, today, PhotoReader.monthNames.filterKeys { it.length > 3 || it == "mai" }, "im") ?: RuleParser.read(text, now).let { r ->
                    r.parsed.start?.toLocalDate()?.takeIf { r.daySaid && r.parsed.repeat == null }?.let { it to (r.parsed.end?.toLocalDate()?.takeIf { _ -> r.parsed.allDay } ?: it) }
                }
            }
        }
    }

    private object English : Rules {
        override val politely = Regex("^(?:hey |hi |ok(?:ay)? )?(?:merks[, ]+)?(?:(?:please )?(?:tell|show) me[ ,]+(?:please[ ,]+)?|do you know[ ,]+)?", RegexOption.IGNORE_CASE)
        override val whens = rx("^(?:when(?:'s|’s)?|what time|at what time|what day|on which day)\\b")
        override val whats = listOf(
            rx("^what(?:'s|’s| is| do i have| have i got| am i doing| do i have to do)(?=.*\\b(?:on|up|planned|today|tomorrow|week|weekend|month|monday|tuesday|wednesday|thursday|friday|saturday|sunday|next)\\b)"),
            rx("^(?:do i have|have i got|am i) (?=.*\\b(?:anything|something|appointments?|free|busy|plans|any)\\b)"),
            rx("^(?:which|what|how many) (?:appointments?|birthdays?|reminders?)\\b"),
            rx("^(?:is|are) there (?=.*\\b(?:anything|appointments?|something)\\b)"),
            rx("^(?:who has|whose)\\b(?=.*\\bbirthday\\b)"),
        )
        override val next = rx("\\bnext (?:appointment|reminder|one|thing)\\b|\\bup next\\b|\\bnext$")
        override val any = rx("\\bappointments?\\b|\\bbirthdays?\\b|\\breminders?\\b")
        override val idle = setOf(
            "i", "have", "has", "had", "do", "does", "did", "is", "are", "was", "be", "am", "will", "must", "need", "should", "can", "to", "go", "going", "get", "got", "we", "he", "she", "it", "they", "you",
            "my", "our", "your", "his", "her", "their", "the", "a", "an", "at", "in", "on", "with", "for", "of", "and", "or", "again", "next", "appointment", "appointments", "reminder", "time", "day", "take", "place", "start", "starts", "begin",
            "due", "scheduled", "planned", "s", "me", "us", "there", "please", "exactly", "up", "supposed", "see", "date",
        )
        override val dayWords = setOf(
            "today", "tomorrow", "week", "weekend", "month", "this", "next", "after", "the", "coming",
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        )

        override fun days(text: String, now: LocalDateTime): Pair<LocalDate, LocalDate>? {
            val today = now.toLocalDate()
            val t = text.lowercase()
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return when {
                rx("\\bnext week\\b").containsMatchIn(t) -> monday.plusWeeks(1).let { it to it.plusDays(6) }
                rx("\\bthis week\\b").containsMatchIn(t) -> today to monday.plusDays(6)
                rx("\\bweekend\\b").containsMatchIn(t) -> monday.plusDays(5).let { (if (it.isBefore(today)) today else it) to it.plusDays(1) }
                rx("\\bthis month\\b").containsMatchIn(t) -> today to today.with(TemporalAdjusters.lastDayOfMonth())
                rx("\\bnext month\\b").containsMatchIn(t) -> today.plusMonths(1).withDayOfMonth(1).let { it to it.with(TemporalAdjusters.lastDayOfMonth()) }
                else -> month(t, today, PhotoReader.monthNames.filterKeys { it.length > 3 || it == "may" }, "in") ?: RuleParserEn.read(text, now).let { r ->
                    r.parsed.start?.toLocalDate()?.takeIf { r.daySaid && r.parsed.repeat == null }?.let { it to (r.parsed.end?.toLocalDate()?.takeIf { _ -> r.parsed.allDay } ?: it) }
                }
            }
        }
    }
}

/** "im Januar", "in March": the whole month, the next one of that name, from today on when it is this one. */
private fun month(text: String, today: LocalDate, names: Map<String, Int>, before: String): Pair<LocalDate, LocalDate>? {
    val m = rx("\\b$before ([\\p{L}]+)\\b").findAll(text).firstNotNullOfOrNull { names[it.groupValues[1]] } ?: return null
    val first = LocalDate.of(if (m < today.monthValue) today.year + 1 else today.year, m, 1)
    return (if (first.isBefore(today)) today else first) to first.with(TemporalAdjusters.lastDayOfMonth())
}

/** The edge of a word, whatever its letters: what a plain \\b makes of "übermorgen" differs between phones and computers. */
private const val EDGE = "(?:(?<![\\p{L}\\d])(?=[\\p{L}\\d])|(?<=[\\p{L}\\d])(?![\\p{L}\\d]))"

private fun rx(pattern: String) = Regex(pattern.replace("\\b", EDGE), RegexOption.IGNORE_CASE)
