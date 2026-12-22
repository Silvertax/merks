package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

/** Whole sentences, as people talk, and the short title they become. The day and the time are read as ever. */
class WordingTest {
    // A Tuesday afternoon.
    private val now = LocalDateTime.of(2026, 12, 22, 14, 5)

    private fun line(p: Parsed) = listOfNotNull(p.kind.name.take(1), p.start?.let { if (p.allDay) it.toLocalDate().toString() else it.toString() }, p.title).joinToString(" ")
    private fun de(text: String, vararg entries: String) = assertEquals(text, entries.toList(), Several.read(text, now, english = false).map { line(it) })
    private fun en(text: String, vararg entries: String) = assertEquals(text, entries.toList(), Several.read(text, now, english = true, monthFirst = true).map { line(it) })

    /** "… daran, dass ich …": what is to be done, as one would write it down. */
    @Test fun aSentenceBecomesTheThingToDo() {
        de("Erinnere mich daran, dass ich morgen um 10 zum Zahnarzt muss", "R 2026-12-23T10:00 Zum Zahnarzt")
        de("Erinnere mich daran dass ich morgen um 10 einen Termin beim Zahnarzt habe", "R 2026-12-23T10:00 Termin beim Zahnarzt")
        de("Erinnere mich in einer Stunde, dass ich den Kuchen aus dem Ofen hole", "R 2026-12-22T15:05 Kuchen aus dem Ofen holen")
        de("Erinnere mich heute Abend daran dass wir noch einkaufen müssen", "R 2026-12-22T19:00 Einkaufen")
        de("Denk dran, das ich morgen um 8 zum Blutabnehmen muss", "R 2026-12-23T08:00 Zum Blutabnehmen")
        de("Könntest du mich bitte daran erinnern, dass ich morgen um 9 Mama anrufe", "R 2026-12-23T09:00 Mama anrufen")
        de("Morgen um 10 Zahnarzt, erinnere mich dass ich die Karte mitnehme", "R 2026-12-23T10:00 Zahnarzt, Karte mitnehmen")
        en("Remind me tomorrow morning that I have to take out the trash", "R 2026-12-23T09:00 Take out the trash")
        en("Remind me on Friday that we need to buy a present", "R 2026-12-25T09:00 Buy a present")
        en("Don't let me forget to call mum tomorrow at 9", "R 2026-12-23T09:00 Call mum")
    }

    /** Someone else does it: the verb goes where it belongs. */
    @Test fun someoneElse() {
        de("Merk dir, dass am Freitag um 10 der Klempner kommt", "A 2026-12-25T10:00 Der Klempner kommt")
        de("Erinnere mich morgen um 10, dass der Techniker vorbeikommt", "R 2026-12-23T10:00 Der Techniker kommt vorbei")
        de("Erinnere mich am Sonntag daran, dass Tina Müller kommt", "R 2026-12-27T09:00 Tina Müller kommt")
        de("Erinnere mich in 10 Minuten daran, dass die Nudeln fertig sind", "R 2026-12-22T14:15 Die Nudeln sind fertig")
        de("Schreib auf, dass die Heizung 2 Bar braucht", "N Die Heizung braucht 2 Bar")
        de("Merk dir bitte, dass Omas Schlüssel im Schrank liegt", "N Omas Schlüssel liegt im Schrank")
        // Still a birthday, every year.
        assertEquals(Repeat(RepeatUnit.YEAR, 1), RuleParser.parse("Erinnere mich daran, dass Tina am 5. Mai Geburtstag hat", now).repeat)
    }

