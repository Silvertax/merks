package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Calendar files as booking pages, mail programs and other calendars write them. */
class IcsReaderTest {
    private val now = LocalDateTime.of(2026, 11, 16, 15, 0) // a Monday
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun calendar(vararg events: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Test//EN\r\n" + events.joinToString("") + "END:VCALENDAR\r\n"

    private fun event(vararg lines: String) = "BEGIN:VEVENT\r\n" + lines.joinToString("") { "$it\r\n" } + "END:VEVENT\r\n"

    private fun read(text: String) = IcsReader.read(text, now, berlin)

    @Test fun aBookingConfirmation() {
        val f = read(
            calendar(
                event(
                    "UID:4711@praxis.example",
                    "SUMMARY:Zahnarzt Dr. Neupert",
                    "DTSTART;TZID=Europe/Berlin:20261125T103000",
                    "DTEND;TZID=Europe/Berlin:20261125T110000",
                    "LOCATION:Meißner Str. 12\\, Radebeul",
                    "DESCRIPTION:Bitte Versichertenkarte mitbringen.\\nBei Verhinderung absagen.",
                    "BEGIN:VALARM",
                    "TRIGGER:-PT1H",
                    "DESCRIPTION:Erinnerung",
                    "END:VALARM",
                ),
            ),
        )
        assertEquals("Zahnarzt Dr. Neupert", f.title)
        assertEquals("Meißner Str. 12, Radebeul\nBitte Versichertenkarte mitbringen.", f.note)
        assertEquals(listOf(PhotoDate(LocalDate.of(2026, 11, 25), LocalTime.of(10, 30), LocalTime.of(11, 0), source = "Zahnarzt Dr. Neupert, Meißner Str. 12, Radebeul")), f.dates)
        assertFalse(f.byAi)
        assertTrue(f.text.contains("Bitte Versichertenkarte mitbringen."))
    }

    @Test fun timesInUtcAndOtherZonesComeOutInTheLocalTime() {
        val utc = read(calendar(event("SUMMARY:Video call", "DTSTART:20261125T093000Z", "DTEND:20261125T100000Z")))
        assertEquals(PhotoDate(LocalDate.of(2026, 11, 25), LocalTime.of(10, 30), LocalTime.of(11, 0), source = "Video call"), utc.dates.single())
        val outlook = read(calendar(event("SUMMARY:Besprechung", "DTSTART;TZID=\"W. Europe Standard Time\":20261125T140000")))
        assertEquals(LocalTime.of(14, 0), outlook.dates.single().time)
        val newYork = read(calendar(event("SUMMARY:Call", "DTSTART;TZID=America/New_York:20261125T090000")))
        assertEquals(LocalTime.of(15, 0), newYork.dates.single().time)
    }

    @Test fun allDayAndStaysOverSeveralDays() {
        val f = read(calendar(event("SUMMARY:Urlaub an der Ostsee", "DTSTART;VALUE=DATE:20261220", "DTEND;VALUE=DATE:20261223")))
        val d = f.dates.single()
        assertNull(d.time)
        assertEquals(LocalDate.of(2026, 12, 20), d.day)
        assertEquals(LocalDate.of(2026, 12, 22), d.lastDay)
        // A single day ends the day after, as all-day events do.
        val one = read(calendar(event("SUMMARY:Geburtstag Oma", "DTSTART;VALUE=DATE:20261203", "DTEND;VALUE=DATE:20261204"))).dates.single()
        assertNull(one.lastDay)
    }

    @Test fun whatIsOverOrCancelledStaysOut() {
        val f = read(
            calendar(
                event("SUMMARY:Vorbei", "DTSTART:20261110T080000Z"),
                event("SUMMARY:Abgesagt", "STATUS:CANCELLED", "DTSTART:20261130T080000Z"),
                event("SUMMARY:Bald", "DTSTART;TZID=Europe/Berlin:20261130T090000"),
            ),
        )
        assertEquals(listOf("Bald"), f.dates.map { it.source })
        // An appointment going on right now is not over.
        val now = read(calendar(event("SUMMARY:Läuft", "DTSTART;TZID=Europe/Berlin:20261116T143000", "DTEND;TZID=Europe/Berlin:20261116T160000")))
        assertEquals(1, now.dates.size)
    }

    @Test fun anEndlessSeriesBecomesASeries() {
        val weekly = read(calendar(event("SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20260902T180000", "RRULE:FREQ=WEEKLY;INTERVAL=2")))
        val d = weekly.dates.single()
        // The next date from now on, every other week counted from the first.
        assertEquals(LocalDate.of(2026, 11, 25), d.day)
        assertEquals(Repeat(RepeatUnit.WEEK, 2), d.repeat)
        assertEquals(Repeat(RepeatUnit.WORKDAY, 1), read(calendar(event("SUMMARY:Gassi", "DTSTART:20261116T060000Z", "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"))).dates.single().repeat)
        val yearly = read(calendar(event("SUMMARY:Geburtstag Oma", "DTSTART;VALUE=DATE:19481203", "RRULE:FREQ=YEARLY"))).dates.single()
        assertEquals(LocalDate.of(2026, 12, 3), yearly.day)
        assertEquals(Repeat(RepeatUnit.YEAR, 1), yearly.repeat)
        // As a series it is saved as one.
        assertEquals(Repeat(RepeatUnit.YEAR, 1), yearly.toParsed("Geburtstag Oma").repeat)
    }

    @Test fun aSeriesWithAnEndBecomesItsDates() {
        val f = read(calendar(event("SUMMARY:Physiotherapie", "DTSTART;TZID=Europe/Berlin:20261118T090000", "DTEND;TZID=Europe/Berlin:20261118T093000", "RRULE:FREQ=WEEKLY;BYDAY=MO,WE;COUNT=4")))
        assertEquals(listOf(LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 30)), f.dates.map { it.day })
        assertTrue(f.dates.all { it.repeat == null && it.time == LocalTime.of(9, 0) && it.end == LocalTime.of(9, 30) })
        val until = read(calendar(event("SUMMARY:Kurs", "DTSTART;TZID=Europe/Berlin:20261117T190000", "RRULE:FREQ=DAILY;INTERVAL=7;UNTIL=20261201T235959Z")))
        assertEquals(listOf(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 24), LocalDate.of(2026, 12, 1)), until.dates.map { it.day })
        // Dates that are over count towards COUNT, but are not shown.
        val begun = read(calendar(event("SUMMARY:Kurs", "DTSTART;TZID=Europe/Berlin:20261102T190000", "RRULE:FREQ=WEEKLY;COUNT=4")))
        assertEquals(listOf(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 23)), begun.dates.map { it.day })
    }

    /** Longer than a dozen dates, a series with an end is one series with a last day; on two weekdays, two. */
    @Test fun aLongSeriesWithAnEndIsOneSeries() {
        val course = read(calendar(event("SUMMARY:Rückenschule", "DTSTART;TZID=Europe/Berlin:20261118T180000", "DTEND;TZID=Europe/Berlin:20261118T190000", "RRULE:FREQ=WEEKLY;COUNT=20"))).dates.single()
        assertEquals(LocalDate.of(2026, 11, 18), course.day)
        assertEquals(Repeat(RepeatUnit.WEEK, 1, LocalDate.of(2027, 3, 31)), course.repeat)
        val twice = read(calendar(event("SUMMARY:Training", "DTSTART;TZID=Europe/Berlin:20261116T180000", "RRULE:FREQ=WEEKLY;BYDAY=MO,TH;UNTIL=20270630T160000Z"))).dates
        assertEquals(listOf(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 19)), twice.map { it.day })
        assertEquals(listOf(LocalDate.of(2027, 6, 28), LocalDate.of(2027, 6, 24)), twice.map { it.repeat!!.until })
        assertTrue(twice.all { it.repeat!!.unit == RepeatUnit.WEEK && it.title == null })
        val endless = read(calendar(event("SUMMARY:Training", "DTSTART;TZID=Europe/Berlin:20261116T180000", "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH"))).dates
        assertEquals(listOf(Repeat(RepeatUnit.WEEK, 2), Repeat(RepeatUnit.WEEK, 2)), endless.map { it.repeat })
    }

    /** "UNTIL" is in UTC: the last lesson at 10 here is at 9 there, and still belongs to it. */
    @Test fun theLastDateOfASeriesBelongsToIt() {
        val f = read(calendar(event("SUMMARY:Kurs", "DTSTART;TZID=Europe/Berlin:20261118T100000", "RRULE:FREQ=WEEKLY;UNTIL=20261202T090000Z")))
        assertEquals(listOf(18, 25, 2), f.dates.map { it.day.dayOfMonth })
    }

    /** A daily series begun years ago goes on; it was read as over before. */
    @Test fun anOldDailySeriesGoesOn() {
        val d = read(calendar(event("SUMMARY:Tabletten", "DTSTART;TZID=Europe/Berlin:20150101T200000", "RRULE:FREQ=DAILY"))).dates.single()
        assertEquals(LocalDate.of(2026, 11, 16), d.day)
        assertEquals(Repeat(RepeatUnit.DAY, 1), d.repeat)
    }

    /** Left out in the holidays, and one lesson moved: as the calendar that wrote the file shows it. */
    @Test fun datesLeftOutAndMoved() {
        val lessons = calendar(
            event(
                "UID:chor", "SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20261118T190000", "DTEND;TZID=Europe/Berlin:20261118T203000",
                "RRULE:FREQ=WEEKLY", "EXDATE;TZID=Europe/Berlin:20261223T190000,20261230T190000",
            ),
            event("UID:chor", "RECURRENCE-ID;TZID=Europe/Berlin:20261202T190000", "SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20261203T180000", "DTEND;TZID=Europe/Berlin:20261203T193000"),
            event("UID:chor", "RECURRENCE-ID;TZID=Europe/Berlin:20261209T190000", "STATUS:CANCELLED", "SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20261209T190000"),
        )
        val dates = read(lessons).dates
        assertEquals(listOf(LocalDate.of(2026, 11, 18), LocalDate.of(2026, 12, 3)), dates.map { it.day })
        assertEquals(listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 30)), dates[0].without)
        assertEquals(LocalTime.of(18, 0), dates[1].time)
        assertNull(dates[1].repeat)
        // A short series: simply without those days; and not from a day that is left out.
        val short = read(calendar(event("SUMMARY:Kurs", "DTSTART;TZID=Europe/Berlin:20261118T190000", "RRULE:FREQ=WEEKLY;COUNT=4", "EXDATE;TZID=Europe/Berlin:20261118T190000"))).dates
        assertEquals(listOf(25, 2, 9), short.map { it.day.dayOfMonth })
    }

    @Test fun rulesOfAllKinds() {
        fun first(rule: String, start: String = "20261117T190000") =
            read(calendar(event("SUMMARY:Treffen", "DTSTART;TZID=Europe/Berlin:$start", "RRULE:$rule"))).dates
        // The third Tuesday of the month, two ways to say it; the last Friday.
        assertEquals(Repeat(RepeatUnit.NTH_WEEKDAY, 1), first("FREQ=MONTHLY;BYDAY=3TU").single().repeat)
        assertEquals(Repeat(RepeatUnit.NTH_WEEKDAY, 2), first("FREQ=MONTHLY;INTERVAL=2;BYDAY=TU;BYSETPOS=3").single().repeat)
        assertEquals(Repeat(RepeatUnit.LAST_WEEKDAY, 1), first("FREQ=MONTHLY;BYDAY=-1FR", "20261127T190000").single().repeat)
        // The 31st: from the next month on that has one.
        val end = first("FREQ=MONTHLY", "20260831T190000").single()
        assertEquals(LocalDate.of(2026, 12, 31), end.day)
        assertEquals(Repeat(RepeatUnit.MONTH, 1), end.repeat)
        // What Merks cannot repeat comes as its dates in the coming year: the 1st and the 15th, the last workday, Mother's Day.
        val twice = first("FREQ=MONTHLY;BYMONTHDAY=1,15", "20261101T190000")
        assertEquals(listOf(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 1)), twice.take(3).map { it.day })
        assertEquals(24, twice.size)
        assertTrue(twice.all { it.repeat == null })
        assertEquals(LocalDate.of(2026, 11, 30), first("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", "20261030T190000").first().day)
        assertEquals(listOf(LocalDate.of(2027, 5, 9)), first("FREQ=YEARLY;BYMONTH=5;BYDAY=2SU", "20260510T100000").map { it.day })
        // Every workday, as some calendars write it.
        assertEquals(Repeat(RepeatUnit.WORKDAY, 1), first("FREQ=DAILY;BYDAY=MO,TU,WE,TH,FR").single().repeat)
        // Unknown words: the date itself, if it is to come.
        assertEquals(listOf(LocalDate.of(2026, 11, 17)), first("FREQ=YEARLY;BYWEEKNO=47").map { it.day })
    }

    /** A year of refuse collections, each date an event of its own: all of them, not the first few. */
    @Test fun aWholeYearOfDates() {
        val names = listOf("Restabfall", "Gelbe Tonne", "Blaue Tonne", "Bioabfall")
        val day = LocalDate.of(2027, 1, 4)
        val events = (0 until 104).map { i ->
            val d = day.plusDays(i * 3L)
            val c = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
            event("UID:$i", "SUMMARY:${names[i % 4]}", "DTSTART;VALUE=DATE:${c.format(d)}", "DTEND;VALUE=DATE:${c.format(d.plusDays(1))}", "LOCATION:Musterstadt")
        }
        val f = read(calendar(*events.toTypedArray()))
        assertEquals(104, f.dates.size)
        assertEquals(26, f.dates.count { it.title == "Restabfall" })
        assertEquals("Musterstadt", f.note)
        assertTrue(f.exact)
        assertEquals(0, f.left)
        // More than anyone could look through: the nearest ones, and how many there would be.
        val many = read(calendar(*(0 until 340).map { event("SUMMARY:Termin", "DTSTART;VALUE=DATE:${java.time.format.DateTimeFormatter.BASIC_ISO_DATE.format(day.plusDays(it.toLong()))}") }.toTypedArray()))
        assertEquals(IcsReader.MAX, many.dates.size)
        assertEquals(40, many.left)
        assertEquals(day, many.dates.first().day)
    }

    /** Places differ: then each date has its own, and none is noted with all of them. */
    @Test fun everyDateKeepsItsOwnPlace() {
        val f = read(
            calendar(
                event("SUMMARY:Friseur", "DTSTART;TZID=Europe/Berlin:20261120T100000", "LOCATION:Hauptstraße 5"),
                event("SUMMARY:Augenarzt", "DTSTART;TZID=Europe/Berlin:20261118T083000", "LOCATION:Bahnhofstraße 2", "DESCRIPTION:<p>Bitte <b>nicht</b> selbst fahren &amp; Brille mitbringen</p>"),
            ),
        )
        assertNull(f.note)
        assertEquals(listOf("Bahnhofstraße 2\nBitte nicht selbst fahren & Brille mitbringen", "Hauptstraße 5"), f.dates.map { it.detail })
    }

    @Test fun midnightToMidnightIsAWholeDay() {
        val d = read(calendar(event("SUMMARY:Papiertonne", "DTSTART;TZID=Europe/Berlin:20261124T000000", "DTEND;TZID=Europe/Berlin:20261125T000000"))).dates.single()
        assertNull(d.time)
        assertNull(d.lastDay)
        assertTrue(d.toParsed("x").allDay)
    }

    /** A hotel from 3 pm until 11 am three days later keeps its end; a party until 2 am is one evening. */
    @Test fun aStayWithTimesKeepsItsEnd() {
        val hotel = read(calendar(event("SUMMARY:Hotel", "DTSTART;TZID=Europe/Berlin:20261220T150000", "DTEND;TZID=Europe/Berlin:20261223T110000"))).dates.single()
        assertEquals(LocalDateTime.of(2026, 12, 20, 15, 0), hotel.toParsed("Hotel").start)
        assertEquals(LocalDateTime.of(2026, 12, 23, 11, 0), hotel.toParsed("Hotel").end)
        val party = read(calendar(event("SUMMARY:Feier", "DTSTART;TZID=Europe/Berlin:20261219T200000", "DTEND;TZID=Europe/Berlin:20261220T020000"))).dates.single()
        assertNull(party.lastDay)
        assertEquals(LocalDateTime.of(2026, 12, 20, 2, 0), party.toParsed("Feier").end)
    }

    @Test fun severalDifferentAppointmentsKeepTheirOwnTitles() {
        val f = read(
            calendar(
                event("SUMMARY:Friseur", "DTSTART;TZID=Europe/Berlin:20261120T100000"),
                event("SUMMARY:Augenarzt", "DTSTART;TZID=Europe/Berlin:20261118T083000"),
            ),
        )
        assertEquals(listOf("Augenarzt", "Friseur"), f.dates.map { it.title })
        assertEquals("Augenarzt", f.dates[0].toParsed("Termin").title)
    }

    @Test fun foldedLinesAndOddWriting() {
        val text = "\uFEFFBEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:Ein sehr langer Titel\n  der weitergeht\nDTSTART:20261125T090000\nDURATION:PT1H30M\nEND:VEVENT\nEND:VCALENDAR\n"
        assertTrue(IcsReader.isCalendar(text))
        val d = read(text)
        assertEquals("Ein sehr langer Titel der weitergeht", d.title)
        assertEquals(LocalTime.of(10, 30), d.dates.single().end)
        assertFalse(IcsReader.isCalendar("Termin am 25.11. um 9 Uhr"))
        assertTrue(read("BEGIN:VCALENDAR\nEND:VCALENDAR").dates.isEmpty())
    }
}
