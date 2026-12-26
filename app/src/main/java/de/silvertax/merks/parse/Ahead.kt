package de.silvertax.merks.parse

/**
 * When an appointment is to remind, said along with it: "Zahnarzt morgen um 10, erinnere mich zwei
 * Stunden vorher", "… remind me the evening before". Kept as minutes before the start; [EVE] stands for
 * the evening before at 6 pm, and a number below it for a day and a time of day (see [on]). Such words make
 * no reminder of it: it stays an appointment, with its own times to remind. Pure Kotlin, for tests on the JVM.
 */
object Ahead {
    /** The evening before at 6 pm, whatever time the appointment is. */
    const val EVE = -1
    const val DAY = 24 * 60
    const val WEEK = 7 * DAY

    /** The minutes of the day at which a whole day usually reminds, 8 in the morning, and of [EVE], 6 in the evening. */
    private const val MORNING = 8 * 60
    private const val EVENING = 18 * 60

    /**
     * A time of day of its own, as a calendar file has it for a [wholeDay], which has no hour to count back
     * from: so many [days] before it, at the [minute] of that day. In one number, as all the others are.
     */
    fun on(days: Int, minute: Int, wholeDay: Boolean = true): Int = when {
        wholeDay && minute == MORNING -> days * DAY
        days == 1 && minute == EVENING -> EVE
        else -> EVE - 1 - days * DAY - minute
    }

    /** The days before and the minute of the day in a number from [on]; null for the usual ones, minutes before the start and [EVE]. */
    fun dayAndMinute(time: Int): Pair<Int, Int>? = if (time >= EVE) null else (EVE - 1 - time).let { it / DAY to it % DAY }

    /** At most this far ahead; beyond it, the words were meant otherwise. */
    const val MOST = 60 * DAY

    /** The [times] said, and the [rest] of the text without the words for them. */
    class Said(val times: List<Int>, val rest: String)

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private const val L = "(?<![\\p{L}\\d])"
    private const val R = "(?![\\p{L}\\d])"

