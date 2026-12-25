package de.silvertax.merks

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.tabs.TabLayout
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The main screen in everyday use: deleting by mistake, reminders left open, a phone that keeps them quiet, all sizes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de-rDE-w411dp-h891dp")
class MainScreenTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone get() = ZoneId.systemDefault()
    private val today get() = LocalDate.now()
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).let { if (ms > 0) it.idleFor(java.time.Duration.ofMillis(ms)) else it.idle() }

    private fun appointment(title: String, at: LocalDateTime, repeat: Repeat? = null) =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, at, null, false, repeat), title)

    private fun start(intent: Intent? = null): ActivityController<MainActivity> {
        Prefs.setAskedPermissions(app)
        return Robolectric.buildActivity(MainActivity::class.java, intent).setup().also { idle() }
    }

    private fun MainActivity.list() = findViewById<ListView>(R.id.list)
    private fun MainActivity.rows(): List<View> = list().let { l -> (l.headerViewsCount until l.adapter.count).map { l.adapter.getView(it, null, l) } }
    private fun View.title() = findViewById<TextView>(R.id.title).text.toString()
    private fun MainActivity.titles() = rows().map { it.title() }
    private fun MainActivity.row(title: String) = rows().first { it.title() == title }
    private fun MainActivity.tab() = findViewById<TabLayout>(R.id.tabs).selectedTabPosition
    private fun MainActivity.shows(id: Int) = findViewById<View>(id).visibility == View.VISIBLE
    private fun MainActivity.open(title: String): BottomSheetDialog {
        row(title).findViewById<View>(R.id.card).performClick()
        idle()
        return ShadowDialog.getLatestDialog() as BottomSheetDialog
    }

    /** The text and the button of the note at the bottom that takes something back. */
    private fun MainActivity.snack(): Pair<String, View> {
        idle(400)
        val root = findViewById<ViewGroup>(android.R.id.content).rootView
        return root.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).text.toString() to
            root.findViewById(com.google.android.material.R.id.snackbar_action)
    }

    // ---------- Deleting ----------

    @Test fun whatWasDeletedByMistakeComesBack() {
        val visit = appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        Store.addNote(app, visit, "Karte mitnehmen")
        val main = start().get()
        main.open("Zahnarzt").findViewById<View>(R.id.delete_entry)!!.performClick()
        assertTrue(Db(app).all().isEmpty())
        val (text, undo) = main.snack()
        assertEquals("Gelöscht: Zahnarzt", text)
        undo.performClick()
        idle()
        val back = Db(app).all().single()
        assertEquals("Zahnarzt", back.title)
        assertEquals("Karte mitnehmen", back.note)
        assertEquals(visit.start, back.start)
        assertEquals(listOf("Zahnarzt"), main.titles())
    }

    /** Of a series only the next date goes, or all of it; either way it can be taken back. */
    @Test fun aSeriesLosesOneDateOrAllOfThem() {
        val first = today.plusDays(1).atTime(18, 0)
        appointment("Yoga", first, Repeat(RepeatUnit.WEEK, 1))
        val main = start().get()
        fun ask(which: Int) {
            main.open("Yoga").findViewById<View>(R.id.delete_entry)!!.performClick()
            idle()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertEquals("Nur " + Format.dayText(app, today.plusDays(1)), dialog.listView.adapter.getItem(0).toString())
            assertEquals("Die ganze Serie", dialog.listView.adapter.getItem(1).toString())
            shadowOf(dialog.listView).performItemClick(which)
            idle()
        }
        ask(0)
        fun next() = Plan.upcoming(Db(app).all().single(), System.currentTimeMillis(), zone)!!.start
        fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
        assertEquals(ms(first.plusWeeks(1)), next())
        main.snack().second.performClick()
        idle()
        assertEquals(ms(first), next())

        ask(1)
        assertTrue(Db(app).all().isEmpty())
        main.snack().second.performClick()
        idle()
        assertEquals(Repeat(RepeatUnit.WEEK, 1), Db(app).all().single().repeat)
    }

    /** A birthday is not called off for a year: it goes without a question, and comes back the same way. */
    @Test fun aBirthdayIsDeletedAsAWhole() {
        Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag Oma", today.plusDays(3).atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
        val main = start().get()
        main.open("Geburtstag Oma").findViewById<View>(R.id.delete_entry)!!.performClick()
        idle()
        assertTrue(Db(app).all().isEmpty())
    }

    // ---------- What is still open ----------

    /** A reminder that rang and was not ticked off waits at the top, with a tick to tap. */
    @Test fun aReminderLeftOpenIsTickedOffOnItsCard() {
        appointment("Friseur", today.plusDays(3).atTime(9, 0))
        val rang = Store.save(app, Parsed(Kind.REMINDER, "Tabletten nehmen", LocalDateTime.now().plusHours(1), null, false), "x")
        val at = System.currentTimeMillis() - 10 * 60_000
        Db(app).replace(rang.copy(start = at, reminded = at, created = at - 3_600_000))
        val main = start().get()
        assertEquals(listOf("Friseur", "Tabletten nehmen"), main.titles())
        assertEquals("Noch offen", main.row("Tabletten nehmen").findViewById<TextView>(R.id.section).text.toString())
        val tick = main.row("Tabletten nehmen").findViewById<View>(R.id.note_done)
        assertEquals(View.VISIBLE, tick.visibility)
        assertEquals(View.GONE, main.row("Friseur").findViewById<View>(R.id.note_done).visibility)
        tick.performClick()
        idle()
        assertTrue(Db(app).get(rang.id)!!.done)
        main.snack().second.performClick()
        idle()
        assertFalse(Db(app).get(rang.id)!!.done)
    }

    /** The details say when it rings next, and what stands in its way. */
    @Test fun theDetailsSayWhenItReminds() {
        val day = today.plusDays(4)
        appointment("Zahnarzt", day.atTime(10, 0))
        Store.save(app, Parsed(Kind.APPOINTMENT, "Kino", day.atTime(20, 0), null, false, remind = emptyList()), "x")
        val main = start().get()
        fun line(title: String) = main.open(title).findViewById<TextView>(R.id.entry_reminder)!!.text.toString()
        assertEquals("Nächste Erinnerung: " + Format.dayText(app, day.minusDays(1)) + " um 18:00 Uhr", line("Zahnarzt"))
        assertEquals("Erinnert nicht", line("Kino"))
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        assertTrue(line("Zahnarzt").contains("ausgeschaltet"))
    }

    // ---------- Reminders that cannot be seen ----------

    @Test fun reminderTroubleIsSaidWhereItIsNoticed() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        // Nothing to be reminded of: nothing to say.
        assertFalse(start().get().shows(R.id.remind_banner))

        appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        val main = start().get()
        assertTrue(main.shows(R.id.remind_banner))
        // On top of the list, so it scrolls away with it.
        assertEquals(1, main.list().headerViewsCount)
        assertEquals("Zahnarzt", main.rows().single().title())
        main.findViewById<View>(R.id.remind_on).performClick()
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(app).nextStartedActivity.action)
        // "Later" is a week.
        main.findViewById<View>(R.id.remind_later).performClick()
        idle()
        assertFalse(main.shows(R.id.remind_banner))
        assertEquals(0, main.list().headerViewsCount)
        assertFalse(start().get().shows(R.id.remind_banner))
        assertFalse(Prefs.reminderTroubleLater(app, System.currentTimeMillis() + 8L * 24 * 60 * 60 * 1000))
    }

    @Test fun lateAlarmsAreTroubleToo() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        val main = start().get()
        assertTrue(main.findViewById<TextView>(R.id.remind_banner_text).text.contains("zu spät"))
        main.findViewById<View>(R.id.remind_on).performClick()
        assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, shadowOf(app).nextStartedActivity.action)
        // An empty tab has no list to put it in: it stands above the words there.
        main.findViewById<TabLayout>(R.id.tabs).getTabAt(1)!!.select()
        idle()
        assertTrue(main.shows(R.id.remind_banner))
        assertEquals(0, main.list().headerViewsCount)
        main.findViewById<TabLayout>(R.id.tabs).getTabAt(0)!!.select()
        idle()
        assertEquals(1, main.list().headerViewsCount)
    }

    // ---------- Deleted in the phone's calendar ----------

    @Test fun whatIsGoneFromThePhonesCalendarIsAskedAbout() {
        val a = appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        val b = appointment("Friseur", today.plusDays(3).atTime(10, 0))
        Db(app).setCalendar(a.id, 77L, CalendarSync.GONE)
        val main = start().get()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(dialog.findViewById<TextView>(android.R.id.message)!!.text.contains("• Zahnarzt"))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        idle()
        // Kept, and no longer tied to the calendar.
        assertNull(Db(app).get(a.id)!!.calendarState)
        assertNull(Db(app).get(a.id)!!.calendarEventId)

        Db(app).setCalendar(b.id, 78L, CalendarSync.GONE)
        main.recreate()
        idle()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(listOf("Zahnarzt"), Db(app).all().map { it.title })
    }

    // ---------- Getting around ----------

    /** From a reminder or a widget: its details, in the tab where it is. */
    @Test fun anEntryOpensInItsOwnTab() {
        val note = Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "x")
        val far = Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag Mia", today.plusDays(60).atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
        val main = start(MainActivity.entryIntent(app, note.id))
        assertEquals(1, main.get().tab())
        val sheet = ShadowDialog.getLatestDialog() as BottomSheetDialog
        assertTrue(sheet.isShowing)
        assertEquals("Milch kaufen", sheet.findViewById<TextView>(R.id.entry_title)!!.text.toString())
        sheet.dismiss()
        main.newIntent(MainActivity.entryIntent(app, far.id))
        idle()
        assertEquals(2, main.get().tab())
        assertEquals("Geburtstag Mia", (ShadowDialog.getLatestDialog() as BottomSheetDialog).findViewById<TextView>(R.id.entry_title)!!.text.toString())
    }

    /** Turning the phone leaves the open details open. */
    @Test fun theDetailsSurviveTurningThePhone() {
        appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        val main = start()
        main.get().open("Zahnarzt")
        val before = ShadowDialog.getLatestDialog()
        main.recreate()
        idle()
        val after = ShadowDialog.getLatestDialog() as BottomSheetDialog
        assertTrue(after !== before && after.isShowing)
        assertEquals("Zahnarzt", after.findViewById<TextView>(R.id.entry_title)!!.text.toString())
        // Closed, it stays closed.
        after.dismiss()
        idle()
        main.recreate()
        idle()
        assertTrue(ShadowDialog.getLatestDialog() === after)
    }

    /** A swipe over the list goes to the next tab; a tap and a scroll are no swipe. */
    @Test fun aSwipeGoesToTheNextTab() {
        appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "x")
        val main = start().get()
        fun swipe(from: Float, to: Float, down: Float = 0f) {
            val t = android.os.SystemClock.uptimeMillis()
            val y = 300f
            val steps = 6
            for (i in 0..steps) {
                val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; steps -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
                val e = MotionEvent.obtain(t, t + i * 15L, action, from + (to - from) * i / steps, y + down * i / steps, 0)
                main.dispatchTouchEvent(e)
                e.recycle()
            }
            idle(100)
        }
        swipe(350f, 60f)
        assertEquals(1, main.tab())
        swipe(350f, 60f)
        assertEquals(2, main.tab())
        // Nothing beyond the last one.
        swipe(350f, 60f)
        assertEquals(2, main.tab())
        swipe(60f, 350f)
        assertEquals(1, main.tab())
        // Mostly up or down is scrolling.
        swipe(350f, 250f, down = 280f)
        assertEquals(1, main.tab())
        swipe(200f, 190f)
        assertEquals(1, main.tab())
    }

    // ---------- Sizes ----------

    /** Held sideways the buttons stand beside the list, which has all of the height. */
    @Config(qualifiers = "de-rDE-w891dp-h411dp-land")
    @Test fun sidewaysTheButtonsStandBesideTheList() {
        appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        val main = start().get()
        val list = main.list()
        val speak = main.findViewById<View>(R.id.speak)
        fun place(v: View) = IntArray(2).also { v.getLocationInWindow(it) }
        assertTrue("list ${list.height}", list.height > 250)
        assertTrue(place(speak)[0] >= place(list)[0] + list.width)
        // All of the big buttons are on the screen.
        assertTrue(place(main.findViewById(R.id.photo))[1] + main.findViewById<View>(R.id.photo).height <= 411)
        assertEquals(View.VISIBLE, main.findViewById<View>(R.id.today_date).visibility)
    }

    /** Small phone: the list has room for more than the next thing, and the way to the widgets waits in the settings. */
    @Config(qualifiers = "de-rDE-w320dp-h568dp")
    @Test fun aSmallPhoneLeavesRoomForTheList() {
        // Nothing in it yet: how to get a widget is said with the welcome, not below the buttons.
        fun widgetHints(main: MainActivity) = listOf(R.id.add_widget, R.id.empty_widget).map { main.findViewById<View>(it).visibility == View.VISIBLE }
        assertEquals(listOf(false, true), widgetHints(start().get()))
        appointment("Zahnarzt", today.plusDays(2).atTime(10, 0))
        val main = start().get()
        assertEquals(listOf(false, false), widgetHints(main))
        assertTrue("list ${main.list().height}", main.list().height > 160)
    }

    /** What is over by now leaves the top on its own, while the list is open. */
    @Test fun theListKeepsUpWithTheClock() {
        val soon = System.currentTimeMillis() + 30_000
        val e = Store.save(app, Parsed(Kind.REMINDER, "Herd aus", LocalDateTime.now().plusHours(1), null, false), "x")
        Db(app).replace(e.copy(start = soon))
        appointment("Friseur", today.plusDays(3).atTime(9, 0))
        val main = start().get()
        assertEquals("Herd aus", main.rows().first().title())
        assertNotNull(Db(app).get(e.id))
        Db(app).replace(Db(app).get(e.id)!!.copy(start = System.currentTimeMillis() - 1000, created = System.currentTimeMillis() - 3_600_000))
        idle(61_000)
        assertEquals("Friseur", main.rows().first().title())
    }
}
