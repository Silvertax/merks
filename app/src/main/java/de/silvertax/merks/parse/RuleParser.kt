package de.silvertax.merks.parse

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

enum class Kind { APPOINTMENT, REMINDER, NOTE }

data class Parsed(
    val kind: Kind,
    val title: String,
    val start: LocalDateTime?,
    val end: LocalDateTime?,
    val allDay: Boolean,
    val repeat: Repeat? = null,
    /** When it is to remind, where that was said: minutes before, or [Ahead.EVE]; null for as the settings say. */
    val remind: List<Int>? = null,
    /** On a birthday the year of birth, or 0 when it is known not to be known; null: as [start] says, if that is a day in the past. */
    val born: Int? = null,
)

/**
 * [WORKDAY] is Monday to Friday. [NTH_WEEKDAY] is the same weekday of the month as the first date, "every
 * first Monday"; [LAST_WEEKDAY] the last one, "every last Friday of the month".
 */
enum class RepeatUnit { DAY, WEEK, MONTH, YEAR, WORKDAY, NTH_WEEKDAY, LAST_WEEKDAY }

/**
 * What the rules read in a text, and what of it was said rather than filled in: a day, a time, and what
 * it is about. [clockSaid]: the time by the clock ("um 10"), not only "morgen früh". [weekday]: the day
 * was only named as a weekday.
 */
data class Reading(
    val parsed: Parsed,
    val daySaid: Boolean,
    val timeSaid: Boolean,
    val titleSaid: Boolean = true,
    val clockSaid: Boolean = timeSaid,
    val weekday: Boolean = false,
)

/**
 * A series: every [every] days, weeks, months or years, starting at the entry's start (see [RepeatUnit]).
 * [until] is the last day a date may fall on; without it the series goes on for good.
 */
data class Repeat(val unit: RepeatUnit, val every: Int, val until: LocalDate? = null) {
    /** For the units that name a weekday of the month: that day in the month [months] after the one of [first]. */
    fun dayInMonth(first: LocalDate, months: Long): LocalDate {
        val month = first.withDayOfMonth(1).plusMonths(months)
        val nth = nth(first)
        // A fifth one is not there every month; the last one is.
        return if (unit == RepeatUnit.LAST_WEEKDAY || nth > 4) month.with(TemporalAdjusters.lastInMonth(first.dayOfWeek))
        else month.with(TemporalAdjusters.dayOfWeekInMonth(nth, first.dayOfWeek))
    }

    /** The days of the series when it begins on [first], in order and without a look at [until]. */
    fun days(first: LocalDate): Sequence<LocalDate> =
        if (unit == RepeatUnit.WORKDAY) generateSequence(first) { it.plusDays(1) }.filter { it.dayOfWeek.value <= 5 }
        else generateSequence(0L) { it + every }.map { n ->
            when (unit) {
                RepeatUnit.DAY -> first.plusDays(n)
                RepeatUnit.WEEK -> first.plusWeeks(n)
                RepeatUnit.MONTH -> first.plusMonths(n)
                RepeatUnit.YEAR -> first.plusYears(n)
                else -> dayInMonth(first, n)
            }
        }

    companion object {
        /** Which one of its weekday in its month [day] is: 1 for the first Monday, 2 for the second. */
        fun nth(day: LocalDate): Int = (day.dayOfMonth - 1) / 7 + 1
    }
}

/**
 * Offline fallback: recognises common German date and time phrases with fixed rules.
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 */
object RuleParser {
    private val months = listOf(
        "januar", "februar", "märz", "april", "mai", "juni", "juli",
        "august", "september", "oktober", "november", "dezember",
    )
    private val weekdays = mapOf(
        "montag" to 1, "dienstag" to 2, "mittwoch" to 3, "donnerstag" to 4,
        "freitag" to 5, "samstag" to 6, "sonnabend" to 6, "sonntag" to 7,
    )
    private val numWords = mapOf(
        "ein" to 1, "eins" to 1, "eine" to 1, "einem" to 1, "einer" to 1, "zwei" to 2,
        "drei" to 3, "vier" to 4, "fünf" to 5, "sechs" to 6, "sieben" to 7, "acht" to 8,
        "neun" to 9, "zehn" to 10, "elf" to 11, "zwölf" to 12, "vierzehn" to 14,
        "fünfzehn" to 15, "zwanzig" to 20, "dreißig" to 30, "dreissig" to 30, "vierzig" to 40, "fünfundvierzig" to 45,
    )
    private val everyWords = mapOf(
        "zweite" to 2, "zweiten" to 2, "zweites" to 2, "zweitem" to 2, "2." to 2,
        "dritte" to 3, "dritten" to 3, "drittes" to 3, "drittem" to 3, "3." to 3,
        "vierte" to 4, "vierten" to 4, "viertes" to 4, "viertem" to 4, "4." to 4,
    )
    private val nthWords = mapOf(
        "ersten" to 1, "1." to 1, "zweiten" to 2, "2." to 2, "dritten" to 3, "3." to 3,
        "vierten" to 4, "4." to 4, "letzten" to -1,
    )

    // Word boundaries that also work with umlauts.
    private const val L = "(?<![\\p{L}\\d])"
    private const val R = "(?![\\p{L}\\d])"
    private const val PRE = "(?:(?:so\\s+)?(?:am|um|den|dem|gegen|ab|für|vom|bis(?:\\s+zum)?|auf(?=\\s+den\\s+\\d)|(?:aller)?spätestens|jeweils|schon|erst)\\s+)*"
    private const val HOUR = "(\\d{1,2}|eins|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf)"
    private const val COUNT =
        "(\\d{1,3}|ein|eine|einem|einer|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf|vierzehn|fünfzehn|zwanzig|dreißig|dreissig|vierzig|fünfundvierzig)"
    private const val EVERY_N = "(zweite[nms]?|dritte[nms]?|vierte[nms]?|[234]\\.)"

    /** "halb", "viertel nach", "dreiviertel" in front of an hour; "viertel acht" is 7:15, as in Saxony or Swabia. */
    private const val PART = "(halb|dreiviertel|viertel\\s+nach|viertel\\s+vor|viertel)"

    /** One end of a time range: "halb", hour, minutes, "Uhr", minutes after it. */
    private const val SPAN =
        "(?:$PART\\s+)?(\\d{1,2}|eins|ein|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf)(?:[:.](\\d{2}))?" +
            "(\\s*uhr(?:\\s+(\\d{2})(?!\\s*(?:uhr|[.:\\d])))?)?"
    private val MONTHS = months.joinToString("|")
    private val DAYS = weekdays.keys.joinToString("|")

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private fun num(s: String): Int? = s.toIntOrNull() ?: numWords[s.lowercase()]
    private fun weekday(s: String): Int? = weekdays[s.lowercase()]

    private class Work(var s: String) {
        /** Finds the first match that [ok] accepts and cuts it out of the text. */
        fun take(r: Regex, ok: (MatchResult) -> Boolean = { true }): MatchResult? {
            val m = r.findAll(s).firstOrNull(ok) ?: return null
            s = s.replaceRange(m.range, " ")
            return m
        }
    }

    /** How sure an hour is. A spoken "um 8" may well mean 20 Uhr once 8 Uhr is over. */
    private enum class Loose { NONE, CLOCK, SPOKEN }

    private val tSpan = re("$L(?:von|zwischen)\\s+$SPAN\\s*(?:-|–|bis|und)\\s*(?:um\\s+)?$SPAN$R")
    private val tSpanBare = re("$L$SPAN\\s*(?:-|–|bis)\\s*$SPAN$R")
    private val tClock = re("$L$PRE(\\d{1,2})(?::(\\d{2})(?:\\s*(?:uhr|h))?|\\.(\\d{2})\\s*uhr)$R")
    private val tUhr = re("$L$PRE$HOUR\\s*(?:uhr|h)(?:\\s+(\\d{1,2})$R(?!\\s*(?:minuten?|min|stunden?|std|personen|leute|euro|stück|x)$R))?$R")
    private val tPart = re("$L$PRE(?:ein\\s+)?$PART\\s+$HOUR(?:\\s*uhr)?$R")
    // "zehn nach acht", "fünf vor halb neun", "kurz nach zehn"
    private val tNear = re("$L$PRE(?:(kurz)|(\\d{1,2}|fünf|zehn|zwanzig|fünfundzwanzig)(\\s+minuten)?)\\s+(nach|vor)\\s+(halb\\s+)?$HOUR(?:\\s*uhr)?$R")
    private val tMidnight = re("$L${PRE}mitternacht$R")
    private val tUm = re("${L}(?:um|gegen)\\s+$HOUR$R")

    // "Montag 10 bis 12 Handwerker": without "Uhr" it is a time only right after the day, and not of something counted.
    private val dayEnds = re("(?:^|$L(?:heute|morgen|übermorgen|früh|vormittags?|mittags?|nachmittags?|abends?|wochenende|(?:$DAYS)s?|$MONTHS|\\d{4}|zeit|uhrzeit)|\\d\\.)[\\s,:]*$")
    private val counted = re("^\\s*(?:leute|personen|gäste|kinder|stück|euro|€|prozent|%|grad|kilo|kg|gramm|liter|minuten|min|stunden|std|tage|wochen|monate|jahre|seiten|km|kilometer|meter|mal|x)$R")