    /** Who does it is known: "Ich hole die Kinder ab" is about the children. */
    @Test fun whatIDo() {
        de("Morgen um 16 Uhr hole ich die Kinder ab", "A 2026-12-23T16:00 Die Kinder abholen")
        de("Am Samstag treffen wir uns um 14 Uhr mit Tina", "A 2026-12-26T14:00 Mit Tina treffen")
        de("Ich rufe morgen um 10 Mama an", "R 2026-12-23T10:00 Mama anrufen")
        de("Ich bin am Samstag um 19 Uhr bei Petra eingeladen", "A 2026-12-26T19:00 Bei Petra eingeladen")
        de("Ich glaube morgen um 10 ist Zahnarzt", "A 2026-12-23T10:00 Zahnarzt")
        de("Es kommt morgen um 9 der Elektriker", "A 2026-12-23T09:00 Der Elektriker kommt")
        de("Am Mittwoch um 14 Uhr werde ich abgeholt", "A 2026-12-23T14:00 Abgeholt werden")
        de("Ich werde am Freitag meine Eltern besuchen", "A 2026-12-25 Meine Eltern besuchen")
        // Not a verb, however it ends.
        de("Wir beide am Samstag um 15 Uhr Kaffee bei Lisa", "A 2026-12-26T15:00 Wir beide Kaffee bei Lisa")
        en("I'm meeting Anna on Saturday at 3 pm", "A 2026-12-26T15:00 Meeting Anna")
        en("I pick up the kids at 4", "A 2026-12-22T16:00 Pick up the kids")
        en("I have to be at the dentist tomorrow at 10", "A 2026-12-23T10:00 At the dentist")
    }

    /** What is left once the day in front is taken out: in the order one would write it, with all that belongs to the verb. */
    @Test fun whatIsLeftReadsWell() {
        de("Am Montag um 9 ruft die Krankenkasse an", "A 2026-12-28T09:00 Die Krankenkasse ruft an")
        de("Am Montag geht die Schule wieder los", "A 2026-12-28 Die Schule geht wieder los")
        de("Übermorgen muss das Auto zum TÜV", "A 2026-12-24 Das Auto muss zum TÜV")
        de("Der Termin beim Hautarzt ist am 12. Januar um 10 Uhr 20", "A 2027-01-12T10:20 Termin beim Hautarzt")
        de("Zahnarzttermin auf den 5. Januar um 9 Uhr", "A 2027-01-05T09:00 Zahnarzttermin")
        de("Fahren üben am Samstag um 10", "A 2026-12-26T10:00 Fahren üben")
        de("Ruf morgen um 10 Mama an", "R 2026-12-23T10:00 Ruf Mama an")
        de("Räum am Samstag die Garage auf", "A 2026-12-26 Räum die Garage auf")
        en("The appointment with the skin doctor is on January 12 at 10:20", "A 2027-01-12T10:20 Appointment with the skin doctor")
        en("Turn the heating on at 6", "R 2026-12-22T18:00 Turn the heating on")
        en("Dentist on Friday", "A 2026-12-25 Dentist")
    }

    @Test fun moreWaysToAsk() {
        de("Denk morgen an die Milch", "R 2026-12-23T09:00 Milch")
        de("Sag mir morgen um 10 Bescheid dass die Wäsche fertig ist", "R 2026-12-23T10:00 Die Wäsche ist fertig")
        de("Stell einen Timer auf 10 Minuten", "R 2026-12-22T14:15 Timer")
        de("Stell mir einen Timer auf eine halbe Stunde für die Eier", "R 2026-12-22T14:35 Eier")
        de("Timer 20 Minuten Pizza", "R 2026-12-22T14:25 Pizza")
        de("Am dritten um halb neun Physio", "A 2027-01-03T08:30 Physio")
        en("Remember the milk tomorrow", "R 2026-12-23T09:00 Milk")
        en("Tell me tomorrow at 10 that the laundry is done", "R 2026-12-23T10:00 The laundry is done")
        en("Set a timer for half an hour for the eggs", "R 2026-12-22T14:35 Eggs")
        en("On the third at 8:30 physio", "A 2027-01-03T08:30 Physio")
    }

