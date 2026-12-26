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
        assertEquals(listOf(PhotoDate(LocalDate.of(2026, 11, 25), LocalTime.of(10, 30), LocalTime.of(11, 0), source = "Zahnarzt Dr. Neupert, Meißner Str. 12, Radebeul", remind = listOf(60))), f.dates)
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

    // ---- Time zones ----

    private val outlook = "BEGIN:VTIMEZONE\r\nTZID:%s\r\nBEGIN:STANDARD\r\nDTSTART:16011028T030000\r\nRRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=10\r\nTZOFFSETFROM:+0200\r\nTZOFFSETTO:+0100\r\nEND:STANDARD\r\n" +
        "BEGIN:DAYLIGHT\r\nDTSTART:16010325T020000\r\nRRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=3\r\nTZOFFSETFROM:+0100\r\nTZOFFSETTO:+0200\r\nEND:DAYLIGHT\r\nEND:VTIMEZONE\r\n"

    /** Outlook calls Berlin "(UTC+01:00) Amsterdam, Berlin, …": that was read as UTC, one hour early in winter and two in summer. */
    @Test fun outlooksNamesForTheTimeZones() {
        val name = "(UTC+01:00) Amsterdam, Berlin, Bern, Rom, Stockholm, Wien"
        for (described in listOf(true, false)) for (quoted in listOf("\"$name\"", name)) {
            val zone = if (described) outlook.format(name) else ""
            val winter = read(calendar(zone, event("SUMMARY:Besprechung", "DTSTART;TZID=$quoted:20261216T100000", "DTEND;TZID=$quoted:20261216T110000"))).dates.single()
            assertEquals("$described $quoted", LocalTime.of(10, 0), winter.time)
            assertEquals(LocalTime.of(11, 0), winter.end)
            val summer = read(calendar(zone, event("SUMMARY:Besprechung", "DTSTART;TZID=$quoted:20270716T100000"))).dates.single()
            assertEquals("$described $quoted", LocalTime.of(10, 0), summer.time)
        }
        // Another place by such a name, and by Windows's own.
        assertEquals(LocalTime.of(10, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=\"(UTC+00:00) Dublin, Edinburgh, Lisbon, London\":20261216T090000"))).dates.single().time)
        assertEquals(LocalTime.of(18, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=Pacific Standard Time:20261216T090000"))).dates.single().time)
        for (day in listOf("20261216", "20270716")) {
            assertEquals(LocalTime.of(15, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=\"(UTC-05:00) Eastern Time (US & Canada)\":${day}T090000"))).dates.single().time)
        }
        // With the commas marked, as in the text of an event.
        val marked = name.replace(",", "\\,")
        assertEquals(LocalTime.of(10, 0), read(calendar(outlook.format(marked), event("SUMMARY:Besprechung", "DTSTART;TZID=$marked:20270716T100000"))).dates.single().time)
        // Nothing but the difference is known.
        assertEquals(LocalTime.of(12, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=\"(UTC-02:00) Irgendwo\":20261216T090000"))).dates.single().time)
    }

    /** Whatever a file calls it, it says itself since when which offset holds. */
    @Test fun aTimeZoneTheFileDescribesItself() {
        val york = "BEGIN:VTIMEZONE\r\nTZID:Head Office\r\nBEGIN:DAYLIGHT\r\nTZOFFSETFROM:-0500\r\nTZOFFSETTO:-0400\r\nDTSTART:20070311T020000\r\nRRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=2SU\r\nEND:DAYLIGHT\r\n" +
            "BEGIN:STANDARD\r\nTZOFFSETFROM:-0400\r\nTZOFFSETTO:-0500\r\nDTSTART:20071104T020000\r\nRRULE:FREQ=YEARLY;BYMONTH=11;BYDAY=1SU\r\nEND:STANDARD\r\nEND:VTIMEZONE\r\n"
        fun at(day: String) = read(calendar(york, event("SUMMARY:Call", "DTSTART;TZID=Head Office:${day}T090000"))).dates.single().time
        assertEquals(LocalTime.of(15, 0), at("20261216"))
        // Summer time begins two weeks earlier there.
        assertEquals(LocalTime.of(14, 0), at("20270318"))
        assertEquals(LocalTime.of(15, 0), at("20270716"))
        // It may also come after the events that use it, and with something in front of a name that is known.
        assertEquals(LocalTime.of(15, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=Head Office:20261216T090000"), york)).dates.single().time)
        assertEquals(LocalTime.of(15, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=/citadel.org/20210210_1/America/New_York:20261216T090000"))).dates.single().time)
        // Two calendars in one file, each with its own idea of the name.
        val both = calendar(york, event("SUMMARY:Dort", "DTSTART;TZID=Head Office:20261216T090000")) + calendar(outlook.format("Head Office"), event("SUMMARY:Hier", "DTSTART;TZID=Head Office:20261216T090000"))
        assertEquals(mapOf("Dort" to LocalTime.of(15, 0), "Hier" to LocalTime.of(9, 0)), read(both).dates.associate { it.title to it.time })
        // An offset right at the time, and a name nobody knows: as it stands.
        assertEquals(LocalTime.of(9, 0), read(calendar(event("SUMMARY:Call", "DTSTART:2026-12-16T09:00:00+01:00"))).dates.single().time)
        assertEquals(LocalTime.of(9, 0), read(calendar(event("SUMMARY:Call", "DTSTART;TZID=Irgendwo:20261216T090000"))).dates.single().time)
    }

    /** At nine in New York all year is at three here, but for some weeks at two: no series of Merks does that, so the dates come one by one. */
    @Test fun aSeriesByTheClockOfAnotherCountry() {
        val call = read(calendar(event("SUMMARY:Call", "DTSTART;TZID=America/New_York:20261117T090000", "DTEND;TZID=America/New_York:20261117T093000", "RRULE:FREQ=WEEKLY"))).dates
        assertEquals(52, call.size)
        assertTrue(call.all { it.repeat == null })
        assertEquals(LocalTime.of(15, 0), call.first { it.day == LocalDate.of(2027, 3, 9) }.time)
        assertEquals(LocalTime.of(14, 0), call.first { it.day == LocalDate.of(2027, 3, 16) }.time)
        assertEquals(LocalTime.of(14, 30), call.first { it.day == LocalDate.of(2027, 3, 16) }.end)
        // Where the clocks change on the same days, it is a series.
        val london = read(calendar(event("SUMMARY:Call", "DTSTART;TZID=Europe/London:20261117T090000", "RRULE:FREQ=WEEKLY"))).dates.single()
        assertEquals(LocalTime.of(10, 0) to Repeat(RepeatUnit.WEEK, 1), london.time to london.repeat)
    }

    /** Some apps write their series in UTC, as the calendar of LineageOS does: meant is the same time of day all year. */
    @Test fun aSeriesInUtcStaysAtItsTimeOfDay() {
        val d = read(calendar(event("SUMMARY:Chor", "DTSTART:20261118T180000Z", "RRULE:FREQ=WEEKLY\\;WKST=MO\\;BYDAY=WE"))).dates.single()
        assertEquals(LocalTime.of(19, 0) to Repeat(RepeatUnit.WEEK, 1), d.time to d.repeat)
        // A whole day in it begins on the evening before; its weekday is the one here.
        val bin = read(calendar(event("SUMMARY:Restabfall", "DTSTART:20261116T230000Z", "DTEND:20261117T230000Z", "RRULE:FREQ=WEEKLY\\;INTERVAL=2\\;BYDAY=TU"))).dates.single()
        assertEquals(LocalDate.of(2026, 11, 17), bin.day)
        assertNull(bin.time)
        assertEquals(Repeat(RepeatUnit.WEEK, 2), bin.repeat)
        // The last one is named the same way.
        val until = read(calendar(event("SUMMARY:Restabfall", "DTSTART:20261116T230000Z", "DTEND:20261117T230000Z", "RRULE:FREQ=WEEKLY\\;UNTIL=20261130T230000Z"))).dates
        assertEquals(listOf(17, 24, 1), until.map { it.day.dayOfMonth })
        assertEquals(listOf(17, 24, 1), read(calendar(event("SUMMARY:Restabfall", "DTSTART;VALUE=DATE:20261117", "RRULE:FREQ=WEEKLY;UNTIL=20261201T235959Z"))).dates.map { it.day.dayOfMonth })
    }

    /** At half past two in the night to a Sunday, once a year there is no such time: still one series. */
    @Test fun theNightTheClocksChange() {
        for (zone in listOf("Europe/Berlin", "W. Europe Standard Time")) {
            val d = read(calendar(outlook.format(zone), event("SUMMARY:Nachtdienst", "DTSTART;TZID=$zone:20261122T023000", "RRULE:FREQ=WEEKLY"))).dates.single()
            assertEquals(zone, LocalTime.of(2, 30) to Repeat(RepeatUnit.WEEK, 1), d.time to d.repeat)
        }
    }

    // ---- As others write it ----

    /** A whole day from midnight to midnight in UTC, or until a minute before: refuse collections came at one o'clock at night. */
    @Test fun wholeDaysOfAllKinds() {
        for (end in listOf("DTEND:20261125T000000Z", "DTEND:20261124T235959Z", "DURATION:P1D", "")) {
            val d = read(calendar(event(*listOf("SUMMARY:Papiertonne", "DTSTART:20261124T000000Z", end).filter { it.isNotEmpty() }.toTypedArray()))).dates.single()
            assertEquals(end, LocalDate.of(2026, 11, 24), d.day)
            assertNull(end, d.time)
            assertNull(end, d.lastDay)
        }
        val until = read(calendar(event("SUMMARY:Messe", "DTSTART;TZID=Europe/Berlin:20261124T000000", "DTEND;TZID=Europe/Berlin:20261126T235900"))).dates.single()
        assertEquals(LocalDate.of(2026, 11, 26), until.lastDay)
        // An evening until midnight is none.
        assertEquals(LocalTime.of(20, 0), read(calendar(event("SUMMARY:Feier", "DTSTART;TZID=Europe/Berlin:20261124T200000", "DTEND;TZID=Europe/Berlin:20261125T000000"))).dates.single().time)
    }

    /** Dates listed one by one rather than by a rule. */
    @Test fun datesInAList() {
        val f = read(calendar(event("SUMMARY:Kurs", "DTSTART;TZID=Europe/Berlin:20261118T180000", "DTEND;TZID=Europe/Berlin:20261118T190000", "RDATE;TZID=Europe/Berlin:20261125T180000,20261209T183000")))
        assertEquals(listOf(LocalDateTime.of(2026, 11, 18, 18, 0), LocalDateTime.of(2026, 11, 25, 18, 0), LocalDateTime.of(2026, 12, 9, 18, 30)), f.dates.map { it.day.atTime(it.time) })
        assertEquals(LocalTime.of(19, 30), f.dates.last().end)
        val days = read(calendar(event("SUMMARY:Schadstoffmobil", "DTSTART;VALUE=DATE:20261120", "RDATE;VALUE=DATE:20270219,20270521")))
        assertEquals(listOf(LocalDate.of(2026, 11, 20), LocalDate.of(2027, 2, 19), LocalDate.of(2027, 5, 21)), days.dates.map { it.day })
        assertTrue(days.dates.all { it.time == null })
    }

    /** The first date counts, also when the rule names others: a feast on its day this year, and by the rule from then on. */
    @Test fun theFirstDateCountsBesideTheRule() {
        val f = read(calendar(event("SUMMARY:Treffen", "DTSTART;TZID=Europe/Berlin:20261118T180000", "RRULE:FREQ=WEEKLY;BYDAY=FR")))
        assertEquals(listOf(LocalDate.of(2026, 11, 18) to null, LocalDate.of(2026, 11, 20) to Repeat(RepeatUnit.WEEK, 1)), f.dates.map { it.day to it.repeat })
        // One of four, then.
        val four = read(calendar(event("SUMMARY:Treffen", "DTSTART;TZID=Europe/Berlin:20261118T180000", "RRULE:FREQ=WEEKLY;BYDAY=FR;COUNT=4")))
        assertEquals(listOf(18, 20, 27, 4), four.dates.map { it.day.dayOfMonth })
    }

    /** What else is found in files: numbers without a meaning, a rule copied into the date that was moved, several versions. */
    @Test fun oddFilesAreReadAllTheSame() {
        fun days(vararg lines: String) = read(calendar(event("SUMMARY:Kurs", *lines))).dates.map { it.day.dayOfMonth }
        assertEquals(listOf(18), days("DTSTART;TZID=Europe/Berlin:20261118T180000", "RRULE:FREQ=WEEKLY;COUNT=-1").take(1))
        assertEquals(listOf(18, 25), days("DTSTART;TZID=Europe/Berlin:20261118T180000", "RRULE:FREQ=WEEKLY;COUNT=2;BYHOUR=18;BYMINUTE=0;BYSECOND=0;X-TEST=1"))
        // Every other week: which one Sunday belongs to depends on the day weeks begin with.
        assertEquals(listOf(22, 25, 6, 9), days("DTSTART;TZID=Europe/Berlin:20261122T180000", "RRULE:FREQ=WEEKLY;INTERVAL=2;WKST=SU;BYDAY=SU,WE;COUNT=4"))
        assertEquals(listOf(22, 2, 6, 16), days("DTSTART;TZID=Europe/Berlin:20261122T180000", "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=SU,WE;COUNT=4"))
        val moved = read(
            calendar(
                event("UID:1", "SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20261118T190000", "RRULE:FREQ=WEEKLY"),
                event("UID:1", "SUMMARY:Chor", "RECURRENCE-ID;TZID=Europe/Berlin:20261125T190000", "DTSTART;TZID=Europe/Berlin:20261126T190000", "RRULE:FREQ=WEEKLY"),
            ),
        ).dates
        assertEquals(listOf(Repeat(RepeatUnit.WEEK, 1), null), moved.map { it.repeat })
        // The last word counts, and what was sent before it does not.
        val versions = read(calendar(event("UID:2", "SEQUENCE:0", "SUMMARY:Treffen", "DTSTART;TZID=Europe/Berlin:20261118T190000"), event("UID:2", "SEQUENCE:1", "SUMMARY:Treffen", "DTSTART;TZID=Europe/Berlin:20261119T190000")))
        assertEquals(listOf(LocalDate.of(2026, 11, 19)), versions.dates.map { it.day })
        // The same number for all of them is a careless program, not one event.
        assertEquals(2, read(calendar(event("UID:0", "SUMMARY:A", "DTSTART;VALUE=DATE:20261120"), event("UID:0", "SUMMARY:B", "DTSTART;VALUE=DATE:20261121"))).dates.size)
        // Twice the same is once.
        assertEquals(1, read(calendar(event("SUMMARY:A", "DTSTART;VALUE=DATE:20261120"), event("SUMMARY:A", "DTSTART;VALUE=DATE:20261120"))).dates.size)
        // Cut off in the middle: what was there until then.
        assertEquals(1, read("BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:A\nDTSTART:20261120T090000\nEND:VEVENT\nBEGIN:VEVENT\nSUMM").dates.size)
        // Without a name, what is written with it.
        assertEquals("Elternabend in der Aula", read(calendar(event("DESCRIPTION:________________\\n\\nElternabend in der Aula\\nBitte pünktlich", "DTSTART:20261120T190000"))).title)
    }

    /** Tasks with a day are kept like appointments; those that are done are not. */
    @Test fun tasksWithADay() {
        fun task(vararg lines: String) = "BEGIN:VTODO\r\n" + lines.joinToString("") { "$it\r\n" } + "END:VTODO\r\n"
        val f = read(
            calendar(
                task("SUMMARY:Steuererklärung", "DTSTART;VALUE=DATE:20261101", "DUE;VALUE=DATE:20261130"),
                task("SUMMARY:Reifen wechseln", "DUE;VALUE=DATE:20261120", "STATUS:COMPLETED"),
                task("SUMMARY:Irgendwann"),
            ),
        )
        assertEquals("Steuererklärung", f.title)
        assertEquals(LocalDate.of(2026, 11, 30), f.dates.single().day)
        assertNull(f.dates.single().time)
    }

    /** The files of older phones (.vcs): letters by their numbers, and rules in other words. */
    @Test fun theOlderFormat() {
        fun old(vararg lines: String) = read("BEGIN:VCALENDAR\r\nVERSION:1.0\r\n" + event(*lines) + "END:VCALENDAR\r\n")
        val f = old("SUMMARY;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Gelbe S=C3=A4cke und die gro=C3=9Fe Papier=\r\ntonne", "DTSTART:20261124T080000Z", "DTEND:20261124T083000Z")
        assertEquals("Gelbe Säcke und die große Papiertonne", f.title)
        assertEquals(LocalTime.of(9, 0), f.dates.single().time)
        fun rule(r: String, start: String = "20261117T190000") = old("SUMMARY:Treffen", "DTSTART:$start", "RRULE:$r").dates
        assertEquals(Repeat(RepeatUnit.WEEK, 2), rule("W2 TU #0").single().repeat)
        assertEquals(Repeat(RepeatUnit.DAY, 1), rule("D1 #0").single().repeat)
        assertEquals(Repeat(RepeatUnit.NTH_WEEKDAY, 1), rule("MP1 3+ TU #0").single().repeat)
        assertEquals(Repeat(RepeatUnit.MONTH, 1), rule("MD1 17 #0").single().repeat)
        assertEquals(Repeat(RepeatUnit.YEAR, 1), rule("YM1 11 #0").single().repeat)
        assertEquals(listOf(17, 24, 1), rule("W1 TU #3").map { it.day.dayOfMonth })
        assertEquals(listOf(17, 24, 1), rule("W1 TU 20261201T190000").map { it.day.dayOfMonth })
    }

    /** What Merks shows of a series is what the file says; other days are left out of it one by one. */
    @Test fun aSeriesIsCheckedAgainstTheFile() {
        // On the 30th: in February there is none in the file. Merks takes the last day, as it does for the 31st.
        assertEquals(Repeat(RepeatUnit.MONTH, 1), read(calendar(event("SUMMARY:Miete", "DTSTART;VALUE=DATE:20261130", "RRULE:FREQ=MONTHLY"))).dates.single().repeat)
        // Only in some months: as its dates.
        val summer = read(calendar(event("SUMMARY:Markt", "DTSTART;TZID=Europe/Berlin:20260605T080000", "RRULE:FREQ=MONTHLY;BYMONTH=6,7,8;BYDAY=1FR"))).dates
        assertEquals(listOf(LocalDate.of(2027, 6, 4), LocalDate.of(2027, 7, 2), LocalDate.of(2027, 8, 6)), summer.map { it.day })
        assertTrue(summer.all { it.repeat == null })
    }

    /** Nothing is to come: how many there were, for saying so. */
    @Test fun whatIsOverIsCounted() {
        val f = read(calendar(event("SUMMARY:Lange her", "DTSTART:20200110T080000Z"), event("SUMMARY:Heute früh", "DTSTART:20261116T080000Z"), event("SUMMARY:Abgesagt", "STATUS:CANCELLED", "DTSTART:20261130T080000Z")))
        assertTrue(f.dates.isEmpty())
        assertEquals(3, f.over)
        assertEquals(0, read(calendar()).over)
        assertEquals(0, read(calendar(event("SUMMARY:Lange her", "DTSTART:20200110T080000Z"), event("SUMMARY:Bald", "DTSTART:20261130T080000Z"))).over)
    }

    // ---- When it reminds ----

    private fun alarm(trigger: String, action: String = "DISPLAY") = arrayOf("BEGIN:VALARM", "ACTION:$action", "DESCRIPTION:Erinnerung", trigger, "END:VALARM")

    @Test fun theFileSaysWhenToRemind() {
        fun timed(vararg more: String) = read(calendar(event("SUMMARY:Zahnarzt", "DTSTART;TZID=Europe/Berlin:20261125T103000", "DTEND;TZID=Europe/Berlin:20261125T120000", *more))).dates.single().remind
        assertEquals(listOf(15), timed(*alarm("TRIGGER:-PT15M")))
        assertEquals(listOf(Ahead.DAY), timed(*alarm("TRIGGER:-P1D")))
        assertEquals(listOf(Ahead.WEEK), timed(*alarm("TRIGGER;RELATED=START:-P1W")))
        assertEquals(listOf(25 * 60), timed(*alarm("TRIGGER:-P1DT1H")))
        assertEquals(listOf(0), timed(*alarm("TRIGGER:PT0S")))
        // Two hours before its end, at half past ten; the moment itself, in UTC.
        assertEquals(listOf(30), timed(*alarm("TRIGGER;RELATED=END:-PT2H")))
        assertEquals(listOf(60), timed(*alarm("TRIGGER;VALUE=DATE-TIME:20261125T083000Z")))
        // A moment far from the start is a day and a time, not a number of minutes; a day before it is just that.
        assertEquals(listOf(Ahead.on(1, 9 * 60 + 15)), timed(*alarm("TRIGGER;VALUE=DATE-TIME:20261124T081500Z")))
        assertEquals(listOf(Ahead.EVE), timed(*alarm("TRIGGER;VALUE=DATE-TIME:20261124T170000Z")))
        assertEquals(1 to 8 * 60, Ahead.dayAndMinute(timed(*alarm("TRIGGER;VALUE=DATE-TIME:20261124T070000Z"))!!.single()))
        assertEquals(listOf(Ahead.DAY), timed(*alarm("TRIGGER;VALUE=DATE-TIME:20261124T093000Z")))
        assertEquals(listOf(150), timed(*alarm("TRIGGER:-PT2H30M")))
        // Not by the book, but written so by some.
        assertEquals(listOf(Ahead.WEEK + Ahead.DAY), timed(*alarm("TRIGGER:-P1W1D")))
        assertEquals(listOf(15), timed(*alarm("TRIGGER:PT-15M")))
        assertEquals(listOf(30), timed(*alarm("TRIGGER:-P0DT0H30M0S")))
        for (odd in listOf("TRIGGER:P", "TRIGGER:-PT", "TRIGGER:bald", "TRIGGER:-P999999999W", "TRIGGER:")) assertNull(odd, timed(*alarm(odd)))
        assertEquals(listOf(Ahead.DAY, 15), timed(*alarm("TRIGGER:-PT15M"), *alarm("TRIGGER:-P1D", "AUDIO"), *alarm("TRIGGER:-PT15M")))
        // One by mail is none on the phone, and some mean "none" by a day in 1976: then as the settings say.
        assertNull(timed(*alarm("TRIGGER:-PT15M", "EMAIL")))
        assertNull(timed(*alarm("TRIGGER;VALUE=DATE-TIME:19760401T005545Z", "NONE")))
        assertNull(timed(*alarm("TRIGGER;VALUE=DATE-TIME:19760401T005545Z")))
        assertNull(timed())
        // As the older files have it.
        assertEquals(listOf(30), timed("DALARM:20261125T100000;PT5M;2;Zahnarzt"))
        assertEquals(listOf(Ahead.on(1, 19 * 60)), timed("AALARM:20261124T190000;;;"))
    }

    /** A whole day has no hour to count back from: the day and the time are kept, but nobody is woken by it. */
    @Test fun aWholeDayRemindsAtATimeOfDay() {
        fun day(trigger: String) = read(calendar(event("SUMMARY:Wichteln", "DTSTART;VALUE=DATE:20261224", *alarm(trigger)))).dates.single().remind!!.single()
        assertEquals(Ahead.on(0, 9 * 60), day("TRIGGER:PT9H"))
        assertEquals(Ahead.on(1, 9 * 60), day("TRIGGER:-PT15H"))
        assertEquals(Ahead.EVE, day("TRIGGER:-PT6H"))
        assertEquals(Ahead.on(1, 20 * 60), day("TRIGGER:-PT4H"))
        assertEquals(Ahead.on(23, 9 * 60), day("TRIGGER:-P22DT15H"))
        assertEquals(Ahead.on(23, 9 * 60), day("TRIGGER;VALUE=DATE-TIME:20261201T080000Z"))
        assertEquals(Ahead.on(14, 9 * 60), day("TRIGGER:-P1W6DT15H"))
        // At eight, as Merks does it anyway.
        assertEquals(0, day("TRIGGER:PT8H"))
        // Midnight is in the morning; shortly before it, the evening before.
        assertEquals(0, day("TRIGGER:PT0S"))
        assertEquals(Ahead.DAY, day("TRIGGER:-P1D"))
        assertEquals(Ahead.EVE, day("TRIGGER:-PT15M"))
        // Midnight to midnight in UTC is a whole day too.
        assertEquals(listOf(Ahead.on(0, 9 * 60)), read(calendar(event("SUMMARY:Müll", "DTSTART:20261224T000000Z", "DTEND:20261225T000000Z", *alarm("TRIGGER:PT9H")))).dates.single().remind)
    }

    @Test fun everyDateOfASeriesReminds() {
        val weekly = read(calendar(event("SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20260902T180000", "RRULE:FREQ=WEEKLY", *alarm("TRIGGER:-PT2H")))).dates.single()
        assertEquals(listOf(120), weekly.remind)
        assertEquals(listOf(120), weekly.toParsed("Chor").remind)
        // A moment said outright was that of one date.
        assertNull(read(calendar(event("SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20260902T180000", "RRULE:FREQ=WEEKLY", *alarm("TRIGGER;VALUE=DATE-TIME:20260902T140000Z")))).dates.single().remind)
        val few = read(calendar(event("SUMMARY:Kurs", "DTSTART;TZID=Europe/Berlin:20261118T180000", "RRULE:FREQ=WEEKLY;COUNT=3", *alarm("TRIGGER:-PT1H")))).dates
        assertEquals(List(3) { listOf(60) }, few.map { it.remind })
        // The same in two calendars that were put into one, only once with a reminder: one date, with it.
        val chor = arrayOf("SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20261118T180000")
        assertEquals(listOf(listOf(30)), read(calendar(event("UID:a", *chor), event("UID:b", *chor, *alarm("TRIGGER:-PT30M")), event("UID:c", *chor))).dates.map { it.remind })
    }
}