    // "für zwei Stunden", "dauert 90 Minuten", "zwei Stunden lang"; alone only right after the time.
    private const val HOW_LONG = "(?:(halbe|dreiviertel)\\s*stunde|(viertelstunde|dreiviertelstunde)|(\\d{1,3}|\\d[,.]5|eine|einer|anderthalb|eineinhalb|zweieinhalb|zwei|drei|vier|fünf|sechs|sieben|acht|zehn|fünfzehn|zwanzig|dreißig|vierzig|fünfundvierzig|sechzig|neunzig)\\s*(stunden?|std\\.?|minuten?|min\\.?))"
    private val length = re("$L((?:für|dauer|dauert|geht)\\s*:?\\s+)?(?:(?:etwa|ungefähr|circa|ca\\.?|rund)\\s+)?(?:eine\\s+)?$HOW_LONG(\\s+lang)?$R(?!\\s+(?:vorher|davor|zuvor|früher|eher|später|nach|vor|im\\s+voraus))")
    private val afterTime = re("(?:uhr(?:\\s+\\d{1,2})?|\\d:\\d{2}|${L}(?:um|gegen|halb|dreiviertel|viertel)\\s+$HOUR)[\\s,]*$")
    private val daysLong = re("$L(?:für\\s+$COUNT\\s+(tage?|wochen?|monate?)(?:\\s+lang)?|$COUNT\\s+(tage?|wochen?|monate?)\\s+lang)$R")
    private val wholeDay = re("$L(?:ganztägig|den\\s+ganzen\\s+tag)$R")

    private val dHalfHour = re("${L}in\\s+einer\\s+halben\\s+stunde$R")
    private val dQuarterHour = re("${L}in\\s+einer\\s+viertelstunde$R")
    private val dThreeQuarters = re("${L}in\\s+einer\\s+dreiviertelstunde$R")
    private val dHourAndAHalf = re("${L}in\\s+(?:anderthalb|eineinhalb)\\s+stunden$R")
    private val dHalfYear = re("${L}in\\s+einem\\s+halben\\s+jahr$R")
    private val dRelative = re("${L}in\\s+$COUNT\\s+(minuten?|stunden?|tagen?|wochen?|monat(?:en)?|jahr(?:en)?)$R")
    private val dWeekFrom = re("$L(?:(heute|morgen)|$PRE($DAYS))\\s+in\\s+(einer|einem|1|zwei|2|drei|3|acht|8|vierzehn|14)\\s+(wochen?|tagen)$R")
    private val dNumeric = re("$L$PRE(?:der\\s+)?(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*(\\d{4}|\\d{2})$R)?")
    private val dMonthName = re("$L$PRE(?:der\\s+)?(\\d{1,2})\\.?\\s+($MONTHS)(?:\\s+(\\d{4}))?$R")
    private val dDayRange = re("$L(?:von\\s+)?($DAYS)\\s+bis\\s+(?:zum\\s+)?($DAYS)$R")
    private val dMonthRange = re(
        "$L(?:vom\\s+|von\\s+)?(\\d{1,2})\\.(?:\\s*($MONTHS))?\\s*(?:-|–|bis)\\s*(?:zum\\s+)?(\\d{1,2})\\.\\s*($MONTHS)(?:\\s+(\\d{4}))?$R",
    )
    private val dNumericRange = re(
        "$L(?:vom\\s+|von\\s+)?(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*\\d{2,4})?\\s*(?:-|–|bis)\\s*(?:zum\\s+)?" +
            "(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*(\\d{4}|\\d{2})$R)?",
    )
    private val dDayAfter = re("$L${PRE}übermorgen$R")
    private val dToday = re("$L${PRE}heute$R")
    private val dTomorrow = re("$L${PRE}morgen$R")
    private val dWeekdayNextWeek = re(
        "$L$PRE(?:(?:in\\s+der\\s+)?(nächsten?|kommenden?|übernächsten?)\\s+woche\\s+(?:am\\s+)?($DAYS)|" +
            "($DAYS)\\s+(?:in\\s+der\\s+)?(nächsten?|kommenden?|übernächsten?)\\s+woche)$R",
    )
    private val dThisWeek = re("$L(?:in\\s+)?dieser?\\s+woche(?=\\s+(?:am\\s+)?(?:$DAYS)$R)|(?<=$DAYS)\\s+dieser?\\s+woche$R")
    private val dNextYear = re("$L(?:im\\s+)?nächste[ns]\\s+jahr(?:es)?$R")

    // "Ende Januar", "Anfang nächster Woche", "Mitte des Monats": a day that stands for it.
    private val dPart = re(
        "$L$PRE(?:zum\\s+)?(anfang|mitte|ende)\\s+(?:($MONTHS)(?:\\s+(\\d{4}))?|(?:des|dieses|diesen)\\s+(monats)|(?:des\\s+)?nächsten\\s+(monats)|" +
            "(?:der|dieser)\\s+(woche)|(?:der\\s+)?(?:nächster|nächsten|kommenden|kommender)\\s+(woche)|(?:des|dieses)\\s+(jahres))$R",
    )
    private val dMonthEnd = re("$L$PRE(?:zum\\s+|am\\s+)?(monatsende|jahresende)$R")

    // "am letzten Freitag im Januar"
    private val dNthInMonth = re("$L$PRE(ersten|zweiten|dritten|vierten|letzten|[1-4]\\.)\\s+($DAYS)\\s+(?:im|des)\\s+($MONTHS)$R")

    // "Freitag 18 Uhr bis Sonntag 14 Uhr"
    private val dDaysAndTimes = re(
        "$L(?:von\\s+)?($DAYS)\\s+(?:um\\s+|ab\\s+)?(\\d{1,2})(?::(\\d{2}))?(?:\\s*uhr)?\\s*(?:-|–|bis)\\s*(?:zum\\s+)?($DAYS)\\s+(?:um\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*uhr$R",
    )
    private val dWeekdayDom = re("$L$PRE($DAYS),?\\s+(?:d[enr]{1,2}\\s+|dem\\s+)?(\\d{1,2})\\.(?!\\d)")
    private val dWeekday =
        re("$L$PRE(?:(übernächsten?|nächsten?|kommenden?|diesen?|jeden|immer)\\s+)?(?:am\\s+)?($DAYS)(s?)$R")
    private val dWeekend = re("$L(?:(am|dieses|diesem|nächstes|nächsten|kommendes|kommenden|übers)\\s+)?wochenende$R")
    private val dDayOfMonth =
        re("$L((?:am|den|bis\\s+zum|ab\\s+dem)\\s+)?(\\d{1,2})\\.(?!\\d)(?:\\s+(?:des\\s+)?(nächsten|kommenden|diesen)\\s+monats$R)?")
    // "am ersten Montag im Monat", and as a series "jeden ersten Montag (im Monat)", "am letzten Freitag jeden Monats"
    private val dNthWeekday = re(
        "$L$PRE(?:(jeden|immer)\\s+)?(?:am\\s+)?(ersten|zweiten|dritten|vierten|letzten|[1-4]\\.)\\s+($DAYS)\\s+" +
            "(im|des|jeden|jedes|eines\\s+jeden|eines)\\s+(nächsten\\s+)?monats?$R",
    )
    private val rNthAlone = re("$L$PRE(?:jeden|immer(?:\\s+am)?)\\s+(ersten|1\\.|letzten)\\s+($DAYS)$R")
    private val rNthMonthly = re("$L(?:jeden\\s+monat|monatlich|einmal\\s+im\\s+monat)\\s+(?:immer\\s+)?am\\s+(ersten|zweiten|dritten|vierten|letzten|[1-4]\\.)\\s+($DAYS)$R")

    private val rDaily = re("$L(?:jeden\\s+tag|täglich|jeden\\s+(morgen|vormittag|mittag|nachmittag|abend)|jede\\s+(nacht))$R")
    private val rEveryN = re("${L}alle\\s+$COUNT\\s+(tage|wochen|monate|jahre)$R")
    private val rEveryNth = re("${L}jede[nms]?\\s+$EVERY_N\\s+(tag|woche|monat|jahr)$R")
    private val rEveryNDay = re("$L(?:jeden|jede|immer)\\s+$EVERY_N\\s+($DAYS)$R")
    private val rWorkdays = re(
        "$L(?:werktags|wochentags|jeden\\s+werktag|(?:an\\s+)?(?:allen\\s+)?(?:werktagen|wochentagen)|" +
            "(?:von\\s+)?montags\\s+bis\\s+freitags|unter\\s+der\\s+woche)$R",
    )
    /** "Jeden Montag", "montags": a series, found with its weekday further below. */
    private val everyWeekday = re("$L(?:(?:jeden|immer(?:\\s+am)?)\\s+(?:$DAYS)|(?:$DAYS)s)$R")
    private val rWeekly = re("$L(?:(?:ein|1)\\s?mal\\s+(?:in\\s+der|die|pro|je)\\s+woche|(?:einmal\\s+)?wöchentlich|jede\\s+woche)$R")
    private val rMonthly = re("$L(?:(?:ein|1)\\s?mal\\s+(?:im|pro|je|jeden)\\s+monat|(?:einmal\\s+)?monatlich|jeden\\s+monat)$R")
    private val rYearly = re("$L(?:(?:ein|1)\\s?mal\\s+(?:im|pro|je|jedes)\\s+jahr|(?:einmal\\s+)?jährlich|jedes\\s+jahr|alle\\s+jahre)$R")

