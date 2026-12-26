package de.silvertax.merks.parse

/**
 * How people talk to Merks, made into what one would write down. What is only said around it goes ("Hallo
 * Merks, trag bitte ein: …", "… please"), and a whole sentence becomes the thing to do: "dass ich zum
 * Zahnarzt muss" → "Zum Zahnarzt", "ich hole die Kinder ab" → "Die Kinder abholen", "that we need to buy a
 * present" → "Buy a present". Pure Kotlin, for tests on the JVM.
 */
internal object Wording {
    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private const val L = "(?<![\\p{L}\\d])"
    private const val R = "(?![\\p{L}\\d])"

    // ---------- Around what is meant ----------

    /** What was said without the words around it; [thing] when Merks was asked to put it in: then it starts with a thing, not with its article. */
    class Core(val text: String, val thing: Boolean = false)

    private class Around(
        val hello: Regex,
        val please: Regex,
        /** "Trag bitte ein: …" in front. */
        val enter: List<Regex>,
        /** The same around it: "Trag … ein", "Put … in my calendar". */
        val enterRound: List<Regex>,
        /** In front of a note: "Notiz: …". */
        val note: Regex,
        val that: Regex,
    )

    // "Mir", "bitte", "in den Kalender": what can stand between "trag" and "ein".
    private const val DE_SOFT = "(?:mir|uns|dir|bitte|mal|doch|noch|kurz|folgendes|für\\s+(?:mich|uns)|in\\s+(?:den|meinen|unseren)\\s+kalender)"
    private const val EN_ASK = "(?:please\\s+)?(?:(?:can|could|would)\\s+you\\s+(?:please\\s+)?)?"

    private val DE = Around(
        hello = re(
            "^(?:(?:hallo|hey|hi|servus|moin|ok(?:ay)?|guten\\s+(?:morgen|tag|abend))(?:\\s+(?:lieber\\s+|liebes\\s+)?(?:merks|merk['’]s|merkst|märks)(?!\\s+dir)$R)?|" +
                "(?:merks|merk['’]s)(?!\\s+dir))$R(?!-)[\\s,.!:]*",
        ),
        please = re("[\\s,]+(?:bitte(?:\\s*(?:schön|sehr))?|danke(?:\\s*(?:schön|dir|sehr))?|vielen\\s+dank)\\s*[.!]*$"),
        enter = listOf(
            re("^(?:bitte\\s+)?trage?(?:\\s+$DE_SOFT)*\\s+ein$R[\\s:,.-]*"),
            re("^(?:bitte\\s+)?(?:schreibe?|notiere?)(?:\\s+$DE_SOFT)*\\s+auf$R[\\s:,.-]*"),
            re("^(?:bitte\\s+)?notiere?(?:\\s+$DE_SOFT)*$R[\\s:,.-]*"),
            re("^(?:bitte\\s+)?merke?(?:(?:\\s+$DE_SOFT)+$R|\\s*(?=:))[\\s:,.-]*"),
            re("^(?:ein\\s+)?neuer?\\s+(?:termin|eintrag|kalendereintrag)$R[\\s:,.-]*"),
        ),
        enterRound = listOf(
            re("^(?:bitte\\s+)?trage?(?:\\s+$DE_SOFT)*\\s+(.+?)(?:\\s+$DE_SOFT)*\\s+ein\\s*[.!]*$"),
            re("^(?:bitte\\s+)?schreibe?(?:\\s+$DE_SOFT)*\\s+(.+?)(?:\\s+$DE_SOFT)*\\s+auf\\s*[.!]*$"),
            re("^(?:kannst|könntest|würdest)\\s+du(?:\\s+$DE_SOFT)*\\s+(.+?)(?:\\s+$DE_SOFT)*\\s+(?:eintragen|aufschreiben|notieren|merken|vormerken)\\s*[.!?]*$"),
        ),
        note = re("^(?:neue\\s+)?notiz$R[\\s:,.-]*"),
        that = re("(?:^|(?<=[\\s,:]))(?:dass$R|das(?=\\s+(?:ich|wir)$R))\\s*"),
    )

    private val EN = Around(
        hello = re("^(?:(?:hello|hey|hi|ok(?:ay)?|good\\s+(?:morning|afternoon|evening))(?:\\s+(?:merks|merk['’]?s|marks|mercks)$R)?|merks)$R(?!-)[\\s,.!:]*"),
        please = re("[\\s,]+(?:please|thanks(?:\\s+a\\s+lot)?|thank\\s+you(?:\\s+very\\s+much)?)\\s*[.!]*$"),
        enter = listOf(
            re("^$EN_ASK(?:put|enter|add|write|save)\\s+(?:this\\s+)?(?:in|into|to|on)\\s+(?:my|the|our)\\s+calendar$R[\\s:,.-]*"),
            re("^${EN_ASK}make\\s+a\\s+note(?:\\s+of)?$R[\\s:,.-]*"),
            re("^$EN_ASK(?:write|note|jot)\\s+down$R[\\s:,.-]*"),
            re("^(?:please\\s+)?remember(?=\\s*:|\\s+that$R)[\\s:,.-]*"),
            re("^(?:a\\s+)?new\\s+(?:appointment|entry|event)$R[\\s:,.-]*"),
            // "Add a dentist appointment": what is to be added is an appointment, not milk to a list.
            re("^$EN_ASK(?:add|schedule|create|enter|set\\s+up)\\s+(?=(?:(?:an?|the|my|another|new)\\s+)*(?:[\\p{L}'’]+\\s+){0,3}?(?:appointment|meeting|event|call|lunch|dinner|class|lesson|interview|visit)$R)"),
        ),
        enterRound = listOf(re("^$EN_ASK(?:put|enter|add|schedule|save|create|set\\s+up)\\s+(.+?)\\s+(?:in|into|to|on)\\s+(?:my|the|our)\\s+calendar\\s*[.!?]*$")),
        note = re("^(?:new\\s+)?note(?:\\s+to\\s+self)?$R[\\s:,.-]*"),
        that = re("(?:^|(?<=[\\s,:]))that$R\\s*"),
    )

