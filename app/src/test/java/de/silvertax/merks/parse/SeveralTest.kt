package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Several appointments in one sentence, and what is one although it sounds like two. */
class SeveralTest {
    // A Tuesday afternoon.
    private val now = LocalDateTime.of(2026, 12, 22, 14, 5)

    private fun line(p: Parsed) = listOfNotNull(
        p.start?.let { if (p.allDay) it.toLocalDate().toString() else it.toString() },
        p.end?.let { "–" + if (p.allDay) it.toLocalDate() else it.toLocalTime() },
        p.title,
    ).joinToString(" ")

    private fun de(text: String) = Several.read(text, now, english = false)
    private fun en(text: String) = Several.read(text, now, english = true, monthFirst = true)
    private fun says(text: String, vararg entries: String) = assertEquals(text, entries.toList(), de(text).map { line(it) })
    private fun saysEn(text: String, vararg entries: String) = assertEquals(text, entries.toList(), en(text).map { line(it) })

    @Test fun eachWithItsOwnDayAndTime() {
        says("Morgen um 10 Zahnarzt und übermorgen um 15 Uhr Friseur", "2026-12-23T10:00 Zahnarzt", "2026-12-24T15:00 Friseur")
        says(
            "Am 5. Januar um 10 Uhr Zahnarzt, am 7. Januar um 14 Uhr Friseur und am 9. Januar um 11 Fußpflege",
            "2027-01-05T10:00 Zahnarzt", "2027-01-07T14:00 Friseur", "2027-01-09T11:00 Fußpflege",
        )
        says("Flug am 5. Januar um 14 Uhr, Rückflug am 12. Januar um 18 Uhr", "2027-01-05T14:00 Flug", "2027-01-12T18:00 Rückflug")
        says("Morgen um 10 Zahnarzt. Übermorgen um 15 Uhr Friseur.", "2026-12-23T10:00 Zahnarzt", "2026-12-24T15:00 Friseur")
        saysEn("Monday 9 am lab and Tuesday 11 am doctor", "2026-12-28T09:00 Lab", "2026-12-29T11:00 Doctor")
    }

    /** "Und um 11": on the day of the one before. */
    @Test fun theDayGoesOn() {
        says("Morgen um 9 Labor und um 11 Hausarzt", "2026-12-23T09:00 Labor", "2026-12-23T11:00 Hausarzt")
        says("Freitag 10 Uhr Zahnarzt danach 12 Uhr Essen mit Lisa", "2026-12-25T10:00 Zahnarzt", "2026-12-25T12:00 Essen mit Lisa")
        says(
            "Morgen zwischen 10 und 12 Uhr kommt der Techniker und um 15 Uhr der Klempner",
            "2026-12-23T10:00 –12:00 Der Techniker kommt", "2026-12-23T15:00 Der Klempner",
        )
        saysEn("Tomorrow at 9 lab and at 11 doctor", "2026-12-23T09:00 Lab", "2026-12-23T11:00 Doctor")
    }

    /** A long text is no list of appointments, and is read in no time (it took seconds). */
    @Test(timeout = 5_000) fun aLongTextStaysOne() {
        val text = "Morgen um 10 Zahnarzt, " + "Milch, Brot, Butter und Eier kaufen, dann zur Post und das Paket für Oma abholen, danach tanken. ".repeat(40)
        for (n in 1..5) assertEquals(1, de(text).size)
    }

    /** "… und nachmittags zum Friseur": another part of the same day. */
    @Test fun anotherPartOfTheDay() {
        says("Morgen Vormittag Fenster putzen und nachmittags zum Friseur", "2026-12-23T09:00 Fenster putzen", "2026-12-23T15:00 Zum Friseur")
        says(
            "Am Samstag um 10 Einkaufen, mittags Essen mit Oma und abends Kino",
            "2026-12-26T10:00 Einkaufen", "2026-12-26T12:00 Essen mit Oma", "2026-12-26T19:00 Kino",
        )
        saysEn("Tomorrow morning clean the windows and in the afternoon hairdresser", "2026-12-23T09:00 Clean the windows", "2026-12-23T15:00 Hairdresser")
    }

    /** "The day after": counted from the one named just before, not from today. */
    @Test fun theDayAfterTheOneBefore() {
        says("Morgen um 10 Zahnarzt und am nächsten Tag um 3 Friseur", "2026-12-23T10:00 Zahnarzt", "2026-12-24T15:00 Friseur")
        says(
            "Freitag um 9 Labor, am Tag darauf um 11 Hausarzt und einen Tag später um 15 Uhr Physiotherapie",
            "2026-12-25T09:00 Labor", "2026-12-26T11:00 Hausarzt", "2026-12-27T15:00 Physiotherapie",
        )
        saysEn("Tomorrow at 10 dentist and the day after at 3 hairdresser", "2026-12-23T10:00 Dentist", "2026-12-24T15:00 Hairdresser")
        saysEn("Friday dentist at 10 and the next day hairdresser", "2026-12-25T10:00 Dentist", "2026-12-26 Hairdresser")
        // "The day after tomorrow" is what it always was, and with nothing before it there is nothing to count from.
        saysEn("The day after tomorrow at 3 hairdresser", "2026-12-24T15:00 Hairdresser")
        saysEn("The day after the party clean up", "The day after the party clean up")
    }

