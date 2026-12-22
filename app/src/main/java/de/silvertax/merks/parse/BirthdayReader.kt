package de.silvertax.merks.parse

import java.time.LocalDate

/**
 * A list of birthdays, on a photo, in a file or in a message: who, and on which day. Each line with a
 * name and a date ("Anna 12.04.1985", "12. April – Anna", "Anna 12.4. Ben 3.5."), and the wall calendar
 * whose months stand above the days ("April", below it "12 Anna"). With a year it is the year of birth.
 * Text recognition reads columns apart too: names in one, the dates in the other. Pure Kotlin, for tests
 * on the JVM.
 */
object BirthdayReader {
    /** A large family and all its friends; more is a list of something else. */
    const val MAX = 80

    private val months: Map<String, Int> = PhotoReader.monthNames

    private val monthWord = months.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

    // 12.04.1985, 12.4.85, 12.4.
    private val numeric = Regex("(?<![\\d.])(\\d{1,2})\\s?\\.\\s?(\\d{1,2})(?:\\s?\\.\\s?(\\d{4}|\\d{2}(?!\\d))|\\.|(?=\\s|$|[,;:)]))")
    private val iso = Regex("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)")
    private val slashed = Regex("(?<![\\d/])(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?(?![\\d/])")
    // 12. April 1985, 12 April
    private val dayName = Regex("(?<!\\d)(\\d{1,2})(?:\\.|st|nd|rd|th)?\\s*(?:of\\s+)?($monthWord)(?![\\p{L}])\\.?(?:,?\\s*(\\d{4}))?", RegexOption.IGNORE_CASE)
    // April 12, 1985
    private val nameDay = Regex("(?<![\\p{L}])($monthWord)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?![\\d.:])(?:,?\\s*(\\d{4}))?", RegexOption.IGNORE_CASE)

    /** A month alone on its line, as above the days of a wall calendar. */
    private val heading = Regex("^[^\\p{L}\\d]*($monthWord)\\.?(?:\\s+\\d{4})?[^\\p{L}\\d]*$", RegexOption.IGNORE_CASE)

    /** Below such a month: "12 Anna", "12.: Anna". */
    private val dayAlone = Regex("(?<![\\d.,/])(\\d{1,2})(?![\\d/:]|\\.\\d)\\s?[.:)]*")

    /** Words that say what the list is about, not whose day it is. */
    private val besides = setOf(
        "geburtstag", "geburtstage", "geburtstagsliste", "geburtstagskalender", "geburtsdatum", "geb", "geboren", "hat", "am", "ist", "wurde", "wird",
        "birthday", "birthdays", "born", "was", "on", "is", "has", "turns", "name", "datum", "date", "jahre", "jahr", "years", "alt", "old",
        "mo", "di", "mi", "do", "fr", "sa", "so", "montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag", "sonntag",
        "mon", "tue", "wed", "thu", "fri", "sat", "sun", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    )

    private class Hit(val range: IntRange, val day: LocalDate)

    /** The birthdays in [text], in its order; each with who as its title, coming back every year. */
    fun read(text: String, today: LocalDate, monthFirst: Boolean = RuleParserEn.monthFirstHere()): List<PhotoDate> {
        val found = mutableListOf<PhotoDate>()
        // Read apart by the text recognition: names without a day, days without a name, in the same order.
        val names = mutableListOf<String>()
        val days = mutableListOf<Pair<LocalDate, String>>()
        var month: Int? = null
        fun add(name: String, day: LocalDate, line: String) {
            found += PhotoDate(day, title = name, repeat = Repeat(RepeatUnit.YEAR, 1), source = line.take(100))
        }
        for (raw in text.lines()) {
            val line = raw.replace('–', '-').replace('—', '-').replace(Regex("[ \\t|]+"), " ").trim()
            if (line.isEmpty()) continue
            val above = heading.find(line)
            if (above != null) {
                month = months[above.groupValues[1].lowercase()]
                continue
            }
            var hits = datesIn(line, today, monthFirst)
            if (hits.isEmpty() && month != null) hits = daysBelow(line, month, today)
            if (hits.isEmpty()) {
                name(line)?.let { names += it }
                continue
            }
            val before = name(line.substring(0, hits.first().range.first))
            for ((i, hit) in hits.withIndex()) {
                val from = if (i == 0) 0 else hits[i - 1].range.last + 1
                val to = hits.getOrNull(i + 1)?.range?.first ?: line.length
                // A line that starts with a name has the name in front of each day, else behind it.
                val name = if (before != null) name(line.substring(from, hit.range.first)) else name(line.substring(hit.range.last + 1, to))
                if (name != null) add(name, hit.day, line) else days += hit.day to line
            }
        }
        // Two columns read one after the other, or each pair on two lines: one name for each day, in order.
        if (days.isNotEmpty() && days.size == names.size) days.forEachIndexed { i, (day, line) -> add(names[i], day, names[i] + " " + line) }
        return found.distinctBy { it.title!!.lowercase() to (it.day.month to it.day.dayOfMonth) }.take(MAX)
    }

