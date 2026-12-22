package de.silvertax.merks.parse

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Days known by their name: "Heiligabend um 17 Uhr Kirche", "Easter Monday egg hunt". Those that also
 * stand for a time of the year or a reason ("Geschenk für Weihnachten") only count as a day when they are
 * said as one: "an Weihnachten", or with a time. Pure Kotlin, for tests on the JVM.
 */
internal object Holidays {
    /** A named day: the next one from today on, and where it is said; [said] when it came with "am", "an" or "on". */
    class Found(val date: LocalDate, val range: IntRange, val said: Boolean)

    /** [clear]: the name alone is the day; otherwise it needs "am" or a time. */
    private class Day(words: String, val clear: Boolean, val on: (Int) -> LocalDate) {
        val r = Regex("(?<![\\p{L}\\d-])(?:$words)(?![\\p{L}\\d-])", RegexOption.IGNORE_CASE)
    }

    /** Easter Sunday of [year] (Gauss, for the Gregorian calendar). */
    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(year, n / 31, n % 31 + 1)
    }

    private fun fixed(month: Int, day: Int): (Int) -> LocalDate = { LocalDate.of(it, month, day) }
    private fun easterPlus(days: Long): (Int) -> LocalDate = { easter(it).plusDays(days) }
    private fun nth(month: Int, n: Int, day: DayOfWeek): (Int) -> LocalDate =
        { LocalDate.of(it, month, 1).with(if (n < 0) TemporalAdjusters.lastInMonth(day) else TemporalAdjusters.dayOfWeekInMonth(n, day)) }

    /** The [n]th Sunday of Advent: the fourth is the last Sunday before Christmas Day. */
    private fun advent(n: Int): (Int) -> LocalDate =
        { LocalDate.of(it, 12, 25).with(TemporalAdjusters.previous(DayOfWeek.SUNDAY)).minusWeeks((4 - n).toLong()) }

    private const val FEAST = "weihnachts(?:feier)?tag"
    private val de = listOf(
        Day("heilig(?:er)?\\s?abend|heiligabend|heilig\\s?abends", true, fixed(12, 24)),
        Day("(?:erste[rnm]?|1\\.)\\s+$FEAST", true, fixed(12, 25)),
        Day("(?:zweite[rnm]?|2\\.)\\s+$FEAST", true, fixed(12, 26)),
        Day("silvester(?:abend)?|sylvester", true, fixed(12, 31)),
        Day("neujahr(?:stag|smorgen)?", true, fixed(1, 1)),
        Day("(?:heilige[nr]?\\s+)?(?:drei|3)\\s+könige?(?:stag)?|dreikönigstag", true, fixed(1, 6)),
        Day("rosenmontag", true, easterPlus(-48)),
        Day("faschingsdienstag|fastnacht(?:sdienstag)?", true, easterPlus(-47)),
        Day("aschermittwoch", true, easterPlus(-46)),
        Day("palmsonntag", true, easterPlus(-7)),
        Day("gründonnerstag", true, easterPlus(-3)),
        Day("karfreitag", true, easterPlus(-2)),
        Day("karsamstag|ostersamstag|ostersonnabend", true, easterPlus(-1)),
        Day("ostersonntag", true, easterPlus(0)),
        Day("ostermontag", true, easterPlus(1)),
        Day("(?:christi\\s+)?himmelfahrt(?:stag)?", true, easterPlus(39)),
        Day("pfingstsonntag", true, easterPlus(49)),
        Day("pfingstmontag", true, easterPlus(50)),
        Day("fronleichnam", true, easterPlus(60)),
        Day("tag\\s+der\\s+arbeit", true, fixed(5, 1)),
        Day("tag\\s+der\\s+deutschen\\s+einheit", true, fixed(10, 3)),
        Day("reformationstag", true, fixed(10, 31)),
        Day("allerheiligen", true, fixed(11, 1)),
        // The Wednesday before the last Sunday of the church year, eleven days before the first of Advent.
        Day("buß-?\\s*und\\s+bettag", true) { advent(1)(it).minusDays(11) },
        Day("totensonntag|ewigkeitssonntag", true) { advent(1)(it).minusDays(7) },
        Day("(?:erste[rnm]?|1\\.)\\s+advent(?:ssonntag)?", true, advent(1)),
        Day("(?:zweite[rnm]?|2\\.)\\s+advent(?:ssonntag)?", true, advent(2)),
        Day("(?:dritte[rnm]?|3\\.)\\s+advent(?:ssonntag)?", true, advent(3)),
        Day("(?:vierte[rnm]?|4\\.)\\s+advent(?:ssonntag)?", true, advent(4)),
        Day("weihnachten", false, fixed(12, 25)),
        Day("ostern", false, easterPlus(0)),
        Day("pfingsten", false, easterPlus(49)),
        Day("nikolaus(?:tag)?", false, fixed(12, 6)),
        Day("valentinstag", false, fixed(2, 14)),
        Day("(?:internationale[rnm]?\\s+)?frauentag", false, fixed(3, 8)),
        Day("muttertag", false, nth(5, 2, DayOfWeek.SUNDAY)),
        Day("vatertag|männertag|herrentag", false, easterPlus(39)),
        Day("halloween", false, fixed(10, 31)),
    )

    private fun en(region: String): List<Day> {
        val uk = region in setOf("GB", "IE")
        val canada = region == "CA"
        return listOf(
            Day("christmas\\s+eve", true, fixed(12, 24)),
            Day("christmas\\s+day", true, fixed(12, 25)),
            Day("boxing\\s+day", true, fixed(12, 26)),
            Day("new\\s+year[’']?s\\s+eve", true, fixed(12, 31)),
            Day("new\\s+year[’']?s(?:\\s+day)?", true, fixed(1, 1)),
            Day("ash\\s+wednesday", true, easterPlus(-46)),
            Day("palm\\s+sunday", true, easterPlus(-7)),
            Day("good\\s+friday", true, easterPlus(-2)),
            Day("easter\\s+saturday", true, easterPlus(-1)),
            Day("easter\\s+sunday", true, easterPlus(0)),
            Day("easter\\s+monday", true, easterPlus(1)),
            Day("(?:martin\\s+luther\\s+king(?:\\s+jr\\.?)?|mlk)\\s+day", true, nth(1, 3, DayOfWeek.MONDAY)),
            Day("presidents?[’']?s?\\s+day", true, nth(2, 3, DayOfWeek.MONDAY)),
            Day("st\\.?\\s+patrick[’']?s\\s+day", true, fixed(3, 17)),
            Day("memorial\\s+day", true, nth(5, -1, DayOfWeek.MONDAY)),
            Day("juneteenth", true, fixed(6, 19)),
            Day("independence\\s+day", true, fixed(7, 4)),
            Day("canada\\s+day", true, fixed(7, 1)),
            Day("labou?r\\s+day", true, nth(9, 1, DayOfWeek.MONDAY)),
            Day("columbus\\s+day|indigenous\\s+peoples?[’']?\\s+day", true, nth(10, 2, DayOfWeek.MONDAY)),
            Day("veterans?[’']?\\s+day|remembrance\\s+day", true, fixed(11, 11)),
            Day("thanksgiving(?:\\s+day)?", true, if (canada) nth(10, 2, DayOfWeek.MONDAY) else nth(11, 4, DayOfWeek.THURSDAY)),
            Day("black\\s+friday", true) { nth(11, 4, DayOfWeek.THURSDAY)(it).plusDays(1) },
            Day("christmas|xmas", false, fixed(12, 25)),
            Day("easter", false, easterPlus(0)),
            Day("valentine[’']?s(?:\\s+day)?", false, fixed(2, 14)),
            // Mothering Sunday in Britain and Ireland, three weeks before Easter.
            Day("mother[’']?s\\s+day", false, if (uk) easterPlus(-21) else nth(5, 2, DayOfWeek.SUNDAY)),
            Day("father[’']?s\\s+day", false, nth(6, 3, DayOfWeek.SUNDAY)),
            Day("halloween", false, fixed(10, 31)),
        )
    }

    // "für Weihnachten", "vor Ostern", "zum Muttertag": what it is for, not when it is.
    private val deNotOn = Regex("(?:^|\\s)(?:für|fürs|vor|nach|zum|zur|wegen|über|ohne|von|vom|fürn|bis)(?:\\s+(?:den|dem|der|das|die))?\\s+$", RegexOption.IGNORE_CASE)
    private val enNotOn = Regex("(?:^|\\s)(?:for|before|after|about|until|till|by|from|of|without)(?:\\s+(?:the|this|next))?\\s+$", RegexOption.IGNORE_CASE)
    private val deOn = Regex("(?:^|\\s)((?:am|an|zu|ab)\\s+(?:dem\\s+)?)$", RegexOption.IGNORE_CASE)
    private val enOn = Regex("(?:^|\\s)((?:on|at|this|next)\\s+(?:the\\s+)?)$", RegexOption.IGNORE_CASE)

    /** The first named day in [text], from [today] on; [timeSaid] makes a day of those that need one. */
    fun find(text: String, today: LocalDate, english: Boolean, timeSaid: Boolean, region: String = ""): Found? {
        for (day in if (english) en(region) else de) {
            for (m in day.r.findAll(text)) {
                val before = text.substring(0, m.range.first)
                if ((if (english) enNotOn else deNotOn).containsMatchIn(before)) continue
                val on = (if (english) enOn else deOn).find(before)
                if (!day.clear && on == null && !timeSaid) continue
                val date = next(day, today)
                val from = on?.groups?.get(1)?.range?.first ?: m.range.first
                return Found(date, from..m.range.last, said = on != null)
            }
        }
        return null
    }

    /** The day named exactly by [words] ("Ostern", "Christmas"), e.g. as the end of a series; null when it is none. */
    fun named(words: String, from: LocalDate, english: Boolean, region: String = ""): LocalDate? =
        (if (english) en(region) else de).firstOrNull { it.r.matches(words.trim()) }?.let { next(it, from) }

    private fun next(day: Day, from: LocalDate): LocalDate = day.on(from.year).let { if (it.isBefore(from)) day.on(from.year + 1) else it }
}