    // The end of a series: "bis Ende März", "bis zum 31.3.", "bis Weihnachten".
    private val rUntil = re(
        "$L(?:noch\\s+)?bis\\s+(?:(?:zum|einschließlich)\\s+)*(\\d{1,2}\\.\\s*\\d{1,2}\\.(?:\\s*(?:\\d{4}|\\d{2})$R)?|\\d{1,2}\\.?\\s+(?:$MONTHS)(?:\\s+\\d{4})?|" +
            "(?:(?:anfang|mitte|ende)\\s+)?(?:$MONTHS)(?:\\s+\\d{4})?|ende\\s+(?:des\\s+|dieses\\s+)?(?:jahres|monats)|jahresende|monatsende|" +
            "weihnachten|heiligabend|silvester|ostern|pfingsten)(?!\\d)",
    )
    private val dNextWeek = re("$L(?:in\\s+der\\s+)?(nächsten?|kommenden?|übernächsten?)\\s+woche$R")
    private val dNextMonth = re("$L(?:im\\s+)?nächsten\\s+monat$R")

    private val todWord = re("$L(?:am\\s+)?(früh|morgens|vormittags?|mittags?|nachmittags?|abends?|nachts?)$R")
    private val morningHint = re("$L(?:früh|morgens|vormittags?|nachts?|(?:jeden|heute|am|diesen)\\s+morgen)$R")
    private val nightHint = re("${L}nachts?$R")
    private val eveningHint = re("$L(abends?|nachmittags?)$R")

    private val reminderHint = re(
        "erinner|^denk[et]?$R(?=.*\\s(?:an|ans)$R)|^(?:sag|sage|gib)\\s+mir$R(?=.*\\sbescheid$R)|${L}denk\\p{L}*\\s+(?:bitte\\s+)?(?:dran|daran)$R|$L(?:dran|daran)\\s+(?:zu\\s+)?denken$R|nicht\\s+vergessen|vergiss\\s+nicht|" +
            "${L}weck(?:e|t|en)?\\s+mich$R|$L(?:stell\\p{L}*\\s+(?:mir\\s+)?(?:bitte\\s+)?(?:den|einen)\\s+)wecker$R",
    )

    /** "Erinnere mich an …": what follows is a thing, without its article. */
    private val remindOf = re("$L(?:denk[et]?(?:\\s+bitte)?|erinner\\p{L}*\\s+mich(?:\\s+bitte)?|(?:kannst|könntest|würdest|erinnerst)\\s+du\\s+mich(?:\\s+(?:bitte|mal))*|(?:eine\\s+)?erinnerung)\\s+(?:an|ans)$R")
    private val article = re("^(?:die|der|das|den|dem|einen|eine|ein)$R\\s+")
    private val reminderPhrases = listOf(
        re("${L}erinner\\p{L}*\\s+mich(?:\\s+bitte)?(?:\\s+(?:daran|dran|an)$R)?(?:,?\\s*dass$R)?"),
        re("$L(?:kannst|könntest|würdest|erinnerst)\\s+du\\s+mich(?:\\s+(?:bitte|mal))*(?:\\s+(?:daran|dran|an|ans)$R)?"),
        re("$L(?:(?:daran|dran)\\s+)?(?:zu\\s+)?erinnern$R"),
        re("^\\s*(?:eine\\s+)?erinnerung(?:\\s+(?:an|für)$R)?\\s*:?"),
        re("$L(?:bitte\\s+)?nicht\\s+vergessen$R"),
        re("${L}vergiss\\s+nicht$R"),
        re("${L}denk\\p{L}*\\s+(?:bitte\\s+)?(?:dran|daran)(?:,?\\s*dass$R)?"),
        re("^\\s*denk[et]?\\s+(?:bitte\\s+)?(?:an|ans)$R"),
        re("^\\s*(?:sag|sage|gib)\\s+mir(?:\\s+(?:bitte|dann|mal))*(?=\\s.*bescheid$R|\\s*bescheid$R)"),
        re("${L}bescheid(?:\\s+(?:sagen|geben))?$R"),
        re("$L(?:dran|daran)\\s+(?:zu\\s+)?denken$R"),
        re("${L}weck(?:e|t|en)?\\s+mich(?:\\s+(?:bitte|auf))*$R"),
        re("${L}stell\\p{L}*\\s+(?:mir\\s+)?(?:bitte\\s+)?(?:den|einen)\\s+wecker(?:\\s+(?:auf|für)$R)?"),
    )
    private val wakeSetTo = re("^(wecker)\\s+(?:auf|für|um)$")
    private val wakeHint = re("${L}weck(?:e|t|en)?\\s+mich$R|${L}stell\\p{L}*\\s+(?:mir\\s+)?(?:bitte\\s+)?(?:den|einen)\\s+wecker$R")

    // "den Schlüssel mitzunehmen", "Brot zu kaufen" after "denk dran": as one would write it down.
    private val zuVerb = re("\\s+zu\\s+(\\p{L}{2,}n)$")
    private val zuInside = re("^(.*\\s)?(ab|an|auf|aus|bei|ein|fest|fort|her|hin|los|mit|nach|rein|raus|runter|rauf|rüber|um|vor|weg|zu|zurück|zusammen|heraus|hinaus|herein|herunter)zu(\\p{L}{2,}n)$")

    // Said along with what is meant: "ich muss zum Zahnarzt", "am Freitag haben wir Besuch".
    private const val OWN_VERBS = "habe|hab|muss|soll|sollte|möchte|will|darf|brauche|brauch|bin|gehe|geh|fahre|fahr"
    private const val OUR_VERBS = "haben|müssen|sollen|sollten|wollen|dürfen|brauchen|sind|gehen|fahren"
    private val leadFiller = re(
        "^(?:also|ja|ähm|äh|und|bitte|dann|noch|mal|notiz|notiere|schreib\\s+auf|merk\\p{L}*\\s+dir(?:\\s+mal)?|da(?=\\s+(?:ist|hab|muss|haben))|es\\s+gibt|gibt\\s+es|" +
            "(?:da\\s+)?ist|ich\\s+(?:glaube|glaub|denke|denk|meine)(?:\\s+dass)?|(?:es|da)(?=\\s+(?:kommt|kommen|beginnt|startet))|" +
            "ich\\s+(?:$OWN_VERBS)|(?:$OWN_VERBS)\\s+ich|wir\\s+(?:$OUR_VERBS)|(?:$OUR_VERBS)\\s+wir)$R[\\s,:]*",
    )
    private val leadArticle = re("^(?:einen|eine|ein|dass|an|ans|daran)$R\\s+")
    // Left over from a day or a time. "An", "ab" and "um" only after a single word: else they belong to the verb ("Ruf Mama an").
    private val tailFiller = re("\\s(?:am|den|dem|gegen|und|bis|von|zwischen|jeweils|spätestens)$|(?<=^[\\p{L}\\d.-]{1,40})\\s(?:um|an|ab)$")

    // "Der Termin beim Hautarzt ist" is what is left of "… ist am 12. Januar".
    private val tailIs = re("^(?!.*$L(?:ob|dass|wenn|was|wie|wo|wer|weil)$R)(.+?)\\s+(?:ist|sind|findet(?:\\s+statt)?)$")

    // "Beim Arbeitsamt sein": where to be says it all.
    private val beingThere = re("^((?:beim|bei|im|in|am|an|auf)\\s+.+)\\s+sein$")

    // "Kommt der Techniker" is what is left of "Morgen kommt der Techniker".
    private val verbFirst = re(
        "^(kommt|kommen|beginnt|beginnen|startet|öffnet|schließt|geht|gehen|fängt|fangen|ruft|rufen|fährt|fahren|fliegt|fliegen|findet|finden|macht|machen|bringt|bringen|holt|holen|" +
            "besucht|besuchen|feiert|feiern|fällt|fallen|endet|liefert|liefern|hat|haben|wird|werden|muss|müssen|braucht|brauchen|spielt|spielen|bleibt|zieht|ziehen)\\s+" +
            "((?:(?:der|die|das|ein|eine|mein|meine|unser|unsere|dein|deine|sein|seine|ihr|ihre)\\s+(?:(?:Frau|Herr|Tante|Onkel|Dr\\.)\\s+)?[\\p{L}\\d.-]+|" +
            "(?-i:(?:(?:Frau|Herr|Tante|Onkel|Oma|Opa|Dr\\.)\\s+)?\\p{Lu})[\\p{L}\\d.-]*))(\\s.*)?$",
    )

    /** The [n]th (or with -1 the last) [weekday] of the month that [first] starts. */
    private fun nthInMonth(first: LocalDate, n: Int, weekday: Int): LocalDate =
        if (n < 0) first.with(TemporalAdjusters.lastInMonth(DayOfWeek.of(weekday)))
        else first.with(TemporalAdjusters.dayOfWeekInMonth(n, DayOfWeek.of(weekday)))