    /** [text] without a greeting, a "please", and the words that ask Merks to put it in. Never empty when [text] is not. */
    fun core(text: String, english: Boolean): Core {
        val w = if (english) EN else DE
        var t = text.trim()
        fun cut(r: Regex) { r.replaceFirst(t, "").trim().takeIf { it.isNotEmpty() }?.let { t = it } }
        cut(w.hello)
        cut(w.please)
        for (r in w.enterRound) r.find(t)?.let { return Core(it.groupValues[1].trim(), thing = true) }
        val before = t
        for (r in w.enter) if (t == before) cut(r)
        return Core(t, thing = t != before)
    }

    /** Whether what was [said] is called a note: "Notiz: …". */
    fun isNote(said: String, english: Boolean): Boolean = (if (english) EN else DE).note.containsMatchIn(core(said, english).text)

    /** What a note says: [said] without the words around it, starting with a capital letter; "" when nothing else was said. */
    fun note(said: String, english: Boolean): String {
        val w = if (english) EN else DE
        val lead = said.trim()
        // "Notiz" alone: nothing was said yet.
        if (w.note.matches(lead) || w.enter.any { it.matches(lead) }) return ""
        val core = core(lead, english)
        val t = w.note.replaceFirst(core.text, "").trim()
        // "Schreib auf, dass …": a sentence follows; "That was fun" is one of its own.
        val that = w.that.find(t)?.takeIf { it.range.first == 0 && (core.thing || t != core.text) }
        return (if (that != null) clause(t.substring(that.range.last + 1), english) else t).trim().replaceFirstChar { it.uppercase() }
    }

    /** Where in [text] "dass …" or "that …" begins and ends, what is to be remembered told as a sentence; else null. */
    fun that(text: String, english: Boolean): IntRange? = (if (english) EN else DE).that.find(text)?.range

    // ---------- A sentence as the thing to do ----------

    private val article = re("^(?:die|der|das|den|dem|einen|eine|ein)$R\\s+")

    /** Words at the front of what "ich" is to do that say nothing about it. */
    private const val DE_SMALL = "(?:(?:mich|uns|mir|noch|auch|unbedingt|dann|mal|bitte|ja|doch)$R\\s*)*"
    private val deOwnClause = re("^(?:ich|wir|man)$R\\s*$DE_SMALL")

    /** At the end of "dass ich …": said along, not what is to be done. */
    private val deModal = setOf(
        "muss", "müssen", "müsste", "müssten", "soll", "sollen", "sollte", "sollten", "will", "wollen", "wollte", "wollten", "möchte", "möchten",
        "darf", "dürfen", "kann", "können", "könnte", "könnten", "habe", "haben", "hab", "bin", "sind",
    )

    private const val DE_PARTS =
        "zusammen|zurück|vorbei|heraus|hinaus|herein|herunter|heim|rein|raus|runter|rauf|rüber|statt|teil|fest|fort|los|mit|nach|weg|her|hin|vor|auf|aus|bei|ein|ab|an|um|zu"

    /** "Vorbeikommt": the part that goes to the end once the verb stands behind its subject. */
    private val deParted = Regex("^($DE_PARTS)(hat|\\p{Ll}{4,})$")
    private val deWhole = Regex("^(?:antwort|arbeit|abonn|einig|umarm|untersuch|unterschreib|überweis|wiederhol)\\p{Ll}*$")

    // Someone else in front: "der neue Klempner", "Tante Erika", "mein Mann".
    private val deOther = Regex(
        "^((?:(?i:der|die|das|mein|meine|unser|unsere|dein|deine|sein|seine|ihr|ihre|ein|eine)\\s+)?(?:\\p{Ll}+\\s+)*?" +
            "(?:(?:Frau|Herr|Tante|Onkel|Oma|Opa|Dr\\.|Doktor|Familie|Schwester)\\s+)?\\p{Lu}[\\p{L}\\d.'’-]*)\\s+(?:(.+?)\\s+)?(\\p{Ll}{2,})$",
    )
    private val deComing = Regex("(?:.*(?:komm|geh|fähr|fahr|flieg)\\p{Ll}*|ist|sind|anruft|anrufen)")