    /** Pills twice a day, a class twice a week: what it is about is said once. */
    @Test fun theSameThingAtSeveralTimes() {
        says("Um 8, 12 und 18 Uhr Tabletten", "2026-12-23T08:00 Tabletten", "2026-12-23T12:00 Tabletten", "2026-12-22T18:00 Tabletten")
        says("Tabletten um 8 Uhr morgens und 18 Uhr abends", "2026-12-23T08:00 Tabletten", "2026-12-22T18:00 Tabletten")
        val pills = de("Jeden Tag um 8 und um 18 Uhr Tabletten nehmen")
        assertEquals(listOf("2026-12-23T08:00 Tabletten nehmen", "2026-12-22T18:00 Tabletten nehmen"), pills.map { line(it) })
        assertTrue(pills.all { it.repeat == Repeat(RepeatUnit.DAY, 1) && it.kind == Kind.REMINDER })
        assertEquals(pills.map { it.repeat }, de("Morgens und abends Tabletten nehmen").map { it.repeat })
        val sport = de("Montags und mittwochs um 9 Uhr Gymnastik")
        assertEquals(listOf("2026-12-28T09:00 Gymnastik", "2026-12-23T09:00 Gymnastik"), sport.map { line(it) })
        assertTrue(sport.all { it.repeat == Repeat(RepeatUnit.WEEK, 1) })
        assertTrue(de("Jeden Dienstag und Donnerstag um 17 Uhr Training").all { it.repeat == Repeat(RepeatUnit.WEEK, 1) })
        says("Am 5., 12. und 19. Januar um 9 Uhr Physio", "2027-01-05T09:00 Physio", "2027-01-12T09:00 Physio", "2027-01-19T09:00 Physio")
        says("Zahnarzt am 5. Januar und 8. Januar um 10", "2027-01-05T10:00 Zahnarzt", "2027-01-08T10:00 Zahnarzt")
        says("Am 5. Januar von 10 bis 12 und von 14 bis 16 Uhr Schulung", "2027-01-05T10:00 –12:00 Schulung", "2027-01-05T14:00 –16:00 Schulung")
        saysEn("On January 5, 12 and 19 at 9 am physio", "2027-01-05T09:00 Physio", "2027-01-12T09:00 Physio", "2027-01-19T09:00 Physio")
        assertTrue(en("Take pills every morning and evening").let { it.size == 2 && it.all { p -> p.repeat == Repeat(RepeatUnit.DAY, 1) } })
    }

    @Test fun severalBirthdays() {
        val all = de("Geburtstag Ronny 14. Februar und Mia 3. März")
        assertEquals(listOf("2027-02-14 Geburtstag Ronny", "2027-03-03 Geburtstag Mia"), all.map { line(it) })
        assertTrue(all.all { it.repeat == Repeat(RepeatUnit.YEAR, 1) })
        // In the birthdays tab without the word for it.
        says("Ronny 14. Februar, Mia 3. März, Anna 7. Mai", "2027-02-14 Ronny", "2027-03-03 Mia", "2027-05-07 Anna")
    }

    /** "Erinnere mich" counts for all of them, and so does when to remind. */
    @Test fun remindingCountsForAll() {
        val both = de("Erinnere mich morgen um 8 an die Tabletten und am Freitag an den Müll")
        assertEquals(listOf("2026-12-23T08:00 Tabletten", "2026-12-25T09:00 Müll"), both.map { line(it) })
        assertTrue(both.all { it.kind == Kind.REMINDER })
        val day = de("Morgen um 9 Labor, um 11 Hausarzt und um 13 Uhr Mittagessen mit Lisa, erinnere mich eine Stunde vorher")
        assertEquals(3, day.size)
        assertTrue(day.all { it.remind == listOf(60) && it.kind == Kind.APPOINTMENT })
    }

