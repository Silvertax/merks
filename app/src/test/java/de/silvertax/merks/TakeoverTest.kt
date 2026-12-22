package de.silvertax.merks

import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/** Appointments of the phone's calendar taken over: synthetic events, with the dates the calendar would work out. */
class TakeoverTest {
    private val zone = ZoneId.of("Europe/Berlin")

    // A Saturday at noon.
    private val today = LocalDate.of(2026, 12, 19)
    private val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun ms(t: LocalDateTime, z: ZoneId = zone) = t.atZone(z).toInstant().toEpochMilli()
    private fun ms(t: String) = ms(LocalDateTime.parse(t))
    private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun utc(d: String) = utc(LocalDate.parse(d))

    private val windowEnd = Takeover.until(now, zone)

    /** The dates of a series as the calendar works them out: from [first], each next one by [next], within the window. */
    private fun dates(
        id: Long, first: LocalDateTime, z: ZoneId = zone, length: Long = hour, count: Int = Int.MAX_VALUE,
        skip: Set<LocalDate> = emptySet(), next: (LocalDateTime) -> LocalDateTime,
    ): List<CalDate> {
        val out = ArrayList<CalDate>()
        var t = first
        var n = 0
        while (ms(t, z) < windowEnd && n < count) {
            if (t.toLocalDate() !in skip && ms(t, z) + length > Takeover.from(now, zone)) out += CalDate(id, ms(t, z), ms(t, z) + length)
            t = next(t)
            n++
        }
        return out
    }

    private fun plan(events: List<CalEvent>, dates: List<CalDate> = emptyList()) = Takeover.plan(events, dates, now, zone, "Termin")

    // ---- Single appointments ----

    @Test fun aSingleAppointmentComesOverAsItIs() {
        val e = CalEvent(
            1, 7, "Zahnarzt", ms("2026-12-21T10:00"), ms("2026-12-21T11:00"),
            place = "Hauptstraße 5", details = "<p>Bitte <b>Karte</b> mitbringen</p><p>Zweite Zeile</p>",
        )
        val t = plan(listOf(e)).single()
        assertEquals(7L, t.calendar)
        assertEquals("cal:1", t.source)
        assertEquals(Parsed(Kind.APPOINTMENT, "Zahnarzt", LocalDateTime.parse("2026-12-21T10:00"), LocalDateTime.parse("2026-12-21T11:00"), false), t.parsed)
        assertEquals("Hauptstraße 5\nBitte Karte mitbringen", t.note)
    }

    @Test fun whatIsOverStaysAway() {
        val yesterday = CalEvent(1, 7, "Gestern", ms("2026-12-18T10:00"), ms("2026-12-18T11:00"))
        val thisMorning = CalEvent(2, 7, "Heute früh", ms("2026-12-19T08:00"), ms("2026-12-19T09:00"))
        val going = CalEvent(3, 7, "Läuft noch", ms("2026-12-19T11:00"), ms("2026-12-19T13:00"))
        assertEquals(listOf("cal:3"), plan(listOf(yesterday, thisMorning, going)).map { it.source })
    }

    @Test fun wholeDaysAreKeptAtMidnightOfTheirDay() {
        val christmas = CalEvent(1, 7, "Heiligabend", utc("2026-12-24"), utc("2026-12-25"), allDay = true)
        val holiday = CalEvent(2, 7, "Urlaub", utc("2026-12-18"), utc("2026-12-22"), allDay = true)
        val (one, several) = plan(listOf(christmas, holiday))
        assertEquals(Parsed(Kind.APPOINTMENT, "Heiligabend", LocalDateTime.parse("2026-12-24T00:00"), null, true), one.parsed)
        // Begun yesterday, still going on: from its first to its last day.
        assertEquals(LocalDateTime.parse("2026-12-18T00:00"), several.parsed.start)
        assertEquals(LocalDateTime.parse("2026-12-21T00:00"), several.parsed.end)
    }

    @Test fun anUntitledEventGetsAName() {
        assertEquals("Termin", plan(listOf(CalEvent(1, 7, "  ", ms("2026-12-22T10:00"), ms("2026-12-22T11:00")))).single().parsed.title)
    }

    @Test fun cancelledAndMovedDates() {
        val moved = CalEvent(5, 7, "Chor", ms("2026-12-23T19:00"), ms("2026-12-23T20:30"), changes = 4)
        val cancelled = CalEvent(6, 7, "Chor", ms("2026-12-30T18:00"), ms("2026-12-30T19:30"), changes = 4, cancelled = true)
        assertEquals(listOf("cal:5"), plan(listOf(moved, cancelled)).map { it.source })
    }

    // ---- Series ----

    @Test fun aBirthdayBecomesAYearlySeries() {
        val e = CalEvent(1, 9, "Omas Geburtstag", utc("1950-03-03"), duration = "P1D", allDay = true, rule = "FREQ=YEARLY")
        val t = plan(listOf(e), listOf(CalDate(1, utc("2027-03-03"), utc("2027-03-04")))).single()
        assertEquals("cal:1", t.source)
        assertEquals(Parsed(Kind.APPOINTMENT, "Omas Geburtstag", LocalDateTime.parse("2027-03-03T00:00"), null, true, Repeat(RepeatUnit.YEAR, 1)), t.parsed)
    }