    /** What is only said to Merks is no part of it. */
    @Test fun politeness() {
        de("Hallo Merks, morgen um 10 Zahnarzt bitte", "A 2026-12-23T10:00 Zahnarzt")
        de("Guten Morgen, trag bitte Friseur am Donnerstag um 9 ein, danke", "A 2026-12-24T09:00 Friseur")
        de("Trag bitte ein: Zahnarzt am Freitag um 10", "A 2026-12-25T10:00 Zahnarzt")
        de("Trag mir am Freitag um 10 den Zahnarzt ein", "A 2026-12-25T10:00 Zahnarzt")
        de("Neuer Termin: Zahnarzt morgen um 10", "A 2026-12-23T10:00 Zahnarzt")
        de("Merke dir bitte: Schlüssel liegt bei Nachbar Schmidt", "N Schlüssel liegt bei Nachbar Schmidt")
        en("Hi, please add lunch with Sarah on Friday at noon to my calendar, thanks", "A 2026-12-25T12:00 Lunch with Sarah")
        en("Add a dentist appointment tomorrow at 10", "A 2026-12-23T10:00 Dentist appointment")
        en("Please make a note that the spare key is at Tom's", "N The spare key is at Tom's")
        // Things to do that only sound like it.
        de("Schreib Tante Erika eine Karte", "N Schreib Tante Erika eine Karte")
        de("Trag morgen um 17 Uhr den Müll raus", "R 2026-12-23T17:00 Trag den Müll raus")
        en("Add milk to the shopping list", "N Add milk to the shopping list")
        en("That was a nice evening", "N That was a nice evening")
    }

    /** Two days in one sentence: the one to ring on, and the one it is about, which stays in the text. */
    @Test fun remindedAheadOfAnotherDay() {
        de("Erinnere mich heute Abend um 8 daran, dass ich morgen um 10 zum Zahnarzt muss", "R 2026-12-22T20:00 Morgen um 10 zum Zahnarzt")
        de("Erinnere mich am Montagabend daran, dass am Dienstag Müllabfuhr ist", "R 2026-12-28T19:00 Am Dienstag Müllabfuhr")
        de("Erinnere mich am Donnerstag daran, ein Geschenk für die Party am Samstag zu kaufen", "R 2026-12-24T09:00 Geschenk für die Party am Samstag kaufen")
        de("Erinnere mich morgen um 8 an den Zahnarzt am Freitag", "R 2026-12-23T08:00 Zahnarzt am Freitag")
        en("Remind me tonight that the bins go out tomorrow", "R 2026-12-22T19:00 Bins go out tomorrow")
        en("Remind me on Thursday to buy a present for the party on Saturday", "R 2026-12-24T09:00 Buy a present for the party on Saturday")
        // One day and its time, wherever they stand, are one; and two reminders stay two.
        de("Erinnere mich morgen an die Tabletten um 8", "R 2026-12-23T08:00 Tabletten")
        de("Erinnere mich morgen um 8 an die Tabletten und am Freitag an den Müll", "R 2026-12-23T08:00 Tabletten", "R 2026-12-25T09:00 Müll")
    }

    @Test fun verbsAsTheyAreWrittenDown() {
        for ((said, written) in listOf(
            "hole" to "holen", "rausstelle" to "rausstellen", "sammle" to "sammeln", "wechsle" to "wechseln", "ändere" to "ändern", "füttere" to "füttern",
            "repariere" to "reparieren", "bezahle" to "bezahlen", "spüle" to "spülen", "tue" to "tun", "fahren" to "fahren",
        )) assertEquals(written, Wording.infinitive(said))
    }

    @Test fun notes() {
        assertEquals("Milch kaufen", Wording.note("Notiz: Milch kaufen", english = false))
        assertEquals("", Wording.note("Notiz", english = false))
        assertEquals("Die Heizung braucht 2 Bar", Wording.note("Schreib bitte auf, dass die Heizung 2 Bar braucht", english = false))
        assertEquals("Buy batteries", Wording.note("Note to self buy batteries", english = true))
        assertEquals("Hi-Fi-Anlage reparieren", Wording.note("Hi-Fi-Anlage reparieren", english = false))
    }
}
