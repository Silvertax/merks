package de.silvertax.merks.parse

/**
 * Days that come back every year: a birthday, a wedding anniversary, a name day, the day someone died.
 * Said with a day but without a time and without "every year", they still repeat yearly ("Omas
 * Geburtstag am 3. März"). What is about one such date stays single: a party or a present for it
 * ("Geschenk für Omas Geburtstag"), a round number ("Omas 80. Geburtstag"), or anything with a time,
 * which is a visit or a celebration rather than the day itself. Pure Kotlin, for tests on the JVM.
 */
object Yearly {
    private val days = setOf(
        "geburtstag", "hochzeitstag", "jahrestag", "namenstag", "todestag",
        "birthday", "bday", "anniversary",
    )

    /** Words around the day that only say whose it is: "der Geburtstag von meiner Oma", "Mom's birthday". */
    private val fillers = setOf(
        "von", "vom", "der", "die", "das", "des", "dem", "den", "s", "hat", "haben", "ist", "sind",
        "mein", "meine", "meiner", "meines", "meinem", "meinen", "dein", "deine", "deiner", "deines", "deinem", "deinen",
        "unser", "unsere", "unserer", "unseres", "unserem", "unseren", "sein", "seine", "seiner", "seines", "seinem", "seinen",
        "ihr", "ihre", "ihrer", "ihres", "ihrem", "ihren", "und", "heute",
        "of", "my", "our", "your", "his", "her", "their", "the", "has", "have", "is", "it", "its", "and", "wedding", "today",
    )

    /** Words that make it about something for that day, not the day itself. */
    private val about = setOf(
        "für", "zum", "zur", "zu", "an", "am", "bei", "beim", "auf", "nach", "vor", "wegen", "mit", "ohne", "um", "ab", "bis",
        "in", "im", "aus", "über", "unter",
        "geschenk", "geschenke", "geschenkidee", "feier", "feiern", "feiert", "party", "fete", "karte", "kuchen", "torte",
        "essen", "einladung", "einladen", "gutschein", "blumen", "überraschung", "vorbereiten", "vorbereitung", "planen",
        "kaufen", "besorgen", "backen", "anrufen", "gratulieren", "schreiben", "schicken", "organisieren", "bestellen",
        "buchen", "abholen", "einpacken", "basteln", "besuch", "besuchen", "fahren",
        "for", "to", "at", "on", "with", "gift", "gifts", "present", "presents", "party", "card", "cake", "dinner", "lunch",
        "buy", "get", "plan", "order", "bake", "celebrate", "celebration", "call", "text", "send", "wish", "prepare",
        "organize", "organise", "book", "wrap", "make", "pick", "invite", "invitation", "visit", "drive", "bring",
    )

