package de.silvertax.merks

import android.Manifest
import android.accounts.AccountManager
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.view.View
import android.widget.CompoundButton
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate

/** "Für andere Apps sichtbar": a calendar "Merks" on the phone, for apps like Shima. Simulated calendars. */
@RunWith(RobolectricTestRunner::class)
class MerksCalendarTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    /** The phone's calendars: Google's main one, and whatever Merks makes; events with their calendar. */
    class Phone : ContentProvider() {
        val calendars = mutableListOf<ContentValues>()
        val events = linkedMapOf<Long, ContentValues>()
        val eventUris = mutableListOf<Uri>()
        private var next = 100L

        override fun onCreate(): Boolean {
            calendars += ContentValues().apply {
                put(Calendars._ID, 7L)
                put(Calendars.ACCOUNT_TYPE, "com.google")
                put(Calendars.ACCOUNT_NAME, "nutzer@example.org")
                put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
                put(Calendars.VISIBLE, 1)
                put(Calendars.CALENDAR_DISPLAY_NAME, "nutzer@example.org")
                put(Calendars.OWNER_ACCOUNT, "nutzer@example.org")
            }
            return true
        }

        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
            val cols = p ?: emptyArray()
            val rows: List<ContentValues> = when {
                uri.path!!.startsWith("/calendars") -> calendars.filter { c ->
                    val type = c.getAsString(Calendars.ACCOUNT_TYPE)
                    when {
                        s == null -> true
                        s.startsWith("${Calendars.ACCOUNT_TYPE}=? AND ${Calendars.ACCOUNT_NAME}=?") ->
                            type == a!![0] && c.getAsString(Calendars.ACCOUNT_NAME) == a[1]
                        s.startsWith("${Calendars.CALENDAR_ACCESS_LEVEL}>=?") ->
                            c.getAsInteger(Calendars.CALENDAR_ACCESS_LEVEL) >= a!![0].toInt() && type != a[1]
                        s.contains("${Calendars.ACCOUNT_TYPE}!=?") -> type != a!![0]
                        else -> true
                    }
                }
                uri.path!!.startsWith("/events") -> {
                    val ids = Regex("IN \\(([0-9,]*)\\)").find(s.orEmpty())?.groupValues?.get(1)?.split(',')?.mapNotNull { it.toLongOrNull() }
                    events.filter { ids == null || it.key in ids }.map { (id, v) -> ContentValues(v).apply { put(Events._ID, id) } }
                }
                else -> emptyList()
            }
            return MatrixCursor(cols).apply { for (r in rows) addRow(cols.map { r.get(it) ?: if (it == Events.DELETED) 0 else null }.toTypedArray()) }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = next++
            val v = ContentValues(values ?: ContentValues())
            if (uri.path!!.startsWith("/calendars")) {
                v.put(Calendars._ID, id)
                calendars += v
            } else {
                events[id] = v
                eventUris += uri
            }
            return ContentUris.withAppendedId(uri, id)
        }

        override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int {
            val id = ContentUris.parseId(uri)
            if (uri.path!!.startsWith("/calendars")) {
                calendars.removeAll { it.getAsLong(Calendars._ID) == id }
                events.entries.removeAll { it.value.getAsLong(Events.CALENDAR_ID) == id }
                return 1
            }
            return if (events.remove(id) != null) 1 else 0
        }

        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int {
            events[ContentUris.parseId(uri)]?.putAll(v ?: return 0) ?: return 0
            return 1
        }

        override fun getType(uri: Uri): String? = null

        fun merks(): ContentValues? = calendars.firstOrNull { it.getAsString(Calendars.ACCOUNT_TYPE) == MerksCalendar.ACCOUNT_TYPE }
        fun inCalendar(id: Long) = events.values.filter { it.getAsLong(Events.CALENDAR_ID) == id }.map { it.getAsString(Events.TITLE) }
    }

    private fun phone(): Phone {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        return Robolectric.setupContentProvider(Phone::class.java, CalendarContract.AUTHORITY)
    }

    private val day = LocalDate.now().plusDays(3)
    private fun appointment(title: String, hour: Int = 10) = Store.save(app, Parsed(Kind.APPOINTMENT, title, day.atTime(hour, 0), null, false), title)
    private fun merksAccounts() = AccountManager.get(app).getAccountsByType(MerksCalendar.ACCOUNT_TYPE).toList()

    @Test fun theCalendarMerksHoldsTheAppointmentsForOtherApps() {
        val phone = phone()
        Prefs.setOwnCalendar(app, true)
        val dentist = appointment("Zahnarzt")
        // "Merks als Kalender" alone: nothing goes anywhere.
        assertNull(Db(app).get(dentist.id)!!.calendarEventId)
        assertTrue(phone.events.isEmpty())

        Prefs.setShowToOthers(app, true)
        assertEquals(1, Store.showToOthers(app))
        val merks = phone.merks()!!
        val id = merks.getAsLong(Calendars._ID)
        assertEquals("Merks", merks.getAsString(Calendars.CALENDAR_DISPLAY_NAME))
        // Other apps may only read it.
        assertEquals(Calendars.CAL_ACCESS_READ, merks.getAsInteger(Calendars.CALENDAR_ACCESS_LEVEL))
        assertEquals(listOf("Merks"), merksAccounts().map { it.name })
        assertEquals(listOf("Zahnarzt"), phone.inCalendar(id))
        assertNotNull(Db(app).get(dentist.id)!!.calendarEventId)
        assertEquals("true", phone.eventUris.last().getQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER))

        // What comes later goes there too; a reminder does not, as in the phone's calendar.
        appointment("Friseur", 15)
        Store.save(app, Parsed(Kind.REMINDER, "Wäsche", day.atTime(18, 0), null, false), "Wäsche")
        assertEquals(listOf("Zahnarzt", "Friseur"), phone.inCalendar(id))
        // A change follows it there; nothing ever goes into the Google calendar.
        Store.edit(app, Db(app).get(dentist.id)!!, "Zahnarzt Dr. Muster", day, java.time.LocalTime.of(11, 0))
        assertEquals(listOf("Friseur", "Zahnarzt Dr. Muster"), phone.inCalendar(id))
        assertTrue(phone.inCalendar(7).isEmpty())

        // The import leaves it out: it is Merks's own.
        assertFalse(CalendarImport.find(app).calendars.any { it.id == id })
    }

    @Test fun offAgainTheCalendarAndTheAccountGo() {
        val phone = phone()
        Prefs.setOwnCalendar(app, true)
        Prefs.setShowToOthers(app, true)
        assertEquals(0, Store.showToOthers(app))
        val dentist = appointment("Zahnarzt")
        assertNotNull(Db(app).get(dentist.id)!!.calendarEventId)

        Store.hideFromOthers(app)
        assertNull(phone.merks())
        assertTrue(merksAccounts().isEmpty())
        assertTrue(phone.events.isEmpty())
        // In the app everything stays, and the appointment can go into a calendar again.
        assertNull(Db(app).get(dentist.id)!!.calendarEventId)
        assertEquals("Zahnarzt", Db(app).get(dentist.id)!!.title)
        Prefs.setOwnCalendar(app, false)
        Prefs.setShowToOthers(app, false)
        assertEquals(1, Store.joinCalendar(app))
        assertEquals(listOf("Zahnarzt"), phone.inCalendar(7))
    }

    @Test fun theSettingsOfferItWithMerksAsTheCalendar() {
        val phone = phone()
        appointment("Zahnarzt")
        val screen = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val row = screen.findViewById<View>(R.id.row_show_others)
        // Only together with "Merks als Kalender".
        assertFalse(row.isEnabled)
        screen.findViewById<CompoundButton>(R.id.own_calendar).isChecked = true
        // The appointment leaves the Google calendar (asked first).
        val leave = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        leave.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        waitFor { phone.inCalendar(7).isEmpty() }
        assertTrue(row.isEnabled)

        row.performClick()
        waitFor { phone.merks() != null && ShadowToast.getTextOfLatestToast() == "1 Termin im Kalender „Merks“" }
        assertEquals(listOf("Zahnarzt"), phone.inCalendar(phone.merks()!!.getAsLong(Calendars._ID)))

        // "Merks als Kalender" off: the calendar "Merks" goes, and the appointment may go back into Google's.
        screen.findViewById<CompoundButton>(R.id.own_calendar).isChecked = false
        waitFor { phone.merks() == null }
        assertFalse(screen.findViewById<CompoundButton>(R.id.show_others).isChecked)
        assertFalse(Prefs.showToOthers(app))
        waitFor { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog)?.let { it !== leave && it.isShowing } == true }
    }

    @Test fun theAccountRemovedInThePhonesSettingsSwitchesItOff() {
        val phone = phone()
        Prefs.setOwnCalendar(app, true)
        Prefs.setShowToOthers(app, true)
        Store.showToOthers(app)
        val dentist = appointment("Zahnarzt")
        // Removed in the phone's settings: the phone takes the calendar along.
        AccountManager.get(app).removeAccountExplicitly(merksAccounts().single())
        phone.calendars.remove(phone.merks())
        phone.events.clear()

        val screen = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        waitFor { !Prefs.showToOthers(app) }
        waitFor { !screen.findViewById<CompoundButton>(R.id.show_others).isChecked }
        assertNull(Db(app).get(dentist.id)!!.calendarEventId)
        // And nothing goes anywhere now.
        appointment("Friseur")
        assertTrue(phone.events.isEmpty())
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("timed out")
    }
}