    private fun datesIn(line: String, today: LocalDate, monthFirst: Boolean): List<Hit> {
        val hits = mutableListOf<Hit>()
        fun add(m: MatchResult, d: Int, mo: Int, y: Int?) {
            if (hits.any { it.range.first <= m.range.last && m.range.first <= it.range.last }) return
            day(d, mo, y, today)?.let { hits += Hit(m.range, it) }
        }
        for (m in iso.findAll(line)) add(m, m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
        for (m in numeric.findAll(line)) add(m, m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull())
        for (m in slashed.findAll(line)) {
            val (a, b) = m.groupValues[1].toInt() to m.groupValues[2].toInt()
            add(m, if (monthFirst) b else a, if (monthFirst) a else b, m.groupValues[3].toIntOrNull())
        }
        for (m in dayName.findAll(line)) add(m, m.groupValues[1].toInt(), months.getValue(m.groupValues[2].lowercase()), m.groupValues[3].toIntOrNull())
        for (m in nameDay.findAll(line)) add(m, m.groupValues[2].toInt(), months.getValue(m.groupValues[1].lowercase()), m.groupValues[3].toIntOrNull())
        return hits.sortedBy { it.range.first }
    }

    /** The days of the month standing above; an age in brackets is none ("12 Anna (40)"). */
    private fun daysBelow(line: String, month: Int, today: LocalDate): List<Hit> =
        dayAlone.findAll(line).filter { m -> line.getOrNull(m.range.first - 1) != '(' }
            .mapNotNull { m -> day(m.groupValues[1].toInt(), month, null, today)?.let { Hit(m.range, it) } }.toList()

    /**
     * The day of birth when the year stands there, else the next time the day comes. A year still to come
     * is none of birth: "14.2.27" on a list for next year is that day.
     */
    private fun day(d: Int, m: Int, y: Int?, today: LocalDate): LocalDate? = try {
        val year = y?.let { fullYear(it, today) }
        when {
            m !in 1..12 -> null
            year != null && year < 1900 -> null
            year != null && !LocalDate.of(year, m, d).isAfter(today) -> LocalDate.of(year, m, d)
            else -> (0..8).asSequence().mapNotNull { runCatching { LocalDate.of(today.year + it, m, d) }.getOrNull() }.firstOrNull { !it.isBefore(today) }
        }
    } catch (e: Exception) {
        null
    }

    /** A year written with two digits: "85" is 1985, "31" soon to come. */
    fun fullYear(y: Int, today: LocalDate): Int = if (y >= 100) y else (2000 + y).let { if (it > today.year + 20) it - 100 else it }

    /** Whose day it is, from what stands beside the date; null when that is no name. */
    private fun name(text: String): String? {
        val words = text.replace(Regex("\\([^)]*\\)"), " ").split(Regex("[^\\p{L}'’&-]+"))
            .map { it.trim('-', '\'', '’') }.filter { w -> w == "&" || w.any { it.isLetter() } }
            .filter { it.lowercase() !in besides }
            .dropWhile { it == "&" }.dropLastWhile { it == "&" }
        if (words.isEmpty() || words.size > 5) return null
        // Scraps of the text recognition have no letters to speak of. A name is written with capitals, but
        // for a "von" or "und" in it; anything else is a sentence.
        if (words.sumOf { w -> w.count { it.isLetter() } } < 2 || words.none { it.length >= 2 }) return null
        if (words.any { !it.first().isUpperCase() && it.lowercase() !in between }) return null
        return words.joinToString(" ")
    }

    private val between = setOf("&", "von", "vom", "van", "der", "den", "de", "zu", "und", "u", "and", "of")
}