    private val DE_NUMBERS = mapOf(
        "ein" to 1, "eine" to 1, "einen" to 1, "einem" to 1, "einer" to 1, "zwei" to 2, "drei" to 3, "vier" to 4, "fünf" to 5,
        "sechs" to 6, "sieben" to 7, "acht" to 8, "neun" to 9, "zehn" to 10, "elf" to 11, "zwölf" to 12, "fünfzehn" to 15,
        "zwanzig" to 20, "dreißig" to 30, "dreissig" to 30, "vierzig" to 40, "fünfundvierzig" to 45, "sechzig" to 60, "neunzig" to 90,
    )
    private val EN_NUMBERS = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40,
        "forty-five" to 45, "sixty" to 60, "ninety" to 90,
    )

    private fun count(numbers: Map<String, Int>) = "(?:\\d{1,3}|" + numbers.keys.sortedByDescending { it.length }.joinToString("|") + ")"

    private val DE_COUNT = count(DE_NUMBERS)
    private val EN_COUNT = count(EN_NUMBERS)

    // One amount: "zwei Stunden", "eine halbe Stunde", "anderthalb Stunden", "2h".
    private val DE_AMOUNT = "(?:(?:eine\\s+)?(?:halbe\\s+stunde|viertelstunde|dreiviertelstunde)|(?:anderthalb|eineinhalb)\\s+stunden|" +
        "$DE_COUNT\\s*(?:minuten?|min\\.?|stunden?|std\\.?|h|tag(?:en?)?|wochen?))"
    private val EN_AMOUNT = "(?:(?:a\\s+)?half\\s+(?:an\\s+)?hour|(?:a\\s+)?quarter\\s+of\\s+an\\s+hour|an\\s+hour\\s+and\\s+a\\s+half|" +
        "$EN_COUNT\\s*(?:minutes?|mins?\\.?|hours?|hrs?\\.?|h|days?|weeks?))"

    // "zwei Stunden (und eine Viertelstunde) vorher", "einen Tag und eine Stunde vorher"
    private val deBefore = re("$L($DE_AMOUNT(?:\\s*(?:,|und|sowie)\\s*$DE_AMOUNT)*)\\s+(?:vorher|davor|zuvor|früher|eher|im\\s+voraus|vor\\s+(?:dem\\s+termin|beginn))$R")
    private val enBefore = re("$L($EN_AMOUNT(?:\\s*(?:,|and)\\s*$EN_AMOUNT)*)\\s+(?:before(?:hand)?|earlier|ahead|in\\s+advance|prior)$R")
    private val deEve = re("$L(?:(?:am|den)\\s+)?(?:vorabend|abend\\s+(?:vorher|davor|zuvor)|tag\\s+(?:vorher|davor)\\s+abends?|abends?\\s+(?:vorher|davor|zuvor))$R")
    private val enEve = re("$L(?:(?:on|in)\\s+)?(?:the\\s+)?(?:(?:evening|night)\\s+(?:before|prior)|eve)$R")
    private val deDayBefore = re("$L(?:(?:am|den)\\s+)?(?:vortag|tag\\s+(?:vorher|davor|zuvor)|tags\\s+zuvor)$R")
    private val enDayBefore = re("$L(?:(?:on|in)\\s+)?the\\s+day\\s+(?:before|prior)$R")
    private val deAtStart = re("$L(?:pünktlich|(?:genau\\s+)?zum\\s+(?:termin|beginn)|zu\\s+beginn|wenn\\s+(?:es|er)\\s+(?:losgeht|anfängt|beginnt))$R")
    private val enAtStart = re("$L(?:when\\s+it\\s+(?:starts|begins)|at\\s+the\\s+start|on\\s+time)$R")

    // "ohne Erinnerung", "nicht erinnern"
    private val deNever = re("$L(?:ohne\\s+erinnerung(?:en)?|keine\\s+erinnerung(?:en)?|(?:bitte\\s+)?(?:gar\\s+)?nicht\\s+(?:daran\\s+)?erinnern|erinner\\p{L}*\\s+mich\\s+(?:bitte\\s+)?(?:gar\\s+)?nicht(?:\\s+daran)?)$R")
    private val enNever = re("$L(?:without\\s+(?:a\\s+)?reminders?|no\\s+reminders?|(?:don'?t|do\\s+not)\\s+remind\\s+me)$R")

    // The words that say it is about reminding.
    private val deHint = re("${L}erinner|${L}bescheid$R")
    private val enHint = re("${L}remind|${L}alert\\s+me$R|${L}notify\\s+me$R|${L}let\\s+me\\s+know$R")
    private val dePhrases = listOf(
        re("$L(?:(?:und|bitte|dann)\\s+)*erinner\\p{L}*\\s+mich(?:\\s+(?:bitte|schon|auch|noch))*(?:\\s+(?:daran|dran)$R)?"),
        re("$L(?:(?:und|bitte)\\s+)*(?:sag|sage|gib)\\s+mir(?:\\s+(?:bitte|schon))*(?:\\s+bescheid$R)?"),
        re("$L(?:mit\\s+)?(?:einer\\s+)?erinnerung(?:en)?$R"),
        re("$L(?:(?:daran|dran)\\s+)?erinnern$R"),
        re("${L}bescheid(?:\\s+(?:geben|sagen))?$R"),
    )
    private val enPhrases = listOf(
        re("$L(?:(?:and|please|then)\\s+)*(?:remind|alert|notify)\\s+me(?:\\s+(?:to|about|of|that)$R)?"),
        re("$L(?:(?:and|please)\\s+)*let\\s+me\\s+know$R"),
        re("$L(?:with\\s+)?(?:a\\s+|an\\s+)?(?:reminder|alert)s?(?:\\s+(?:to|about|for)$R)?"),
    )

    /** What [text] says about when to remind, or null when it says nothing of the kind. */
    fun take(text: String, english: Boolean): Said? {
        val never = if (english) enNever else deNever
        never.find(text)?.let { return Said(emptyList(), tidy(text.replaceRange(it.range, " "))) }
        if (!(if (english) enHint else deHint).containsMatchIn(text)) return null
        val times = mutableListOf<Int>()
        var rest = text
        fun cut(r: Regex, add: (MatchResult) -> List<Int>) {
            while (true) {
                val m = r.find(rest) ?: return
                times += add(m)
                rest = rest.replaceRange(m.range, " ")
            }
        }
        cut(if (english) enBefore else deBefore) { m -> amounts(m.groupValues[1], english) }
        cut(if (english) enEve else deEve) { listOf(EVE) }
        cut(if (english) enDayBefore else deDayBefore) { listOf(DAY) }
        cut(if (english) enAtStart else deAtStart) { listOf(0) }
        val found = times.filter { it in EVE..MOST }.distinct()
        if (found.isEmpty()) return null
        for (r in if (english) enPhrases else dePhrases) rest = r.replace(rest, " ")
        return Said(sorted(found), tidy(rest))
    }

    /** The longest ahead first; on the same day by the clock, so the evening before counts as something less than a day. */
    fun sorted(times: Collection<Int>): List<Int> = times.distinct().sortedByDescending { time ->
        val at = dayAndMinute(time)
        when {
            at != null -> at.first * DAY.toLong() * DAY - at.second
            time == EVE -> DAY.toLong() * DAY - EVENING
            time > 0 && time % DAY == 0 -> time.toLong() * DAY - MORNING
            else -> time.toLong() * DAY
        }
    }

    /** "einen Tag und eine Stunde" in minutes, one number for each amount. */
    private fun amounts(words: String, english: Boolean): List<Int> =
        re(if (english) EN_AMOUNT else DE_AMOUNT).findAll(words).mapNotNull { minutes(it.value, english) }.toList()

    private fun minutes(amount: String, english: Boolean): Int? {
        val a = amount.lowercase().trim().trimEnd('.')
        if (english) {
            if (a.contains("hour and a half")) return 90
            if (a.contains("quarter of an hour")) return 15
            if (a.contains("half")) return 30
        } else {
            if (a.startsWith("anderthalb") || a.startsWith("eineinhalb")) return 90
            if (a.contains("dreiviertelstunde")) return 45
            if (a.contains("viertelstunde")) return 15
            if (a.contains("halbe")) return 30
        }
        val m = Regex("^(\\d+|[\\p{L}-]+?)\\s*(min\\p{L}*|h|hrs?|hours?|st\\p{L}*|tag\\p{L}*|days?|w\\p{L}*)$").matchEntire(a) ?: return null
        val n = m.groupValues[1].toIntOrNull() ?: (if (english) EN_NUMBERS else DE_NUMBERS)[m.groupValues[1]] ?: return null
        val unit = m.groupValues[2]
        return when {
            unit.startsWith("min") -> n
            unit.startsWith("h") || unit.startsWith("st") -> n * 60
            unit.startsWith("t") || unit.startsWith("d") -> n * DAY
            else -> n * WEEK
        }.takeIf { it <= MOST }
    }

    /** What is left between the words taken out: no double commas or spaces, no lone "und" at the end. */
    private fun tidy(s: String): String = s.replace(Regex("\\s+"), " ")
        .replace(Regex("(?:\\s*,)+\\s*(?=,|\\.|$)"), "")
        .replace(Regex("(?i)[\\s,]+(?:und|and|mit|with|bitte|please)?[\\s,]*[.!]?\\s*$"), "")
        .trim(' ', ',')
}