    // Days of the month as words before a month's name ("am ersten Februar", "zehnten Juli"), as typed or
    // as some speech recognition writes them: read as "1. Februar".
    private val ordinalStems = listOf(
        "erst" to 1, "zweit" to 2, "dritt" to 3, "viert" to 4, "fünft" to 5, "sechst" to 6, "siebent" to 7, "siebt" to 7,
        "acht" to 8, "neunt" to 9, "zehnt" to 10, "elft" to 11, "zwölft" to 12, "dreizehnt" to 13, "vierzehnt" to 14,
        "fünfzehnt" to 15, "sechzehnt" to 16, "siebzehnt" to 17, "achtzehnt" to 18, "neunzehnt" to 19, "zwanzigst" to 20,
        "einundzwanzigst" to 21, "zweiundzwanzigst" to 22, "dreiundzwanzigst" to 23, "vierundzwanzigst" to 24,
        "fünfundzwanzigst" to 25, "sechsundzwanzigst" to 26, "siebenundzwanzigst" to 27, "achtundzwanzigst" to 28,
        "neunundzwanzigst" to 29, "dreißigst" to 30, "dreissigst" to 30, "einunddreißigst" to 31, "einunddreissigst" to 31,
    ).sortedByDescending { it.first.length }
    private val ordinalDay = re("$L(${ordinalStems.joinToString("|") { it.first }})(?:e|en|er|em|es)\\s+($MONTHS)$R")

    // "am 1.2" without the dot at the end, as it is often typed; only after "am" and the like, where it is a date.
    private val shortNumeric = re("$L((?:am|den|vom|ab|bis)\\s+)(\\d{1,2})\\.(\\d{1,2})(?![\\d.:]|\\s*uhr)(?![\\p{L}])")

    private fun ordinal(stem: String) = ordinalStems.first { it.first.equals(stem, ignoreCase = true) }.second

    // "am fünften ersten": the 5th of January, day and month both by number.
    private val ordinalPair = run {
        val any = ordinalStems.joinToString("|") { it.first }
        val upTo12 = ordinalStems.filter { it.second <= 12 }.joinToString("|") { it.first }
        re("$L((?:am|den|dem|der|vom|zum|ab)\\s+)($any)(?:en|e|er)\\s+($upTo12)(?:en|e|er)$R")
    }

    // "Freitagabend", "Montagmorgen", "dienstagabends": the day and the part of it.
    private val dayAndPart = re("$L($DAYS)(früh|morgen|vormittag|mittag|nachmittag|abend|nacht)(s?)$R")

