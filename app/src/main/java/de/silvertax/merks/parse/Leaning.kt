package de.silvertax.merks.parse

/**
 * What an entry is about says which half of the day a bare "um 7" or "at 8" means: the dentist sees
 * nobody at 7 in the evening, and the cinema opens at no 8 in the morning. It also tells what is to be done
 * at that very moment (pills, the oven, getting up), which rings on time instead of an hour ahead.
 */
internal enum class Leaning {
    /** Getting up: any hour from 3 on is in the morning. */
    EARLY,

    /** Doctors, offices, craftsmen, school: 7 is in the morning, and 8 is not moved to the evening. */
    MORNING,

    /** Cinema, dinner, a party: 5 to 10 is in the evening. */
    EVENING,

    NONE,
    ;

    /** The hour of the day meant by [h] (1 to 12) said without anything else, as people say it. */
    fun hour(h: Int, morning: Boolean, evening: Boolean): Int = when {
        h !in 1..11 || morning -> h
        evening -> h + 12
        this == EARLY && h >= 3 -> h
        this == EVENING && h in 5..10 -> h + 12
        this == MORNING && h >= 7 -> h
        // "Um 3" is in the afternoon, "um 7" in the evening.
        h <= 7 -> h + 12
        else -> h
    }

    /** Whether an hour already over today may stand for the same one in the evening ("um 8" said at noon). */
    val mayMean: Boolean get() = this == EVENING || this == NONE