    /** What follows "dass" or "that", as one would write it down. */
    fun clause(text: String, english: Boolean): String {
        val t = text.replace(Regex("\\s+"), " ").trim(' ', ',', '.', ';', ':', '!', '?', '-')
        if (english || t.isEmpty()) return t
        val own = deOwnClause.find(t)
        return if (own != null) ownClause(t.substring(own.range.last + 1).trim()).ifEmpty { t } else others(t)
    }

    /** "Die Mülltonne rausstelle" → "Mülltonne rausstellen", "zum Zahnarzt muss" → "zum Zahnarzt". */
    private fun ownClause(t: String): String {
        val words = t.split(' ')
        val last = words.last().trimEnd(',', '.')
        val done = when {
            last.lowercase() in deModal -> words.dropLast(1).joinToString(" ")
            last.firstOrNull()?.isLowerCase() == true && last.endsWith("e") && last.length > 3 -> (words.dropLast(1) + infinitive(last)).joinToString(" ")
            else -> t
        }
        return article.replaceFirst(done.trim(' ', ','), "")
    }

    /** "Der Techniker um 10 vorbeikommt" → "Der Techniker kommt um 10 vorbei". */
    private fun others(t: String): String {
        val m = deOther.matchEntire(t) ?: return t
        var who = m.groupValues[1]
        var middle = m.groupValues[2]
        val verb = m.groupValues[3]
        // "Tina Müller kommt": two names, not somebody and something.
        val name = Regex("^(\\p{Lu}[\\p{L}'’-]*)(?:\\s+(.*))?$").matchEntire(middle)
        if (name != null && deComing.matches(verb) && (name.groupValues[2].isEmpty() || name.groupValues[2].first().isLowerCase())) {
            who += " " + name.groupValues[1]
            middle = name.groupValues[2]
        }
        // "Omas Schlüssel", "Tinas Auto": whose it is, and it.
        if (name != null && middle.isNotEmpty() && verb != "hat" && Regex("\\p{Lu}\\p{Ll}+['’]?s").matches(who)) {
            who += " " + name.groupValues[1]
            middle = name.groupValues[2]
        }
        if (middle.isBlank() && verb in setOf("ist", "sind", "stattfindet", "stattfinden", "haben", "hat")) return article.replaceFirst(who, "")
        val parted = deParted.matchEntire(verb)?.takeUnless { deWhole.matches(verb) }
        return listOf(who, parted?.groupValues?.get(2) ?: verb, middle, parted?.groupValues?.get(1).orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
    }

    // "Ich treffe Anna", and turned round once the day in front is read: "hole ich die Kinder ab".
    private val deOwn = re("^(?:(?:ich|wir)\\s+(\\p{L}{2,}e|\\p{L}{2,}en)|(\\p{L}{2,}e|\\p{L}{2,}en)\\s+(?:ich|wir))$R\\s*$DE_SMALL(.*)$")
    // "Am Mittwoch werde ich abgeholt", "ich werde meine Eltern besuchen": what will be.
    private val deWill = re("^(?:ich\\s+werde|werde\\s+ich|wir\\s+werden|werden\\s+wir)$R\\s+(.+)$")
    private val done = Regex("(?:\\p{L}*ge\\p{Ll}{2,}(?:t|en)|operiert|untersucht|entlassen|besucht|behandelt|geimpft)")
    private val notDoing = setOf("heute", "alleine", "gerne", "beide", "alle", "eine", "keine", "seine", "ihre", "glaube", "denke", "meine", "hoffe", "finde", "vermute", "habe", "haben", "möchte", "werde", "sollte", "müsste", "könnte", "würde", "bitte")

    /** "Ich hole die Kinder ab" → "die Kinder abholen": what is to be done, not who does it. Anything else stays. */
    fun doing(text: String): String {
        deWill.matchEntire(text)?.let { m ->
            val what = m.groupValues[1].trim()
            // "Abgeholt werden", but "meine Eltern besuchen".
            return if (done.matches(what.split(' ').last())) "$what werden" else what
        }
        val m = deOwn.matchEntire(text) ?: return text
        val verb = m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase()
        if (verb in notDoing) return text
        val words = m.groupValues[3].trim().split(' ').filter { it.isNotEmpty() }
        val part = words.lastOrNull()?.lowercase()?.takeIf { Regex(DE_PARTS).matches(it) }
        return ((if (part != null) words.dropLast(1) else words) + (part.orEmpty() + infinitive(verb))).joinToString(" ")
    }

    /** "Rausstelle" → "rausstellen", "sammle" → "sammeln", "erinnere" → "erinnern"; "fahren" stays. */
    fun infinitive(verb: String): String = when {
        !verb.endsWith("e") -> verb
        verb.endsWith("tue") -> verb.dropLast(1) + "n"
        Regex(".*[^aeiouäöülh]le").matches(verb) -> verb.dropLast(2) + "eln"
        Regex(".*[^aeiouäöü]ere").matches(verb) -> verb.dropLast(3) + "ern"
        else -> verb + "n"
    }
}