    /** Numbers in words up to 59, as hours and minutes: "vierzehn Uhr dreißig". */
    private val clockWords: Map<String, Int> = run {
        val ones = listOf("ein", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun")
        val out = linkedMapOf("null" to 0, "eins" to 1)
        ones.forEachIndexed { i, w -> out[w] = i + 1 }
        listOf("zehn", "elf", "zwölf", "dreizehn", "vierzehn", "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn").forEachIndexed { i, w -> out[w] = i + 10 }
        for ((ten, n) in listOf("zwanzig" to 20, "dreißig" to 30, "dreissig" to 30, "vierzig" to 40, "fünfzig" to 50)) {
            out[ten] = n
            ones.forEachIndexed { i, w -> out[w + "und" + ten] = n + i + 1 }
        }
        out
    }
    private val CLOCK_WORDS = clockWords.keys.sortedByDescending { it.length }.joinToString("|")
    private val wordsBeforeUhr = re("$L($CLOCK_WORDS)(?=\\s+uhr$R)")
    private val wordsAfterUhr = re("(?<=\\duhr |\\d uhr )($CLOCK_WORDS)$R(?!\\s+(?:uhr|$MONTHS))")

    private val weekdayOfRange = run {
        val date = "\\d{1,2}\\.\\s*(?:\\d{1,2}\\.(?:\\s*\\d{4})?|(?:$MONTHS)(?:\\s+\\d{4})?)?"
        val day = "(?:$DAYS)\\s*,?\\s+(?:de[nm]\\s+)?"
        re("(?<![\\p{L}\\d])$day($date)\\s*,?\\s*(?:-|–|bis)\\s+(?:zum\\s+)?(?:$day)($date)\\s*,?")
    }

    // "1430 Uhr", as some speech recognition writes it.
    private val closeClock = re("$L([01]?\\d|2[0-3])([0-5]\\d)(?=\\s*uhr$R)")

    // "Am dritten um halb neun": the 3rd, where nothing follows that it could count ("am dritten Advent").
    private val ordinalAlone = run {
        val any = ordinalStems.joinToString("|") { it.first }
        re("$L((?:am|den|dem|zum|ab)\\s+)($any)(?:en|e)(?=\\s*(?:,|$)|\\s+(?:um|von|gegen|habe?|muss|soll|ist|kommt|geht|gehe)$R)")
    }

    // "Nächsten Dienstag statt Mittwoch": the other day is no part of it.
    private val instead = re("$L(?:an)?statt\\s+(?:am\\s+)?(?:$DAYS|heute|morgen|übermorgen)$R")

    // "Stell einen Timer auf 10 Minuten (für die Eier)": something to be reminded of then.
    private val timer = re(
        "^(?:(?:bitte\\s+)?(?:stelle?|mache?|setze?|starte?)\\s+(?:mir\\s+)?(?:bitte\\s+)?(?:einen?\\s+|den\\s+)?)?(?:timer|kurzzeitwecker|eieruhr)\\s+(?:auf|für|von|mit|in)?\\s*" +
            "((?:eine\\s+)?(?:halbe|viertel|dreiviertel)\\s*stunde|$COUNT\\s+(?:minuten?|min|stunden?|std))$R\\s*(?:(?:für|zum|wegen)\\s+)?(.+)?$",
    )

    /** Dates and times as the rules read them: "am ersten Februar" → "am 1. Februar", "Freitagabend" → "Freitag abend". */
    internal fun plainDates(said: String): String {
        val text = timer.find(said)?.let { m ->
            val time = m.groupValues[1].replace(Regex("(?i)^eine\\b"), "einer").replace(Regex("(?i)\\bhalbe\\b"), "halben")
            "Erinnere mich in ${if (time.startsWith("halben") || time.startsWith("viertel") || time.startsWith("dreiviertel")) "einer " else ""}$time an ${m.groupValues[3].ifEmpty { "Timer" }}"
        } ?: instead.replace(ordinalAlone.replace(said) { m -> "${m.groupValues[1]}${ordinal(m.groupValues[2])}." }, " ")
        val parts = dayAndPart.replace(text) { m ->
            val part = m.groupValues[2].lowercase().let { if (it == "morgen") "morgens" else it }
            m.groupValues[1] + m.groupValues[3] + " " + part
        }.let { t -> Regex("${L}drei\\s+viertel(?=\\s+$HOUR$R)", RegexOption.IGNORE_CASE).replace(t, "dreiviertel") }
        val clocks = wordsBeforeUhr.replace(parts) { m -> clockWords.getValue(m.groupValues[1].lowercase()).toString() }
            .let { t -> closeClock.replace(t) { m -> m.groupValues[1] + ":" + m.groupValues[2] } }
            .let { t -> wordsAfterUhr.replace(t) { m -> clockWords.getValue(m.groupValues[1].lowercase()).toString() } }
            // "Von Montag, 4. Januar, bis Freitag, den 8. Januar": the dates say it all.
            .let { t -> weekdayOfRange.replace(t) { m -> m.groupValues[1] + " bis " + m.groupValues[2] } }
        val pairs = ordinalPair.replace(clocks) { m -> "${m.groupValues[1]}${ordinal(m.groupValues[2])}.${ordinal(m.groupValues[3])}." }
        val words = ordinalDay.replace(pairs) { m -> "${ordinal(m.groupValues[1])}. ${m.groupValues[2]}" }
        return shortNumeric.replace(words) { m ->
            val day = m.groupValues[2].toInt()
            val month = m.groupValues[3].toInt()
            if (day in 1..31 && month in 1..12) "${m.groupValues[1]}$day.$month." else m.value
        }
    }

    /** Whether [text] asks to be reminded of something. */
    fun asksToRemind(text: String): Boolean = reminderHint.containsMatchIn(text)

    fun parse(text: String, now: LocalDateTime): Parsed = read(text, now).parsed

    // "Erinnere mich heute Abend daran, dass …", "… am Donnerstag an den Zahnarzt am Freitag": when, and what about.
    private val hinge = re("${L}erinner\\p{L}*\\s+mich$R.*?(?:$L(?:daran|dran)$R\\s*,?\\s*(?:dass$R)?|$L(?:dass|das(?=\\s+(?:ich|wir)$R))$R|$L(?:an|ans)$R)\\s*")

    private val another = re("(?:,|\\s(?:und|sowie|dann|danach))\\s+(?:dann\\s+)?(?:am|um|den|ab|in|heute|morgen|übermorgen|nächste[nrs]?|jede[nrs]?|$DAYS)$R")

    /**
     * "Erinnere mich heute Abend daran, dass ich morgen um 10 zum Zahnarzt muss": two days in one sentence,
     * the one to ring on and the one it is about, which stays in the text. Null when it is not said so.
     */
    internal fun reminded(plain: String, now: LocalDateTime): Reading? {
        val m = hinge.find(plain) ?: return null
        val about = plain.substring(m.range.last + 1).trim()
        // "… an die Tabletten und am Freitag an den Müll" are two reminders, not one about Friday.
        if (about.isEmpty() || another.containsMatchIn(about) || !read(about, now).daySaid) return null
        val ring = read(plain.substring(0, m.range.last + 1).trim(' ', ',').replace(Regex("[,\\s]+dass?$", RegexOption.IGNORE_CASE), ""), now)
        if (!ring.daySaid || ring.parsed.start == null) return null
        val clause = m.value.trimEnd().lowercase().let { it.endsWith("dass") || it.endsWith("das") }
        val title = if (clause) Wording.clause(about, english = false) else asTask(about.trim(' ', ',', '.', '!'), thing = true)
        return Reading(ring.parsed.copy(title = title.replaceFirstChar { it.uppercase() }), daySaid = true, timeSaid = ring.timeSaid, clockSaid = ring.clockSaid)
    }

    /** [parse], and what of it was said: for a change, "um 10" keeps the day it had. */
    fun read(text: String, now: LocalDateTime): Reading {
        val core = Wording.core(text, english = false)
        val plain = plainDates(core.text)
        reminded(plain, now)?.let { return it }
        // "…, erinnere mich zwei Stunden vorher": when to remind of an appointment, which it stays.
        val ahead = Ahead.take(plain, english = false)
        val w = Work(ahead?.rest ?: plain)
        val whole = w.s
        val morning = morningHint.containsMatchIn(whole)
        val evening = eveningHint.containsMatchIn(whole)
        val isReminder = reminderHint.containsMatchIn(whole)
        var lean = Leaning.of(whole, english = false)
        if (lean == Leaning.NONE && rWorkdays.containsMatchIn(whole)) lean = Leaning.MORNING

        // Colloquial hours ("um 3", "halb drei") usually mean the afternoon.
        fun colloquial(h: Int): Int = lean.hour(h, morning, evening)

        var time: LocalTime? = null
        var endTime: LocalTime? = null
        var date: LocalDate? = null
        var endDate: LocalDate? = null
        var exact: LocalDateTime? = null
        var loose = Loose.NONE
        val today = now.toLocalDate()
        val spokenLoose = if (morning || evening || !lean.mayMean) Loose.NONE else Loose.SPOKEN
        val clockLoose = if (morning || evening || !lean.mayMean) Loose.NONE else Loose.CLOCK

        fun setTime(h: Int, m: Int, how: Loose = Loose.NONE) {
            if (time == null && h in 0..23 && m in 0..59) {
                time = LocalTime.of(h, m)
                loose = how
            }
        }
        fun before(h: Int) = if (h <= 1) 12 else h - 1

        /** The hour and minute "halb drei", "viertel nach acht" or "viertel acht" name, the hour still as said (1 to 12). */
        fun part(word: String, h: Int): Pair<Int, Int> = when (word.lowercase().replace(Regex("\\s+"), " ")) {
            "halb" -> before(h) to 30
            "dreiviertel", "viertel vor" -> before(h) to 45
            "viertel nach" -> h to 15
            // "Viertel acht": a quarter of the way to eight.
            else -> before(h) to 15
        }

        /** The coming [target] weekday, a week ahead when it is today. */
        fun nextWeekday(target: Int): LocalDate {
            var diff = (target - today.dayOfWeek.value + 7) % 7
            if (diff == 0) diff = 7
            return today.plusDays(diff.toLong())
        }

        /** The next [day] of a month from [from] on; when [weekday] is given and fits one of the next two, that one. */
        fun dayOfMonth(day: Int, weekday: Int? = null, from: LocalDate = today.withDayOfMonth(1)): LocalDate? {
            if (day !in 1..31) return null
            val found = mutableListOf<LocalDate>()
            var month = from
            while (found.size < 2 && month.isBefore(today.plusYears(1))) {
                if (day <= month.lengthOfMonth()) month.withDayOfMonth(day).takeIf { !it.isBefore(today) }?.let { found += it }
                month = month.plusMonths(1)
            }
            return found.firstOrNull { weekday == null || it.dayOfWeek.value == weekday } ?: found.firstOrNull()
        }

        /** Start and end, in minutes of the day, of a range like "von 14 bis 16 Uhr 30", picking the shortest sensible reading. */
        fun span(g: List<String>): Pair<Int, Int>? {
            fun end(at: Int): Pair<Int, Int>? {
                val h = num(g[at + 1])?.takeIf { it in 0..24 } ?: return null
                val m = (g[at + 2].ifEmpty { g[at + 4] }).toIntOrNull() ?: 0
                if (m > 59) return null
                return if (g[at].isEmpty()) h to m else part(g[at], h)
            }
            fun readings(c: Pair<Int, Int>): List<Int> =
                if (c.first == 0 || c.first in 13..24) listOf(c.first % 24 * 60 + c.second)
                else listOf(c.first % 12 * 60 + c.second, (c.first % 12 + 12) * 60 + c.second)
            val a = end(1) ?: return null
            val b = end(6) ?: return null
            val prefer = colloquial(a.first) * 60 + a.second
            val from = readings(a)
            var best: Pair<Int, Int>? = null
            var bestScore = Int.MAX_VALUE
            for (s in from) for (e in readings(b)) {
                // Past midnight ("von 22 bis 1 Uhr") only when nothing else fits.
                val over = e <= s && s >= 17 * 60
                val length = if (over) e + 24 * 60 - s else e - s
                if (length <= 0 || length > 12 * 60) continue
                val score = length * 2 + (if (from.size == 1 || s == prefer) 0 else 1) + if (over) 10_000 else 0
                if (score < bestScore) {
                    bestScore = score
                    best = s to e
                }
            }
            return best
        }
        fun setSpan(g: List<String>) {
            val (s, e) = span(g) ?: return
            // A range is an appointment; only "heute von 8 bis 10" in the evening moves it to 20 Uhr.
            val sure = s / 60 >= 13 || s / 60 == 0 || num(g[2]).let { it != null && it >= 13 }
            setTime(s / 60, s % 60, if (sure || morning || evening) Loose.NONE else clockLoose)
            endTime = LocalTime.of(e / 60 % 24, e % 60)
        }

        // How long it takes, before "zwei Stunden" is anything else; used once there is a time to count from.
        val lasts = length.findAll(w.s).firstOrNull { m ->
            m.groupValues[1].isNotEmpty() || m.groupValues[6].isNotEmpty() || afterTime.containsMatchIn(w.s.substring(0, m.range.first))
        }

        // "jeden ersten Montag im Monat", before "jeden zweiten Montag" is taken for every other week.
        var repeat: Repeat? = null
        fun nthDay(n: Int, target: Int, from: LocalDate = today.withDayOfMonth(1)): LocalDate? =
            (0L until 13L).map { nthInMonth(from.plusMonths(it), n, target) }.firstOrNull { !it.isBefore(today) }
        w.take(dNthWeekday)?.let { m ->
            val n = nthWords[m.groupValues[2].lowercase()] ?: return@let
            val target = weekday(m.groupValues[3]) ?: return@let
            date = nthDay(n, target, today.withDayOfMonth(1).let { if (m.groupValues[5].isNotEmpty()) it.plusMonths(1) else it })
            val each = m.groupValues[1].isNotEmpty() || m.groupValues[4].lowercase().let { it.startsWith("jede") || it.startsWith("eines") }
            if (each && m.groupValues[5].isEmpty()) repeat = Repeat(if (n < 0) RepeatUnit.LAST_WEEKDAY else RepeatUnit.NTH_WEEKDAY, 1)
        }
        if (repeat == null) (w.take(rNthMonthly) ?: w.take(rNthAlone))?.let { m ->
            val n = nthWords[m.groupValues[1].lowercase()] ?: return@let
            date = nthDay(n, weekday(m.groupValues[2]) ?: return@let)
            repeat = Repeat(if (n < 0) RepeatUnit.LAST_WEEKDAY else RepeatUnit.NTH_WEEKDAY, 1)
        }
        if (date == null) w.take(dNthInMonth)?.let { m ->
            val n = nthWords[m.groupValues[1].lowercase()] ?: return@let
            val target = weekday(m.groupValues[2]) ?: return@let
            val first = LocalDate.of(today.year, months.indexOf(m.groupValues[3].lowercase()) + 1, 1)
            date = nthInMonth(first, n, target).let { if (it.isBefore(today)) nthInMonth(first.plusYears(1), n, target) else it }
        }

        // Series first, so "jeden Morgen" is not read as "tomorrow".
        var seriesTime: LocalTime? = null
        w.take(rEveryNDay)?.let { m ->
            val n = everyWords[m.groupValues[1].lowercase()] ?: return@let
            val target = weekday(m.groupValues[2]) ?: return@let
            repeat = Repeat(RepeatUnit.WEEK, n)
            if (date == null) date = nextWeekday(target)
        }
        w.take(rEveryN)?.let { m ->
            val n = num(m.groupValues[1]) ?: return@let
            val unit = when (m.groupValues[2].lowercase()) {
                "tage" -> RepeatUnit.DAY
                "wochen" -> RepeatUnit.WEEK
                "monate" -> RepeatUnit.MONTH
                else -> RepeatUnit.YEAR
            }
            // "Alle 14 Tage" is every other week.
            if (n >= 1 && repeat == null) repeat = if (unit == RepeatUnit.DAY && n % 7 == 0) Repeat(RepeatUnit.WEEK, n / 7) else Repeat(unit, n)
        }
        w.take(rEveryNth)?.let { m ->
            val n = everyWords[m.groupValues[1].lowercase()] ?: return@let
            val unit = when (m.groupValues[2].lowercase()) {
                "tag" -> RepeatUnit.DAY
                "woche" -> RepeatUnit.WEEK
                "monat" -> RepeatUnit.MONTH
                else -> RepeatUnit.YEAR
            }
            if (repeat == null) repeat = Repeat(unit, n)
        }
        if (w.take(rWorkdays) != null && repeat == null) repeat = Repeat(RepeatUnit.WORKDAY, 1)
        w.take(rDaily)?.let { m ->
            if (repeat == null) repeat = Repeat(RepeatUnit.DAY, 1)
            seriesTime = when (m.groupValues[1].lowercase().ifEmpty { m.groupValues[2].lowercase() }) {
                "morgen" -> LocalTime.of(8, 0)
                "vormittag" -> LocalTime.of(9, 0)
                "mittag" -> LocalTime.of(12, 0)
                "nachmittag" -> LocalTime.of(15, 0)
                "abend" -> LocalTime.of(19, 0)
                "nacht" -> LocalTime.of(22, 0)
                else -> null
            }
        }
        if (w.take(rWeekly) != null && repeat == null) repeat = Repeat(RepeatUnit.WEEK, 1)
        if (w.take(rMonthly) != null && repeat == null) repeat = Repeat(RepeatUnit.MONTH, 1)
        if (w.take(rYearly) != null && repeat == null) repeat = Repeat(RepeatUnit.YEAR, 1)

        val nextYear = w.take(dNextYear) != null
        fun dayMonth(d: Int, mo: Int, y: Int?): LocalDate? = try {
            if (y != null) LocalDate.of(BirthdayReader.fullYear(y, today), mo, d)
            else if (nextYear) LocalDate.of(today.year + 1, mo, d)
            // The next one; the 29th of February comes in the next leap year.
            else (0..8).asSequence().mapNotNull { runCatching { LocalDate.of(today.year + it, mo, d) }.getOrNull() }.firstOrNull { !it.isBefore(today) }
        } catch (e: Exception) {
            null
        }
        fun monthOf(s: String) = months.indexOf(s.lowercase()) + 1

        /** The day "Anfang", "Mitte" or "Ende" ([which]) of the month beginning on [first] stands for. */
        fun partOfMonth(which: String, first: LocalDate): LocalDate = when (which.lowercase()) {
            "anfang" -> first
            "mitte" -> first.withDayOfMonth(15)
            else -> first.withDayOfMonth(first.lengthOfMonth())
        }
        /** The same in the month [mo] of the year [y], or of the next one still to come. */
        fun partOfNamed(which: String, mo: Int, y: Int?): LocalDate {
            val d = partOfMonth(which, LocalDate.of(y ?: if (nextYear) today.year + 1 else today.year, mo, 1))
            return if (y == null && d.isBefore(today)) partOfMonth(which, LocalDate.of(today.year + 1, mo, 1)) else d
        }

        /** Several days, e.g. a holiday: the end is the next such date, the start the one before it. */
        fun setDays(d1: Int, m1: Int, d2: Int, m2: Int, y: Int?) {
            val last = dayMonth(d2, m2, y) ?: return
            val first = try {
                LocalDate.of(last.year, m1, d1).let { if (it.isAfter(last)) it.minusYears(1) else it }
            } catch (e: Exception) {
                return
            }
            if (first.isBefore(last) && first.plusDays(366).isAfter(last)) {
                date = first
                endDate = last
            }
        }
        // "vom 20. bis 23. Dezember", "vom 28. Dezember bis 3. Januar"
        w.take(dMonthRange)?.let { m ->
            val g = m.groupValues
            val m2 = monthOf(g[4])
            setDays(g[1].toInt(), g[2].takeIf { it.isNotEmpty() }?.let { monthOf(it) } ?: m2, g[3].toInt(), m2, g[5].toIntOrNull())
        }
        // "vom 20.12. bis 3.1."
        if (date == null) w.take(dNumericRange)?.let { m ->
            val g = m.groupValues
            setDays(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toIntOrNull())
        }
        // The end of a series: "jeden Mittwoch … bis Ende März".
        var untilSaid: LocalDate? = null
        if (endDate == null && (repeat != null || everyWeekday.containsMatchIn(w.s))) w.take(rUntil)?.let { m ->
            val s = m.groupValues[1].lowercase()
            val numeric = Regex("^(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*(\\d{2,4}))?$").find(s)
            val named = Regex("^(?:(\\d{1,2})\\.?\\s+|(anfang|mitte|ende)\\s+)?($MONTHS)(?:\\s+(\\d{4}))?$").find(s)
            untilSaid = when {
                numeric != null -> dayMonth(numeric.groupValues[1].toInt(), numeric.groupValues[2].toInt(), numeric.groupValues[3].toIntOrNull())
                named != null && named.groupValues[1].isNotEmpty() -> dayMonth(named.groupValues[1].toInt(), monthOf(named.groupValues[3]), named.groupValues[4].toIntOrNull())
                named != null -> partOfNamed(named.groupValues[2].ifEmpty { "ende" }, monthOf(named.groupValues[3]), named.groupValues[4].toIntOrNull())
                s.contains("jahr") -> LocalDate.of(today.year, 12, 31)
                s.contains("monat") -> partOfMonth("ende", today)
                else -> Holidays.named(s, today, english = false)
            }
        }
        // "Freitag 18 Uhr bis Sonntag 14 Uhr": from one day to another, with a time at both ends.
        var endAt: LocalDateTime? = null
        if (date == null) w.take(dDaysAndTimes) { m ->
            listOf(2, 5).all { m.groupValues[it].toInt() < 24 } && listOf(3, 6).all { (m.groupValues[it].toIntOrNull() ?: 0) < 60 }
        }?.let { m ->
            val g = m.groupValues
            val first = nextWeekday(weekday(g[1]) ?: return@let)
            val to = weekday(g[4]) ?: return@let
            date = first
            setTime(g[2].toInt(), g[3].toIntOrNull() ?: 0)
            endAt = first.plusDays(((to - first.dayOfWeek.value + 7) % 7).toLong()).atTime(g[5].toInt(), g[6].toIntOrNull() ?: 0)
        }
        // "von Montag bis Freitag"
        if (date == null) w.take(dDayRange)?.let { m ->
            val first = nextWeekday(weekday(m.groupValues[1]) ?: return@let)
            val to = weekday(m.groupValues[2]) ?: return@let
            date = first
            endDate = first.plusDays(((to - first.dayOfWeek.value + 7) % 7).toLong()).takeIf { it.isAfter(first) }
        }

        // Ranges before single times, so "von 10 bis 12 Uhr" does not leave half of it behind.
        w.take(tSpan) { span(it.groupValues) != null }?.let { setSpan(it.groupValues) }
        // Without "von", with "Uhr" or minutes ("10 bis 12 Uhr", "14:30-16:00"), or right after the day ("morgen 10 bis 12").
        w.take(tSpanBare) { m ->
            val g = m.groupValues
            val clear = listOf(1, 3, 4, 6, 8, 9).any { g[it].isNotEmpty() } ||
                (dayEnds.containsMatchIn(w.s.substring(0, m.range.first)) && !counted.containsMatchIn(w.s.substring(m.range.last + 1)) && (date != null || saysDay(w.s)))
            clear && span(g) != null
        }?.let { setSpan(it.groupValues) }
        w.take(tClock)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = (m.groupValues[2].ifEmpty { m.groupValues[3] }).toInt()
            if (evening && h in 1..11) setTime(h + 12, min) else setTime(h, min, clockLoose)
        }
        // "zehn nach acht", "fünf vor halb neun", "kurz nach zehn"
        w.take(tNear) { m ->
            val n = num(m.groupValues[2])
            m.groupValues[1].isNotEmpty() || m.groupValues[3].isNotEmpty() || n in listOf(5, 10, 20, 25)
        }?.let { m ->
            val said = num(m.groupValues[6]) ?: return@let
            val (h, min) = if (m.groupValues[5].isEmpty()) said to 0 else part("halb", said)
            // "Kurz nach zehn" is better at ten than too late.
            val n = if (m.groupValues[1].isNotEmpty()) (if (m.groupValues[4].lowercase() == "vor") 5 else 0) else num(m.groupValues[2]) ?: 25
            val at = LocalTime.of(colloquial(h) % 24, min).plusMinutes((if (m.groupValues[4].lowercase() == "vor") -n else n).toLong())
            setTime(at.hour, at.minute, spokenLoose)
        }
        w.take(tPart)?.let { m ->
            val (h, min) = part(m.groupValues[1], num(m.groupValues[2]) ?: return@let)
            setTime(if (h > 12) h else colloquial(h), min, spokenLoose)
        }
        w.take(tUhr)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: 0
            if (evening && h in 1..11) setTime(h + 12, min) else setTime(h % 24, min, clockLoose)
        }
        // A minute before, so it stays on the day that was meant.
        if (w.take(tMidnight) != null) setTime(23, 59)

