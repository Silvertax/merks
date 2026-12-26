package de.silvertax.merks

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.DialogInterface
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.CalendarContract
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** "Termine übernehmen": the phone's calendars, simulated with made-up appointments. */
@RunWith(RobolectricTestRunner::class)
class CalendarImportTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** A calendar provider with calendars, events and their dates, which records what is written into it. */
    class Calendars : ContentProvider() {
        val calendars = mutableListOf<Map<String, Any?>>()
        val events = mutableListOf<Map<String, Any?>>()
        val dates = mutableListOf<Map<String, Any?>>()
        val inserted = mutableListOf<ContentValues>()

        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
            val path = uri.path.orEmpty()
            val rows = when {
                path.startsWith("/instances/when") -> dates
                path.startsWith("/calendars") -> calendars
                path.startsWith("/events") -> events
                else -> emptyList()
            }
            val cols = p ?: emptyArray()
            return MatrixCursor(cols).apply { for (r in rows) addRow(cols.map { r[it] }.toTypedArray()) }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            inserted += ContentValues(values ?: ContentValues())
            return ContentUris.withAppendedId(uri, 100L + inserted.size)
        }
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 1
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 1
        override fun getType(uri: Uri): String? = null
    }

    private val tomorrow = LocalDate.now().plusDays(1)
    private val birthday = LocalDate.now().plusDays(40)

    /** Julian's own calendar, Google's holidays and the birthdays of his contacts. */
    private fun calendars(): Calendars {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val c = Robolectric.setupContentProvider(Calendars::class.java, CalendarContract.AUTHORITY)
        fun cal(id: Long, name: String, owner: String) = mapOf(
            CalendarContract.Calendars._ID to id, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME to name,
            CalendarContract.Calendars.ACCOUNT_NAME to "nutzer@example.org", CalendarContract.Calendars.OWNER_ACCOUNT to owner,
            CalendarContract.Calendars.VISIBLE to 1,
        )
        c.calendars += cal(7, "nutzer@example.org", "nutzer@example.org")
        c.calendars += cal(8, "Feiertage in Deutschland", "de.german#holiday@group.v.calendar.google.com")
        c.calendars += cal(9, "Geburtstage", "addressbook#contacts@group.v.calendar.google.com")
        fun event(id: Long, calendar: Long, title: String, start: Long, vararg more: Pair<String, Any?>) = mapOf(
            CalendarContract.Events._ID to id, CalendarContract.Events.CALENDAR_ID to calendar,
            CalendarContract.Events.TITLE to title, CalendarContract.Events.DTSTART to start,
            CalendarContract.Events.ALL_DAY to 0,
        ) + more
        c.events += event(
            1, 7, "Zahnarzt", millis(tomorrow.atTime(10, 0)),
            CalendarContract.Events.DTEND to millis(tomorrow.atTime(11, 0)),
            CalendarContract.Events.EVENT_LOCATION to "Praxis Dr. Muster",
        )
        c.events += event(2, 7, "Längst vorbei", millis(tomorrow.minusDays(30).atTime(9, 0)), CalendarContract.Events.DTEND to millis(tomorrow.minusDays(30).atTime(10, 0)))
        c.events += event(
            3, 9, "Omas Geburtstag", utc(birthday.withYear(1960)),
            CalendarContract.Events.ALL_DAY to 1, CalendarContract.Events.DURATION to "P1D", CalendarContract.Events.RRULE to "FREQ=YEARLY",
        )
        c.dates += mapOf(CalendarContract.Instances.EVENT_ID to 3L, CalendarContract.Instances.BEGIN to utc(birthday), CalendarContract.Instances.END to utc(birthday.plusDays(1)))
        val christmas = LocalDate.now().plusDays(20)
        c.events += event(4, 8, "1. Weihnachtstag", utc(christmas), CalendarContract.Events.ALL_DAY to 1, CalendarContract.Events.DTEND to utc(christmas.plusDays(1)))
        return c
    }

    private fun texts(d: AlertDialog) = (0 until d.listView.adapter.count).map { d.listView.adapter.getItem(it).toString() }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(25)
        }
        throw AssertionError("timed out")
    }

    @Test fun whatComesIsTakenOverOnceAndNeverWrittenBack() {
        val calendar = calendars()
        // Spoken into Merks before, and put into the calendar by Merks: that one is there already.
        val haircut = Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", tomorrow.atTime(15, 0), null, false), "Morgen um 15 Uhr Friseur")
        calendar.events += mapOf(
            CalendarContract.Events._ID to haircut.calendarEventId, CalendarContract.Events.CALENDAR_ID to 7L,
            CalendarContract.Events.TITLE to "Friseur", CalendarContract.Events.DTSTART to haircut.start,
            CalendarContract.Events.DTEND to haircut.start!! + 3_600_000L, CalendarContract.Events.ALL_DAY to 0,
        )
        assertEquals(1, calendar.inserted.size)

        val found = CalendarImport.find(app)
        assertEquals(listOf(7L, 8L, 9L), found.calendars.map { it.id })
        assertEquals(listOf(1, 1, 1), found.calendars.map { found.count(it.id) })
        assertEquals(listOf(false, true, false), found.calendars.map { it.readyMade })

        assertEquals(2, CalendarImport.take(app, found, setOf(7L, 9L)))
        val dentist = Db(app).all().single { it.title == "Zahnarzt" }
        assertEquals("cal:1", dentist.source)
        assertEquals("📅 nutzer@example.org", dentist.raw)
        assertEquals("Praxis Dr. Muster", dentist.note)
        assertNull(dentist.calendarEventId)
        assertEquals(millis(tomorrow.atTime(10, 0)), dentist.start)
        assertEquals(millis(tomorrow.atTime(11, 0)), dentist.end)
        val grandma = Db(app).all().single { it.title == "Omas Geburtstag" }
        assertEquals(Repeat(RepeatUnit.YEAR, 1), grandma.repeat)
        assertTrue(grandma.allDay)
        assertEquals(millis(birthday.atStartOfDay()), grandma.start)
        // Nothing went into the calendar.
        assertEquals(1, calendar.inserted.size)

        // Again: nothing new, but the holidays that were left out.
        val again = CalendarImport.find(app)
        assertEquals(listOf(0, 1, 0), again.calendars.map { again.count(it.id) })

        // A copy stays a copy: changed, or with all appointments put into the calendar, it does not go there.
        Store.edit(app, dentist, "Zahnarzt Dr. Muster", tomorrow, java.time.LocalTime.of(10, 30))
        Prefs.setOwnCalendar(app, true)
        Store.leaveCalendar(app)
        Prefs.setOwnCalendar(app, false)
        assertEquals(1, Store.onlyInApp(app))
        Store.joinCalendar(app)
        assertEquals(listOf("Friseur", "Friseur"), calendar.inserted.map { it.getAsString(CalendarContract.Events.TITLE) })
        assertEquals("cal:1", Db(app).get(dentist.id)!!.source)
    }

    @Test fun theSettingsAskWhichCalendars() {
        calendars()
        val screen = settings(SettingsActivity.Page.CALENDAR)
        screen.findViewById<View>(R.id.row_import).performClick()
        waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView?.adapter?.count == 3 }
        val choice = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals(
            listOf("nutzer@example.org · 1 neuer Termin", "Feiertage in Deutschland · 1 neuer Termin", "Geburtstage · 1 neuer Termin"),
            texts(choice),
        )
        // The holidays are Google's, not one's own: not ticked at first.
        assertEquals(listOf(true, false, true), (0 until 3).map { choice.listView.isItemChecked(it) })
        choice.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        waitFor { ShadowDialog.getLatestDialog() !== choice }
        val done = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals("2 Termine übernommen", done.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)!!.text.toString())
        assertTrue(done.findViewById<TextView>(android.R.id.message)!!.text.startsWith("Im Kalender des Handys bleibt alles"))
        assertEquals(setOf("Zahnarzt", "Omas Geburtstag"), Db(app).all().map { it.title }.toSet())

        // The entry says where it came from: the soonest one, the dentist, is on top.
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        val sheet = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        assertEquals("Aus dem Kalender „nutzer@example.org“ übernommen", sheet.findViewById<TextView>(R.id.entry_source)!!.text.toString())
    }

    /** With nothing in Merks yet, the empty list offers it right away. */
    @Test fun theEmptyListOffersIt() {
        calendars()
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val row = main.findViewById<View>(R.id.empty_import)
        assertTrue(row.isShown)
        val said = arrayListOf<View>()
        row.findViewsWithText(said, app.getString(R.string.settings_import), View.FIND_VIEWS_WITH_TEXT)
        assertEquals(1, said.size)
        row.performClick()
        val next = shadowOf(main).nextStartedActivity
        Robolectric.buildActivity(SettingsActivity::class.java, next).setup()
        waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView?.adapter?.count == 3 }
    }

    @Test fun withNothingNewItSaysSo() {
        val calendar = calendars()
        calendar.events.clear()
        val screen = settings(SettingsActivity.Page.CALENDAR)
        screen.findViewById<View>(R.id.row_import).performClick()
        waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.findViewById<TextView>(android.R.id.message)?.text?.startsWith("Nichts Neues") == true }
    }
}
