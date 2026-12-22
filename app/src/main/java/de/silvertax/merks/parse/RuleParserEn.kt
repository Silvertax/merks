package de.silvertax.merks.parse

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Offline fallback for English: recognises common date, time and repeat phrases with fixed rules,
 * like [RuleParser] does for German. Pure Kotlin, so it can be unit-tested on the JVM.
 */
object RuleParserEn {
    private val months = listOf(
        "january", "february", "march", "april", "may", "june", "july",
        "august", "september", "october", "november", "december",
    )
    private val monthShort = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "jun" to 6, "jul" to 7,
        "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )
    private val weekdays = mapOf(
        "monday" to 1, "tuesday" to 2, "wednesday" to 3, "thursday" to 4,
        "friday" to 5, "saturday" to 6, "sunday" to 7,
    )
    private val numWords = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "fourteen" to 14, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "forty-five" to 45, "sixty" to 60, "ninety" to 90,
    )
    private val everyWords = mapOf(
        "other" to 2, "second" to 2, "2nd" to 2, "third" to 3, "3rd" to 3, "fourth" to 4, "4th" to 4,
    )
    private val nthWords = mapOf(
        "first" to 1, "1st" to 1, "second" to 2, "2nd" to 2, "third" to 3, "3rd" to 3,
        "fourth" to 4, "4th" to 4, "last" to -1,
    )

    /** Regions that write the month first, as in 12/3 for December 3. */
    private val monthFirstRegions = setOf("US", "PH", "PR", "GU", "VI", "AS", "MP", "UM", "FM", "MH", "PW")

    private const val L = "(?<![\\p{L}\\d'])"
    private const val R = "(?![\\p{L}\\d])"
    private const val PRE = "(?:(?:on|at|around|by|for|from|about|this|no\\s+later\\s+than|starting|beginning)\\s+)*"
    private const val HOUR = "(\\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)"
    private const val NUM =
        "\\d{1,3}|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fourteen|fifteen|twenty|thirty|forty-five|forty"
    private const val COUNT = "($NUM)"
    private const val EVERY_N = "(other|second|2nd|third|3rd|fourth|4th|$NUM)"
    private const val AMPM = "(a\\.?\\s?m\\.?|p\\.?\\s?m\\.?)"
    private const val ORD = "(\\d{1,2})(?:st|nd|rd|th)?"

    /** One end of a time range: hour, minutes, am/pm. */
    private const val SPAN =
        "(\\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|noon|midday)" +
            "(?:[:.](\\d{2}))?(?:\\s*$AMPM)?(?:\\s*o'?\\s?clock)?"
    private val MONTHS = (months + monthShort.keys).joinToString("|")
    private val DAYS = weekdays.keys.joinToString("|")

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private fun num(s: String): Int? = s.toIntOrNull() ?: numWords[s.lowercase()]
    private fun month(s: String): Int? = months.indexOf(s.lowercase()).takeIf { it >= 0 }?.plus(1) ?: monthShort[s.lowercase()]
    private fun pm(s: String) = s.lowercase().startsWith("p")
    private fun weekday(s: String): Int? = weekdays[s.lowercase()]

    private class Work(var s: String) {
        /** Finds the first match that [ok] accepts and cuts it out of the text. */
        fun take(r: Regex, ok: (MatchResult) -> Boolean = { true }): MatchResult? {
            val m = r.findAll(s).firstOrNull(ok) ?: return null
            s = s.replaceRange(m.range, " ")
            return m
        }
    }

    /** How sure an hour without am/pm is. A spoken "at 8" may well mean 8 pm once 8 am is over. */
    private enum class Loose { NONE, CLOCK, SPOKEN }

    // Times
    private val tSpan = re("$L(?:from|between)\\s+$SPAN\\s*(?:-|–|to|till|til|until|and)\\s*$SPAN$R")
    private val tSpanBare = re("$L$SPAN\\s*(?:-|–|to|till|til|until)\\s*$SPAN$R")
    private val tClock = re("$L$PRE(\\d{1,2})[:.](\\d{2})(?:\\s*$AMPM)?$R")
    private val tAmPm = re("$L$PRE$HOUR\\s*$AMPM(?![\\p{L}])")
    private val tOclock = re("$L$PRE${HOUR}\\s*o'?\\s?clock$R")
    private val tHalfPast = re("$L${PRE}half\\s+(?:past\\s+)?$HOUR(?:\\s*$AMPM)?$R(?!\\s+(?:hours?|minutes?))")
    private val tQuarter = re("$L$PRE(?:a\\s+)?quarter\\s+(past|after|to|before|of)\\s+$HOUR(?:\\s*$AMPM)?$R")

    // "ten past eight", "five minutes to nine", "shortly after ten", "just before eight"
    private val tNear = re("$L$PRE(?:(shortly|just)|(\\d{1,2}|five|ten|twenty(?:[- ]five)?)(\\s+minutes?)?)\\s+(past|after|to|before|till)\\s+$HOUR(?:\\s*$AMPM)?$R")

    // "at eight thirty", "at two fifteen pm"
    private val minuteWords = mapOf(
        "oh five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "twenty five" to 25, "thirty" to 30,
        "thirty five" to 35, "forty" to 40, "forty five" to 45, "fifty" to 50, "fifty five" to 55,
    )
    private val tWords = re(
        "$L(?:(?:at|around|from|by)\\s+)+(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\s+" +
            "(oh\\s+five|twenty[- ]five|thirty[- ]five|forty[- ]five|fifty[- ]five|ten|fifteen|twenty|thirty|forty|fifty)(?:\\s*$AMPM)?$R(?!\\s+(?:people|dollars|minutes?|hours?))",
    )

    // "Monday 10 to 12 plumber": without "from" or am/pm it is a time only right after the day, and not of something counted.
    private val dayEnds = re("(?:^|$L(?:today|tomorrow|morning|afternoon|evening|weekend|week|(?:$DAYS)s?|$MONTHS|\\d{4}|time)|\\d(?:st|nd|rd|th)?)[\\s,:]*$")
    private val counted = re("^\\s*(?:people|persons|guests|kids|children|pieces?|dollars|euros?|pounds|bucks|percent|%|degrees|kilos?|kg|lbs|minutes?|mins?|hours?|days|weeks|months|years|pages|miles|km|times|x)$R")

    // "for two hours", "lasts 90 minutes", "two hours long"; alone only right after the time.
    private val length = re(
        "$L((?:for|lasts?|lasting|takes?|taking)\\s+)?(?:(?:about|around|roughly)\\s+)?(?:(?:an?\\s+)?(half)\\s+(?:an\\s+)?hour|(an\\s+hour\\s+and\\s+a\\s+half|one\\s+and\\s+a\\s+half\\s+hours)|" +
            "(\\d{1,3}|\\d[.,]5|an?|one|two|three|four|five|six|seven|eight|ten|fifteen|twenty|thirty|forty-five|forty|sixty|ninety)[\\s-]*(hours?|hrs?|minutes?|mins?))(\\s+long)?$R" +
            "(?!\\s+(?:before(?:hand)?|earlier|sooner|later|after|ahead|prior|in\\s+advance|from))",
    )
    private val afterTime = re("(?:$AMPM|\\d:\\d{2}|o'?\\s?clock|$L(?:at|around|past|to)\\s+$HOUR|noon)[\\s,]*$")
    private val daysLong = re("$L(?:for\\s+$COUNT\\s+(days?|weeks?|months?)|$COUNT\\s+(days?|weeks?|months?)\\s+long)$R")
    private val wholeDay = re("$L(?:all[- ]day|the\\s+whole\\s+day)$R")
    private val tNoon = re("$L$PRE(noon|midday|lunchtime)$R")
    private val tMidnight = re("$L$PRE(?:12\\s+)?midnight$R")
    private val tAt = re("${L}(?:at|around)\\s+$HOUR$R")

    // Dates
    private val dHalfHour = re("${L}in\\s+(?:a\\s+)?half\\s+(?:an\\s+)?hour$R")
    private val dQuarterHour = re("${L}in\\s+a\\s+quarter\\s+of\\s+an\\s+hour$R")
    private val dThreeQuarters = re("${L}in\\s+(?:three\\s+quarters|3/4)\\s+of\\s+an\\s+hour$R")
    private val dHourAndAHalf = re("${L}in\\s+(?:an\\s+hour\\s+and\\s+a\\s+half|one\\s+and\\s+a\\s+half\\s+hours)$R")
    private val dHalfYear = re("${L}in\\s+(?:half\\s+a\\s+year|six\\s+months'?\\s+time)$R")
    private val dRelative = re("${L}in\\s+$COUNT\\s+(minutes?|mins?|hours?|days?|weeks?|months?|years?)(?:'?\\s+time)?$R")
    private val dWeekFrom =
        re("$L(?:in\\s+)?(a|one|two|three|four|\\d)\\s+weeks?\\s+from\\s+(today|tomorrow|now|(?:next\\s+|this\\s+)?($DAYS))$R")

    // "Monday in a week", "Monday week"
    private val dDayInWeeks = re("$L$PRE($DAYS)\\s+(?:in\\s+(a|one|two|three|\\d)\\s+weeks?|week)$R")
    private val dWeekAfterNext = re("$L$PRE(?:the\\s+)?week\\s+after\\s+next(?:\\s*,?\\s+(?:on\\s+)?($DAYS))?$R|$L$PRE($DAYS)\\s+(?:in\\s+)?(?:the\\s+)?week\\s+after\\s+next$R")
    private val dThisWeek = re("$L(?:in\\s+)?this\\s+week(?=\\s+(?:on\\s+)?(?:$DAYS)$R)|(?<=$DAYS)\\s+(?:of\\s+)?this\\s+week$R")
    private val dNextYear = re("$L(?:of\\s+)?next\\s+year$R")

    // "End of January", "early next week", "mid-March": a day that stands for it.
    private val dPart = re(
        "$L$PRE(?:(?:at|in|towards)\\s+)?(?:the\\s+)?(beginning|start|early|middle|mid|end|late)[\\s-]*(?:of\\s+|in\\s+)?(?:($MONTHS)\\.?(?:\\s+(\\d{4}))?|(?:the|this)\\s+(month)|next\\s+(month)|" +
            "(?:the|this)\\s+(week)|next\\s+(week)|(?:the|this)\\s+(year))$R",
    )

    // "the last Friday in January"
    private val dNthInMonth = re("$L$PRE(?:the\\s+)?(first|1st|second|2nd|third|3rd|fourth|4th|last)\\s+($DAYS)\\s+(?:in|of)\\s+($MONTHS)$R")

    // "Friday 6 pm to Sunday 2 pm"
    private val dDaysAndTimes = re(
        "$L(?:from\\s+)?($DAYS)\\s+(?:at\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*$AMPM\\s*(?:-|–|to|till|until)\\s*($DAYS)\\s+(?:at\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*$AMPM$R",
    )
    private val dDayMonth = re("$L$PRE(?:the\\s+)?$ORD\\s+(?:of\\s+)?($MONTHS)\\.?(?:,?\\s+(\\d{4}))?$R")
    private val dMonthDay = re("$L$PRE($MONTHS)\\.?\\s+(?:the\\s+)?$ORD(?:,?\\s+(\\d{4}))?$R")
    private val dSlash = re("$L$PRE(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?$R")
    private val dDayRange = re("$L(?:from\\s+)?($DAYS)\\s+(?:to|through|thru|till|until|-|–)\\s+($DAYS)$R")
    private val dMonthDayRange = re(
        "$L(?:from\\s+)?($MONTHS)\\.?\\s+$ORD\\s*(?:to|through|thru|till|until|-|–)\\s*(?:($MONTHS)\\.?\\s+)?$ORD(?:,?\\s+(\\d{4}))?$R",
    )
    private val dDayMonthRange = re(
        "$L(?:from\\s+)?(?:the\\s+)?$ORD(?:\\s+(?:of\\s+)?($MONTHS)\\.?)?\\s*(?:to|through|thru|till|until|-|–)\\s*" +
            "(?:the\\s+)?$ORD\\s+(?:of\\s+)?($MONTHS)\\.?(?:,?\\s+(\\d{4}))?$R",
    )
    private val dDayAfter = re("$L$PRE(?:the\\s+)?day\\s+after\\s+tomorrow$R")
    private val dTonight = re("${L}tonight$R")
    private val dToday = re("$L${PRE}today$R")
    private val dTomorrow = re("$L${PRE}tomorrow$R")
    private val dWeekdayNextWeek = re("$L$PRE(?:($DAYS)\\s+(?:of\\s+)?next\\s+week|next\\s+week(?:\\s+on)?\\s+($DAYS))$R")
    private val dWeekdayDom = re("$L$PRE($DAYS),?\\s+(?:the\\s+(\\d{1,2})(?:st|nd|rd|th)?|(\\d{1,2})(?:st|nd|rd|th))$R")
    private val dWeekday = re("$L$PRE(?:(next|this|coming|every|the)\\s+)?($DAYS)(s?)$R")
    private val dWeekend = re("$L(?:(this|next|on\\s+the|over\\s+the|at\\s+the|the)\\s+)weekend$R")
    private val dNextWeek = re("${L}next\\s+week$R")
    private val dNextMonth = re("${L}next\\s+month$R")
    private val dDayOfMonth = re(
        "$L(on\\s+)?(the\\s+)?(\\d{1,2})(st|nd|rd|th)?(?:\\s+of\\s+(the|this|next)\\s+month)?$R" +
            "(?!\\s+(?:times?|floor|dose|round|place|grade|try|attempt|chance|birthday|anniversary|row|lesson|" +
            "session|visit|street|avenue|day|week|month|year|century|edition)$R)",
    )
    private val dNthWeekday = re(
        "$L$PRE(?:(every|each)\\s+)?(?:the\\s+)?(first|1st|second|2nd|third|3rd|fourth|4th|last)\\s+($DAYS)\\s+(?:of|in)\\s+" +
            "(?:(the|every|each|this|next|a)\\s+)?month$R",
    )
    private val rNthAlone = re("$L$PRE(?:every|each)\\s+(first|1st|last)\\s+($DAYS)$R")
    private val rNthMonthly = re("$L(?:every\\s+month|monthly|once\\s+a\\s+month)\\s+on\\s+the\\s+(first|1st|second|2nd|third|3rd|fourth|4th|last)\\s+($DAYS)$R")
    private val thisPartOfDay = re("${L}this\\s+(?:morning|afternoon|evening)$R")

    // Repeats
    private val rEveryNDay = re("$L(?:every|each)\\s+$EVERY_N\\s+($DAYS)s?$R")
    private val rDaily = re("$L(?:every\\s+day|each\\s+day|daily|every\\s+(morning|evening|night))$R")
    private val rEveryN = re("${L}every\\s+$EVERY_N\\s+(days?|weeks?|months?|years?)$R")
    private val rWorkdays = re(
        "$L(?:(?:every|each)\\s+(?:week\\s?day|work\\s?day|working\\s+day|business\\s+day)|" +
            "(?:on\\s+)?(?:week\\s?days|work\\s?days|working\\s+days|business\\s+days)|" +
            "(?:(?:every|each)\\s+(?:from\\s+)?monday|(?:on\\s+)?mondays)\\s+(?:to|through|thru|till|until|-|–)\\s+fridays?)$R",
    )
    /** "Every Monday", "Mondays": a series, found with its weekday further below. */
    private val everyWeekday = re("$L(?:(?:every|each)\\s+(?:$DAYS)|(?:$DAYS)s)$R")
    private val rWeekly = re("$L(?:(?:once|1x)\\s+(?:a|per|every)\\s+week|every\\s+week|each\\s+week|weekly)$R")
    private val rMonthly = re("$L(?:(?:once|1x)\\s+(?:a|per|every)\\s+month|(?:of\\s+)?(?:every|each)\\s+month|monthly)$R")
    private val rYearly = re("$L(?:(?:once|1x)\\s+(?:a|per|every)\\s+year|every\\s+year|each\\s+year|yearly|annually)$R")

    // The end of a series: "until the end of March", "until March 31", "till Christmas".
    private val rUntil = re(
        "$L(?:until|till|til|through|thru)\\s+(?:and\\s+including\\s+)?((?:(?:the\\s+)?(?:beginning|start|middle|end)\\s+of\\s+|mid[- ])?(?:$MONTHS)(?:\\.?\\s+(?:the\\s+)?\\d{1,2}(?:st|nd|rd|th)?)?(?:,?\\s+\\d{4})?|" +
            "(?:the\\s+)?\\d{1,2}(?:st|nd|rd|th)?\\s+(?:of\\s+)?(?:$MONTHS)(?:\\s+\\d{4})?|\\d{1,2}/\\d{1,2}(?:/\\d{2,4})?|(?:the\\s+)?end\\s+of\\s+(?:the|this)\\s+(?:year|month)|" +
            "christmas(?:\\s+eve)?|new\\s+year[’']?s(?:\\s+(?:eve|day))?|easter|thanksgiving)$R",
    )

    private val todWord = re("$L(?:in\\s+the\\s+|this\\s+|at\\s+)?(early|morning|afternoon|evening|night)$R(?!\\s+(?:shift|school|class|course|market|run|walk|train|bus|news|show|flight)$R)")
    private val morningHint = re("$L(?:early|morning|a\\.?\\s?m\\.?)$R")
    private val eveningHint = re("$L(?:afternoon|evening|tonight|night|p\\.?\\s?m\\.?)$R")

    private val nightHint = re("${L}(?:tonight|night)$R")

    private val reminderHint = re(
        "${L}remind(?:er)?$R|^remember$R|^(?:tell\\s+me|let\\s+me\\s+know)$R|${L}(?:don['’]?t|do\\s+not)\\s+let\\s+me\\s+forget$R|${L}don['’]?t\\s+forget$R|${L}do\\s+not\\s+forget$R|${L}remember\\s+to$R|${L}wake\\s+me(?:\\s+up)?$R|${L}set\\s+(?:me\\s+)?(?:an|the|my)\\s+alarm$R",
    )

    /** "Remind me about …": what follows is a thing, without its article. */
    private val remindOf = re("(?:^remember(?=\\s+(?:the|my|our|your)$R)|${L}(?:remind\\s+me|(?:a\\s+)?reminder)\\s+(?:about|of)$R)")
    private val article = re("^(?:the|an?|some)$R\\s+")
    private val wakeHint = re("${L}wake\\s+me(?:\\s+up)?$R|${L}set\\s+(?:me\\s+)?(?:an|the|my)\\s+alarm$R")
    private val reminderPhrases = listOf(
        re("$L(?:please\\s+)?(?:can|could|would)\\s+you\\s+(?:please\\s+)?remind\\s+me(?:\\s+(?:to|about|of|that))?$R"),
        re("$L(?:please\\s+)?remind\\s+me(?:\\s+(?:to|about|of|that))?$R"),
        re("$L(?:please\\s+)?(?:don['’]?t|do\\s+not)\\s+(?:let\\s+me\\s+)?forget(?:\\s+(?:to|about|that))?$R"),
        re("${L}remember\\s+to$R"),
        re("^\\s*remember$R"),
        re("^\\s*(?:tell\\s+me|let\\s+me\\s+know)(?:\\s+that)?$R"),
        re("$L(?:a\\s+)?reminder(?:\\s+(?:to|about|for))?$R"),
        re("$L(?:please\\s+)?wake\\s+me(?:\\s+up)?$R"),
        re("${L}set\\s+(?:me\\s+)?(?:an|the|my)\\s+alarm(?:\\s+(?:for|at|to))?$R"),
    )

    /** "I have to be at the dentist": where to be says it all. */
    private const val BE = "(?:\\s+be(?=\\s+(?:at|in|on)$R))?"
    private val leadFiller = re(
        "^(?:so|okay|ok|um|uh|and|then|please|note|make\\s+a\\s+note|write\\s+down|" +
            "(?:i|we)\\s+(?:think|believe|guess)(?:\\s+that)?|(?:i|we)(?:\\s+(?:still|also|really))?\\s+(?:have|need|must|should|ought|want|got)(?:\\s+to)?$BE|(?:i|we)['’]ve\\s+got(?:\\s+to)?$BE|" +
            "(?:i|we)['’]d\\s+like\\s+to$BE|(?:i['’]m|i\\s+am|we['’]re|we\\s+are)(?:\\s+(?:going|supposed|meant)\\s+to)?$BE|(?:i|we)(?:['’]ll|\\s+will|\\s+shall)?$BE|there\\s+is|is(?=\\s+(?:the|my)\\s+\\p{L}+$)|there['’]s)$R[\\s,:]*",
    )
    private val leadArticle = re("^(?:a|an|to|that|about)$R\\s+")
    // Left over from a day or a time. "On", "in" and "by" may belong to the verb: "turn the heating on".
    private val tailFiller = re(
        "\\s(?:at\\s+the\\s+latest|at|and|for|from|between|of|the)$|" +
            "(?<!^(?:turn|switch|put|hand|fill|bring|check|log|sign|plug|let|come|go|drop|get|try|move|keep|leave)$R[^,]{0,60})\\s(?:on|in|by)$",
    )

    // "The appointment with the skin doctor is" is what is left of "… is on January 12".
    private val tailIs = re("^(?!.*$L(?:if|whether|when|what|how|where|who|because)$R)(.+?)\\s+(?:is|are|takes\\s+place)$")

    // "Set a timer for 10 minutes (for the eggs)": something to be reminded of then.
    private val timer = re(
        "^(?:(?:please\\s+)?(?:set|start)\\s+(?:me\\s+)?(?:an?\\s+|the\\s+)?)?timer\\s+(?:for|to|in)?\\s*((?:half\\s+an|an?|$COUNT)\\s+(?:minutes?|mins?|hours?))$R\\s*(?:for\\s+)?(.+)?$",
    )

    /** Whether "11/12" means 12 November where the phone is set up, as in the USA. */
    internal fun monthFirstHere() = Locale.getDefault().country.uppercase() in monthFirstRegions

    /** The [n]th (or with -1 the last) [weekday] of the month that [first] starts. */
    private fun nthInMonth(first: LocalDate, n: Int, weekday: Int): LocalDate =
        if (n < 0) first.with(TemporalAdjusters.lastInMonth(DayOfWeek.of(weekday)))
        else first.with(TemporalAdjusters.dayOfWeekInMonth(n, DayOfWeek.of(weekday)))

    // Days of the month as words next to a month's name ("the first of February", "February first"), as
    // typed or as some speech recognition writes them: read as "1st of February", "February 1st".
    private val ordinalWords = run {
        val units = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth")
        val teens = listOf(
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth",
        )
        val words = mutableListOf<Pair<String, Int>>()
        units.forEachIndexed { i, w -> words += w to i + 1 }
        teens.forEachIndexed { i, w -> words += w to i + 10 }
        words += "twentieth" to 20
        units.forEachIndexed { i, w -> words += "twenty[- ]?$w" to 21 + i }
        words += "thirtieth" to 30
        words += "thirty[- ]?first" to 31
        words.sortedByDescending { it.first.length }
    }
    private val ORDINALS = ordinalWords.joinToString("|") { it.first }
    private val ordinalOfMonth = re("$L($ORDINALS)(\\s+of\\s+(?:$MONTHS)\\.?)$R")
    private val monthOrdinal = re("$L((?:$MONTHS)\\.?\\s+(?:the\\s+)?)($ORDINALS)$R")

    /** "On the third at half past eight": the 3rd, where nothing follows that it could count. */
    private val ordinalAlone = re("$L(on\\s+the\\s+)($ORDINALS)(?=\\s*(?:,|$)|\\s+(?:at|from|around|by)$R)")

    private fun ordinalNumber(word: String): String {
        val n = ordinalWords.first { Regex(it.first, RegexOption.IGNORE_CASE).matches(word) }.second
        val suffix = when {
            n in 11..13 -> "th"
            n % 10 == 1 -> "st"
            n % 10 == 2 -> "nd"
            n % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$n$suffix"
    }

    /** Dates written in words, as the rules read them: "the first of February" → "the 1st of February". */
    internal fun plainDates(said: String): String {
        val text = timer.find(said)?.let { m -> "Remind me in ${m.groupValues[1]} about ${m.groupValues.last().ifEmpty { "timer" }}" }
            ?: ordinalAlone.replace(said) { m -> m.groupValues[1] + ordinalNumber(m.groupValues[2]) }
        val before = ordinalOfMonth.replace(text) { m -> ordinalNumber(m.groupValues[1]) + m.groupValues[2] }
        return monthOrdinal.replace(before) { m -> m.groupValues[1] + ordinalNumber(m.groupValues[2]) }
    }

    /** Whether [text] asks to be reminded of something. */
    fun asksToRemind(text: String): Boolean = reminderHint.containsMatchIn(text)

    fun parse(text: String, now: LocalDateTime, monthFirst: Boolean = monthFirstHere()): Parsed = read(text, now, monthFirst).parsed

    // "Remind me tonight that …", "… on Thursday to buy a present for the party on Saturday": when, and what about.
    private val hinge = re("${L}remind\\s+me$R.*?$L(?:that|to|about|of)$R\\s*")

    private val another = re("(?:,|\\s(?:and|then))\\s+(?:then\\s+)?(?:on|at|in|today|tonight|tomorrow|next|every|$DAYS)$R")

    /**
     * "Remind me tonight that the bins go out tomorrow": two days in one sentence, the one to ring on and
     * the one it is about, which stays in the text. Null when it is not said so.
     */
    internal fun reminded(plain: String, now: LocalDateTime, monthFirst: Boolean): Reading? {
        val m = hinge.find(plain) ?: return null
        val about = plain.substring(m.range.last + 1).trim()
        // "… about the pills and on Friday about the trash" are two reminders, not one about Friday.
        if (about.isEmpty() || another.containsMatchIn(about) || !read(about, now, monthFirst).daySaid) return null
        val ring = read(plain.substring(0, m.range.last + 1).trim(), now, monthFirst)
        if (!ring.daySaid || ring.parsed.start == null) return null
        val title = article.replaceFirst(leadFiller.replaceFirst(about.trim(' ', ',', '.', '!'), ""), "")
        return Reading(ring.parsed.copy(title = title.replaceFirstChar { it.uppercase() }), daySaid = true, timeSaid = ring.timeSaid, clockSaid = ring.clockSaid)
    }

    /** [parse], and what of it was said: for a change, "at 10" keeps the day it had. */
    fun read(text: String, now: LocalDateTime, monthFirst: Boolean = monthFirstHere()): Reading {
        val core = Wording.core(text, english = true)
        val plain = plainDates(core.text)
        reminded(plain, now, monthFirst)?.let { return it }
        // "…, remind me two hours before": when to remind of an appointment, which it stays.
        val ahead = Ahead.take(plain, english = true)
        val w = Work(ahead?.rest ?: plain)
        val whole = w.s
        val morning = morningHint.containsMatchIn(whole)
        val evening = eveningHint.containsMatchIn(whole)
        val isReminder = reminderHint.containsMatchIn(whole)
        var lean = Leaning.of(whole, english = true)
        if (lean == Leaning.NONE && rWorkdays.containsMatchIn(whole)) lean = Leaning.MORNING

        // Spoken hours like "at 3" usually mean the afternoon.
        fun colloquial(h: Int): Int = lean.hour(h, morning, evening)
        fun withAmPm(h: Int, ampm: String): Int = when {
            pm(ampm) && h in 1..11 -> h + 12
            !pm(ampm) && h == 12 -> 0
            else -> h
        }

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

        /** The hour [h] with [ampm], or without it as people mean it. */
        fun hour(h: Int, ampm: String) = if (ampm.isNotEmpty()) withAmPm(h, ampm) else colloquial(h)
        fun how(ampm: String) = if (ampm.isNotEmpty()) Loose.NONE else spokenLoose

        /** The coming [target] weekday, a week ahead when it is today. */
        fun nextWeekday(target: Int, from: LocalDate = today): LocalDate {
            var diff = (target - from.dayOfWeek.value + 7) % 7
            if (diff == 0) diff = 7
            return from.plusDays(diff.toLong())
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

        /** Start and end of a range like "from 2 to 4 pm", picking the shortest sensible reading. */
        fun span(g: List<String>, at: Int): Pair<Int, Int>? {
            fun hours(word: String, ampm: String): List<Int>? {
                val lower = word.lowercase()
                if (lower == "noon" || lower == "midday") return listOf(12)
                val h = num(lower) ?: return null
                return when {
                    ampm.isNotEmpty() -> if (h in 1..12) listOf(withAmPm(h, ampm)) else null
                    h == 0 || h in 13..23 -> listOf(h)
                    h in 1..12 -> listOf(h % 12, h % 12 + 12)
                    else -> null
                }
            }
            val from = hours(g[at], g[at + 2]) ?: return null
            val to = hours(g[at + 3], g[at + 5]) ?: return null
            val m1 = g[at + 1].toIntOrNull() ?: 0
            val m2 = g[at + 4].toIntOrNull() ?: 0
            if (m1 > 59 || m2 > 59) return null
            val prefer = num(g[at])?.let { colloquial(it) }
            var best: Pair<Int, Int>? = null
            var bestScore = Int.MAX_VALUE
            for (a in from) for (b in to) {
                val s = a * 60 + m1
                val e = b * 60 + m2
                // Past midnight ("from 10 pm to 1 am") only when nothing else fits.
                val over = e <= s && s >= 17 * 60
                val length = if (over) e + 24 * 60 - s else e - s
                if (length <= 0 || length > 12 * 60) continue
                val score = length * 2 + (if (from.size == 1 || a == prefer) 0 else 1) + if (over) 10_000 else 0
                if (score < bestScore) {
                    bestScore = score
                    best = s to e
                }
            }
            return best
        }
        fun setSpan(g: List<String>, at: Int) {
            val (s, e) = span(g, at) ?: return
            // A range is an appointment; only "today from 8 to 10" in the evening moves it to 8 pm.
            val sure = g[at + 2].isNotEmpty() || g[at + 5].isNotEmpty() || s / 60 >= 13 || s / 60 == 0
            setTime(s / 60, s % 60, if (sure || morning || evening) Loose.NONE else clockLoose)
            endTime = LocalTime.of(e / 60, e % 60)
        }

        // How long it takes, before "two hours" is anything else; used once there is a time to count from.
        val lasts = length.findAll(w.s).firstOrNull { m ->
            m.groupValues[1].isNotEmpty() || m.groupValues[6].isNotEmpty() || afterTime.containsMatchIn(w.s.substring(0, m.range.first))
        }

        // "every first Monday of the month", before the repeats take "of every month" for a plain monthly series.
        var repeat: Repeat? = null
        fun nthDay(n: Int, target: Int, from: LocalDate = today.withDayOfMonth(1)): LocalDate? =
            (0L until 13L).map { nthInMonth(from.plusMonths(it), n, target) }.firstOrNull { !it.isBefore(today) }
        w.take(dNthWeekday)?.let { m ->
            val n = nthWords[m.groupValues[2].lowercase()] ?: return@let
            val target = weekday(m.groupValues[3]) ?: return@let
            val month = m.groupValues[4].lowercase()
            date = nthDay(n, target, today.withDayOfMonth(1).let { if (month == "next") it.plusMonths(1) else it })
            if (m.groupValues[1].isNotEmpty() || month == "every" || month == "each") repeat = Repeat(if (n < 0) RepeatUnit.LAST_WEEKDAY else RepeatUnit.NTH_WEEKDAY, 1)
        }
        if (repeat == null) (w.take(rNthMonthly) ?: w.take(rNthAlone))?.let { m ->
            val n = nthWords[m.groupValues[1].lowercase()] ?: return@let
            date = nthDay(n, weekday(m.groupValues[2]) ?: return@let)
            repeat = Repeat(if (n < 0) RepeatUnit.LAST_WEEKDAY else RepeatUnit.NTH_WEEKDAY, 1)
        }
        if (date == null) w.take(dNthInMonth)?.let { m ->
            val n = nthWords[m.groupValues[1].lowercase()] ?: return@let
            val target = weekday(m.groupValues[2]) ?: return@let
            val first = LocalDate.of(today.year, month(m.groupValues[3]) ?: return@let, 1)
            date = nthInMonth(first, n, target).let { if (it.isBefore(today)) nthInMonth(first.plusYears(1), n, target) else it }
        }

        // Repeats first, so "every evening" is not read as just "evening".
        var seriesTime: LocalTime? = null
        w.take(rEveryNDay)?.let { m ->
            val n = everyWords[m.groupValues[1].lowercase()] ?: num(m.groupValues[1]) ?: return@let
            val target = weekday(m.groupValues[2]) ?: return@let
            if (n >= 1) {
                repeat = Repeat(RepeatUnit.WEEK, n)
                if (date == null) date = nextWeekday(target)
            }
        }
        w.take(rEveryN)?.let { m ->
            val n = everyWords[m.groupValues[1].lowercase()] ?: num(m.groupValues[1]) ?: return@let
            val unit = when (m.groupValues[2].lowercase().removeSuffix("s")) {
                "day" -> RepeatUnit.DAY
                "week" -> RepeatUnit.WEEK
                "month" -> RepeatUnit.MONTH
                else -> RepeatUnit.YEAR
            }
            if (n >= 1 && repeat == null) repeat = Repeat(unit, n)
        }
        if (w.take(rWorkdays) != null && repeat == null) repeat = Repeat(RepeatUnit.WORKDAY, 1)
        w.take(rDaily)?.let { m ->
            if (repeat == null) repeat = Repeat(RepeatUnit.DAY, 1)
            when (m.groupValues[1].lowercase()) {
                "morning" -> seriesTime = LocalTime.of(8, 0)
                "evening" -> seriesTime = LocalTime.of(19, 0)
                "night" -> seriesTime = LocalTime.of(22, 0)
            }
        }
        if (w.take(rWeekly) != null && repeat == null) repeat = Repeat(RepeatUnit.WEEK, 1)
        if (w.take(rMonthly) != null && repeat == null) repeat = Repeat(RepeatUnit.MONTH, 1)
        if (w.take(rYearly) != null && repeat == null) repeat = Repeat(RepeatUnit.YEAR, 1)

        val nextYear = w.take(dNextYear) != null
        fun dayMonth(d: Int, mo: Int, y: Int?): LocalDate? = try {
            if (y != null) LocalDate.of(BirthdayReader.fullYear(y, today), mo, d)
            else if (nextYear) LocalDate.of(today.year + 1, mo, d)
            // The next one; February 29 comes in the next leap year.
            else (0..8).asSequence().mapNotNull { runCatching { LocalDate.of(today.year + it, mo, d) }.getOrNull() }.firstOrNull { !it.isBefore(today) }
        } catch (e: Exception) {
            null
        }

        /** The day the [which] part ("beginning", "mid", "end") of the month beginning on [first] stands for. */
        fun partOfMonth(which: String, first: LocalDate): LocalDate = when (which.lowercase()) {
            "beginning", "start", "early" -> first
            "middle", "mid" -> first.withDayOfMonth(15)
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
        // "December 20 to 23", "Dec 28 - Jan 3", "the 20th to the 23rd of December"
        w.take(dMonthDayRange)?.let { m ->
            val g = m.groupValues
            val m1 = month(g[1]) ?: return@let
            setDays(g[2].toInt(), m1, g[4].toInt(), g[3].takeIf { it.isNotEmpty() }?.let { month(it) } ?: m1, g[5].toIntOrNull())
        }
        if (date == null) w.take(dDayMonthRange)?.let { m ->
            val g = m.groupValues
            val m2 = month(g[4]) ?: return@let
            setDays(g[1].toInt(), g[2].takeIf { it.isNotEmpty() }?.let { month(it) } ?: m2, g[3].toInt(), m2, g[5].toIntOrNull())
        }
        // The end of a series: "every Wednesday … until the end of March".
        var untilSaid: LocalDate? = null
        if (endDate == null && (repeat != null || everyWeekday.containsMatchIn(w.s))) w.take(rUntil)?.let { m ->
            val s = m.groupValues[1].lowercase()
            val slash = Regex("^(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?$").find(s)
            val named = Regex("($MONTHS)").find(s)?.value?.let { month(it) }
            val day = Regex("(?<!\\d)(\\d{1,2})(?!\\d)").find(s)?.value?.toInt()
            val year = Regex("\\d{4}").find(s)?.value?.toInt()
            untilSaid = when {
                slash != null -> {
                    val (a, b) = slash.groupValues[1].toInt() to slash.groupValues[2].toInt()
                    val (mo, d) = if (a > 12 || (b <= 12 && !monthFirst)) b to a else a to b
                    dayMonth(d, mo, slash.groupValues[3].toIntOrNull())
                }
                named != null && day != null -> dayMonth(day, named, year)
                named != null -> partOfNamed(Regex("beginning|start|middle|mid|end").find(s)?.value ?: "end", named, year)
                s.contains("end") && s.endsWith("year") -> LocalDate.of(today.year, 12, 31)
                s.contains("end") && s.endsWith("month") -> partOfMonth("end", today)
                else -> Holidays.named(s, today, english = true, region = Locale.getDefault().country)
            }
        }
        // "Friday 6 pm to Sunday 2 pm": from one day to another, with a time at both ends.
        var endAt: LocalDateTime? = null
        if (date == null) w.take(dDaysAndTimes) { m ->
            listOf(2, 6).all { m.groupValues[it].toInt() in 1..12 } && listOf(3, 7).all { (m.groupValues[it].toIntOrNull() ?: 0) < 60 }
        }?.let { m ->
            val g = m.groupValues
            val first = nextWeekday(weekday(g[1]) ?: return@let)
            val to = weekday(g[5]) ?: return@let
            date = first
            setTime(withAmPm(g[2].toInt(), g[4]), g[3].toIntOrNull() ?: 0)
            endAt = first.plusDays(((to - first.dayOfWeek.value + 7) % 7).toLong()).atTime(withAmPm(g[6].toInt(), g[8]), g[7].toIntOrNull() ?: 0)
        }
        // "Monday to Friday"
        if (date == null) w.take(dDayRange)?.let { m ->
            val first = nextWeekday(weekday(m.groupValues[1]) ?: return@let)
            val to = weekday(m.groupValues[2]) ?: return@let
            date = first
            endDate = first.plusDays(((to - first.dayOfWeek.value + 7) % 7).toLong()).takeIf { it.isAfter(first) }
        }

        // Ranges before single times, so "from 10 to 12" does not leave half of it behind.
        w.take(tSpan) { span(it.groupValues, 1) != null }?.let { setSpan(it.groupValues, 1) }
        // Without "from", only when am/pm or minutes make it clear ("ten to twelve" is 11:50), or in digits
        // right after the day ("tomorrow 10 to 12").
        w.take(tSpanBare) { m ->
            val g = m.groupValues
            val clear = listOf(2, 3, 5, 6).any { g[it].isNotEmpty() } ||
                (g[1].all { it.isDigit() } && g[4].all { it.isDigit() } && dayEnds.containsMatchIn(w.s.substring(0, m.range.first)) &&
                    !counted.containsMatchIn(w.s.substring(m.range.last + 1)) && (date != null || saysDay(w.s)))
            clear && span(g, 1) != null
        }?.let { setSpan(it.groupValues, 1) }
        w.take(tClock)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            val ampm = m.groupValues[3]
            when {
                ampm.isNotEmpty() -> setTime(withAmPm(h, ampm), min)
                evening && h in 1..11 -> setTime(h + 12, min)
                // "at 3:15" is in the afternoon; nobody means 3:15 at night without saying so.
                h in 1..5 && !morning && lean != Leaning.EARLY -> setTime(h + 12, min)
                else -> setTime(h, min, if (morning) Loose.NONE else clockLoose)
            }
        }
        w.take(tWords)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            val min = minuteWords[m.groupValues[2].lowercase().replace('-', ' ').replace(Regex("\\s+"), " ")] ?: return@let
            setTime(hour(h, m.groupValues[3]), min, how(m.groupValues[3]))
        }
        // "ten past eight", "shortly after ten", "just before eight"
        w.take(tNear) { m ->
            // "10 to 12" in digits may be pages or people; "ten to twelve" and "at 10 to 12" are the time.
            val digits = m.groupValues[2].firstOrNull()?.isDigit() == true && m.groupValues[3].isEmpty() && m.groupValues[4].lowercase() in listOf("to", "till", "before")
            if (digits && !Regex("^(?:at|around|by)\\s", RegexOption.IGNORE_CASE).containsMatchIn(m.value)) return@take false
            m.groupValues[1].isNotEmpty() || m.groupValues[3].isNotEmpty() || num(m.groupValues[2].lowercase().replace("twenty five", "twenty-five")).let { it == null || it in listOf(5, 10, 20, 25) }
        }?.let { m ->
            val h = num(m.groupValues[5]) ?: return@let
            val back = m.groupValues[4].lowercase() in listOf("to", "before", "till")
            // "Shortly after ten" is better at ten than too late.
            val n = if (m.groupValues[1].isNotEmpty()) (if (back) 5 else 0) else num(m.groupValues[2]) ?: 25
            val at = LocalTime.of(hour(h, m.groupValues[6]) % 24, 0).plusMinutes((if (back) -n else n).toLong())
            setTime(at.hour, at.minute, how(m.groupValues[6]))
        }
        w.take(tAmPm)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            setTime(withAmPm(h, m.groupValues[2]), 0)
        }
        w.take(tQuarter)?.let { m ->
            val h = num(m.groupValues[2]) ?: return@let
            when (m.groupValues[1].lowercase()) {
                "past", "after" -> setTime(hour(h, m.groupValues[3]), 15, how(m.groupValues[3]))
                else -> setTime(hour(if (h - 1 == 0) 12 else h - 1, m.groupValues[3]), 45, how(m.groupValues[3]))
            }
        }
        // "half past eight", and "half eight" as in Britain.
        w.take(tHalfPast)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            setTime(hour(h, m.groupValues[2]), 30, how(m.groupValues[2]))
        }
        w.take(tOclock)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            setTime(colloquial(h), 0, spokenLoose)
        }
        if (w.take(tNoon) != null) setTime(12, 0)
        // A minute before, so it stays on the day that was meant.
        if (w.take(tMidnight) != null) setTime(23, 59)

        // "a week from Friday", "Monday in a week" before "Friday" and "in a week".
        w.take(dWeekFrom)?.let { m ->
            val n = num(m.groupValues[1]) ?: return@let
            val base = when (m.groupValues[2].lowercase()) {
                "today", "now" -> today
                "tomorrow" -> today.plusDays(1)
                else -> nextWeekday(weekday(m.groupValues[3]) ?: return@let)
            }
            if (date == null) date = base.plusWeeks(n.toLong())
        }
        if (date == null) w.take(dDayInWeeks)?.let { m ->
            date = nextWeekday(weekday(m.groupValues[1]) ?: return@let).plusWeeks((num(m.groupValues[2].ifEmpty { "one" }) ?: 1).toLong())
        }
        // "the week after next, on Tuesday"
        if (date == null) w.take(dWeekAfterNext)?.let { m ->
            val day = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val target = if (day.isEmpty()) null else weekday(day)
            date = if (target == null) today.plusWeeks(2) else today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays((target - 1).toLong() + 7)
        }

        if (w.take(dHalfHour) != null) exact = now.plusMinutes(30)
        if (exact == null && w.take(dThreeQuarters) != null) exact = now.plusMinutes(45)
        if (exact == null && w.take(dHourAndAHalf) != null) exact = now.plusMinutes(90)
        if (exact == null && w.take(dQuarterHour) != null) exact = now.plusMinutes(15)
        if (exact == null && date == null && w.take(dHalfYear) != null) date = today.plusMonths(6)
        if (exact == null) w.take(dRelative)?.let { m ->
            val n = (num(m.groupValues[1]) ?: return@let).toLong()
            val unit = m.groupValues[2].lowercase()
            when {
                unit.startsWith("min") -> exact = now.plusMinutes(n)
                unit.startsWith("hour") -> exact = now.plusHours(n)
                unit.startsWith("day") -> date = today.plusDays(n)
                unit.startsWith("week") -> {
                    val there = today.plusWeeks(n)
                    // "In three weeks on Wednesday": the Wednesday of that week.
                    val day = w.take(dWeekday) { it.groupValues[1].isEmpty() && it.groupValues[3].isEmpty() }?.let { weekday(it.groupValues[2]) }
                    date = if (day == null) there else there.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays((day - 1).toLong())
                }
                unit.startsWith("month") -> date = today.plusMonths(n)
                else -> date = today.plusYears(n)
            }
        }
        // "in 20 minutes", "in 2 hours": something to be reminded of, not a calendar appointment.
        val soon = exact != null

        if (date == null) w.take(dDayMonth)?.let { m ->
            val mo = month(m.groupValues[2]) ?: return@let
            date = dayMonth(m.groupValues[1].toInt(), mo, m.groupValues[3].toIntOrNull())
        }
        if (date == null) w.take(dMonthDay)?.let { m ->
            val mo = month(m.groupValues[1]) ?: return@let
            date = dayMonth(m.groupValues[2].toInt(), mo, m.groupValues[3].toIntOrNull())
        }
        if (date == null) w.take(dSlash)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val (mo, d) = when {
                a > 12 -> b to a
                b > 12 -> a to b
                monthFirst -> a to b
                else -> b to a
            }
            date = dayMonth(d, mo, m.groupValues[3].toIntOrNull())
        }
        // "End of January", "the middle of next month", "early next week"
        if (date == null) w.take(dPart)?.let { m ->
            val g = m.groupValues
            val which = when (g[1].lowercase()) {
                "beginning", "start", "early" -> "beginning"
                "middle", "mid" -> "middle"
                else -> "end"
            }
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            fun inWeek(first: LocalDate) = first.plusDays(if (which == "beginning") 0 else if (which == "middle") 2 else 4)
            date = when {
                g[2].isNotEmpty() -> partOfNamed(which, month(g[2]) ?: return@let, g[3].toIntOrNull())
                g[4].isNotEmpty() -> partOfMonth(which, today.withDayOfMonth(1)).let { if (it.isBefore(today)) partOfMonth(which, today.withDayOfMonth(1).plusMonths(1)) else it }
                g[5].isNotEmpty() -> partOfMonth(which, today.withDayOfMonth(1).plusMonths(1))
                g[6].isNotEmpty() -> inWeek(monday).let { if (it.isBefore(today)) (if (which == "end") today else inWeek(monday.plusWeeks(1))) else it }
                g[7].isNotEmpty() -> inWeek(monday.plusWeeks(1))
                else -> LocalDate.of(today.year, if (which == "beginning") 1 else if (which == "middle") 6 else 12, if (which == "beginning") 1 else if (which == "middle") 30 else 31)
                    .let { if (it.isBefore(today)) it.plusYears(1) else it }
            }
        }
        // "Christmas Eve at 5 pm", "on Easter Monday"; before the weekdays, and not when another day is named.
        if (date == null && exact == null && !dToday.containsMatchIn(w.s) && !dTomorrow.containsMatchIn(w.s) && !dTonight.containsMatchIn(w.s)) {
            Holidays.find(w.s, today, english = true, timeSaid = time != null, region = Locale.getDefault().country)?.let { h ->
                date = h.date
                // "On Good Friday" says when; "Halloween party" is its name as well.
                if (h.said) w.s = w.s.replaceRange(h.range, " ")
            }
        }
        val named = date != null
        if (date == null && w.take(dDayAfter) != null) date = today.plusDays(2)
        val night = nightHint.containsMatchIn(whole)
        var tonight = false
        if (date == null && w.take(dTonight) != null) {
            date = today
            tonight = true
        }
        if (date == null && w.take(dToday) != null) date = today
        if (date == null && w.take(dTomorrow) != null) date = today.plusDays(1)
        w.take(dThisWeek)
        // "Wednesday next week": the Wednesday in the week after this one.
        if (date == null) w.take(dWeekdayNextWeek)?.let { m ->
            val target = weekday(m.groupValues[1].ifEmpty { m.groupValues[2] }) ?: return@let
            date = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays((target - 1).toLong())
        }
        // "Friday the 20th"
        if (date == null) w.take(dWeekdayDom)?.let { m ->
            val target = weekday(m.groupValues[1]) ?: return@let
            date = dayOfMonth(m.groupValues[2].ifEmpty { m.groupValues[3] }.toInt(), target)
        }
        var weekdayOnly = false
        if (date == null) w.take(dWeekday)?.let { m ->
            val target = weekday(m.groupValues[2]) ?: return@let
            date = nextWeekday(target)
            weekdayOnly = true
            // "every Monday", "on Mondays" mean every week.
            val lead = m.groupValues[1].lowercase()
            if (repeat == null && (lead == "every" || m.groupValues[3].isNotEmpty())) repeat = Repeat(RepeatUnit.WEEK, 1)
        }
        if (untilSaid != null) repeat = repeat?.copy(until = untilSaid)
        if (date == null) w.take(dWeekend)?.let { m ->
            val next = m.groupValues[1].lowercase() == "next"
            val dow = today.dayOfWeek.value
            // Like "next Friday": the coming one, so nothing is missed; on a weekend "next" is the one after.
            date = if (dow >= 6 && !next) today else today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
        }
        // "on the 15th", "the 1st of next month", "every month on the 1st". A bare number is no day.
        if (date == null) w.take(dDayOfMonth) { m ->
            val g = m.groupValues
            g[4].isNotEmpty() || (g[2].isNotEmpty() && (g[1].isNotEmpty() || g[5].isNotEmpty() || repeat?.unit == RepeatUnit.MONTH))
        }?.let { m ->
            val from = today.withDayOfMonth(1).let { if (m.groupValues[5].lowercase() == "next") it.plusMonths(1) else it }
            date = dayOfMonth(m.groupValues[3].toInt(), null, from)
        }
        if (date == null && w.take(dNextWeek) != null) date = today.plusWeeks(1)
        if (date == null && w.take(dNextMonth) != null) date = today.plusMonths(1)
        // "this afternoon" on its own means today.
        if (date == null && thisPartOfDay.containsMatchIn(w.s)) date = today
        // A weekday said along with a date ("Friday, November 20th", "tomorrow Friday") is not part of the title;
        // in the name of a day it is ("Easter Monday egg hunt").
        date?.let { d -> if (!named || Holidays.find(w.s, today, english = true, timeSaid = true) == null) w.take(dWeekday) { it.groupValues[1].isEmpty() && weekday(it.groupValues[2]) == d.dayOfWeek.value } }

        // "at 3" without am/pm: only after the dates are out, so a day of the month is not taken for an hour.
        if (time == null) w.take(tAt)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            setTime(if (h > 12) h % 24 else colloquial(h), 0, spokenLoose)
        }
        val clockSaid = time != null || exact != null

        // Time-of-day words only count when there is a date, a time, a reminder or a series to attach them to.
        if (date != null || time != null || isReminder || repeat != null) {
            val m = w.take(todWord)
            if (time == null && exact == null) {
                val word = m?.groupValues?.get(1)?.lowercase()
                time = when (word) {
                    null -> seriesTime ?: if (tonight) LocalTime.of(19, 0) else null
                    "early" -> LocalTime.of(8, 0)
                    "morning" -> LocalTime.of(9, 0)
                    "afternoon" -> LocalTime.of(15, 0)
                    "evening" -> LocalTime.of(19, 0)
                    else -> LocalTime.of(22, 0)
                }
            }
        }
        if (date != null && time == null) w.take(wholeDay)

        val daySaid = date != null || exact != null
        // A series without any date or time starts today as an all-day entry.
        if (repeat != null && date == null && time == null && exact == null) date = today

        // How long: "for two hours" from the time on, "for three days" from the day on, "for six weeks" for a series.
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
                        unit.startsWith("day") -> first.plusDays(n.toLong())
                        unit.startsWith("week") -> first.plusWeeks(n.toLong())
                        else -> first.plusMonths(n.toLong())
                    }.minusDays(1)
                }
                w.s = w.s.replaceRange(m.range, " ")
                if (repeat == null) endDate = daysOn!!(date!!).takeIf { it.isAfter(date) }
            }
        }
        // Several days with a time ("Monday to Friday at 8"): on each of them. A series that is said along with them ends there.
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
            // "today at 8" in the evening means 8 pm. So does a bare "at 8" once 8 am is over,
            // but not "at 10" or "at 11", which are more often tomorrow morning.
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
            // "Tonight at 2 am" is the night to come.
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
            // Just a note, all of it as said, without "Note:" in front.
            val note = tidy(Wording.note(text, english = true), removeFillers = false).ifEmpty { tidy(text, removeFillers = false) }
            return Reading(Parsed(Kind.NOTE, note.ifEmpty { text.trim() }, null, null, false), false, false)
        }

        val thing = core.thing || (isReminder && remindOf.containsMatchIn(w.s))
        val wakes = wakeHint.containsMatchIn(w.s)
        for (r in reminderPhrases) w.take(r)
        val bare = tidy(w.s, removeFillers = true).let { if (thing) article.replaceFirst(it, "").replaceFirstChar { c -> c.uppercase() } else it }
        val titled = bare.ifEmpty { if (wakes) WAKE_TITLE else "" }
        // Whether a time was said; a reminder without one rings at 9.
        val timeSaid = !allDay
        // Pills, the oven, getting up: rings when it is time, rather than an hour ahead.
        val chore = timeSaid && endTime == null && endAt == null && Leaning.isChore(titled, english = true)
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
            // Past midnight: "from 10 pm to 1 am".
            else -> endTime?.let { e -> start.toLocalDate().atTime(e).let { if (it.isAfter(start)) it else it.plusDays(1) } }
        }

        val title = titled.ifEmpty { if (kind == Kind.REMINDER) "Reminder" else "Appointment" }
        // A birthday or anniversary comes back every year, also when that is not said.
        val parsed = Yearly.apply(Parsed(kind, title, start, end, allDay, repeat, ahead?.times), timeSaid)
        return Reading(parsed, daySaid, timeSaid, titleSaid = titled.isNotEmpty(), clockSaid = clockSaid, weekday = weekdayOnly)
    }

    private const val WAKE_TITLE = "Get up"

    /** Whether a day is still named in [s], before the dates are read. */
    private fun saysDay(s: String) = listOf(dToday, dTomorrow, dDayAfter, dWeekday, dDayMonth, dMonthDay, dSlash, dNextWeek).any { it.containsMatchIn(s) }

    /** "Two hours", "half an hour", "90 minutes" and nothing else, in minutes; else null. */
    fun lengthOf(text: String): Int? = length.matchEntire(text.trim())?.let { minutesOf(it) }

    /** The minutes a found [length] stands for. */
    private fun minutesOf(m: MatchResult): Int? {
        val g = m.groupValues
        if (g[2].isNotEmpty()) return 30
        if (g[3].isNotEmpty()) return 90
        val n = g[4].lowercase().replace(',', '.').let { it.toDoubleOrNull() ?: num(it)?.toDouble() } ?: return null
        return (n * if (g[5].lowercase().startsWith("h")) 60 else 1).toInt()
    }

    private fun tidy(s: String, removeFillers: Boolean): String {
        var t = s.replace(Regex("\\s+"), " ").trim(' ', ',', '.', ';', ':', '!', '?', '-')
        if (removeFillers) {
            repeat(4) {
                t = leadFiller.replaceFirst(t, "").trim(' ', ',', '.', ';', ':', '-')
            }
            t = leadArticle.replaceFirst(t, "")
            repeat(2) { t = tailFiller.replaceFirst(t, "").trim(' ', ',', '.', ';', ':', '-') }
            tailIs.find(t)?.let { m -> t = article.replaceFirst(m.groupValues[1], "") }
        }
        t = t.replace(Regex("\\s+,"), ",").replace(Regex("\\s+"), " ").trim()
        return t.replaceFirstChar { it.uppercase() }
    }
}
