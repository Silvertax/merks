package de.silvertax.merks

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.provider.CalendarContract.Events
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** What is changed in the phone's calendar app comes into Merks; and nobody else's appointment is ever touched. */
@RunWith(RobolectricTestRunner::class)
class CalendarSyncTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    // Early in a month: its fifth Wednesday or its 31st is kept as the last one, which some tests are not about.
    private val day = generateSequence(LocalDate.now().plusDays(5)) { it.plusDays(1) }.first { it.dayOfMonth <= 22 }
    private lateinit var phone: PhoneCalendar
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun entry(title: String) = Db(app).all().single { it.title == title }
    private val hour = PhoneCalendar.HOUR

    @Before fun setUp() {
        phone = PhoneCalendar.onPhone()
        Prefs.setLang(app, "de")
    }

    private fun save(title: String, at: LocalDateTime = day.atTime(10, 0), end: LocalDateTime? = null, allDay: Boolean = false, repeat: Repeat? = null) =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, at, end, allDay, repeat), title)

    @Test fun nothingChangedChangesNothing() {
        save("Zahnarzt")
        save("Urlaub", day.atStartOfDay(), day.plusDays(3).atStartOfDay(), allDay = true)
        save("Chor", repeat = Repeat(RepeatUnit.WEEK, 1))
        save("Stammtisch", repeat = Repeat(RepeatUnit.NTH_WEEKDAY, 1))
        val before = Db(app).all()
        assertFalse(CalendarSync.run(app))
        assertEquals(before, Db(app).all())
        // Also when Merks never noted how they looked (entries from before the update).
        for (e in before) Db(app).setCalendar(e.id, e.calendarEventId, null)
        assertFalse(CalendarSync.run(app))
        assertEquals(before, Db(app).all())
    }

    @Test fun anAppointmentMovedInTheCalendarMovesHere() {
        val e = save("Zahnarzt")
        phone.change(e.calendarEventId!!) {
            put(Events.TITLE, "Zahnarzt Dr. Muster")
            put(Events.DTSTART, e.start!! + 3 * hour)
            put(Events.DTEND, e.start!! + 4 * hour)
        }
        assertTrue(CalendarSync.run(app))
        val moved = Db(app).get(e.id)!!
        assertEquals("Zahnarzt Dr. Muster", moved.title)
        assertEquals(e.start!! + 3 * hour, moved.start)
        // The hour Merks gave it in the calendar is no end.
        assertNull(moved.end)
        // Longer there: then that is its end.
        phone.change(e.calendarEventId!!) { put(Events.DTEND, e.start!! + 5 * hour) }
        assertTrue(CalendarSync.run(app))
        assertEquals(e.start!! + 5 * hour, Db(app).get(e.id)!!.end)
        assertFalse(CalendarSync.run(app))
    }

    /** Moved to next week while Merks was not open: the old reminder does not ring, the new one will. */
    @Test fun aMovedAppointmentDoesNotRemindAtItsOldTime() {
        val soon = LocalDateTime.now().plusMinutes(30)
        val e = save("Fußpflege", soon)
        phone.change(e.calendarEventId!!) {
            put(Events.DTSTART, e.start!! + 7 * 24 * hour)
            put(Events.DTEND, e.start!! + 7 * 24 * hour + hour)
        }
        AlarmReceiver().onReceive(app, Intent().putExtra("id", e.id).putExtra(Scheduler.EXTRA_AT, System.currentTimeMillis()))
        assertTrue(shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
        assertEquals(e.start!! + 7 * 24 * hour, Db(app).get(e.id)!!.start)
    }

    @Test fun deletedInTheCalendarIsAskedAboutNotDeleted() {
        val e = save("Zahnarzt")
        save("Friseur")
        phone.drop(e.calendarEventId!!)
        assertTrue(CalendarSync.run(app))
        val left = Db(app).get(e.id)!!
        assertEquals(CalendarSync.GONE, left.calendarState)
        assertNull(left.calendarEventId)
        // Until then it still reminds.
        assertEquals(e.start, left.start)
        assertFalse(CalendarSync.run(app))
    }

    /** The account was removed from the phone: that says nothing about its appointments. */
    @Test fun aWholeCalendarGoneIsNoDeletion() {
        val e = save("Zahnarzt")
        phone.dropCalendar(7)
        assertFalse(CalendarSync.run(app))
        assertNull(Db(app).get(e.id)!!.calendarEventId)
        assertNull(Db(app).get(e.id)!!.calendarState)
    }

    @Test fun aWholeDayAndItsRhythmFollow() {
        val e = save("Müll", day.atStartOfDay(), allDay = true, repeat = Repeat(RepeatUnit.WEEK, 1))
        phone.change(e.calendarEventId!!) {
            put(Events.DTSTART, utc(day.plusDays(1)))
            put(Events.RRULE, "FREQ=WEEKLY;INTERVAL=2;BYDAY=" + day.plusDays(1).dayOfWeek.name.take(2))
        }
        assertTrue(CalendarSync.run(app))
        val after = Db(app).get(e.id)!!
        assertEquals(ms(day.plusDays(1).atStartOfDay()), after.start)
        assertTrue(after.allDay)
        assertEquals(Repeat(RepeatUnit.WEEK, 2), after.repeat)
    }

    /** One date of a series cancelled in the calendar, another one moved. */
    @Test fun singleDatesOfASeriesFollow() {
        val choir = save("Chor", day.atTime(18, 0), repeat = Repeat(RepeatUnit.WEEK, 1))
        phone.add("Chor", choir.start!!) {
            put(Events.ORIGINAL_ID, choir.calendarEventId); put(Events.ORIGINAL_INSTANCE_TIME, choir.start); put(Events.STATUS, Events.STATUS_CANCELED)
        }
        val second = ms(day.plusWeeks(1).atTime(18, 0))
        phone.add("Chor im Dom", second + 2 * hour) { put(Events.ORIGINAL_ID, choir.calendarEventId); put(Events.ORIGINAL_INSTANCE_TIME, second) }
        assertTrue(CalendarSync.run(app))
        val after = Db(app).get(choir.id)!!
        assertEquals(listOf(day.toEpochDay(), day.plusWeeks(1).toEpochDay()), after.without)
        val moved = entry("Chor im Dom")
        assertEquals(second + 2 * hour, moved.start)
        assertNull(moved.calendarEventId)
        assertFalse(CalendarSync.run(app))
    }

    /** "This and all following" at another time: the calendar begins a new series, and so does Merks. */
    @Test fun aSeriesChangedFromADateOnGoesOn() {
        val yoga = save("Yoga", day.atTime(18, 0), repeat = Repeat(RepeatUnit.WEEK, 1))
        val change = day.plusWeeks(3)
        phone.change(yoga.calendarEventId!!) { put(Events.RRULE, "FREQ=WEEKLY;UNTIL=" + change.minusDays(1).toString().replace("-", "") + "T225959Z") }
        phone.add("Yoga", ms(change.atTime(19, 30)), end = null) { put(Events.RRULE, "FREQ=WEEKLY"); put(Events.DURATION, "PT3600S") }
        assertTrue(CalendarSync.run(app))
        val (old, new) = Db(app).all().sortedBy { it.start }
        assertEquals(change.minusDays(1), old.repeat!!.until)
        assertEquals(ms(change.atTime(19, 30)), new.start)
        assertEquals(Repeat(RepeatUnit.WEEK, 1), new.repeat)
        assertFalse(CalendarSync.run(app))
    }

    /** A copy ("Termine übernehmen") follows its original; what was changed in Merks alone stays. */
    @Test fun aCopyFollowsItsOriginal() {
        val id = phone.add("Physiotherapie", ms(day.atTime(9, 0)))
        phone.add("Anderes", ms(day.atTime(15, 0)))
        assertEquals(2, CalendarImport.take(app, CalendarImport.find(app), setOf(7L)))
        val copy = entry("Physiotherapie")
        assertFalse(CalendarSync.run(app))
        // Renamed in Merks: a look at the calendar does not turn that back.
        Store.edit(app, copy, "Physio", null, null)
        assertFalse(CalendarSync.run(app))
        assertEquals("Physio", Db(app).get(copy.id)!!.title)
        phone.change(id) { put(Events.DTSTART, ms(day.atTime(11, 0))); put(Events.DTEND, ms(day.atTime(12, 0))) }
        assertTrue(CalendarSync.run(app))
        assertEquals(ms(day.atTime(11, 0)), Db(app).get(copy.id)!!.start)
        // Nothing was ever written into the calendar.
        assertTrue(phone.inserted.isEmpty() && phone.updated.isEmpty() && phone.deleted.isEmpty())
        phone.drop(id)
        assertTrue(CalendarSync.run(app))
        assertEquals(CalendarSync.GONE, Db(app).get(copy.id)!!.calendarState)
    }

    @Test fun aCopiedSeriesFollowsToo() {
        val monday = day.with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY))
        val id = phone.add("Kurs", ms(monday.atTime(17, 0)), end = null) { put(Events.RRULE, "FREQ=WEEKLY"); put(Events.DURATION, "PT5400S") }
        CalendarImport.take(app, CalendarImport.find(app), setOf(7L))
        val e = entry("Kurs")
        assertEquals(Repeat(RepeatUnit.WEEK, 1), e.repeat)
        phone.change(id) { put(Events.DTSTART, ms(monday.atTime(18, 30))) }
        assertTrue(CalendarSync.run(app))
        assertEquals(ms(monday.atTime(18, 30)), Db(app).get(e.id)!!.start)
        // One date out: left out here too.
        phone.add("Kurs", ms(monday.atTime(18, 30))) {
            put(Events.ORIGINAL_ID, id); put(Events.ORIGINAL_INSTANCE_TIME, ms(monday.atTime(18, 30))); put(Events.STATUS, Events.STATUS_CANCELED)
        }
        assertTrue(CalendarSync.run(app))
        assertEquals(ms(monday.plusWeeks(1).atTime(18, 30)), Plan.upcoming(Db(app).get(e.id)!!, System.currentTimeMillis(), zone)!!.start)
    }

    // ---------- A new phone ----------

    /** The entries came along to a new phone, where the calendar's numbers stand for other appointments. */
    @Test fun onANewPhoneNoStrangersAppointmentIsTouched() {
        val dentist = save("Zahnarzt")
        val hair = save("Friseur", day.atTime(15, 0))
        // The new phone's calendar: number for number something else, the haircut under another number.
        File(app.noBackupFilesDir, "calendar_links").delete()
        val installed = app.packageManager.getPackageInfo(app.packageName, 0)
        installed.firstInstallTime = System.currentTimeMillis() + 1000
        shadowOf(app.packageManager).installPackage(installed)
        phone.change(dentist.calendarEventId!!) { put(Events.TITLE, "Elternsprechtag"); put(Events.DESCRIPTION, "") }
        phone.change(hair.calendarEventId!!) { put(Events.TITLE, "Elternabend"); put(Events.DESCRIPTION, "") }
        val again = phone.add("Friseur", hair.start!!) { put(Events.DESCRIPTION, hair.raw) }

        // Deleting the dentist in Merks deletes nothing in the calendar.
        Store.remove(app, dentist)
        assertEquals(setOf("Elternsprechtag", "Elternabend", "Friseur"), phone.titles().toSet())
        assertEquals(again, Db(app).get(hair.id)!!.calendarEventId)
        // The haircut is found by its title and time, and changes there.
        Store.edit(app, Db(app).get(hair.id)!!, "Friseur Schmidt", day, java.time.LocalTime.of(16, 0))
        assertEquals("Friseur Schmidt", phone.event(again)!!.getAsString(Events.TITLE))
        assertEquals("Elternabend", phone.event(hair.calendarEventId!!)!!.getAsString(Events.TITLE))
    }

    /** The calendar of the account arrives on the new phone only later: the appointment is found then. */
    @Test fun whatArrivesLaterIsFoundLater() {
        val e = save("Zahnarzt")
        File(app.noBackupFilesDir, "calendar_links").delete()
        val installed = app.packageManager.getPackageInfo(app.packageName, 0)
        installed.firstInstallTime = System.currentTimeMillis() + 1000
        shadowOf(app.packageManager).installPackage(installed)
        phone.drop(e.calendarEventId!!)
        assertFalse(CalendarSync.run(app))
        assertNull(Db(app).get(e.id)!!.calendarEventId)
        // Someone else's of the same name and time is not Merks's.
        phone.add("Zahnarzt", e.start!!) { put(Events.DESCRIPTION, "von Hand eingetragen") }
        CalendarSync.run(app)
        assertNull(Db(app).get(e.id)!!.calendarEventId)
        val id = phone.add("Zahnarzt", e.start!!) { put(Events.DESCRIPTION, e.raw) }
        CalendarSync.run(app)
        assertEquals(id, Db(app).get(e.id)!!.calendarEventId)
        assertNotEquals(e.calendarEventId, id)
    }

    // ---------- Changes made in Merks ----------

    /** What was added in the calendar app stays when the appointment is changed in Merks. */
    @Test fun aChangeHereKeepsWhatWasAddedThere() {
        val e = save("Zahnarzt")
        val id = e.calendarEventId!!
        phone.change(id) { put(Events.EVENT_LOCATION, "Hauptstraße 5"); put(Events.DESCRIPTION, "Zahnarzt\n\nParkplatz im Hof") }
        val moved = Store.edit(app, e, "Zahnarzt", day.plusDays(1), java.time.LocalTime.of(9, 0), "Bonusheft")
        assertEquals(id, moved.calendarEventId)
        val event = phone.event(id)!!
        assertEquals("Hauptstraße 5", event.getAsString(Events.EVENT_LOCATION))
        assertEquals("Bonusheft\n\nZahnarzt\n\nParkplatz im Hof", event.getAsString(Events.DESCRIPTION))
        assertEquals(moved.start, event.getAsLong(Events.DTSTART))
        // Into a series and back.
        val series = Store.edit(app, moved, "Zahnarzt", day.plusDays(1), null, moved.note, Repeat(RepeatUnit.MONTH, 6))
        assertEquals("FREQ=MONTHLY;INTERVAL=6", phone.event(id)!!.getAsString(Events.RRULE))
        assertEquals(1, phone.event(id)!!.getAsInteger(Events.ALL_DAY))
        Store.edit(app, series, "Zahnarzt", day, java.time.LocalTime.of(9, 0), series.note, null)
        assertNull(phone.event(id)!!.getAsString(Events.RRULE))
        assertEquals(0, phone.event(id)!!.getAsInteger(Events.ALL_DAY))
        assertFalse(CalendarSync.run(app))
    }

    /** The rules the calendar gets for what it would otherwise repeat on other days than Merks. */
    @Test fun rulesForTheEndOfTheMonth() {
        fun rule(unit: RepeatUnit, first: String, every: Int = 1) = Store.rrule(Repeat(unit, every), first = LocalDate.parse(first))
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=-1", rule(RepeatUnit.MONTH, "2027-01-31"))
        assertEquals("FREQ=MONTHLY", rule(RepeatUnit.MONTH, "2027-01-15"))
        assertEquals("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=-1", rule(RepeatUnit.YEAR, "2028-02-29"))
        assertEquals("FREQ=MONTHLY;BYDAY=1MO", rule(RepeatUnit.NTH_WEEKDAY, "2027-01-04"))
        assertEquals("FREQ=MONTHLY;INTERVAL=2;BYDAY=-1FR", rule(RepeatUnit.LAST_WEEKDAY, "2027-01-29", 2))
    }
}