        // "Freitag in einer Woche" before "Freitag" and "in einer Woche".
        w.take(dWeekFrom)?.let { m ->
            val n = num(m.groupValues[3]) ?: return@let
            // "in acht Tagen" and "in vierzehn Tagen" mean one and two weeks.
            val days = if (m.groupValues[4].lowercase().startsWith("woche")) n * 7L else if (n == 8) 7L else n.toLong()
            val base = when (m.groupValues[1].lowercase()) {
                "heute" -> today
                "morgen" -> today.plusDays(1)
                else -> nextWeekday(weekday(m.groupValues[2]) ?: return@let)
            }
            if (date == null) date = base.plusDays(days)
        }

        if (w.take(dHalfHour) != null) exact = now.plusMinutes(30)
        if (exact == null && w.take(dQuarterHour) != null) exact = now.plusMinutes(15)
        if (exact == null && w.take(dThreeQuarters) != null) exact = now.plusMinutes(45)
        if (exact == null && w.take(dHourAndAHalf) != null) exact = now.plusMinutes(90)
        if (exact == null && date == null && w.take(dHalfYear) != null) date = today.plusMonths(6)
        if (exact == null) w.take(dRelative)?.let { m ->
            val n = (num(m.groupValues[1]) ?: return@let).toLong()
            val unit = m.groupValues[2].lowercase()
            when {
                unit.startsWith("minute") -> exact = now.plusMinutes(n)
                unit.startsWith("stunde") -> exact = now.plusHours(n)
                unit.startsWith("tag") -> date = today.plusDays(n)
                unit.startsWith("woche") -> {
                    val there = today.plusWeeks(n)
                    // "In drei Wochen am Mittwoch": the Wednesday of that week.
                    val day = w.take(dWeekday) { it.groupValues[1].isEmpty() && it.groupValues[3].isEmpty() }?.let { weekday(it.groupValues[2]) }
                    date = if (day == null) there else there.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays((day - 1).toLong())
                }
                unit.startsWith("monat") -> date = today.plusMonths(n)
                else -> date = today.plusYears(n)
            }
        }
        // "in 20 Minuten", "in 2 Stunden": something to be reminded of, not a calendar appointment.
        val soon = exact != null