    /** One appointment, however many commas and "und" it has. */
    @Test fun oneStaysOne() {
        for ((text, entry) in listOf(
            "Morgen um 10 Zahnarzt, Karte mitnehmen" to "2026-12-23T10:00 Zahnarzt, Karte mitnehmen",
            "Morgen um 10 Zahnarzt und danach einkaufen" to "2026-12-23T10:00 Zahnarzt und danach einkaufen",
            "Dienstag, 5. Januar, 10 Uhr, Zahnarzt" to "2027-01-05T10:00 Zahnarzt",
            "Am Montag, den 4. Januar, um 10 Uhr Zahnarzt" to "2027-01-04T10:00 Zahnarzt",
            "Morgen früh, 8 Uhr, Zahnarzt" to "2026-12-23T08:00 Zahnarzt",
            "Um 10 Uhr, Zahnarzt, am Montag" to "2026-12-28T10:00 Zahnarzt",
            "Heute, Dienstag, um 18 Uhr Chor" to "2026-12-22T18:00 Chor",
            "Treffen mit Anna und Tom am Samstag um 3" to "2026-12-26T15:00 Treffen mit Anna und Tom",
            "Samstag Hochzeit von Anna und Tom 13 Uhr" to "2026-12-26T13:00 Hochzeit von Anna und Tom",
            "Zwischen 10 und 12 Uhr kommt morgen der Techniker" to "2026-12-23T10:00 –12:00 Der Techniker kommt",
            "Von Montag, 4. Januar, bis Freitag, den 8. Januar, Kur" to "2027-01-04 –2027-01-08 Kur",
            "Am 24. und 25. Dezember Weihnachten bei Oma" to "2026-12-24 –2026-12-25 Weihnachten bei Oma",
            "Samstag und Sonntag Flohmarkt" to "2026-12-26 –2026-12-27 Flohmarkt",
            "Morgen einkaufen: Milch, Brot, Eier und Butter" to "2026-12-23 Einkaufen: Milch, Brot, Eier und Butter",
            "Brot und Milch kaufen" to "Brot und Milch kaufen",
        )) says(text, entry)
        saysEn("Tomorrow at 10 dentist, bring insurance card", "2026-12-23T10:00 Dentist, bring insurance card")
        saysEn("Saturday wedding of Anna and Tom 1 pm", "2026-12-26T13:00 Wedding of Anna and Tom")
        saysEn("Tuesday, January 5, 10 am, dentist", "2027-01-05T10:00 Dentist")
    }

    /** With a day chosen in the calendar, everything is on it that names no other. */
    @Test fun onTheDayChosen() {
        val on = LocalDate.of(2027, 1, 8)
        fun chosen(text: String, vararg entries: String) = assertEquals(text, entries.toList(), Several.read(text, now, english = false, on = on).map { line(it) })
        chosen("um 10 Zahnarzt", "2027-01-08T10:00 Zahnarzt")
        // In the afternoon, "um 8" is still that morning.
        chosen("Zahnarzt um 8", "2027-01-08T08:00 Zahnarzt")
        chosen("Yoga von 10 bis 11 Uhr", "2027-01-08T10:00 –11:00 Yoga")
        // Without a time it is the whole day, and no note.
        chosen("Zahnarzt.", "2027-01-08 Zahnarzt")
        chosen("Treffen mit Paul und Anna", "2027-01-08 Treffen mit Paul und Anna")
        chosen("Urlaub für drei Tage", "2027-01-08 –2027-01-10 Urlaub")
        chosen("Notiz: Milch kaufen", "Milch kaufen")
        chosen("Trag bitte Zahnarzt um 10 ein", "2027-01-08T10:00 Zahnarzt")
        chosen("Hallo Merks, um 10 Zahnarzt bitte", "2027-01-08T10:00 Zahnarzt")
        chosen("um 10 Zahnarzt und um 12 Friseur", "2027-01-08T10:00 Zahnarzt", "2027-01-08T12:00 Friseur")
        // Another day that is named comes first.
        chosen("morgen um 10 Zahnarzt", "2026-12-23T10:00 Zahnarzt")
        chosen("am 5. Februar Zahnarzt", "2027-02-05 Zahnarzt")
        chosen("in zwei Stunden Herd aus", "2026-12-22T16:05 Herd aus")
        val reminder = Several.read("Erinnere mich an die Blumen", now, english = false, on = on).single()
        assertEquals(Kind.REMINDER to "2027-01-08T09:00 Blumen", reminder.kind to line(reminder))
        val weekly = Several.read("jede Woche um 10 Yoga", now, english = false, on = on).single()
        assertEquals(Repeat(RepeatUnit.WEEK, 1) to "2027-01-08T10:00 Yoga", weekly.repeat to line(weekly))
        val english = Several.read("put dentist at 10 in my calendar", now, english = true, monthFirst = true, on = on).single()
        assertEquals("2027-01-08T10:00 Dentist", line(english))
        // Today chosen by hand: "um 8" is this evening, and what is over by now stays on it.
        assertEquals("2026-12-22T20:00 Kino", line(Several.read("um 8 Kino", now, english = false, on = now.toLocalDate()).single()))
    }

    /** A date in a series of dates is not taken for a repetition of the others. */
    @Test fun onlyWhatIsSaidRepeats() {
        val two = de("Jeden Montag um 18 Uhr Yoga und am 5. Januar um 10 Zahnarzt")
        assertEquals(listOf(Repeat(RepeatUnit.WEEK, 1), null), two.map { it.repeat })
        assertEquals(LocalDate.of(2027, 1, 5), two[1].start!!.toLocalDate())
    }
}