    private fun words(title: String) = title.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }

    /**
     * Whether [title] names such a day anywhere ("Geburtstag Mia Schmidt aus Berlin"): for what comes
     * back every year already, to tell a birthday from other yearly dates.
     */
    fun mentionsDay(title: String): Boolean = words(title).any { it in days }

    /** Whether it is about a birthday, not a wedding day or another such day. */
    fun isBirthday(title: String): Boolean = words(title).any { it in setOf("geburtstag", "birthday", "bday") }

    /** Words that only joined the sentence, left at the front once its day was taken out ("Am 12. Mai hat Peter Geburtstag"). */
    private val leading = setOf("hat", "ist", "der", "die", "das", "am", "has", "is", "the", "on", "it's", "it’s", "its")

    /** The same at the end ("Kevins Geburtstag ist am 30.01."). */
    private val trailing = setOf("ist", "is")

    /** [title] without such words at its ends ("Hat Peter Geburtstag" → "Peter Geburtstag"), starting with a capital. */
    fun tidy(title: String): String {
        var words = title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        fun bare(w: String) = w.lowercase().trim(',', '.', ':')
        while (words.size > 1 && bare(words.first()) in leading) words = words.drop(1)
        while (words.size > 1 && bare(words.last()) in trailing) words = words.dropLast(1)
        return words.joinToString(" ").replaceFirstChar { it.uppercase() }
    }

    // "Opa hat Geburtstag", "Mia ist geboren", "Grandpa has his birthday", "Mia was born": whose day it is.
    private val whose = listOf(
        Regex("^(.+?)\\s+(?:hat|feiert)\\s+(?:(?:heute|dann|immer|seinen|ihren)\\s+)*geburtstag$", RegexOption.IGNORE_CASE),
        Regex("^geburtstag\\s+hat\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(.+?)\\s+(?:(?:ist|wurde)\\s+)?geb(?:oren)?\\.?$", RegexOption.IGNORE_CASE),
        Regex("^(.+?)\\s+has\\s+(?:(?:a|his|her)\\s+)?birthday$", RegexOption.IGNORE_CASE),
        Regex("^(.+?)\\s+(?:(?:was|is)\\s+)?born$", RegexOption.IGNORE_CASE),
    )

    /** The name alone, from a sentence that says someone has birthday then; else [title] as it is. */
    fun whose(title: String): String = whose.firstNotNullOfOrNull { it.find(title.trim())?.groupValues?.get(1) }?.trim() ?: title

    /**
     * What a text says about a birth beside the day of it: the [year] ("Jahrgang 1944", "ist 1950 geboren"), or
     * the age reached on the day ([turns], "wird 80"). [rest] is the text without it.
     */
    class Birth(val year: Int?, val turns: Int?, val rest: String)

    private const val YEAR = "((?:19|20)\\d{2})(?!\\d)"

    private val birthYears = listOf(
        "(?:(?:und|er|sie)\\s+)*(?:(?:ist|wurde|war)\\s+)?(?:im\\s+jahre?\\s+)?$YEAR\\s+geboren(?!\\p{L})",
        "(?:(?:und|er|sie)\\s+)*(?:(?:ist|wurde|war)\\s+)?geboren\\s+(?:im\\s+jahre?\\s+|in\\s+)?$YEAR",
        "(?:(?:und|er|sie|das|ist|war)\\s+)*(?:geburtsjahr|jahrgang)\\s*(?:(?:ist|war|:)\\s*)?$YEAR",
        "(?:(?:and|he|she)\\s+)*(?:(?:is|was)\\s+)?born\\s+(?:in\\s+)?(?:the\\s+year\\s+)?$YEAR",
        "(?:(?:and|the|his|her)\\s+)*(?:year\\s+of\\s+birth|birth\\s+year)\\s*(?:(?:is|was|:)\\s*)?$YEAR",
        // As on a list: "Ronny (1985)", "Ronny *1985".
        "[(*]+\\s*$YEAR\\s*\\)?",
    ).map { Regex("(?<![\\p{L}\\d])$it", RegexOption.IGNORE_CASE) }

    // With nothing after it that the number could count: "wird 50 Kilometer laufen" is no age.
    private val ages = listOf(
        "(?:(?:und|er|sie)\\s+)*wird\\s+(?:(?:dann|da|schon|(?:dieses|nächstes)\\s+jahr)\\s+)*(\\d{1,3})(?:\\s+jahre?(?:\\s+alt)?)?",
        "(?:(?:and|he|she)\\s+)*(?:turns|(?:is\\s+)?turning|will\\s+(?:be|turn))\\s+(\\d{1,3})(?:\\s+years?(?:\\s+old)?)?",
    ).map { Regex("(?<![\\p{L}\\d])$it(?=\\s*(?:$|[,;.!]|(?:und|and)\\s))", RegexOption.IGNORE_CASE) }

    /** What [text] says about a birth, or null when it says nothing. */
    fun birth(text: String): Birth? {
        val year = birthYears.firstNotNullOfOrNull { it.find(text) }
        val age = if (year == null) ages.firstNotNullOfOrNull { it.find(text) } else null
        val m = year ?: age ?: return null
        val rest = text.removeRange(m.range).replace(Regex("\\s+"), " ").trim(' ', ',', ';', ':', '.', '-')
            .replace(Regex("[\\s,]+(?:und|and)$", RegexOption.IGNORE_CASE), "")
        val n = m.groupValues[1].toInt()
        return if (year != null) Birth(n, null, rest) else if (n in 1..130) Birth(null, n, rest) else null
    }

    private val yearAlone = Regex("^(?:(?:das|im|in|es|ist|war|the|it|is|was|jahre?|year)\\s+)*$YEAR$", RegexOption.IGNORE_CASE)

    /**
     * What [said] about a birthday that is there already says about its year, and only about that: "Geburtsjahr
     * 1946", "Oma ist 1946 geboren", "wird 80", or the year alone. Null when it is about something else, too.
     */
    fun birthOnly(said: String, title: String): Birth? {
        val text = said.trim().trimEnd('.', '!', '?', ' ')
        yearAlone.find(text)?.let { return Birth(it.groupValues[1].toInt(), null, "") }
        val birth = birth(text) ?: return null
        // Whose it is may be said along: a word of the title, or one that only points at it.
        val known = person(title) + fillers + setOf("er", "sie", "es", "he", "she", "bitte", "please", "also", "so")
        return birth.takeIf { b -> words(b.rest).all { it in known || it.removeSuffix("s") in known } }
    }

    /** Whose day [title] is about, for telling whether two titles mean the same: "Omas Geburtstag" and "Geburtstag Oma" are both "oma". */
    fun person(title: String): Set<String> =
        words(title).filter { it !in days && it !in fillers }.map { if (it.length > 2) it.removeSuffix("s") else it }.toSet()

    /** Whether [title] names such a day itself, so the entry repeats yearly. */
    fun isDay(title: String): Boolean {
        if (title.any { it.isDigit() }) return false
        val words = words(title)
        if (words.none { it in days }) return false
        val rest = words.filter { it !in days && it !in fillers }
        // A few words for whose day it is: names and relations ("Tante Erika", "Mom").
        return rest.size <= 4 && rest.none { it in about }
    }

    /**
     * [p] repeating yearly when it is such a day: a single day without a time and without a rhythm of
     * its own. [timeSaid] tells a reminder at 9 that was asked for from one where 9 was filled in.
     */
    fun apply(p: Parsed, timeSaid: Boolean): Parsed {
        if (p.repeat != null || p.start == null || p.kind == Kind.NOTE || timeSaid || p.end != null) return p
        return if (isDay(p.title)) p.copy(title = tidy(p.title), repeat = Repeat(RepeatUnit.YEAR, 1)) else p
    }
}