        if (date == null) w.take(dNumeric)?.let { m ->
            date = dayMonth(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull())
        }
        if (date == null) w.take(dMonthName)?.let { m ->
            date = dayMonth(m.groupValues[1].toInt(), monthOf(m.groupValues[2]), m.groupValues[3].toIntOrNull())
        }
        // "Ende Januar", "Mitte des Monats", "Anfang nächster Woche"
        if (date == null) w.take(dPart)?.let { m ->
            val g = m.groupValues
            val which = g[1].lowercase()
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            fun inWeek(first: LocalDate) = first.plusDays(if (which == "anfang") 0 else if (which == "mitte") 2 else 4)
            date = when {
                g[2].isNotEmpty() -> partOfNamed(which, monthOf(g[2]), g[3].toIntOrNull())
                g[4].isNotEmpty() -> partOfMonth(which, today.withDayOfMonth(1)).let { if (it.isBefore(today)) partOfMonth(which, today.withDayOfMonth(1).plusMonths(1)) else it }
                g[5].isNotEmpty() -> partOfMonth(which, today.withDayOfMonth(1).plusMonths(1))
                g[6].isNotEmpty() -> inWeek(monday).let { if (it.isBefore(today)) (if (which == "ende") today else inWeek(monday.plusWeeks(1))) else it }
                g[7].isNotEmpty() -> inWeek(monday.plusWeeks(1))
                else -> LocalDate.of(today.year, if (which == "anfang") 1 else if (which == "mitte") 6 else 12, if (which == "anfang") 1 else if (which == "mitte") 30 else 31)
                    .let { if (it.isBefore(today)) it.plusYears(1) else it }
            }
        }
        if (date == null) w.take(dMonthEnd)?.let { m ->
            date = if (m.groupValues[1].lowercase() == "jahresende") LocalDate.of(today.year, 12, 31) else partOfMonth("ende", today)
        }
        // "Heiligabend um 17 Uhr", "an Weihnachten"; not when another day is named ("morgen Geschenke für Silvester").
        if (date == null && exact == null && !dToday.containsMatchIn(w.s) && !dTomorrow.containsMatchIn(w.s) && !dDayAfter.containsMatchIn(w.s)) {
            Holidays.find(w.s, today, english = false, timeSaid = time != null)?.let { h ->
                date = h.date
                // "Am Karfreitag" says when; "Silvester Party" is its name as well.
                if (h.said) w.s = w.s.replaceRange(h.range, " ")
            }
        }
        if (date == null && w.take(dDayAfter) != null) date = today.plusDays(2)
        val night = nightHint.containsMatchIn(whole)
        if (date == null && w.take(dToday) != null) date = today
        var morningWord = false
        if (dTomorrow.containsMatchIn(w.s)) {
            w.take(dTomorrow)
            if (date == null) date = today.plusDays(1) else morningWord = true // "heute morgen"
        }
        w.take(dThisWeek)
        // "nächste Woche Mittwoch": the Wednesday in the week after this one; "übernächste Woche" one further.
        var weekdayOnly = false
        if (date == null) w.take(dWeekdayNextWeek)?.let { m ->
            val g = m.groupValues
            val target = weekday(g[2].ifEmpty { g[3] }) ?: return@let
            val further = g[1].ifEmpty { g[4] }.lowercase().startsWith("übernächst")
            date = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays((target - 1).toLong() + if (further) 7 else 0)
        }
        // "Freitag, den 20."
        if (date == null) w.take(dWeekdayDom)?.let { m ->
            val target = weekday(m.groupValues[1]) ?: return@let
            date = dayOfMonth(m.groupValues[2].toInt(), target)
        }
        if (date == null) w.take(dWeekday)?.let { m ->
            val target = weekday(m.groupValues[2]) ?: return@let
            var diff = (target - today.dayOfWeek.value + 7) % 7
            if (diff == 0) diff = 7
            val lead = m.groupValues[1].lowercase()
            if (lead.startsWith("übernächst")) diff += 7
            date = today.plusDays(diff.toLong())
            weekdayOnly = true
            // "jeden Montag", "immer montags", "montags" all mean every week.
            if (repeat == null && (lead == "jeden" || lead == "immer" || m.groupValues[3].isNotEmpty())) {
                repeat = Repeat(RepeatUnit.WEEK, 1)
            }
        }
        if (untilSaid != null) repeat = repeat?.copy(until = untilSaid)
        // "am Wochenende": the coming Saturday; on a weekend itself today, or the following one with "nächstes".
        if (date == null) w.take(dWeekend)?.let { m ->
            val next = m.groupValues[1].lowercase().startsWith("nächst")
            date = if (today.dayOfWeek.value >= 6 && !next) today else today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
        }
        // "am 15.", "jeden Monat am 1.", "am 1. des nächsten Monats", "nächsten Monat am 5.". A number with a dot alone is no day.
        if (date == null) {
            val nextMonth = dNextMonth.containsMatchIn(w.s)
            w.take(dDayOfMonth) { m ->
                m.groupValues[1].isNotEmpty() || m.groupValues[3].isNotEmpty() || repeat?.unit == RepeatUnit.MONTH
            }?.let { m ->
                val further = nextMonth || m.groupValues[3].lowercase().let { it == "nächsten" || it == "kommenden" }
                date = dayOfMonth(m.groupValues[2].toInt(), null, today.withDayOfMonth(1).let { if (further) it.plusMonths(1) else it })
                if (nextMonth) w.take(dNextMonth)
            }
        }
        if (date == null) w.take(dNextWeek)?.let { m ->
            date = today.plusWeeks(if (m.groupValues[1].lowercase().startsWith("übernächst")) 2 else 1)
        }
        if (date == null && w.take(dNextMonth) != null) date = today.plusMonths(1)
        // A weekday said along with a date ("morgen, Freitag") is not part of the title.
        date?.let { d -> w.take(dWeekday) { it.groupValues[1].isEmpty() && weekday(it.groupValues[2]) == d.dayOfWeek.value } }

