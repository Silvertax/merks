package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RuleParserTest {
    // A Wednesday evening.
    private val now = LocalDateTime.of(2026, 11, 11, 20, 0)

    private fun check(
        text: String, kind: Kind, start: String?, title: String, allDay: Boolean = false,
        end: String? = null, repeat: Repeat? = null, at: LocalDateTime = now,
    ) {
        val p = RuleParser.parse(text, at)
        assertEquals("kind of '$text'", kind, p.kind)
        assertEquals("start of '$text'", start?.let { LocalDateTime.parse(it) }, p.start)
        assertEquals("end of '$text'", end?.let { LocalDateTime.parse(it) }, p.end)
        assertEquals("title of '$text'", title, p.title)
        assertEquals("allDay of '$text'", allDay, p.allDay)
        if (repeat != null) assertEquals("repeat of '$text'", repeat, p.repeat)
    }

    private val mondayMorning = LocalDateTime.of(2026, 11, 9, 9, 0)
    private val saturdayMorning = LocalDateTime.of(2026, 11, 14, 10, 0)

    @Test fun tomorrowAtTen() = check("Morgen um 10 Zahnarzt", Kind.APPOINTMENT, "2026-11-12T10:00", "Zahnarzt")

    @Test fun weekdayHalf() = check(
        "Ich habe am Dienstag um halb drei einen Termin beim Zahnarzt",
        Kind.APPOINTMENT, "2026-11-17T14:30", "Termin beim Zahnarzt",
    )

    @Test fun reminderMinutes() = check(
        "Erinnere mich in 20 Minuten an die Wäsche", Kind.REMINDER, "2026-11-11T20:20", "Wäsche",
    )

    @Test fun monthNameAllDay() = check(
        "Am 3. Dezember Geburtstag von Oma", Kind.APPOINTMENT, "2026-12-03T00:00", "Geburtstag von Oma", allDay = true,
    )

    @Test fun uhrWithMinutes() = check("Übermorgen 14 Uhr 30 Friseur", Kind.APPOINTMENT, "2026-11-13T14:30", "Friseur")

    @Test fun plainNote() = check("Milch und Brot kaufen", Kind.NOTE, null, "Milch und Brot kaufen")

    @Test fun noteWithUm() = check("Ich kümmere mich um ein Geschenk", Kind.NOTE, null, "Ich kümmere mich um ein Geschenk")

    @Test fun eveningWord() = check("Freitag Abend Kino mit Peter", Kind.APPOINTMENT, "2026-11-13T19:00", "Kino mit Peter")

    @Test fun numericDate() = check(
        "am 24.12. um 18 Uhr Essen bei Mama", Kind.APPOINTMENT, "2026-12-24T18:00", "Essen bei Mama",
    )

    @Test fun clockTime() = check("Montag 9:15 Uhr Werkstatt", Kind.APPOINTMENT, "2026-11-16T09:15", "Werkstatt")

    @Test fun pastDateRollsToNextYear() = check(
        "Am 5. März Steuer abgeben", Kind.APPOINTMENT, "2027-03-05T00:00", "Steuer abgeben", allDay = true,
    )

    @Test fun reminderTomorrowMorning() = check(
        "Erinner mich bitte morgen früh daran, dass ich die Mülltonne rausstelle",
        Kind.REMINDER, "2026-11-12T08:00", "Ich die Mülltonne rausstelle",
    )

    @Test fun quarterTo() = check("Donnerstag viertel vor acht abends Chor", Kind.APPOINTMENT, "2026-11-12T19:45", "Chor")

    @Test fun timeOnlyToday() = check("um 22 Uhr Tabletten nehmen", Kind.REMINDER, "2026-11-11T22:00", "Tabletten nehmen")

    @Test fun timeOnlyPastRollsToTomorrow() = check("um 3 Anruf bei Klaus", Kind.APPOINTMENT, "2026-11-12T15:00", "Anruf bei Klaus")

    private fun series(text: String, start: String, title: String, unit: RepeatUnit, every: Int, kind: Kind, allDay: Boolean) {
        check(text, kind, start, title, allDay)
        assertEquals("repeat of '$text'", Repeat(unit, every), RuleParser.parse(text, now).repeat)
    }

    @Test fun everyMonday() = series(
        "Jeden Montag Mülltonne rausstellen", "2026-11-16T00:00", "Mülltonne rausstellen",
        RepeatUnit.WEEK, 1, Kind.APPOINTMENT, allDay = true,
    )

    @Test fun everyDayAtEight() = series(
        "Jeden Tag um 8 Uhr Tabletten nehmen", "2026-11-12T08:00", "Tabletten nehmen",
        RepeatUnit.DAY, 1, Kind.REMINDER, allDay = false,
    )

    @Test fun everyTwoWeeks() = series(
        "Alle zwei Wochen freitags um 15 Uhr Fußpflege", "2026-11-13T15:00", "Fußpflege",
        RepeatUnit.WEEK, 2, Kind.APPOINTMENT, allDay = false,
    )

    @Test fun everyYear() = series(
        "Jedes Jahr am 3. Dezember Geburtstag von Oma", "2026-12-03T00:00", "Geburtstag von Oma",
        RepeatUnit.YEAR, 1, Kind.APPOINTMENT, allDay = true,
    )

    @Test fun everyEveningReminder() = series(
        "Erinnere mich jeden Abend an die Tabletten", "2026-11-12T19:00", "Tabletten",
        RepeatUnit.DAY, 1, Kind.REMINDER, allDay = false,
    )

    @Test fun everyMonthOnTheFirst() = series(
        "Jeden Monat am 1. Miete überweisen", "2026-12-01T00:00", "Miete überweisen",
        RepeatUnit.MONTH, 1, Kind.APPOINTMENT, allDay = true,
    )

    @Test fun singleDatesHaveNoRepeat() {
        assertEquals(null, RuleParser.parse("Morgen um 10 Zahnarzt", now).repeat)
        assertEquals(null, RuleParser.parse("Freitag Abend Kino mit Peter", now).repeat)
    }

    @Test fun nextWeek() = check(
        "Nächste Woche Auto zum TÜV", Kind.APPOINTMENT, "2026-11-18T00:00", "Auto zum TÜV", allDay = true,
    )

    // Zeiträume

    @Test fun rangeVonBis() = check(
        "Morgen von 10 bis 12 Uhr Handwerker", Kind.APPOINTMENT, "2026-11-12T10:00", "Handwerker", end = "2026-11-12T12:00",
    )

    @Test fun rangeAfternoon() = check(
        "Freitag von 14 bis 16 Uhr Kartenrunde", Kind.APPOINTMENT, "2026-11-13T14:00", "Kartenrunde", end = "2026-11-13T16:00",
    )

    @Test fun rangeZwischenSpoken() = check(
        "Morgen zwischen 2 und 4 Handwerker", Kind.APPOINTMENT, "2026-11-12T14:00", "Handwerker", end = "2026-11-12T16:00",
    )

    @Test fun rangeWithoutVon() = check(
        "Montag 9:30 bis 11 Uhr Physio", Kind.APPOINTMENT, "2026-11-16T09:30", "Physio", end = "2026-11-16T11:00",
    )

    @Test fun rangeWithoutDateStaysInTheMorning() = check(
        "Von 8 bis 10 Uhr Maler", Kind.APPOINTMENT, "2026-11-12T08:00", "Maler", end = "2026-11-12T10:00",
    )

    @Test fun severalDays() = check(
        "Vom 20. bis 23. Dezember Oma zu Besuch", Kind.APPOINTMENT, "2026-12-20T00:00", "Oma zu Besuch",
        allDay = true, end = "2026-12-23T00:00",
    )

    @Test fun severalDaysNumeric() = check(
        "Vom 28.12. bis 3.1. Skiurlaub", Kind.APPOINTMENT, "2026-12-28T00:00", "Skiurlaub", allDay = true, end = "2027-01-03T00:00",
    )

    @Test fun severalWeekdays() = check(
        "Von Montag bis Freitag Urlaub", Kind.APPOINTMENT, "2026-11-16T00:00", "Urlaub", allDay = true, end = "2026-11-20T00:00",
    )

    // Uhrzeiten ohne "abends"

    @Test fun todayAtNineInTheEvening() = check("Heute um 9 Tabletten", Kind.REMINDER, "2026-11-11T21:00", "Tabletten")

    @Test fun bareHourTakesTheComingEvening() = check("Um 9 Tabletten", Kind.REMINDER, "2026-11-11T21:00", "Tabletten")

    @Test fun bareTenStaysTomorrowMorning() = check("Um 10 Zahnarzt", Kind.APPOINTMENT, "2026-11-12T10:00", "Zahnarzt")

    @Test fun todayWithUhr() = check("Heute um 9 Uhr zurückrufen", Kind.REMINDER, "2026-11-11T21:00", "Zurückrufen")

    @Test fun midnight() = check("Um Mitternacht Tabletten", Kind.REMINDER, "2026-11-11T23:59", "Tabletten")

    // Bald: Erinnerungen

    @Test fun inTwoHoursIsAReminder() = check("In 2 Stunden Tabletten nehmen", Kind.REMINDER, "2026-11-11T22:00", "Tabletten nehmen")

    @Test fun inHalfAnHourIsAReminder() = check("In einer halben Stunde Herd aus", Kind.REMINDER, "2026-11-11T20:30", "Herd aus")

    // Serien

    @Test fun everySecondWednesday() = check(
        "Jeden zweiten Mittwoch Chor um 18 Uhr", Kind.APPOINTMENT, "2026-11-18T18:00", "Chor",
        repeat = Repeat(RepeatUnit.WEEK, 2),
    )

    @Test fun everySecondWeek() = check(
        "Jede zweite Woche Fenster putzen", Kind.APPOINTMENT, "2026-11-11T00:00", "Fenster putzen", allDay = true,
        repeat = Repeat(RepeatUnit.WEEK, 2),
    )

    @Test fun workdays() = check(
        "Werktags um 7 Uhr Hund ausführen", Kind.APPOINTMENT, "2026-11-12T07:00", "Hund ausführen",
        repeat = Repeat(RepeatUnit.WORKDAY, 1),
    )

    @Test fun workdaysStartOnMonday() = check(
        "Montags bis freitags um 8 Uhr Tabletten", Kind.REMINDER, "2026-11-16T08:00", "Tabletten",
        repeat = Repeat(RepeatUnit.WORKDAY, 1), at = saturdayMorning,
    )

    // Datum und Titel

    @Test fun nextWeekWednesday() = check(
        "Nächste Woche Mittwoch Fußpflege um 11 Uhr", Kind.APPOINTMENT, "2026-11-18T11:00", "Fußpflege", at = mondayMorning,
    )

    @Test fun untilFriday() = check(
        "Bis Freitag Steuererklärung abgeben", Kind.APPOINTMENT, "2026-11-13T00:00", "Steuererklärung abgeben", allDay = true,
    )

    @Test fun dayOfMonthAlone() = check("Am 15. Zahnarzt", Kind.APPOINTMENT, "2026-11-15T00:00", "Zahnarzt", allDay = true)

    @Test fun firstOfNextMonth() = check(
        "Am 1. des nächsten Monats Miete", Kind.APPOINTMENT, "2026-12-01T00:00", "Miete", allDay = true,
    )

    @Test fun weekdayAndDay() = check("Freitag, den 20. Kino", Kind.APPOINTMENT, "2026-11-20T00:00", "Kino", allDay = true)

    @Test fun weekFromFriday() = check("Freitag in einer Woche Kino", Kind.APPOINTMENT, "2026-11-20T00:00", "Kino", allDay = true)

    @Test fun weekend() = check("Am Wochenende Auto waschen", Kind.APPOINTMENT, "2026-11-14T00:00", "Auto waschen", allDay = true)

    @Test fun firstMondayOfTheMonth() = check(
        "Am ersten Montag im Monat Seniorentreff", Kind.APPOINTMENT, "2026-12-07T00:00", "Seniorentreff", allDay = true,
    )

    @Test fun tomorrowAndWeekday() = check("Morgen, Donnerstag, Zahnarzt", Kind.APPOINTMENT, "2026-11-12T00:00", "Zahnarzt", allDay = true)

    @Test fun numberWithDotIsNoDate() = check("Zum 3. Mal Tabletten vergessen", Kind.NOTE, null, "Zum 3. Mal Tabletten vergessen")

    // ---- Days that come back every year ----

    private fun repeatOf(text: String, at: LocalDateTime = now) = RuleParser.parse(text, at).repeat
    private val yearly = Repeat(RepeatUnit.YEAR, 1)

    @Test fun birthdaysRepeatYearlyWithoutSayingSo() {
        assertEquals(yearly, repeatOf("Am 3. Dezember Geburtstag von Oma"))
        assertEquals(yearly, repeatOf("Omas Geburtstag am 3. März"))
        assertEquals(yearly, repeatOf("Mama hat am 5. Mai Geburtstag"))
        assertEquals(yearly, repeatOf("Am 12. Juni Hochzeitstag"))
        assertEquals(yearly, repeatOf("Hochzeitstag von Tante Erika und Onkel Peter am 12.6."))
        assertEquals(yearly, repeatOf("Todestag Opa am 2. Februar"))
        assertEquals(yearly, repeatOf("Morgen hat Lena Namenstag"))
        assertEquals(yearly, repeatOf("Papas Geburtstag am 7.4. nicht vergessen"))
    }

    @Test fun aBirthdayReminderRingsEveryYear() {
        val p = RuleParser.parse("Erinnere mich am 3. März an Omas Geburtstag", now)
        assertEquals(Kind.REMINDER, p.kind)
        assertEquals(LocalDateTime.parse("2027-03-03T09:00"), p.start)
        assertEquals(yearly, p.repeat)
    }

    @Test fun whatIsForTheDayStaysSingle() {
        assertEquals(null, repeatOf("Geschenk für Omas Geburtstag am 3. März kaufen"))
        assertEquals(null, repeatOf("Geburtstagsfeier bei Tom am Samstag"))
        assertEquals(null, repeatOf("Kindergeburtstag am Freitag"))
        assertEquals(null, repeatOf("Omas Geburtstag am Samstag um 15 Uhr"))
        assertEquals(null, repeatOf("Omas 80. Geburtstag am 3. März"))
        assertEquals(null, repeatOf("Am Freitag Kuchen backen für Omas Geburtstag"))
        assertEquals(null, repeatOf("Erinnere mich am 3. März um 18 Uhr Oma zum Geburtstag anzurufen"))
        // Without a day it is a note, and a note does not repeat.
        assertEquals(null, repeatOf("Omas Geburtstag"))
    }

    @Test fun anotherRhythmSaidWins() {
        assertEquals(Repeat(RepeatUnit.YEAR, 1), repeatOf("Jedes Jahr am 3. Dezember Geburtstag von Oma"))
        assertEquals(Repeat(RepeatUnit.MONTH, 1), repeatOf("Jeden Monat am 3. kleiner Hochzeitstag"))
    }

    // Dates in words and without their last dot, as typed or written by some speech recognition.

    @Test fun dayOfMonthInWords() {
        check("Am ersten Februar hat Max Geburtstag", Kind.APPOINTMENT, "2027-02-01T00:00", "Max Geburtstag", allDay = true)
        check("Heike Geburtstag am zehnten Juli", Kind.APPOINTMENT, "2027-07-10T00:00", "Heike Geburtstag", allDay = true)
        check("Geburtstag Lea am einundzwanzigsten März", Kind.APPOINTMENT, "2027-03-21T00:00", "Geburtstag Lea", allDay = true)
        check("Anke Geburtstag siebter Juni", Kind.APPOINTMENT, "2027-06-07T00:00", "Anke Geburtstag", allDay = true)
        // Not before a month: words like any other.
        check("Den ersten Schritt machen", Kind.NOTE, null, "Den ersten Schritt machen")
    }

    @Test fun shortDateAfterAm() {
        check("Geburtstag Uwe am 1.2", Kind.APPOINTMENT, "2027-02-01T00:00", "Geburtstag Uwe", allDay = true)
        check("Treffen am 3.4 um 15 Uhr", Kind.APPOINTMENT, "2027-04-03T15:00", "Treffen")
        // A version number or a time stays what it is.
        check("Version 1.2 installieren", Kind.NOTE, null, "Version 1.2 installieren")
        check("Am 12.11. um 10.30 Uhr Friseur", Kind.APPOINTMENT, "2026-11-12T10:30", "Friseur")
    }

    /** What is left around a birthday once its day is taken out ("hat", "ist") does not stay in its title. */
    @Test fun birthdayTitlesWithoutLeftovers() {
        check("Am 12. Mai hat Peter Geburtstag", Kind.APPOINTMENT, "2027-05-12T00:00", "Peter Geburtstag", allDay = true)
        check("Der 7. Juni ist Ankes Geburtstag", Kind.APPOINTMENT, "2027-06-07T00:00", "Ankes Geburtstag", allDay = true)
        check("Kevins Geburtstag ist am 30.01.", Kind.APPOINTMENT, "2027-01-30T00:00", "Kevins Geburtstag", allDay = true)
        check(
            "Am 7. Juni ist der Geburtstag von meiner Schwester Anke", Kind.APPOINTMENT, "2027-06-07T00:00",
            "Geburtstag von meiner Schwester Anke", allDay = true,
        )
    }

    // ---------- 0.27: more ways to say a day and a time ----------

    private val tuesdayAfternoon = LocalDateTime.of(2026, 12, 22, 14, 5)
    private fun says(text: String, start: String?, title: String, kind: Kind = Kind.APPOINTMENT, allDay: Boolean = false, end: String? = null, repeat: Repeat? = null) =
        check(text, kind, start, title, allDay = allDay, end = end, repeat = repeat, at = tuesdayAfternoon)

    /** "Viertel acht" is 7:15, as in Saxony; "dreiviertel acht" 7:45. */
    @Test fun hoursAsPeopleSayThem() {
        says("Morgen um viertel acht Physiotherapie", "2026-12-23T07:15", "Physiotherapie")
        says("Morgen um viertel nach acht Physiotherapie", "2026-12-23T08:15", "Physiotherapie")
        says("Morgen dreiviertel acht Friseur", "2026-12-23T07:45", "Friseur")
        says("Übermorgen um drei viertel neun Fußpflege", "2026-12-24T08:45", "Fußpflege")
        says("Morgen um fünf vor halb neun Schule", "2026-12-23T08:25", "Schule")
        says("Morgen um zehn nach acht Bus", "2026-12-23T08:10", "Bus")
        says("Freitag um kurz nach zehn Kaffee mit Gisela", "2026-12-25T10:00", "Kaffee mit Gisela")
        says("um vierzehn Uhr fünfzehn Friseur", "2026-12-22T14:15", "Friseur")
        says("Morgen 1430 Uhr Friseur", "2026-12-23T14:30", "Friseur")
        says("Von 22 bis 1 Uhr Nachtschicht", "2026-12-22T22:00", "Nachtschicht", end = "2026-12-23T01:00")
        says("Heute Nacht um 2 Sternschnuppen", "2026-12-23T02:00", "Sternschnuppen")
    }

    /** What it is about says which half of the day is meant: nobody goes to the dentist at 7 in the evening. */
    @Test fun theHalfOfTheDayFits() {
        says("Morgen um 7 Zahnarzt", "2026-12-23T07:00", "Zahnarzt")
        says("Um 7 Zahnarzt", "2026-12-23T07:00", "Zahnarzt")
        says("Um 8 Frühstück mit Tom", "2026-12-23T08:00", "Frühstück mit Tom")
        says("Freitag um 8 Kino", "2026-12-25T20:00", "Kino")
        says("Heute um 8 Party bei Tom", "2026-12-22T20:00", "Party bei Tom")
        says("Wochentags um 7 Bus", "2026-12-23T07:00", "Bus", repeat = Repeat(RepeatUnit.WORKDAY, 1))
        says("Jeden Morgen um 7 Tabletten nehmen", "2026-12-23T07:00", "Tabletten nehmen", Kind.REMINDER)
        // Over already: today all the same, so it can be pointed out.
        says("Heute um 10 Zahnarzt", "2026-12-22T10:00", "Zahnarzt")
    }

    @Test fun theDayAndItsPartInOneWord() {
        says("Freitagabend um 8 Kino", "2026-12-25T20:00", "Kino")
        says("Montagmorgen um 7 Labor", "2026-12-28T07:00", "Labor")
        says("Dienstagnachmittag Kaffee bei Inge", "2026-12-29T15:00", "Kaffee bei Inge")
        says("Jeden Montagabend um 19 Uhr Chor", "2026-12-28T19:00", "Chor", repeat = Repeat(RepeatUnit.WEEK, 1))
    }

    @Test fun daysFurtherAhead() {
        says("In drei Wochen am Mittwoch um 8 Uhr Labor", "2027-01-13T08:00", "Labor")
        says("Übernächste Woche Dienstag Urologe 8 Uhr 15", "2027-01-05T08:15", "Urologe")
        says("In einem halben Jahr Zahnarzt Kontrolle", "2027-06-22T00:00", "Zahnarzt Kontrolle", allDay = true)
        says("Ende Januar Steuer machen", "2027-01-31T00:00", "Steuer machen", allDay = true)
        says("Mitte Februar Urlaub buchen", "2027-02-15T00:00", "Urlaub buchen", allDay = true)
        says("Ende nächster Woche Paket zurückschicken", "2027-01-01T00:00", "Paket zurückschicken", allDay = true)
        says("Am Monatsende Zähler ablesen", "2026-12-31T00:00", "Zähler ablesen", allDay = true)
        says("Am fünften ersten um zehn Uhr Zahnarzt", "2027-01-05T10:00", "Zahnarzt")
        says("Nächsten Monat am 5. Zahnreinigung", "2027-01-05T00:00", "Zahnreinigung", allDay = true)
        says("Am 29. Februar Schalttag feiern", "2028-02-29T00:00", "Schalttag feiern", allDay = true)
        says("Am letzten Freitag im Januar Betriebsfeier", "2027-01-29T00:00", "Betriebsfeier", allDay = true)
        says("Am 31.4. gibt es nicht", null, "Am 31.4. gibt es nicht", Kind.NOTE)
    }

    @Test fun daysByTheirName() {
        says("Heiligabend um 17 Uhr Kirche", "2026-12-24T17:00", "Heiligabend Kirche")
        says("Silvester Party ab 20 Uhr", "2026-12-31T20:00", "Silvester Party")
        says("Am ersten Weihnachtsfeiertag Essen bei Mama um 12", "2026-12-25T12:00", "Essen bei Mama")
        says("Ostermontag Eier suchen", "2027-03-29T00:00", "Ostermontag Eier suchen", allDay = true)
        says("Am Muttertag Blumen", "2027-05-09T00:00", "Blumen", allDay = true)
        // What it is for is not when it is.
        says("Geschenk für Weihnachten kaufen", null, "Geschenk für Weihnachten kaufen", Kind.NOTE)
        says("Vor Ostern Fenster putzen", null, "Vor Ostern Fenster putzen", Kind.NOTE)
    }

    @Test fun easterAndTheDaysAroundIt() {
        assertEquals(listOf("2025-04-20", "2026-04-05", "2027-03-28", "2028-04-16", "2030-04-21", "2038-04-25"), listOf(2025, 2026, 2027, 2028, 2030, 2038).map { Holidays.easter(it).toString() })
        val today = LocalDate.of(2026, 1, 2)
        fun day(name: String) = Holidays.named(name, today, english = false).toString()
        assertEquals("2026-04-03", day("Karfreitag"))
        assertEquals("2026-05-14", day("Himmelfahrt"))
        assertEquals("2026-05-25", day("Pfingstmontag"))
        assertEquals("2026-11-18", day("Buß- und Bettag"))
        assertEquals("2026-11-29", day("1. Advent"))
        assertEquals("2026-12-20", day("4. Advent"))
        assertEquals("2026-05-10", day("Muttertag"))
    }

    @Test fun lengthsAndSeveralDays() {
        says("Morgen um 10 für zwei Stunden Massage", "2026-12-23T10:00", "Massage", end = "2026-12-23T12:00")
        says("Zahnarzt am 5.1. um 10 Uhr dauert eine Stunde", "2027-01-05T10:00", "Zahnarzt", end = "2027-01-05T11:00")
        says("Morgen um 10 Uhr 45 Minuten Massage", "2026-12-23T10:00", "Massage", end = "2026-12-23T10:45")
        says("Freitag von 14 Uhr bis 16 Uhr 30 Klassentreffen", "2026-12-25T14:00", "Klassentreffen", end = "2026-12-25T16:30")
        says("Morgen 10 bis 12 Handwerker", "2026-12-23T10:00", "Handwerker", end = "2026-12-23T12:00")
        says("Morgen zwischen 10 und 12 kommt der Techniker", "2026-12-23T10:00", "Der Techniker kommt", end = "2026-12-23T12:00")
        says("Ab Montag für drei Tage Schulung", "2026-12-28T00:00", "Schulung", allDay = true, end = "2026-12-30T00:00")
        says("Freitag 18 Uhr bis Sonntag 14 Uhr Wandern im Harz", "2026-12-25T18:00", "Wandern im Harz", end = "2026-12-27T14:00")
        // On each of those days.
        says("Vom 4. bis 8. Januar von 9 bis 15 Uhr Kurs", "2027-01-04T09:00", "Kurs", end = "2027-01-04T15:00", repeat = Repeat(RepeatUnit.DAY, 1, LocalDate.parse("2027-01-08")))
        // No times: pages, people, a recipe.
        says("Montag Seite 10 bis 12 lesen", "2026-12-28T00:00", "Seite 10 bis 12 lesen", allDay = true)
        says("Morgen 10 bis 12 Leute zum Essen", "2026-12-23T00:00", "10 bis 12 Leute zum Essen", allDay = true)
        says("Kuchen 45 Minuten backen", null, "Kuchen 45 Minuten backen", Kind.NOTE)
    }

    @Test fun moreRhythms() {
        says("Jeden ersten Montag im Monat Stammtisch 19 Uhr", "2027-01-04T19:00", "Stammtisch", repeat = Repeat(RepeatUnit.NTH_WEEKDAY, 1))
        says("Jeden letzten Freitag im Monat Kegeln 18 Uhr", "2026-12-25T18:00", "Kegeln", repeat = Repeat(RepeatUnit.LAST_WEEKDAY, 1))
        says("Einmal im Jahr TÜV am 5. Juni", "2027-06-05T00:00", "TÜV", allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1))
        says("Jeden Mittwoch 16 Uhr Schwimmen bis Ende März", "2026-12-23T16:00", "Schwimmen", repeat = Repeat(RepeatUnit.WEEK, 1, LocalDate.parse("2027-03-31")))
        says("Für sechs Wochen jeden Dienstag um 10 Reha", "2026-12-29T10:00", "Reha", repeat = Repeat(RepeatUnit.WEEK, 1, LocalDate.parse("2027-02-08")))
        says("Zwei Wochen lang jeden Tag um 8 Antibiotikum", "2026-12-23T08:00", "Antibiotikum", Kind.REMINDER, repeat = Repeat(RepeatUnit.DAY, 1, LocalDate.parse("2027-01-05")))
    }

    /** "Two hours before" makes no reminder of an appointment: it stays one, with its own time to remind. */
    @Test fun whenToRemindOfAnAppointment() {
        fun reminds(text: String, title: String, vararg times: Int) {
            val p = RuleParser.parse(text, tuesdayAfternoon)
            assertEquals(text, Kind.APPOINTMENT, p.kind)
            assertEquals(text, title, p.title)
            assertEquals(text, times.toList(), p.remind)
        }
        reminds("Morgen um 10 Zahnarzt, erinnere mich zwei Stunden vorher", "Zahnarzt", 120)
        reminds("Freitag 14 Uhr Flug nach Mallorca, 3 Stunden vorher erinnern", "Flug nach Mallorca", 180)
        reminds("Am 5. Januar Zahnarzt 10 Uhr, einen Tag vorher erinnern", "Zahnarzt", Ahead.DAY)
        reminds("Zahnarzt morgen 10 Uhr mit Erinnerung 30 Minuten vorher", "Zahnarzt", 30)
        reminds("Morgen um 10 Zahnarzt, erinnere mich am Vorabend und eine halbe Stunde vorher", "Zahnarzt", Ahead.EVE, 30)
        reminds("Morgen um 10 Zahnarzt ohne Erinnerung", "Zahnarzt")
        // Without such a time, as before.
        assertEquals(Kind.REMINDER, RuleParser.parse("Erinnere mich morgen um 10 an den Zahnarzt", tuesdayAfternoon).kind)
    }

    /** What is to be done at a moment rings then, not an hour ahead; what one has to go to does not. */
    @Test fun thingsToDoRingOnTime() {
        says("Tabletten nehmen um 8", "2026-12-22T20:00", "Tabletten nehmen", Kind.REMINDER)
        says("Wecke mich morgen um 6 Uhr", "2026-12-23T06:00", "Aufstehen", Kind.REMINDER)
        says("Stell mir einen Wecker auf 7 Uhr", "2026-12-23T07:00", "Aufstehen", Kind.REMINDER)
        says("Müller anrufen um 15 Uhr", "2026-12-22T15:00", "Müller anrufen", Kind.REMINDER)
        says("Spritze beim Hausarzt am Montag um 8", "2026-12-28T08:00", "Spritze beim Hausarzt")
        says("Termin mit Herrn Müller um 15 Uhr", "2026-12-22T15:00", "Termin mit Herrn Müller")
        // Without a time it stays a day to know about the evening before.
        says("Am Montag Müll rausbringen", "2026-12-28T00:00", "Müll rausbringen", allDay = true)
    }

    @Test fun titlesAsOneWouldWriteThem() {
        says("Morgen daran denken den Schlüssel mitzunehmen", "2026-12-23T09:00", "Schlüssel mitnehmen", Kind.REMINDER)
        says("Denk dran morgen Brot zu kaufen", "2026-12-23T09:00", "Brot kaufen", Kind.REMINDER)
        says("Vergiss nicht am Freitag den Müll rauszubringen", "2026-12-25T09:00", "Müll rausbringen", Kind.REMINDER)
        says("Kannst du mich morgen um 9 an den Anruf bei der Bank erinnern", "2026-12-23T09:00", "Anruf bei der Bank", Kind.REMINDER)
        says("Am Mittwoch hab ich um halb drei Physiotherapie", "2026-12-23T14:30", "Physiotherapie")
        says("Am Samstag kommt Mama zu Besuch", "2026-12-26T00:00", "Mama kommt zu Besuch", allDay = true)
        says("Spätestens Donnerstag Paket abholen", "2026-12-24T00:00", "Paket abholen", allDay = true)
        says("Zahnarzt am Donnerstag dem 7. Januar um 8 Uhr", "2027-01-07T08:00", "Zahnarzt")
        says("Donnerstag, der 7. Januar, 8 Uhr Zahnarzt", "2027-01-07T08:00", "Zahnarzt")
        says("Notiz Schuhgröße von Max ist 42", null, "Schuhgröße von Max ist 42", Kind.NOTE)
    }
}
