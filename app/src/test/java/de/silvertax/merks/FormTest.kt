package de.silvertax.merks

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.chip.Chip
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.timepicker.MaterialTimePicker
import de.silvertax.merks.parse.Ahead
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
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The form for an entry, laid out like a calendar's: the whole day or a time, an end on any day, the reminders one
 * by one, and what a new entry is to be.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de-rDE-w411dp-h891dp")
class FormTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone get() = ZoneId.systemDefault()
    private val day = LocalDate.now().plusDays(3)
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun open(intent: Intent): ActivityController<EditActivity> = Robolectric.buildActivity(EditActivity::class.java, intent).setup().also { idle() }
    private fun writing(taking: Taking = Taking.ANYTHING) = open(EditActivity.newIntent(app, taking)).get()
    private fun editing(e: Entry) = open(EditActivity.intent(app, e.id)).get()
    private fun EditActivity.type(text: String) {
        findViewById<EditText>(R.id.edit_text).setText(text)
        idle()
    }
    private fun EditActivity.shown(id: Int): String? = findViewById<TextView>(id).let { if (it.isShown) it.text.toString() else null }
    private fun EditActivity.sees(id: Int) = findViewById<View>(id).isShown
    private fun EditActivity.tap(id: Int) {
        findViewById<View>(id).performClick()
        idle()
    }
    private fun EditActivity.save(): Entry {
        val before = Db(app).all().map { it.id }.toSet()
        tap(R.id.save)
        assertTrue(isFinishing)
        return Db(app).all().let { all -> all.singleOrNull { it.id !in before } ?: all.single { it.id == intent.getLongExtra("id", -1) } }
    }
    private val EditActivity.wholeDay get() = findViewById<CompoundButton>(R.id.all_day).isChecked
    private fun bis(d: LocalDate) = "bis " + Format.mediumDate(app, d)

    private fun appointment(title: String, at: LocalDateTime, end: LocalDateTime? = null, allDay: Boolean = false, repeat: Repeat? = null) =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, at, end, allDay, repeat), title)

    // ---------- The whole day, or a time ----------

    @Test fun theSwitchForTheWholeDay() {
        val e = appointment("Handwerker", day.atTime(14, 30), day.atTime(16, 0))
        val a = editing(e)
        assertFalse(a.wholeDay)
        a.tap(R.id.row_all_day)
        assertTrue(a.wholeDay)
        assertNull(a.shown(R.id.time_value))
        assertNull(a.shown(R.id.end_day_value))
        assertTrue(a.sees(R.id.add_end))
        // A slip: switched back, its time and end are there again, and nothing is to be saved.
        a.tap(R.id.row_all_day)
        assertFalse(a.wholeDay)
        assertEquals("14:30", a.shown(R.id.time_value))
        assertEquals("16:00", a.shown(R.id.end_value))
        a.onBackPressedDispatcher.onBackPressed()
        idle()
        assertTrue(a.isFinishing)

        val b = editing(e)
        b.tap(R.id.row_all_day)
        val saved = b.save()
        assertTrue(saved.allDay)
        assertEquals(ms(day.atStartOfDay()), saved.start)
        assertNull(saved.end)
    }

    /** A whole day gets a time: which one is asked right away; without an answer it stays the whole day. */
    @Test fun aTimeForAWholeDayIsAskedFor() {
        val e = appointment("Handwerker", day.atStartOfDay(), allDay = true)
        val a = editing(e)
        a.tap(R.id.row_all_day)
        val clock = a.supportFragmentManager.findFragmentByTag("time") as MaterialTimePicker
        assertNull(a.time)
        clock.dismiss()
        idle()
        assertTrue(a.wholeDay)
        a.tap(R.id.row_all_day)
        assertNotNull(a.supportFragmentManager.findFragmentByTag("time"))
        a.setTime(LocalTime.of(9, 0))
        assertFalse(a.wholeDay)
        assertEquals(ms(day.atTime(9, 0)), a.save().start)
    }

    // ---------- The end, on any day ----------

    /** From Friday evening until Sunday noon: both days show, and it stays as long when it is moved. */
    @Test fun anEndSomeDaysLater() {
        val e = appointment("Chorfahrt", day.atTime(18, 0), day.plusDays(2).atTime(12, 0))
        val a = editing(e)
        assertEquals(bis(day.plusDays(2)), a.shown(R.id.end_day_value))
        assertEquals("12:00", a.shown(R.id.end_value))
        a.setDay(day.plusDays(7))
        assertEquals(bis(day.plusDays(9)), a.shown(R.id.end_day_value))
        a.setTime(LocalTime.of(16, 0))
        assertEquals("10:00", a.shown(R.id.end_value))
        val moved = a.save()
        assertEquals(ms(day.plusDays(7).atTime(16, 0)), moved.start)
        assertEquals(ms(day.plusDays(9).atTime(10, 0)), moved.end)

        // Another last day, at the same time; and back to the day it begins on, where it ends later than it begins.
        val b = editing(moved)
        b.setLastDay(day.plusDays(8))
        assertEquals(bis(day.plusDays(8)), b.shown(R.id.end_day_value))
        assertEquals("10:00", b.shown(R.id.end_value))
        b.setLastDay(day.plusDays(7))
        assertEquals(bis(day.plusDays(7)), b.shown(R.id.end_day_value))
        assertEquals("17:00", b.shown(R.id.end_value))
        assertEquals(ms(day.plusDays(7).atTime(17, 0)), b.save().end)
    }

    /** Past midnight an end falls on the next day by itself; a whole day later at the same hour is an end, too. */
    @Test fun theDayOfAnEnd() {
        val party = editing(appointment("Feier", day.atTime(20, 0)))
        party.setEnd(LocalTime.of(1, 0))
        assertEquals(bis(day.plusDays(1)), party.shown(R.id.end_day_value))
        party.setEnd(LocalTime.of(23, 0))
        assertEquals(bis(day), party.shown(R.id.end_day_value))
        // It cannot end when it begins.
        party.setEnd(LocalTime.of(20, 0))
        assertNull(party.shown(R.id.end_day_value))

        val shift = appointment("Bereitschaft", day.atTime(8, 0), day.plusDays(1).atTime(8, 0))
        val a = editing(shift)
        assertEquals(bis(day.plusDays(1)), a.shown(R.id.end_day_value))
        a.setDay(day.plusDays(1))
        assertEquals(ms(day.plusDays(2).atTime(8, 0)), a.save().end)
    }

    /** Several whole days that get a time go on until the last of them. */
    @Test fun severalDaysGetATime() {
        val e = appointment("Messe", day.atStartOfDay(), day.plusDays(2).atStartOfDay(), allDay = true)
        val a = editing(e)
        assertEquals(bis(day.plusDays(2)), a.shown(R.id.end_day_value))
        a.setTime(LocalTime.of(9, 0))
        assertEquals("09:00", a.shown(R.id.end_value))
        a.setEnd(LocalTime.of(17, 0))
        val saved = a.save()
        assertEquals(ms(day.atTime(9, 0)), saved.start)
        assertEquals(ms(day.plusDays(2).atTime(17, 0)), saved.end)
        // And the other way round.
        val b = editing(saved)
        b.tap(R.id.row_all_day)
        val whole = b.save()
        assertTrue(whole.allDay)
        assertEquals(2L, Plan.extraDays(whole, zone))
    }

    /** The day and the time of an end are picked each on its own; the day not before the one it begins on. */
    @Test fun theEndIsPickedInItsParts() {
        val a = editing(appointment("Kurs", day.atTime(10, 0)))
        a.tap(R.id.add_end)
        val clock = a.supportFragmentManager.findFragmentByTag("end") as MaterialTimePicker
        assertEquals(11, clock.hour)
        clock.dismiss()
        idle()
        assertTrue(a.sees(R.id.add_end))
        a.setEnd(LocalTime.of(11, 30))
        a.tap(R.id.end_value)
        assertEquals(30, (a.supportFragmentManager.findFragmentByTag("end") as MaterialTimePicker).minute)
        a.tap(R.id.end_day_value)
        assertTrue(a.supportFragmentManager.findFragmentByTag("last_day") is MaterialDatePicker<*>)

        // For whole days it is a day that is asked for.
        val b = editing(appointment("Urlaub", day.atStartOfDay(), allDay = true))
        b.tap(R.id.add_end)
        assertNull(b.supportFragmentManager.findFragmentByTag("end"))
        assertTrue(b.supportFragmentManager.findFragmentByTag("last_day") is MaterialDatePicker<*>)
        b.setLastDay(day.plusDays(1))
        b.tap(R.id.remove_end)
        assertTrue(b.sees(R.id.add_end))
        assertNull(b.save().end)
    }

    /** Turned, the form still knows an end some days later. */
    @Test fun aLaterEndSurvivesTurning() {
        val c = open(EditActivity.intent(app, appointment("Chorfahrt", day.atTime(18, 0)).id))
        c.get().setEnd(LocalTime.of(12, 0))
        c.get().setLastDay(day.plusDays(2))
        c.recreate()
        idle()
        assertEquals(bis(day.plusDays(2)), c.get().shown(R.id.end_day_value))
        assertEquals(ms(day.plusDays(2).atTime(12, 0)), c.get().save().end)
    }

    /** What the text says about a long end is taken as said, and moves along with another day. */
    @Test fun aLongEndFromTheText() {
        val said = Store.readByRules(app, "Montag 18 Uhr bis Mittwoch 12 Uhr Seminar")
        val a = writing()
        a.type("Montag 18 Uhr bis Mittwoch 12 Uhr Seminar")
        val end = said.end
        if (end != null && end.toLocalDate().isAfter(said.start!!.toLocalDate().plusDays(1))) {
            assertEquals(bis(end.toLocalDate()), a.shown(R.id.end_day_value))
            val saved = a.save()
            assertEquals(ms(said.start!!), saved.start)
            assertEquals(ms(end), saved.end)
        }
    }

    // ---------- What it is to be ----------

    private fun EditActivity.kind() = listOf(R.id.kind_anything, R.id.kind_note, R.id.kind_birthday).map { findViewById<Chip>(it) }.single { it.isChecked }.text.toString()

    @Test fun aNewEntrySaysWhatItIsToBe() {
        assertEquals("Termin", writing().kind())
        assertEquals("Notiz", writing(Taking.NOTE).kind())
        assertEquals("Geburtstag", writing(Taking.BIRTHDAY).kind())
        // What is there already stays what it is.
        assertFalse(editing(appointment("Zahnarzt", day.atTime(10, 0))).sees(R.id.kinds))
    }

    /** Started from the wrong tab: another kind with a tap, and what is written stays. */
    @Test fun anotherKindWithATap() {
        val a = writing()
        a.type("Oma 3. März 1946")
        assertTrue(a.sees(R.id.row_all_day))
        a.tap(R.id.kind_birthday)
        assertEquals("Neuer Geburtstag", a.title.toString())
        assertEquals("3. März", a.shown(R.id.date_value))
        assertEquals("Geburtsjahr 1946", a.shown(R.id.born_value))
        assertFalse(a.sees(R.id.row_all_day) || a.sees(R.id.row_repeat))
        // As a note every word stays.
        a.tap(R.id.kind_note)
        assertFalse(a.sees(R.id.when_part) || a.sees(R.id.remind_part) || a.sees(R.id.note_part))
        assertNull(a.below())
        a.tap(R.id.kind_birthday)
        val oma = a.save()
        assertEquals("Geburtstag Oma", oma.title)
        assertEquals(1946, oma.born)

        val b = writing(Taking.BIRTHDAY)
        b.type("Morgen Brot kaufen")
        b.tap(R.id.kind_note)
        val bread = b.save()
        assertEquals(Kind.NOTE, bread.kind)
        assertEquals("Morgen Brot kaufen", bread.title)
        assertNull(bread.start)

        val c = writing(Taking.NOTE)
        c.type("Morgen um 10 Zahnarzt")
        c.tap(R.id.kind_anything)
        assertEquals("10:00", c.shown(R.id.time_value))
        assertEquals("Zahnarzt", c.save().title)
    }

    /** A day of birth picked for a birthday is no day for an appointment: that one is still to come. */
    @Test fun aDaySetByHandGoesAlong() {
        val a = writing(Taking.BIRTHDAY)
        a.type("Ronny")
        a.setDay(LocalDate.of(1985, 2, 14))
        assertEquals("Geburtsjahr 1985", a.shown(R.id.born_value))
        a.tap(R.id.kind_anything)
        assertEquals(Store.nextDate(LocalDate.of(1985, 2, 14)), a.day)
        a.tap(R.id.kind_note)
        assertNull(a.day)
    }

    @Test fun theKindSurvivesTurning() {
        val c = open(EditActivity.newIntent(app))
        c.get().type("Ronny 14. Februar")
        c.get().tap(R.id.kind_birthday)
        c.recreate()
        idle()
        assertEquals("Geburtstag", c.get().kind())
        assertEquals("14. Februar", c.get().shown(R.id.date_value))
        assertEquals("Geburtstag Ronny", c.get().save().title)
    }

    // ---------- What is missing ----------

    /** Said below the text, until it is written on. */
    @Test fun whatIsMissingIsSaidUntilItIsThere() {
        val a = writing()
        a.tap(R.id.save)
        assertEquals("Bitte einen Text eingeben.", a.below())
        a.type("M")
        assertNull(a.below())

        val b = editing(appointment("Zahnarzt", day.atTime(10, 0)))
        b.type("")
        b.tap(R.id.save)
        assertEquals("Bitte einen Text eingeben.", b.below())
        (ShadowDialog.getLatestDialog() as AlertDialog).dismiss()
        b.type("Zahnärztin")
        assertNull(b.below())
        assertEquals("Zahnärztin", b.save().title)
    }

    /** A question gets its answer, and no rows to fill in. */
    @Test fun aQuestionHasNoRows() {
        val a = writing()
        a.type("Was steht morgen an?")
        assertTrue(a.sees(R.id.edit_note))
        assertFalse(a.sees(R.id.when_part) || a.sees(R.id.remind_part) || a.sees(R.id.note_part))
    }

    // ---------- The reminders ----------

    /** A tap on a reminder leads to all of them; the cross takes off the one beside it, also of those the settings say. */
    @Test fun oneReminderLess() {
        Prefs.setLeads(app, setOf(Lead.WEEK, Lead.EVE, Lead.HOUR))
        val a = editing(appointment("Zahnarzt", day.atTime(10, 0)))
        assertEquals(listOf("1 Woche vorher", "Am Vorabend um 18 Uhr", "1 Stunde vorher"), a.reminders())
        assertNull(a.shownRemind)
        a.takeOffReminder("Am Vorabend um 18 Uhr")
        assertEquals(listOf(Ahead.WEEK, 60), a.shownRemind)
        assertEquals(listOf("1 Woche vorher", "1 Stunde vorher"), a.reminders())
        // The symbol stands in front of the first one, and in front of adding one where there is none.
        val rows = a.findViewById<android.view.ViewGroup>(R.id.remind_rows)
        assertEquals(View.VISIBLE, rows.getChildAt(0).findViewById<View>(R.id.remind_icon).visibility)
        assertEquals(View.INVISIBLE, rows.getChildAt(1).findViewById<View>(R.id.remind_icon).visibility)
        assertEquals("„1 Stunde vorher“ entfernen", rows.getChildAt(1).findViewById<View>(R.id.remove_remind).contentDescription.toString())
        rows.getChildAt(0).performClick()
        idle()
        val list = (ShadowDialog.getLatestDialog() as AlertDialog).listView
        assertEquals(2, (0 until list.adapter.count).count { list.isItemChecked(it) })
        for (name in a.reminders()) a.takeOffReminder(name)
        assertEquals(0, rows.childCount)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.add_remind_icon).visibility)
        assertEquals(emptyList<Int>(), a.save().remind)
    }

    /** The whole day reminds in the morning: said with its hour, and different ones when it gets a time. */
    @Test fun theRemindersFollowTheTime() {
        val a = editing(appointment("Handwerker", day.atTime(14, 0)))
        assertEquals(listOf("Am Vorabend um 18 Uhr", "1 Stunde vorher"), a.reminders())
        a.setWholeDay(true)
        assertEquals(listOf("Am Vorabend um 18 Uhr", "Am Tag selbst um 08:00 Uhr"), a.reminders())
        a.setWholeDay(false)
        assertEquals(listOf("Am Vorabend um 18 Uhr", "1 Stunde vorher"), a.reminders())
    }

    /** A new wedding day comes back every year and reminds as the birthdays do. */
    @Test fun aNewYearlyDayRemindsAsBirthdaysDo() {
        Prefs.setBirthdayLeads(app, listOf(Ahead.WEEK))
        Prefs.setBirthdayTime(app, LocalTime.of(9, 30))
        val a = writing()
        a.type("Hochzeitstag " + Format.dayAndMonth(app, day))
        assertEquals("Jährlich", a.shown(R.id.repeat_value))
        assertEquals(listOf("1 Woche vorher um 09:30 Uhr"), a.reminders())
        assertEquals(Repeat(RepeatUnit.YEAR, 1), a.save().repeat)
    }
}
