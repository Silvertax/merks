package de.silvertax.merks

import de.silvertax.merks.parse.Ahead
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PlanTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private fun entry(
        kind: Kind, start: String, created: String, allDay: Boolean = false, repeat: Repeat? = null,
        done: Boolean = false, snooze: String? = null,
    ) = Entry(1, kind, "x", "x", at(start), null, allDay, null, at(created), done, snooze?.let { at(it) }, repeat)

    private fun next(e: Entry, now: String, eve: Boolean = true): Long? =
        Plan.nextTrigger(e, at(now), if (eve) Lead.DEFAULT else setOf(Lead.HOUR), zone)

    private fun next(e: Entry, now: String, leads: Set<Lead>): Long? = Plan.nextTrigger(e, at(now), leads, zone)

    @Test fun appointmentEveThenHourBefore() {
        val e = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00")
        assertEquals(at("2026-11-16T18:00"), next(e, "2026-11-11T20:00"))
        assertEquals(at("2026-11-17T13:30"), next(e, "2026-11-16T18:00"))
        assertNull(next(e, "2026-11-17T13:30"))
    }

    @Test fun eveSwitchedOff() {
        val e = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00")
        assertEquals(at("2026-11-17T13:30"), next(e, "2026-11-11T20:00", eve = false))
    }

    @Test fun enteredLessThanAnHourAhead() {
        val e = entry(Kind.APPOINTMENT, "2026-11-11T20:40", "2026-11-11T20:00")
        assertEquals(at("2026-11-11T20:25"), next(e, "2026-11-11T20:00"))
    }

    @Test fun reminderFiresOnTime() {
        val e = entry(Kind.REMINDER, "2026-11-11T20:20", "2026-11-11T20:00")
        assertEquals(at("2026-11-11T20:20"), next(e, "2026-11-11T20:00"))
        assertNull(next(e, "2026-11-11T20:20"))
    }

    @Test fun allDayEveAndMorning() {
        val e = entry(Kind.APPOINTMENT, "2026-12-03T00:00", "2026-11-11T20:00", allDay = true)
        assertEquals(at("2026-12-02T18:00"), next(e, "2026-11-11T20:00"))
        assertEquals(at("2026-12-03T08:00"), next(e, "2026-12-02T18:00"))
    }

    @Test fun weeklySeriesKeepsGoing() {
        val weekly = Repeat(RepeatUnit.WEEK, 1)
        val e = entry(Kind.APPOINTMENT, "2026-11-16T00:00", "2026-11-11T20:00", allDay = true, repeat = weekly)
        assertEquals(at("2026-11-15T18:00"), next(e, "2026-11-11T20:00"))
        assertEquals(at("2026-11-16T08:00"), next(e, "2026-11-15T18:00"))
        assertEquals(at("2026-11-22T18:00"), next(e, "2026-11-16T08:00"))
        // Still going a year later, across the daylight saving change.
        assertEquals(at("2027-07-04T18:00"), next(e, "2027-06-28T09:00"))
    }

    @Test fun everyTwoWeeksSkipsTheWeekBetween() {
        val e = entry(Kind.REMINDER, "2026-11-13T15:00", "2026-11-11T20:00", repeat = Repeat(RepeatUnit.WEEK, 2))
        assertEquals(at("2026-11-27T15:00"), next(e, "2026-11-13T15:00"))
    }

    @Test fun doneStopsEverything() {
        val e = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00", done = true)
        assertNull(next(e, "2026-11-11T20:00"))
    }

    @Test fun snoozeComesFirstAndWorksAfterTheStart() {
        val soon = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00", snooze = "2026-11-16T18:15")
        assertEquals(at("2026-11-16T18:15"), next(soon, "2026-11-16T18:01"))
        val late = entry(Kind.REMINDER, "2026-11-11T20:20", "2026-11-11T20:00", snooze = "2026-11-11T21:20")
        assertEquals(at("2026-11-11T21:20"), next(late, "2026-11-11T20:21"))
    }

    @Test fun currentStartOfSeriesIsTheNextDate() {
        val e = entry(Kind.APPOINTMENT, "2026-11-16T00:00", "2026-11-11T20:00", allDay = true, repeat = Repeat(RepeatUnit.WEEK, 1))
        assertEquals(at("2026-11-16T00:00"), Plan.currentStart(e, at("2026-11-11T20:00"), zone))
        assertEquals(at("2026-11-16T00:00"), Plan.currentStart(e, at("2026-11-16T12:00"), zone))
        assertEquals(at("2026-11-23T00:00"), Plan.currentStart(e, at("2026-11-17T09:00"), zone))
    }

    @Test fun monthlyOnThe31stDoesNotDrift() {
        val e = entry(Kind.REMINDER, "2027-01-31T09:00", "2026-11-11T20:00", repeat = Repeat(RepeatUnit.MONTH, 1))
        assertEquals(at("2027-02-28T09:00"), next(e, "2027-01-31T09:00"))
        assertEquals(at("2027-03-31T09:00"), next(e, "2027-02-28T09:00"))
    }

    // ---------- What comes next ----------

    private fun item(
        id: Long, kind: Kind, start: String?, allDay: Boolean = false, end: String? = null,
        repeat: Repeat? = null, done: Boolean = false, snooze: String? = null,
    ) = Entry(id, kind, "e$id", "e$id", start?.let { at(it) }, end?.let { at(it) }, allDay, null, at("2026-11-01T08:00"), done, snooze?.let { at(it) }, repeat)

    private fun titles(list: List<Plan.Upcoming>) = list.map { it.entry.title }

    @Test fun nextUpIsSoonestFirstWithoutNotesDoneOrPast() {
        val entries = listOf(
            item(1, Kind.APPOINTMENT, "2026-11-14T10:00"),
            item(2, Kind.NOTE, null),
            item(3, Kind.REMINDER, "2026-11-13T09:00"),
            item(4, Kind.APPOINTMENT, "2026-11-12T08:00"), // over
            item(5, Kind.APPOINTMENT, "2026-11-13T12:00", done = true),
            item(6, Kind.APPOINTMENT, "2026-11-20T10:00"),
            item(7, Kind.APPOINTMENT, "2026-11-25T10:00"),
        )
        assertEquals(listOf("e3", "e1", "e6"), titles(Plan.nextUp(entries, at("2026-11-12T20:00"), zone)))
    }

    @Test fun anAppointmentStaysUntilItIsOver() {
        val timed = item(1, Kind.APPOINTMENT, "2026-11-13T10:00")
        assertEquals(at("2026-11-13T10:00"), Plan.upcoming(timed, at("2026-11-13T10:30"), zone)?.start)
        assertNull(Plan.upcoming(timed, at("2026-11-13T11:00"), zone))
        val long = item(2, Kind.APPOINTMENT, "2026-11-13T10:00", end = "2026-11-13T14:00")
        assertEquals(at("2026-11-13T10:00"), Plan.upcoming(long, at("2026-11-13T13:00"), zone)?.start)
        val allDay = item(3, Kind.APPOINTMENT, "2026-11-13T00:00", allDay = true)
        assertEquals(at("2026-11-13T00:00"), Plan.upcoming(allDay, at("2026-11-13T23:30"), zone)?.start)
        assertNull(Plan.upcoming(allDay, at("2026-11-14T00:00"), zone))
        // A reminder is gone once its time has come; snoozed, it shows its new time.
        val reminder = item(4, Kind.REMINDER, "2026-11-13T09:00")
        assertNull(Plan.upcoming(reminder, at("2026-11-13T09:00"), zone))
        val snoozed = item(5, Kind.REMINDER, "2026-11-13T09:00", snooze = "2026-11-13T09:15")
        assertEquals(at("2026-11-13T09:15"), Plan.upcoming(snoozed, at("2026-11-13T09:05"), zone)?.start)
    }

    @Test fun aSeriesShowsItsNextDate() {
        val weekly = item(1, Kind.APPOINTMENT, "2026-11-02T07:00", repeat = Repeat(RepeatUnit.WEEK, 1))
        assertEquals(at("2026-11-16T07:00"), Plan.upcoming(weekly, at("2026-11-12T20:00"), zone)?.start)
    }

    @Test fun redrawnWhenSomethingEndsStartsOrAtMidnight() {
        val now = at("2026-11-13T09:30")
        // Nothing today: at midnight "tomorrow" becomes "today".
        assertEquals(at("2026-11-14T00:00"), Plan.nextChange(listOf(item(1, Kind.APPOINTMENT, "2026-11-15T10:00")), now, zone))
        // A reminder at 11:00 today: then it is gone from the list.
        assertEquals(at("2026-11-13T11:00"), Plan.nextChange(listOf(item(2, Kind.REMINDER, "2026-11-13T11:00")), now, zone))
        // An appointment from 9:00 is shown until 10:00.
        assertEquals(at("2026-11-13T10:00"), Plan.nextChange(listOf(item(3, Kind.APPOINTMENT, "2026-11-13T09:00")), now, zone))
    }

    /** An all-day entry stays on top, but makes way for an appointment from two hours before until it is over. */
    @Test fun allDayMakesWayForWhatIsNear() {
        val entries = listOf(
            item(1, Kind.APPOINTMENT, "2026-11-13T00:00", allDay = true),
            item(2, Kind.APPOINTMENT, "2026-11-13T14:00"),
            item(3, Kind.REMINDER, "2026-11-13T18:00"),
            item(4, Kind.APPOINTMENT, "2026-11-14T09:00"),
        )
        fun first(now: String) = Plan.nextUp(entries, at(now), zone).first().entry.title
        assertEquals("e1", first("2026-11-13T08:00"))
        assertEquals(listOf("e1", "e2", "e3"), titles(Plan.nextUp(entries, at("2026-11-13T08:00"), zone)))
        assertEquals("e1", first("2026-11-13T11:59"))
        assertEquals(listOf("e2", "e1", "e3"), titles(Plan.nextUp(entries, at("2026-11-13T12:00"), zone)))
        // Going on (until 15:00), then the all-day entry is back on top.
        assertEquals("e2", first("2026-11-13T14:30"))
        assertEquals("e1", first("2026-11-13T15:00"))
        assertEquals("e3", first("2026-11-13T16:00"))
        assertEquals("e1", first("2026-11-13T18:00"))
        // Without an all-day entry nothing changes: soonest first.
        assertEquals(listOf("e2", "e3", "e4"), titles(Plan.nextUp(entries.drop(1), at("2026-11-13T08:00"), zone)))
        // The widget is drawn again when the appointment comes near, and when it is over.
        assertEquals(at("2026-11-13T12:00"), Plan.nextChange(entries, at("2026-11-13T08:00"), zone))
        assertEquals(at("2026-11-13T14:00"), Plan.nextChange(entries, at("2026-11-13T12:00"), zone))
        assertEquals(at("2026-11-13T15:00"), Plan.nextChange(entries, at("2026-11-13T14:00"), zone))
        assertEquals(at("2026-11-13T16:00"), Plan.nextChange(entries, at("2026-11-13T15:00"), zone))
    }

    /** The parts of the list: next Thursday is "next week", after tomorrow's appointments. */
    @Test fun theListIsSplitIntoParts() {
        val now = at("2026-11-19T18:20") // a Thursday
        fun part(start: String?, done: Boolean = false, firstDay: java.time.DayOfWeek = java.time.DayOfWeek.MONDAY) =
            Plan.section(item(1, Kind.APPOINTMENT, start, done = done), start?.let { at(it) }, now, zone, firstDay)
        assertEquals(Plan.Section.TODAY, part("2026-11-19T20:00"))
        // Began before today, still going on.
        val holiday = item(1, Kind.APPOINTMENT, "2026-11-17T00:00").copy(allDay = true, end = at("2026-11-21T00:00"))
        assertEquals(Plan.Section.TODAY, Plan.section(holiday, holiday.start, now, zone, java.time.DayOfWeek.MONDAY))
        // Rang and not ticked off; an appointment entered when it was over already.
        assertEquals(Plan.Section.OPEN, Plan.section(item(1, Kind.REMINDER, "2026-11-19T17:00"), at("2026-11-19T17:00"), now, zone, java.time.DayOfWeek.MONDAY))
        assertEquals(Plan.Section.OVER, part("2026-11-19T10:00"))
        assertEquals(Plan.Section.TOMORROW, part("2026-11-20T13:30"))
        assertEquals(Plan.Section.THIS_WEEK, part("2026-11-22T10:00"))
        assertEquals(Plan.Section.NEXT_WEEK, part("2026-11-23T08:00"))
        assertEquals(Plan.Section.NEXT_WEEK, part("2026-11-26T09:00"))
        assertEquals(Plan.Section.LATER, part("2026-11-30T09:00"))
        assertEquals(Plan.Section.NOTES, part(null))
        assertEquals(Plan.Section.DONE, part("2026-11-20T09:00", done = true))
        // Where the week begins on Sunday, Sunday is next week already.
        assertEquals(Plan.Section.NEXT_WEEK, part("2026-11-22T10:00", firstDay = java.time.DayOfWeek.SUNDAY))
    }

    @Test fun workdaySeriesSkipsTheWeekend() {
        val e = entry(Kind.REMINDER, "2026-11-12T07:00", "2026-11-11T20:00", repeat = Repeat(RepeatUnit.WORKDAY, 1))
        assertEquals(at("2026-11-12T07:00"), next(e, "2026-11-11T20:00"))
        assertEquals(at("2026-11-13T07:00"), next(e, "2026-11-12T07:00"))
        assertEquals(at("2026-11-16T07:00"), next(e, "2026-11-13T07:00"))
    }

    @Test fun severalDaysStayUpUntilTheLastDay() {
        val e = Entry(
            1, Kind.APPOINTMENT, "Urlaub", "x", at("2026-11-16T00:00"), at("2026-11-20T00:00"), true, null,
            at("2026-11-11T20:00"),
        )
        assertEquals(4L, Plan.extraDays(e, zone))
        assertEquals(at("2026-11-16T00:00"), Plan.upcoming(e, at("2026-11-18T12:00"), zone)?.start)
        assertEquals(at("2026-11-16T00:00"), Plan.upcoming(e, at("2026-11-20T23:00"), zone)?.start)
        assertNull(Plan.upcoming(e, at("2026-11-21T00:00"), zone))
    }

    @Test fun whatBelongsToThePast() {
        val now = at("2026-11-14T15:00")
        fun past(e: Entry) = Plan.isPast(e, now, zone)
        // An appointment without end takes an hour; with an end it lasts until then.
        assertTrue(past(entry(Kind.APPOINTMENT, "2026-11-14T13:00", "2026-11-14T08:00")))
        assertFalse(past(entry(Kind.APPOINTMENT, "2026-11-14T14:30", "2026-11-14T08:00")))
        // A reminder stays until it is ticked off, at most to the end of its day or for 12 hours; ticked off,
        // for an hour. Put off or made up for, it counts from when it rang.
        assertFalse(past(entry(Kind.REMINDER, "2026-11-14T08:30", "2026-11-14T08:00")))
        assertTrue(past(entry(Kind.REMINDER, "2026-11-14T13:30", "2026-11-14T08:00").copy(done = true)))
        assertFalse(past(entry(Kind.REMINDER, "2026-11-14T14:30", "2026-11-14T08:00").copy(done = true)))
        assertTrue(past(entry(Kind.REMINDER, "2026-11-13T13:30", "2026-11-13T08:00")))
        assertFalse(Plan.isPast(entry(Kind.REMINDER, "2026-11-13T23:00", "2026-11-13T08:00"), at("2026-11-14T10:00"), zone))
        assertTrue(past(entry(Kind.REMINDER, "2026-11-13T23:00", "2026-11-13T08:00")))
        assertFalse(past(entry(Kind.REMINDER, "2026-11-12T12:00", "2026-11-12T08:00").copy(snooze = at("2026-11-14T15:15"))))
        assertFalse(past(entry(Kind.REMINDER, "2026-11-12T12:00", "2026-11-12T08:00").copy(reminded = at("2026-11-14T09:00"))))
        // All day lasts until midnight; done changes nothing about the time.
        assertFalse(past(entry(Kind.APPOINTMENT, "2026-11-14T00:00", "2026-11-14T08:00").copy(allDay = true)))
        assertTrue(past(entry(Kind.APPOINTMENT, "2026-11-13T00:00", "2026-11-13T08:00").copy(allDay = true, done = true)))
        assertFalse(past(entry(Kind.APPOINTMENT, "2026-11-15T10:00", "2026-11-14T08:00").copy(done = true)))
        // A series goes on, a note has no time.
        assertFalse(past(entry(Kind.APPOINTMENT, "2026-10-01T18:00", "2026-10-01T08:00", repeat = Repeat(RepeatUnit.WEEK, 1))))
        assertFalse(past(Entry(9, Kind.NOTE, "Notiz", "x", null, null, false, null, at("2026-11-01T08:00"))))
    }

    // ---------- Chosen reminder times ----------

    @Test fun aDayAndAnHourAhead() {
        val e = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00")
        val leads = setOf(Lead.DAY, Lead.HOUR)
        assertEquals(at("2026-11-16T14:30"), next(e, "2026-11-11T20:00", leads))
        assertEquals(at("2026-11-17T13:30"), next(e, "2026-11-16T14:30", leads))
        assertNull(next(e, "2026-11-17T13:30", leads))
    }

    @Test fun everyLeadCountsBackFromTheStart() {
        val e = entry(Kind.APPOINTMENT, "2026-11-25T10:00", "2026-11-11T20:00")
        val expected = mapOf(
            Lead.WEEK to "2026-11-18T10:00",
            Lead.DAY to "2026-11-24T10:00",
            Lead.EVE to "2026-11-24T18:00",
            Lead.HOURS_2 to "2026-11-25T08:00",
            Lead.HOUR to "2026-11-25T09:00",
            Lead.MIN_30 to "2026-11-25T09:30",
            Lead.MIN_15 to "2026-11-25T09:45",
            Lead.START to "2026-11-25T10:00",
        )
        assertEquals(Lead.entries.toSet(), expected.keys)
        for ((lead, time) in expected) assertEquals(lead.name, at(time), next(e, "2026-11-11T20:00", setOf(lead)))
    }

    @Test fun allDayRemindsInTheMorning() {
        val e = entry(Kind.APPOINTMENT, "2026-12-03T00:00", "2026-11-11T20:00", allDay = true)
        assertEquals(at("2026-11-26T08:00"), next(e, "2026-11-11T20:00", setOf(Lead.WEEK)))
        assertEquals(at("2026-12-02T08:00"), next(e, "2026-11-11T20:00", setOf(Lead.DAY)))
        // Hours before a whole day would be in the night: the morning of the day instead, once.
        val hours = setOf(Lead.HOUR, Lead.MIN_15, Lead.START)
        assertEquals(at("2026-12-03T08:00"), next(e, "2026-11-11T20:00", hours))
        assertNull(next(e, "2026-12-03T08:00", hours))
    }

    @Test fun noReminderChosen() {
        val e = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00")
        assertNull(next(e, "2026-11-11T20:00", emptySet()))
        // A reminder still rings: that is what it is for.
        val r = entry(Kind.REMINDER, "2026-11-17T14:30", "2026-11-11T20:00")
        assertEquals(at("2026-11-17T14:30"), next(r, "2026-11-11T20:00", emptySet()))
    }

    @Test fun shortNoticeWithADayAhead() {
        // Entered in the morning for the afternoon: a day ahead is over already, an hour ahead is not.
        val e = entry(Kind.APPOINTMENT, "2026-11-11T16:00", "2026-11-11T09:00")
        assertEquals(at("2026-11-11T15:00"), next(e, "2026-11-11T09:00", setOf(Lead.DAY, Lead.HOUR)))
        // Only a day ahead chosen: a quarter of an hour ahead instead, so it is not missed.
        assertEquals(at("2026-11-11T15:45"), next(e, "2026-11-11T09:00", setOf(Lead.DAY)))
    }

    @Test fun aDayAheadByTheClockAcrossSummerTime() {
        // Summer time ends on 25 October 2026: a day before 10:00 on the 26th is 10:00 on the 25th.
        val e = entry(Kind.APPOINTMENT, "2026-10-26T10:00", "2026-10-20T08:00")
        assertEquals(at("2026-10-25T10:00"), next(e, "2026-10-20T08:00", setOf(Lead.DAY)))
    }

    @Test fun leadsAsText() {
        assertEquals("DAY,HOUR", Lead.write(setOf(Lead.HOUR, Lead.DAY)))
        assertEquals(setOf(Lead.DAY, Lead.HOUR), Lead.parse("DAY,HOUR"))
        assertEquals(emptySet<Lead>(), Lead.parse(""))
        assertNull(Lead.parse(null))
        // A name this version does not know is skipped.
        assertEquals(setOf(Lead.HOUR), Lead.parse("HOUR,FORTNIGHT"))
    }

    // ---------- Two appointments at the same time ----------

    private fun appointment(id: Long, start: String, end: String? = null, repeat: Repeat? = null, kind: Kind = Kind.APPOINTMENT) =
        Entry(id, kind, "t$id", "x", at(start), end?.let { at(it) }, false, null, at("2026-11-01T08:00"), repeat = repeat)

    private fun overlapping(e: Entry, vararg others: Entry) = Plan.overlaps(e, others.toList() + e, zone).map { it.first.id to it.second }

    @Test fun theSameTimeOverlaps() {
        val e = appointment(1, "2026-12-14T10:00")
        assertEquals(listOf(2L to at("2026-12-14T10:00")), overlapping(e, appointment(2, "2026-12-14T10:00")))
    }

    /** Without an end, an appointment counts as an hour long; one right after it does not overlap. */
    @Test fun anHourIsAssumedWithoutAnEnd() {
        val e = appointment(1, "2026-12-14T10:00")
        assertEquals(listOf(3L, 2L), overlapping(e, appointment(2, "2026-12-14T10:30"), appointment(3, "2026-12-14T09:30")).map { it.first })
        assertTrue(overlapping(e, appointment(4, "2026-12-14T11:00"), appointment(5, "2026-12-14T09:00")).isEmpty())
    }

    @Test fun theEndCounts() {
        val long = appointment(1, "2026-12-14T09:00", end = "2026-12-14T12:00")
        assertEquals(listOf(2L), overlapping(long, appointment(2, "2026-12-14T11:15")).map { it.first })
        // The other one's end counts too: from 8 to 10 reaches into 9:30.
        val e = appointment(3, "2026-12-14T09:30")
        assertEquals(listOf(4L), overlapping(e, appointment(4, "2026-12-14T08:00", end = "2026-12-14T10:00")).map { it.first })
    }

    /** Whole days, reminders, notes and what is done are no reason to warn; nor is the entry itself. */
    @Test fun onlyOpenAppointmentsWithATimeCount() {
        val e = appointment(1, "2026-12-14T10:00")
        val allDay = Entry(2, Kind.APPOINTMENT, "Geburtstag", "x", at("2026-12-14T00:00"), null, true, null, at("2026-11-01T08:00"))
        val reminder = appointment(3, "2026-12-14T10:00", kind = Kind.REMINDER)
        val done = appointment(4, "2026-12-14T10:00").copy(done = true)
        assertTrue(overlapping(e, allDay, reminder, done).isEmpty())
        // A reminder or an all-day entry itself never warns.
        assertTrue(Plan.overlaps(reminder, listOf(e), zone).isEmpty())
        assertTrue(Plan.overlaps(allDay, listOf(e), zone).isEmpty())
    }

    /** A series overlaps with its occurrence at that time. */
    @Test fun aSeriesOverlapsOnItsDay() {
        val weekly = appointment(2, "2026-11-02T10:00", repeat = Repeat(RepeatUnit.WEEK, 1))
        // 14 December 2026 is a Monday, like 2 November.
        assertEquals(listOf(2L to at("2026-12-14T10:00")), overlapping(appointment(1, "2026-12-14T10:30"), weekly))
        assertTrue(overlapping(appointment(1, "2026-12-15T10:30"), weekly).isEmpty())
    }

    @Test fun soonestFirst() {
        val e = appointment(1, "2026-12-14T09:00", end = "2026-12-14T12:00")
        assertEquals(listOf(3L, 2L), overlapping(e, appointment(2, "2026-12-14T11:00"), appointment(3, "2026-12-14T09:30")).map { it.first })
    }

    /** A series with a last day: nothing after it, and afterwards it belongs to the past. */
    @Test fun aSeriesWithAnEndStopsThere() {
        val e = entry(Kind.APPOINTMENT, "2026-12-01T18:00", "2026-11-30T12:00", repeat = Repeat(RepeatUnit.WEEK, 1, java.time.LocalDate.parse("2026-12-15")))
        assertEquals(listOf(at("2026-12-01T18:00"), at("2026-12-08T18:00"), at("2026-12-15T18:00")), Plan.starts(e, zone).toList())
        assertEquals(at("2026-12-15T18:00"), Plan.upcoming(e, at("2026-12-10T12:00"), zone)!!.start)
        assertFalse(Plan.isPast(e, at("2026-12-15T18:30"), zone))
        assertNull(Plan.upcoming(e, at("2026-12-16T12:00"), zone))
        assertNull(next(e, "2026-12-15T18:00"))
        assertTrue(Plan.isPast(e, at("2026-12-16T12:00"), zone))
        // Without an end a series never is.
        assertFalse(Plan.isPast(e.copy(repeat = Repeat(RepeatUnit.WEEK, 1)), at("2027-12-16T12:00"), zone))
    }

    // Birthdays and the like: in their own tab, in the list of appointments only in their last week.

    private fun yearly(title: String, day: String, raw: String = title, allDay: Boolean = true, kind: Kind = Kind.APPOINTMENT, every: Int = 1) =
        Entry(7, kind, title, raw, at(day), null, allDay, null, at("2026-01-01T08:00"), repeat = Repeat(RepeatUnit.YEAR, every))

    @Test fun aBirthdayIsKnownByItsWordsOrItsCalendar() {
        assertTrue(Plan.isBirthday(yearly("Geburtstag Oma", "1950-03-03T00:00")))
        assertTrue(Plan.isBirthday(yearly("Hochzeitstag", "2001-06-09T00:00")))
        assertTrue(Plan.isBirthday(yearly("Grandma's birthday", "1950-03-03T00:00")))
        // Taken over from the phone's birthday calendar: there the title is only the name.
        assertTrue(Plan.isBirthday(yearly("Erika Muster", "1950-03-03T00:00", raw = Store.CALENDAR_MARK + "Geburtstage von Kontakten")))
        assertTrue(Plan.isBirthday(yearly("Max Muster", "1950-03-03T00:00", raw = Store.CALENDAR_MARK + "Contacts")))
        // Yearly, but not a day of someone: stays with the appointments all year.
        assertFalse(Plan.isBirthday(yearly("Steuererklärung abgeben", "2026-07-31T00:00")))
        assertFalse(Plan.isBirthday(yearly("Erika Muster", "1950-03-03T00:00", raw = Store.CALENDAR_MARK + "Familie")))
        // Not once a year, at a time, or a note: not a birthday as the tab has them.
        assertFalse(Plan.isBirthday(yearly("Geburtstag Oma", "1950-03-03T00:00", every = 2)))
        assertFalse(Plan.isBirthday(yearly("Geburtstag Oma", "2026-03-03T15:00", allDay = false)))
        assertFalse(Plan.isBirthday(Entry(7, Kind.APPOINTMENT, "Geburtstag Oma", "x", at("2026-03-03T00:00"), null, true, null, at("2026-01-01T08:00"))))
    }

    /** Coming back every year already: naming the day anywhere is enough; a reminder on the day counts too. */
    @Test fun aYearlyDayNamedAnywhereIsABirthday() {
        assertTrue(Plan.isBirthday(yearly("Geburtstag Mia Schmidt aus Berlin", "2026-10-08T00:00")))
        assertTrue(Plan.isBirthday(yearly("Geburtstag Max, wird 70", "2027-01-03T00:00")))
        assertTrue(Plan.isBirthday(yearly("Annes Geburtstag", "2027-05-05T09:00", allDay = false, kind = Kind.REMINDER)))
        // An appointment at a time is a visit or a party, also every year.
        assertFalse(Plan.isBirthday(yearly("Annes Geburtstag", "2027-05-05T15:00", allDay = false)))
    }

    @Test fun aBirthdayJoinsTheAppointmentsAWeekBefore() {
        val oma = yearly("Geburtstag Oma", "1950-03-10T00:00")
        assertFalse(Plan.inAgenda(oma, at("2026-03-02T23:59"), zone))
        assertTrue(Plan.inAgenda(oma, at("2026-03-03T00:00"), zone))
        assertTrue(Plan.inAgenda(oma, at("2026-03-10T20:00"), zone))
        // The day after, the next one is a year off.
        assertFalse(Plan.inAgenda(oma, at("2026-03-11T08:00"), zone))
        // Over New Year: the week before counts across it.
        val jan = yearly("Geburtstag Tante", "1960-01-02T00:00")
        assertTrue(Plan.inAgenda(jan, at("2026-12-27T12:00"), zone))
        assertFalse(Plan.inAgenda(jan, at("2026-12-25T12:00"), zone))
        // Everything else with a date is always there; a note never.
        assertTrue(Plan.inAgenda(yearly("Steuererklärung abgeben", "2026-07-31T00:00"), at("2026-01-05T08:00"), zone))
        assertFalse(Plan.inAgenda(Entry(9, Kind.NOTE, "Brot kaufen", "x", null, null, false, null, at("2026-11-01T08:00")), at("2026-11-02T08:00"), zone))
    }

    // ---------- Times of its own, missed reminders, dates left out ----------

    /** "Two hours before" said for one appointment counts instead of the settings; "no reminder" is none. */
    @Test fun anEntryCanHaveReminderTimesOfItsOwn() {
        val e = entry(Kind.APPOINTMENT, "2026-11-17T14:30", "2026-11-11T20:00")
        assertEquals(at("2026-11-17T12:30"), next(e.copy(remind = listOf(120)), "2026-11-12T08:00"))
        assertEquals(at("2026-11-16T18:00"), next(e.copy(remind = listOf(Ahead.EVE, 60)), "2026-11-12T08:00"))
        assertEquals(at("2026-11-17T13:30"), next(e.copy(remind = listOf(Ahead.EVE, 60)), "2026-11-16T18:00"))
        assertNull(next(e.copy(remind = emptyList()), "2026-11-12T08:00"))
        // Two days before, by the clock on the wall; a whole day in the morning.
        assertEquals(at("2026-11-15T14:30"), next(e.copy(remind = listOf(2 * Ahead.DAY)), "2026-11-12T08:00"))
        assertEquals(at("2026-11-15T08:00"), next(entry(Kind.APPOINTMENT, "2026-11-17T00:00", "2026-11-11T20:00").copy(allDay = true, remind = listOf(2 * Ahead.DAY)), "2026-11-12T08:00"))
    }

    /** An appointment in ten minutes: a quarter of an hour ahead is over, so it reminds when it starts. */
    @Test fun enteredMinutesAheadItStillReminds() {
        val e = entry(Kind.APPOINTMENT, "2026-11-11T20:10", "2026-11-11T20:00")
        assertEquals(at("2026-11-11T20:10"), next(e, "2026-11-11T20:00"))
    }

    /** What comes every day does not ring the evening before each time. */
    @Test fun aDailyAppointmentRemindsOnItsDay() {
        val e = entry(Kind.APPOINTMENT, "2026-11-12T10:00", "2026-11-11T12:00", repeat = Repeat(RepeatUnit.DAY, 1))
        assertEquals(at("2026-11-12T09:00"), next(e, "2026-11-11T12:00"))
        assertEquals(at("2026-11-13T09:00"), next(e, "2026-11-12T09:00"))
        // With only the evening before chosen: shortly ahead, rather than never.
        assertEquals(at("2026-11-12T09:45"), next(e, "2026-11-11T12:00", setOf(Lead.EVE)))
        // Asked for in so many words, it does.
        assertEquals(at("2026-11-11T18:00"), next(e.copy(remind = listOf(Ahead.EVE)), "2026-11-11T12:00"))
    }

    /** The phone was off when it should have rung. */
    @Test fun missedRemindersAreFound() {
        val since = at("2026-11-01T00:00")
        fun missed(e: Entry, now: String, from: Long = since) = Plan.missed(e, at(now), Lead.DEFAULT, zone, from)
        val call = entry(Kind.REMINDER, "2026-11-13T09:00", "2026-11-11T20:00")
        assertNull(missed(call, "2026-11-13T08:59"))
        assertEquals(at("2026-11-13T09:00"), missed(call, "2026-11-14T10:00"))
        // Shown already, ticked off, or from before this was looked after.
        assertNull(missed(call.copy(reminded = at("2026-11-13T09:00")), "2026-11-14T10:00"))
        assertNull(missed(call.copy(done = true), "2026-11-14T10:00"))
        assertNull(missed(call, "2026-11-14T10:00", from = at("2026-11-13T12:00")))
        assertNull(missed(call, "2026-11-25T10:00"))
        // An appointment: the last reminder, as long as it is not over.
        val visit = entry(Kind.APPOINTMENT, "2026-11-13T15:00", "2026-11-11T20:00")
        assertEquals(at("2026-11-12T18:00"), missed(visit, "2026-11-13T10:00"))
        assertEquals(at("2026-11-13T14:00"), missed(visit, "2026-11-13T14:30"))
        assertNull(missed(visit.copy(reminded = at("2026-11-13T14:01")), "2026-11-13T14:30"))
        assertNull(missed(visit, "2026-11-13T16:30"))
        // Of a series the last one, unless that is long ago.
        val pills = entry(Kind.REMINDER, "2026-11-12T08:00", "2026-11-11T20:00", repeat = Repeat(RepeatUnit.DAY, 1))
        assertEquals(at("2026-11-15T08:00"), missed(pills, "2026-11-15T10:00"))
        assertNull(missed(pills, "2026-11-15T22:00"))
        // Put off, and the phone was off at the new time.
        val later = call.copy(reminded = at("2026-11-13T09:00"), snooze = at("2026-11-13T10:00"))
        assertEquals(at("2026-11-13T10:00"), missed(later, "2026-11-13T11:00"))
        // The clock was ahead by a day once: that must not swallow what comes due now.
        assertEquals(at("2026-11-13T09:00"), missed(call.copy(reminded = at("2026-11-20T09:00")), "2026-11-13T09:30"))
    }

    /** "Every first Monday", "every last Friday of the month". */
    @Test fun aWeekdayOfTheMonth() {
        fun days(e: Entry) = Plan.starts(e, zone).take(4).map { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }.toList()
        val first = entry(Kind.APPOINTMENT, "2027-01-04T19:00", "2026-12-22T14:00", repeat = Repeat(RepeatUnit.NTH_WEEKDAY, 1))
        assertEquals(listOf("2027-01-04", "2027-02-01", "2027-03-01", "2027-04-05"), days(first))
        val last = entry(Kind.APPOINTMENT, "2027-01-29T18:00", "2026-12-22T14:00", repeat = Repeat(RepeatUnit.LAST_WEEKDAY, 1))
        assertEquals(listOf("2027-01-29", "2027-02-26", "2027-03-26", "2027-04-30"), days(last))
        // A fifth Friday is not there every month: then the last one.
        val fifth = last.copy(repeat = Repeat(RepeatUnit.NTH_WEEKDAY, 2))
        assertEquals(listOf("2027-01-29", "2027-03-26", "2027-05-28", "2027-07-30"), days(fifth))
    }

    /** One date of a series is left out; the others stay. */
    @Test fun aDateLeftOutIsPassedOver() {
        val choir = entry(Kind.APPOINTMENT, "2026-11-12T18:00", "2026-11-11T20:00", repeat = Repeat(RepeatUnit.WEEK, 1))
        val out = choir.copy(without = listOf(java.time.LocalDate.parse("2026-11-19").toEpochDay()))
        assertEquals(at("2026-11-26T17:00"), next(out, "2026-11-12T19:00", setOf(Lead.HOUR)))
        assertEquals(at("2026-11-26T18:00"), Plan.upcoming(out, at("2026-11-13T00:00"), zone)?.start)
    }

    /** At the time a calendar file gives, not at eight. */
    @Test fun aWholeDayAtATimeOfItsOwn() {
        val gift = entry(Kind.APPOINTMENT, "2026-12-24T00:00", allDay = true, created = "2026-11-10T12:00")
        fun rings(now: String, vararg remind: Int) = next(gift.copy(remind = remind.toList()), now)
        assertEquals(at("2026-12-01T09:00"), rings("2026-11-20T12:00", Ahead.on(23, 9 * 60)))
        assertEquals(at("2026-12-23T19:00"), rings("2026-12-02T12:00", Ahead.on(23, 9 * 60), Ahead.on(1, 19 * 60)))
        assertEquals(at("2026-12-24T09:00"), rings("2026-12-23T20:00", Ahead.on(0, 9 * 60), Ahead.on(1, 19 * 60)))
        // Given a time later on, it is not announced after it has begun.
        val timed = entry(Kind.APPOINTMENT, "2026-12-24T08:30", created = "2026-11-10T12:00").copy(remind = listOf(Ahead.on(0, 9 * 60)))
        assertEquals(at("2026-12-24T08:30"), next(timed, "2026-12-01T12:00"))
        assertEquals(at("2026-12-01T09:00"), next(timed.copy(remind = listOf(Ahead.on(23, 9 * 60))), "2026-11-20T12:00"))
        // What is changed from a time to a whole day keeps it, and an hour before becomes the morning.
        assertEquals(listOf(Ahead.on(1, 19 * 60), Ahead.EVE, 0), Reminding.wholeDay(listOf(Ahead.on(1, 19 * 60), Ahead.EVE, 60)))
        assertEquals(listOf(Ahead.DAY, 0), Reminding.wholeDay(listOf(Ahead.on(1, 8 * 60, wholeDay = false), 60)))
    }

    /**
     * A series may be announced further ahead than it is apart, "two weeks before" when it comes every week: the
     * reminder of a later date then comes before that of an earlier one. Each rings, and is made up for when missed.
     */
    @Test fun aSeriesThatRemindsFurtherAheadThanItIsApart() {
        val created = "2026-11-10T12:00"
        val morning = 8 * 60
        val series = listOf(
            Repeat(RepeatUnit.DAY, 1), Repeat(RepeatUnit.DAY, 2), Repeat(RepeatUnit.WORKDAY, 1),
            Repeat(RepeatUnit.WEEK, 1), Repeat(RepeatUnit.WEEK, 2), Repeat(RepeatUnit.MONTH, 1),
        )
        // Days before and the minute of that day.
        val times = listOf(
            listOf(14 to morning, 0 to morning), listOf(16 to morning, 0 to morning), listOf(10 to 540, 1 to 1080),
            listOf(2 to morning), listOf(45 to 1140, 3 to morning, 0 to 540), listOf(1 to 1080, 0 to morning),
        )
        for (repeat in series) for (remind in times) for (first in listOf("2026-11-12", "2026-11-30")) {
            val e = entry(Kind.APPOINTMENT, first + "T00:00", created, allDay = true, repeat = repeat)
                .copy(remind = remind.map { (days, minute) -> Ahead.on(days, minute) })
            fun ring(day: java.time.LocalDate, minute: Int) = day.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
            val all = Plan.starts(e, zone).take(150).map { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.flatMap { day ->
                remind.map { (days, minute) -> ring(day.minusDays(days.toLong()), minute) }.filter { it > at(created) }.ifEmpty { listOf(ring(day, morning)) }
            }.distinct().sorted().toList()
            var now = at(created)
            for (expected in all.take(30)) {
                assertEquals("$repeat $remind $first", expected, Plan.nextTrigger(e, now, Lead.DEFAULT, zone))
                assertEquals("$repeat $remind $first", expected, Plan.missed(e, expected + 60_000, Lead.DEFAULT, zone, now))
                now = expected
            }
        }
    }
}