        // "um 3" without "Uhr": only after dates are out, so "um 10" is not confused with a day.
        if (time == null) w.take(tUm)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            setTime(if (h > 12) h % 24 else colloquial(h), 0, spokenLoose)
        }
        val clockSaid = time != null || exact != null

        // Time-of-day words only count when there is a date or a reminder to attach them to.
        if (date != null || time != null || isReminder || repeat != null) {
            val m = w.take(todWord)
            if (time == null && exact == null) {
                val word = m?.groupValues?.get(1)?.lowercase()
                time = when {
                    word == null -> seriesTime ?: if (morningWord) LocalTime.of(9, 0) else null
                    word == "früh" -> LocalTime.of(8, 0)
                    word == "morgens" || word.startsWith("vormittag") -> LocalTime.of(9, 0)
                    word.startsWith("mittag") -> LocalTime.of(12, 0)
                    word.startsWith("nachmittag") -> LocalTime.of(15, 0)
                    word.startsWith("abend") -> LocalTime.of(19, 0)
                    else -> LocalTime.of(22, 0)
                }
            }
        }
        if (date != null && time == null) w.take(wholeDay)

        val daySaid = date != null || exact != null
        // A series without any date or time starts today as an all-day entry.
        if (repeat != null && date == null && time == null && exact == null) date = today

        // How long: "für zwei Stunden" from the time on, "für drei Tage" from the day on, "für sechs Wochen" for a series.
        if (time != null && endTime == null && endAt == null && lasts != null && w.s.contains(lasts.value)) {
            minutesOf(lasts)?.takeIf { it in 1 until 24 * 60 }?.let { n ->
                w.s = w.s.replaceFirst(lasts.value, " ")
                endTime = time!!.plusMinutes(n.toLong())
            }
        }
        // Counted from the first day, which for a series may only follow from the time (below).
        var daysOn: ((LocalDate) -> LocalDate)? = null
        if (endDate == null && endAt == null && (date != null || repeat != null)) {
            val m = daysLong.find(w.s)
            val n = m?.let { num(it.groupValues[1].ifEmpty { it.groupValues[3] }) }
            if (m != null && n != null && n >= 1 && (repeat != null || time == null)) {
                val unit = m.groupValues[2].ifEmpty { m.groupValues[4] }.lowercase()
                daysOn = { first ->
                    when {
                        unit.startsWith("tag") -> first.plusDays(n.toLong())
                        unit.startsWith("woche") -> first.plusWeeks(n.toLong())
                        else -> first.plusMonths(n.toLong())
                    }.minusDays(1)
                }
                w.s = w.s.replaceRange(m.range, " ")
                if (repeat == null) endDate = daysOn!!(date!!).takeIf { it.isAfter(date) }
            }
        }
        // Several days with a time ("Montag bis Freitag um 8"): on each of them. A series that is said along with them ends there.
        if (endDate != null && (time != null || repeat != null)) {
            repeat = (repeat ?: Repeat(RepeatUnit.DAY, 1)).let { it.copy(until = it.until ?: endDate) }
            endDate = null
        }

        var allDay = false
        var start: LocalDateTime? = exact
        if (start == null && (date != null || time != null)) {
            var t = time
            var d = date
            val clock = now.toLocalTime()
            // "heute um 8" in the evening means 20 Uhr. So does a bare "um 8" once 8 in the morning is over,
            // but not "um 10" or "um 11", which are more often tomorrow morning.
            if (t != null && loose != Loose.NONE && t.hour in 1..11 && (d == null || d == today) && !t.isAfter(clock)) {
                val later = t.plusHours(12)
                val endFits = endTime.let { it == null || it.hour < 12 }
                val meant = d == today || (repeat == null && loose == Loose.SPOKEN && later.hour <= 21)
                if (later.isAfter(clock) && endFits && meant) {
                    t = later
                    d = today
                    endTime = endTime?.plusHours(12)
                }
            }
            // "Heute Nacht um 2" is the night to come.
            if (d == today && t != null && night && t.hour < 6 && !t.isAfter(clock)) d = today.plusDays(1)
            if (d == null) d = if (t != null && t.isAfter(clock)) today else today.plusDays(1)
            // A Monday-to-Friday series starts on a working day.
            if (repeat?.unit == RepeatUnit.WORKDAY) while (d!!.dayOfWeek.value >= 6) d = d.plusDays(1)
            if (t == null) {
                allDay = true
                start = d!!.atStartOfDay()
            } else {
                start = d!!.atTime(t)
            }
        }
        daysOn?.let { last -> if (repeat != null && start != null) repeat = repeat!!.copy(until = repeat!!.until ?: last(start.toLocalDate())) }

        if (start == null) {
            // Just a note, all of it as said, without "Notiz" in front.
            val note = tidy(Wording.note(text, english = false), removeFillers = false).ifEmpty { tidy(text, removeFillers = false) }
            return Reading(Parsed(Kind.NOTE, note.ifEmpty { text.trim() }, null, null, false), false, false)
        }

        val thing = core.thing || (isReminder && remindOf.containsMatchIn(w.s))
        val wakes = wakeHint.containsMatchIn(w.s)
        // "…, dass ich zum Zahnarzt muss": a sentence of its own, told as what is to be done.
        val that = Wording.that(w.s, english = false)?.let { at ->
            Wording.clause(w.s.substring(at.last + 1), english = false).also { w.s = w.s.substring(0, at.first) }
        }
        for (r in reminderPhrases) w.take(r)
        val lead = tidy(w.s, removeFillers = true)
        val bare = when {
            that != null -> listOf(lead, that.replaceFirstChar { it.uppercase() }).filter { it.isNotEmpty() }.joinToString(", ")
            thing || isReminder -> asTask(lead, thing)
            else -> lead
        }.replace(wakeSetTo, "$1")
        val titled = bare.ifEmpty { if (wakes) WAKE_TITLE else "" }
        // Whether a time was said; a reminder without one rings at 9.
        val timeSaid = !allDay
        // Pills, the oven, getting up: rings when it is time, rather than an hour ahead.
        val chore = timeSaid && endTime == null && endAt == null && Leaning.isChore(titled, english = false)
        val kind = if (isReminder || soon || chore) Kind.REMINDER else Kind.APPOINTMENT
        if (kind == Kind.REMINDER && allDay) {
            allDay = false
            start = start.toLocalDate().atTime(9, 0)
        }
        val end = when {
            kind != Kind.APPOINTMENT -> null
            endAt != null -> endAt?.takeIf { it.isAfter(start) }
            // Several days: the end is the start of the last day.
            allDay -> endDate?.atStartOfDay()?.takeIf { it.isAfter(start) }
            // Past midnight: "von 22 bis 1 Uhr".
            else -> endTime?.let { e -> start.toLocalDate().atTime(e).let { if (it.isAfter(start)) it else it.plusDays(1) } }
        }

        val title = titled.ifEmpty { if (kind == Kind.REMINDER) "Erinnerung" else "Termin" }
        // A birthday or anniversary comes back every year, also when that is not said.
        val parsed = Yearly.apply(Parsed(kind, title, start, end, allDay, repeat, ahead?.times), timeSaid)
        return Reading(parsed, daySaid, timeSaid, titleSaid = titled.isNotEmpty(), clockSaid = clockSaid, weekday = weekdayOnly)
    }

    private const val WAKE_TITLE = "Aufstehen"

    /** Whether a day is still named in [s], before the dates are read. */
    private fun saysDay(s: String) = dToday.containsMatchIn(s) || dTomorrow.containsMatchIn(s) || dDayAfter.containsMatchIn(s) || dWeekday.containsMatchIn(s) ||
        dNumeric.containsMatchIn(s) || dMonthName.containsMatchIn(s) || dDayOfMonth.findAll(s).any { it.groupValues[1].isNotEmpty() } || dNextWeek.containsMatchIn(s)

    /** "Zwei Stunden", "eine halbe Stunde", "90 Minuten" and nothing else, in minutes; else null. */
    fun lengthOf(text: String): Int? = length.matchEntire(text.trim())?.let { minutesOf(it) }

    /** The minutes a found [length] stands for. */
    private fun minutesOf(m: MatchResult): Int? {
        val g = m.groupValues
        if (g[2].isNotEmpty()) return if (g[2].lowercase() == "halbe") 30 else 45
        if (g[3].isNotEmpty()) return if (g[3].lowercase().startsWith("drei")) 45 else 15
        val hours = g[5].lowercase().startsWith("st")
        val word = g[4].lowercase().replace(',', '.')
        val half = when (word) {
            "anderthalb", "eineinhalb" -> 1.5
            "zweieinhalb" -> 2.5
            else -> word.toDoubleOrNull() ?: num(word)?.toDouble()
        } ?: return null
        return (half * if (hours) 60 else 1).toInt()
    }

    /** What to do, as one would write it down: "Den Schlüssel mitzunehmen" → "Schlüssel mitnehmen"; a [thing] without its article. */
    private fun asTask(title: String, thing: Boolean): String {
        val verb = zuVerb.replace(title) { m -> " " + m.groupValues[1] }.let { t ->
            if (t != title) t else zuInside.replace(t) { m -> m.groupValues[1] + m.groupValues[2] + m.groupValues[3] }
        }
        val short = if (thing || verb != title) article.replaceFirst(verb, "") else verb
        return short.replaceFirstChar { it.uppercase() }
    }

    private fun tidy(s: String, removeFillers: Boolean): String {
        var t = s.replace(Regex("\\s+"), " ").trim(' ', ',', '.', ';', ':', '!', '?', '-')
        if (removeFillers) {
            repeat(4) {
                t = leadFiller.replaceFirst(t, "").trim(' ', ',', '.', ';', ':', '-')
            }
            t = leadArticle.replaceFirst(Wording.doing(t), "")
            repeat(2) { t = tailFiller.replaceFirst(t, "").trim(' ', ',', '.', ';', ':', '-') }
            if (!Yearly.mentionsDay(t)) verbFirst.find(t)?.let { m -> t = m.groupValues[2] + " " + m.groupValues[1].lowercase() + m.groupValues[3] }
            tailIs.find(t)?.let { m -> t = article.replaceFirst(m.groupValues[1], "") }
            t = beingThere.replace(t, "$1")
        }
        t = t.replace(Regex("\\s+,"), ",").replace(Regex(",(?:\\s*,)+"), ",").replace(Regex("\\s+"), " ").trim()
        return t.replaceFirstChar { it.uppercase() }
    }
}