    companion object {
        private fun re(p: String) = Regex("(?<![\\p{L}\\d])(?:$p)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)

        private val deEarly = re("aufstehen|aufwachen|weck\\p{L}*|wecker")
        private val enEarly = re("get(?:ting)?\\s+up|wak(?:e|ing)(?:\\s+up|\\s+me(?:\\s+up)?)?|wake-?up|alarm")
        private val deEvening = re(
            "abendessen|abendbrot|abendmahl|dinner|kino\\p{L}*|konzert\\p{L}*|theater\\p{L}*|oper|musical|\\p{L}*party|feiern|\\p{L}*feier|disco|disko|" +
                "\\p{L}*stammtisch|tatort|fernseh\\p{L}*|film\\p{L}*|kneipe|bar|cocktails?|grillen|grillabend|\\p{L}+abend|sternwarte|feuerwerk",
        )
        private val enEvening = re("dinner|supper|cinema|movies?|movie\\s+night|concert|theat(?:er|re)|opera|musical|party|disco|club|pub|bar|drinks|cocktails?|bbq|barbecue|fireworks|\\p{L}+\\s+night")
        private val deMorning = re(
            "\\p{L}*(?:arzt|ärztin|ärzte)\\p{L}*|orthopäd\\p{L}*|urolog\\p{L}*|kardiolog\\p{L}*|hautarzt|neurolog\\p{L}*|internist\\p{L}*|gynäkolog\\p{L}*|" +
                "praxis|labor\\p{L}*|blutabnahme|blut\\s+abnehmen|\\p{L}*impf\\p{L}*|mrt|ct|röntgen\\p{L}*|ultraschall|op|operation|krankenhaus|physio\\p{L}*|" +
                "\\p{L}*amt|behörde|rathaus|bürgerbüro|jobcenter|sparkasse|bank|notar\\p{L}*|anwalt\\p{L}*|werkstatt|tüv|\\p{L}*handwerker|klempner|elektriker|maler|" +
                "monteur\\p{L}*|\\p{L}*techniker|schornsteinfeger|lieferung|friseur\\p{L}*|frisör\\p{L}*|fußpflege|schule|kita|kindergarten|arbeit|büro|besprechung|" +
                "meeting|\\p{L}*kasse|\\p{L}*versicherung|hausverwaltung|vorstellungsgespräch|schulung|prüfung|klausur|frühstück\\p{L}*|brunch|wochenmarkt|umzug|bus|zug|flug",
        )
        private val enMorning = re(
            "\\p{L}*doctor\\p{L}*|dr\\.?|dentist\\p{L}*|orthopedist|urologist|cardiologist|dermatologist|neurologist|gyn(?:a)?ecologist|podiatrist|" +
                "practice|lab|blood\\s+(?:test|work|draw)|vaccination|flu\\s+shot|shot|mri|ct\\s+scan|x-?ray|ultrasound|surgery|hospital|physio\\p{L}*|" +
                "city\\s+hall|office|dmv|bank|notary|lawyer|garage|inspection|plumber|electrician|painter|technician|repairman|chimney\\s+sweep|delivery|" +
                "hairdresser|haircut|barber|school|kindergarten|daycare|work|meeting|stand-?up|interview|training|exam|breakfast|brunch|market|bus|train|flight",
        )

        fun of(text: String, english: Boolean): Leaning = when {
            (if (english) enEarly else deEarly).containsMatchIn(text) -> EARLY
            (if (english) enEvening else deEvening).containsMatchIn(text) -> EVENING
            (if (english) enMorning else deMorning).containsMatchIn(text) -> MORNING
            else -> NONE
        }

        private val deChore = re(
            "\\p{L}*tabletten?|pillen?|medikamente?n?|medizin|\\p{L}*tropfen|nasenspray|salbe|spritze|insulin|antibiotik\\p{L}*|vitamine?|blutdruck|blutzucker|" +
                "inhalieren|aufstehen|aufwachen|weck\\p{L}*|wecker|\\p{L}*müll(?:tonnen?|eimer|beutel|sack)?|(?:bio|papier|rest|gelbe|blaue|schwarze|braune)\\s?tonne|" +
                "\\p{L}*(?:abfall|tonnen?|altpapier|glas|flaschen)\\s+(?:raus|weg|hoch|runter)(?:stellen|bringen|tragen)|gelbe[rn]?\\s+s[aä]ck\\p{L}*|gießen|wäsche|waschmaschine|" +
                "trockner|spülmaschine|geschirrspüler|(?:herd|ofen|backofen)(?:\\s+(?:aus|ausmachen|ausschalten|an))?|kuchen\\s+raus\\p{L}*|füttern|gassi(?:\\s+gehen)?|" +
                "lüften|anrufen|zurückrufen|ruf\\p{L}*\\s+(?!.*nicht).+\\s+(?:an|zurück)|(?:mach|schalt|stell|dreh)\\p{L}*\\s+.+\\s+(?:an|aus|ab|ein)",
        )
        private val enChore = re(
            "pills?|tablets?|medication|medicines?|meds|(?:eye|ear)\\s*drops|insulin|injection|antibiotics?|vitamins?|blood\\s+(?:pressure|sugar)|get\\s+up|wake\\s+\\p{L}+(?:\\s+up)?|" +
                "(?:set\\s+(?:an?|my|the)\\s+)?alarm$|(?:take|put)\\s+out\\s+the\\s+(?:trash|garbage|rubbish|bins?)|water\\s+the\\s+\\p{L}+|laundry|washing\\s+machine|dryer|dishwasher|" +
                "(?:turn|switch)\\s+(?:off|on)\\s+.*|(?:turn|switch)\\s+.+\\s+(?:off|on)|feed\\s+.*|walk\\s+the\\s+dog|call\\s+(?!with\\b).*|call\\s+back",
        )

        // "Spritze beim Hausarzt": somewhere to go after all.
        private val deGoing = re("beim|bei|zum|zur|praxis|\\p{L}*arzt")
        private val enGoing = re("at|doctor'?s?|dr\\.?|clinic")

        /** Something to do at the time said, rather than somewhere to be: it rings then, not an hour before. */
        fun isChore(title: String, english: Boolean): Boolean =
            (if (english) enChore else deChore).containsMatchIn(title) && !(if (english) enGoing else deGoing).containsMatchIn(title)
    }
}