    @Test fun aBirthdayWestOfGreenwichToo() {
        // Midnight in Los Angeles is morning in UTC, where the calendar keeps whole days.
        val la = ZoneId.of("America/Los_Angeles")
        val e = CalEvent(1, 9, "Mom's birthday", utc("1960-05-05"), duration = "P1D", allDay = true, rule = "FREQ=YEARLY")
        val t = Takeover.plan(listOf(e), listOf(CalDate(1, utc("2027-05-05"), utc("2027-05-06"))), now, la, "Event").single()
        assertEquals(LocalDateTime.parse("2027-05-05T00:00"), t.parsed.start)
        assertEquals(Repeat(RepeatUnit.YEAR, 1), t.parsed.repeat)
    }

    @Test fun aWeeklySeriesStartsAtItsNextDate() {
        val first = LocalDateTime.parse("2026-12-21T18:00")
        val e = CalEvent(1, 7, "Training", ms("2025-01-06T18:00"), duration = "P5400S", rule = "FREQ=WEEKLY;BYDAY=MO;WKST=MO")
        val t = plan(listOf(e), dates(1, first, length = 90 * 60_000L) { it.plusWeeks(1) }).single()
        assertEquals(Parsed(Kind.APPOINTMENT, "Training", first, first.plusMinutes(90), false, Repeat(RepeatUnit.WEEK, 1)), t.parsed)
    }

    @Test fun severalWeekdaysBecomeOneSeriesEach() {
        val monday = LocalDateTime.parse("2026-12-21T18:00")
        val e = CalEvent(1, 7, "Sport", ms("2026-01-05T18:00"), duration = "P3600S", rule = "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH")
        val dates = dates(1, monday) { it.plusWeeks(2) } + dates(1, monday.plusDays(3)) { it.plusWeeks(2) }
        val taken = plan(listOf(e), dates)
        assertEquals(listOf("cal:1#MO", "cal:1#TH"), taken.map { it.source })
        assertEquals(listOf(monday, monday.plusDays(3)), taken.map { it.parsed.start })
        assertTrue(taken.all { it.parsed.repeat == Repeat(RepeatUnit.WEEK, 2) })
    }

    @Test fun mondayToFridayIsWorkdays() {
        val first = LocalDateTime.parse("2026-12-21T07:30")
        val e = CalEvent(1, 7, "Bus", ms("2026-11-02T07:30"), duration = "P900S", rule = "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")
        val dates = dates(1, first, length = 15 * 60_000L) { t -> t.plusDays(if (t.dayOfWeek == DayOfWeek.FRIDAY) 3 else 1) }
        assertEquals(Repeat(RepeatUnit.WORKDAY, 1), plan(listOf(e), dates).single().parsed.repeat)
    }

    @Test fun aSeriesWithAnEndKeepsItsLastDay() {
        val first = LocalDateTime.parse("2026-12-22T09:00")
        val dates = dates(1, first, count = 5) { it.plusWeeks(1) }
        val last = dates.last()
        val e = CalEvent(1, 7, "Kurs", ms("2026-12-15T09:00"), duration = "P3600S", rule = "FREQ=WEEKLY;COUNT=6", lastDate = last.end)
        val t = plan(listOf(e), dates).single()
        assertEquals(Repeat(RepeatUnit.WEEK, 1, LocalDate.parse("2027-01-19")), t.parsed.repeat)
    }

    @Test fun anEndOnlyGivenAsUntilIsReadFromTheRule() {
        val first = LocalDateTime.parse("2026-12-23T00:00")
        val e = CalEvent(1, 7, "Ferienbetreuung", utc("2026-12-16"), duration = "P1D", allDay = true, rule = "FREQ=WEEKLY;UNTIL=20270113")
        val dates = (0 until 4).map { CalDate(1, utc(first.toLocalDate().plusWeeks(it.toLong())), utc(first.toLocalDate().plusWeeks(it + 0L).plusDays(1))) }
        assertEquals(Repeat(RepeatUnit.WEEK, 1, LocalDate.parse("2027-01-13")), plan(listOf(e), dates).single().parsed.repeat)
    }

    @Test fun aFewDatesLeftOutStillMakeASeries() {
        val first = LocalDateTime.parse("2026-12-21T18:00")
        val e = CalEvent(1, 7, "Chor", ms("2025-01-06T18:00"), duration = "P3600S", rule = "FREQ=WEEKLY")
        val dates = dates(1, first, skip = setOf(LocalDate.parse("2026-12-28"))) { it.plusWeeks(1) }
        assertEquals(Repeat(RepeatUnit.WEEK, 1), plan(listOf(e), dates).single().parsed.repeat)
    }

