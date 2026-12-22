package de.silvertax.merks

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** Nothing gets lost: reminders while the phone was off, a stopped app, another time zone, an accidental "delete". */
@RunWith(RobolectricTestRunner::class)
class ReliabilityTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone get() = ZoneId.systemDefault()
    private val home = TimeZone.getDefault()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val alarms get() = shadowOf(app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    @Before fun german() {
        Prefs.setLang(app, "de")
        // The app has been looking after reminders for a month.
        Prefs.remindersSince(app, System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
    }

    @After fun backHome() = TimeZone.setDefault(home)

    /** Entered [days] days ago, whatever its start. */
    private fun entered(p: Parsed, days: Long = 3): Entry {
        val e = Store.save(app, p, p.title)
        return e.copy(created = System.currentTimeMillis() - days * 24 * 60 * 60 * 1000).also {
            Db(app).replace(it)
            Scheduler.cancel(app, it.id)
        }
    }

    @Test fun aReminderMissedWhileThePhoneWasOffIsMadeUpFor() {
        val due = LocalDateTime.now().minusMinutes(90)
        val e = entered(Parsed(Kind.REMINDER, "Herd ausschalten", due, null, false))
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        val n = notifications.allNotifications.single()
        assertEquals("Herd ausschalten", n.title())
        assertTrue(n.text()!!, n.text()!!.startsWith("Verpasst: "))
        // Once, however often the app looks.
        notifications.setNotificationsEnabled(true)
        app.getSystemService(NotificationManager::class.java).cancelAll()
        Scheduler.catchUp(app)
        assertTrue(notifications.allNotifications.isEmpty())
        // And it stays in the list until it is ticked off.
        assertEquals(0, Store.clearPast(app))
        assertNotNull(Db(app).get(e.id))
    }

    /** Off for days: what the list would tidy away as over is shown first. */
    @Test fun aReminderFromDaysAgoIsShownBeforeItIsTidiedAway() {
        val e = entered(Parsed(Kind.REMINDER, "Versicherung anrufen", LocalDateTime.now().minusDays(3), null, false), days = 6)
        assertEquals(0, Store.clearPast(app))
        assertEquals("Versicherung anrufen", notifications.allNotifications.single().title())
        assertNotNull(Db(app).get(e.id))
        // An appointment that is over needs no reminder any more.
        entered(Parsed(Kind.APPOINTMENT, "Friseur", LocalDateTime.now().minusDays(2), null, false), days = 6)
        assertEquals(1, Store.clearPast(app))
        assertEquals(1, notifications.allNotifications.size)
    }

    /** The alarm and the look back after a restart come for the same reminder: it is shown once. */
    @Test fun theSameReminderIsNotShownTwice() {
        val at = System.currentTimeMillis() - 1000
        val e = entered(Parsed(Kind.REMINDER, "Tabletten", LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(at), zone), null, false))
        val nm = app.getSystemService(NotificationManager::class.java)
        AlarmReceiver().onReceive(app, Intent().putExtra("id", e.id).putExtra(Scheduler.EXTRA_AT, at))
        assertEquals(1, notifications.allNotifications.size)
        nm.cancelAll()
        AlarmReceiver().onReceive(app, Intent().putExtra("id", e.id).putExtra(Scheduler.EXTRA_AT, at))
        assertEquals(0, Scheduler.catchUp(app))
        assertTrue(notifications.allNotifications.isEmpty())
    }

    /** A reminder with a time of its own ahead says when it is due; on time it needs no more words. */
    @Test fun aReminderAheadSaysWhenItIsDue() {
        val due = LocalDateTime.now().plusHours(1).withSecond(0).withNano(0)
        val e = entered(Parsed(Kind.REMINDER, "Kuchen aus dem Ofen", due, null, false, remind = listOf(60, 0)))
        Scheduler.notify(app, e, System.currentTimeMillis())
        val ahead = notifications.allNotifications.single()
        assertTrue(ahead.text()!!, ahead.text()!!.contains(" um " + java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(due)))
        val now = LocalDateTime.now()
        val other = entered(Parsed(Kind.REMINDER, "Herd aus", now, null, false))
        Scheduler.notify(app, other, System.currentTimeMillis())
        assertEquals("Daran wolltest du erinnert werden.", notifications.getNotification(other.id.toInt()).text())
    }

    /** Stopped by a battery saver, all alarms are gone: opening the app sets them again. */
    @Test fun openingTheAppSetsTheAlarmsAgain() {
        val e = Store.save(app, Parsed(Kind.REMINDER, "Wäsche", LocalDateTime.now().plusHours(3), null, false), "Wäsche")
        assertEquals(1, alarms.scheduledAlarms.size)
        app.getSystemService(AlarmManager::class.java).cancel(alarms.scheduledAlarms.single().operation!!)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        Upkeep.run(app)
        assertEquals(e.start, alarms.scheduledAlarms.single().triggerAtMs)
    }

    /** A birthday stays on its day on the Canaries; a daily reminder rings at the same time on the clock. */
    @Test fun wholeDaysStayTheirDayInAnotherTimeZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
        Store.followZone(app)
        val day = LocalDate.now().plusDays(20)
        val birthday = Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag Mia", day.atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
        val holiday = Store.save(app, Parsed(Kind.APPOINTMENT, "Urlaub", day.atStartOfDay(), day.plusDays(4).atStartOfDay(), true), "x")
        val pills = Store.save(app, Parsed(Kind.REMINDER, "Tabletten", day.atTime(8, 0), null, false, Repeat(RepeatUnit.DAY, 1)), "x")
        val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", day.atTime(10, 0), null, false), "x")

        TimeZone.setDefault(TimeZone.getTimeZone("Atlantic/Canary"))
        assertTrue(Store.followZone(app))
        fun local(ms: Long?) = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms!!), zone)
        assertEquals(day.atStartOfDay(), local(Db(app).get(birthday.id)!!.start))
        assertEquals(day.plusDays(4).atStartOfDay(), local(Db(app).get(holiday.id)!!.end))
        assertEquals(day.atTime(8, 0), local(Db(app).get(pills.id)!!.start))
        // An appointment is at its moment, an hour earlier on the clock there.
        assertEquals(visit.start, Db(app).get(visit.id)!!.start)
        // Only once, and back home all is as before.
        assertFalse(Store.followZone(app))
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
        assertTrue(Store.followZone(app))
        assertEquals(birthday.start, Db(app).get(birthday.id)!!.start)
    }

    /** "Delete" by mistake: back as it was, in the calendar too and with its alarm. */
    @Test fun aDeletedEntryComesBack() {
        val calendar = PhoneCalendar.onPhone()
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", LocalDate.now().plusDays(3).atTime(10, 0), null, false, remind = listOf(120)), "Zahnarzt", "Bonusheft")
        Store.remove(app, e)
        assertTrue(Db(app).all().isEmpty())
        assertTrue(calendar.titles().isEmpty())
        val back = Store.bringBack(app, e)
        assertEquals(e.copy(id = back.id, calendarEventId = back.calendarEventId, calendarState = back.calendarState), back)
        assertEquals(listOf("Zahnarzt"), calendar.titles())
        assertEquals(e.start!! - 2 * 60 * 60 * 1000L, alarms.scheduledAlarms.single { shadowOf(it.operation).savedIntent.component?.className == AlarmReceiver::class.java.name }.triggerAtMs)
    }

    /** Entered with a time that is over: said, and still there to be put right. */
    @Test fun whatIsEnteredTooLateDoesNotVanish() {
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Arzt", LocalDateTime.now().minusHours(3), null, false), "Arzt")
        assertEquals("Dieser Zeitpunkt ist schon vorbei.", Store.warning(app, e))
        assertEquals(0, Store.clearPast(app))
        assertNotNull(Db(app).get(e.id))
        assertTrue(Plan.isOver(e, System.currentTimeMillis(), zone))
        // The next day it is tidied away.
        assertEquals(1, Store.clearPast(app, ms(LocalDate.now().plusDays(1).atTime(0, 1))))
    }

    /** "Yoga fällt am Montag aus": in the calendar only that date goes; "Undo" brings it back. */
    @Test fun oneDateOfASeriesIsLeftOut() {
        val calendar = PhoneCalendar.onPhone()
        val day = LocalDate.now().plusDays(3)
        val yoga = Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", day.atTime(18, 0), null, false, Repeat(RepeatUnit.WEEK, 1)), "Yoga")
        val out = Store.leaveOut(app, yoga, day)
        assertEquals(ms(day.plusWeeks(1).atTime(18, 0)), Plan.upcoming(out, System.currentTimeMillis(), zone)!!.start)
        val exception = calendar.events().single { it.getAsLong("original_id") != null }
        assertEquals(yoga.start, exception.getAsLong("originalInstanceTime"))
        assertEquals(yoga.calendarEventId, exception.getAsLong("original_id"))
        // What Merks did itself is no change made in the calendar.
        assertFalse(CalendarSync.run(app))
        val back = Store.restore(app, out, yoga)
        assertTrue(back.without.isEmpty())
        assertEquals(1, calendar.events().size)
        assertNull(calendar.events().single().getAsLong("original_id"))
    }
}