    @Test fun manyDatesLeftOutComeAsSingleDates() {
        val first = LocalDateTime.parse("2026-12-21T18:00")
        val holidays = (0L until 10L).map { LocalDate.parse("2027-03-01").plusWeeks(it) }.toSet()
        val e = CalEvent(1, 7, "Schwimmen", ms("2025-01-06T18:00"), duration = "P3600S", rule = "FREQ=WEEKLY")
        val taken = plan(listOf(e), dates(1, first, skip = holidays) { it.plusWeeks(1) })
        assertTrue(taken.size in 40..Takeover.MAX_SINGLES)
        assertTrue(taken.all { it.parsed.repeat == null && it.source.startsWith("cal:1@") })
        assertEquals(first, taken.first().parsed.start)
    }

    private fun tuesdays(vararg nth: Int) = (0L until 14L).flatMap { m ->
        nth.map { today.withDayOfMonth(1).plusMonths(m).with(TemporalAdjusters.dayOfWeekInMonth(it, DayOfWeek.TUESDAY)).atTime(19, 0) }
    }.filter { it.toLocalDate() >= today }.map { CalDate(1, ms(it), ms(it) + 2 * hour) }.filter { it.begin < windowEnd }

    /** "Every second Tuesday of the month" comes over as such, however the calendar writes it. */
    @Test fun theSecondTuesdayComesAsASeries() {
        for (rule in listOf("FREQ=MONTHLY;BYDAY=2TU", "FREQ=MONTHLY;BYDAY=TU;BYSETPOS=2")) {
            val e = CalEvent(1, 7, "Stammtisch", ms("2026-01-13T19:00"), duration = "P7200S", rule = rule)
            val t = plan(listOf(e), tuesdays(2)).single()
            assertEquals(Repeat(RepeatUnit.NTH_WEEKDAY, 1), t.parsed.repeat)
            assertEquals(LocalDateTime.parse("2027-01-12T19:00"), t.parsed.start)
        }
    }

    /** Twice a month is more than one series in Merks can do: its dates, a year ahead, so it is seen to go on. */
    @Test fun twoTuesdaysAMonthComeAsTheirDatesInTheComingYear() {
        val e = CalEvent(1, 7, "Stammtisch", ms("2026-01-13T19:00"), duration = "P7200S", rule = "FREQ=MONTHLY;BYDAY=2TU,4TU")
        val taken = plan(listOf(e), tuesdays(2, 4))
        assertTrue(taken.size in 23..26)
        assertTrue(taken.all { it.parsed.repeat == null })
    }

    @Test fun anotherTimeZoneThatShiftsTheTimeComesAsSingleDates() {
        // 9 in New York: 15:00 in Berlin, but 14:00 in the weeks the two change their clocks apart.
        val ny = ZoneId.of("America/New_York")
        val e = CalEvent(1, 7, "Call", ms(LocalDateTime.parse("2026-01-05T09:00"), ny), duration = "P1800S", rule = "FREQ=WEEKLY")
        val dates = dates(1, LocalDateTime.parse("2026-12-21T09:00"), z = ny, length = 30 * 60_000L) { it.plusWeeks(1) }
        val taken = plan(listOf(e), dates)
        assertTrue(taken.all { it.parsed.repeat == null })
        assertEquals(LocalDateTime.parse("2027-03-15T14:00"), taken.first { it.parsed.start!!.toLocalDate() == LocalDate.parse("2027-03-15") }.parsed.start)
    }

    @Test fun aSeriesThatIsOverStaysAway() {
        val e = CalEvent(1, 7, "Alter Kurs", ms("2026-01-05T18:00"), duration = "P3600S", rule = "FREQ=WEEKLY;COUNT=10", lastDate = ms("2026-03-09T19:00"))
        assertTrue(plan(listOf(e)).isEmpty())
    }

    // ---- What is in Merks already ----

    @Test fun whatIsThereAlreadyIsNotTakenTwice() {
        val t = Taken(7, "cal:1", Parsed(Kind.APPOINTMENT, "Zahnarzt", LocalDateTime.parse("2026-12-21T10:00"), null, false), null)
        val spoken = Entry(1, Kind.APPOINTMENT, "zahnarzt ", "x", ms("2026-12-21T10:00"), null, false, null, 0)
        val other = spoken.copy(start = ms("2026-12-22T10:00"))
        assertTrue(Takeover.isThere(t, listOf(spoken), emptySet(), zone))
        assertFalse(Takeover.isThere(t, listOf(other), emptySet(), zone))
        assertTrue(Takeover.isThere(t, emptyList(), setOf("cal:1"), zone))
        // A series that has this date among its dates.
        val weekly = other.copy(start = ms("2026-12-07T10:00"), repeat = Repeat(RepeatUnit.WEEK, 1))
        assertTrue(Takeover.isThere(t, listOf(weekly), emptySet(), zone))
    }

    @Test fun durationsAsCalendarsWriteThem() {
        assertEquals(3_600_000L, Takeover.duration("P3600S"))
        assertEquals(90 * 60_000L, Takeover.duration("PT1H30M"))
        assertEquals(day, Takeover.duration("P1D"))
        assertEquals(14 * day, Takeover.duration("P2W"))
        assertNull(Takeover.duration("P"))
        assertNull(Takeover.duration("eine Stunde"))
    }
}
