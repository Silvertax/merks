package de.silvertax.merks

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import de.silvertax.merks.parse.Ahead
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Typing: the end, own reminder times, several appointments in one text, and nothing typed is lost by a slip. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(qualifiers = "de-rDE-w411dp-h891dp")
class TypingTest {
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
    private fun EditActivity.save() {
        findViewById<View>(R.id.save).performClick()
        idle()
    }
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun appointment(title: String, at: LocalDateTime, end: LocalDateTime? = null, allDay: Boolean = false, repeat: Repeat? = null) =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, at, end, allDay, repeat), title)

    /** A long text is read when the typing pauses, and when it is saved right away before that. */
    @Test fun aLongTextIsReadInAPause() {
        val long = "Freitag 15 Uhr Friseur " + "und dabei an die Bilder der Frisur denken ".repeat(10)
        val a = writing()
        a.findViewById<EditText>(R.id.edit_text).setText(long)
        assertEquals("Tag hinzufügen", a.shown(R.id.date_value))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals("15:00", a.shown(R.id.time_value))
        val b = writing()
        b.findViewById<EditText>(R.id.edit_text).setText(long)
        b.findViewById<View>(R.id.save).performClick()
        assertEquals(LocalTime.of(15, 0), java.time.Instant.ofEpochMilli(Db(app).all().single().start!!).atZone(zone).toLocalTime())
    }

    // ---------- The end ----------

    @Test fun anEndIsSetMovedAndTakenOff() {
        val e = appointment("Zahnarzt", day.atTime(10, 0))
        val a = editing(e)
        assertNull(a.shown(R.id.end_value))
        assertTrue(a.findViewById<View>(R.id.add_end).isShown)
        a.setEnd(LocalTime.of(10, 45))
        assertEquals("10:45", a.shown(R.id.end_value))
        assertEquals("bis " + Format.mediumDate(app, day), a.shown(R.id.end_day_value))
        assertFalse(a.findViewById<View>(R.id.add_end).isShown)
        // A new time keeps the length.
        a.setTime(LocalTime.of(14, 0))
        assertEquals("14:45", a.shown(R.id.end_value))
        a.save()
        val saved = Db(app).get(e.id)!!
        assertEquals(ms(day.atTime(14, 0)), saved.start)
        assertEquals(ms(day.atTime(14, 45)), saved.end)

        // Taken off again, with the cross beside it.
        val b = editing(saved)
        assertEquals("14:45", b.shown(R.id.end_value))
        b.findViewById<View>(R.id.remove_end).performClick()
        assertNull(b.shown(R.id.end_value))
        b.save()
        assertNull(Db(app).get(e.id)!!.end)
        assertEquals(ms(day.atTime(14, 0)), Db(app).get(e.id)!!.start)
    }

    @Test fun anEndPastMidnightIsTheNextDay() {
        val e = appointment("Feier", day.atTime(20, 0))
        val a = editing(e)
        a.setEnd(LocalTime.of(1, 0))
        a.save()
        assertEquals(ms(day.plusDays(1).atTime(1, 0)), Db(app).get(e.id)!!.end)
    }

    @Test fun wholeDaysHaveALastDay() {
        val a = writing()
        a.type("Urlaub")
        // Without a day there is nothing to end.
        assertFalse(a.findViewById<View>(R.id.add_end).isShown)
        a.setDay(day)
        assertTrue(a.findViewById<View>(R.id.add_end).isShown)
        a.setLastDay(day.plusDays(6))
        assertEquals("bis " + Format.mediumDate(app, day.plusDays(6)), a.shown(R.id.end_day_value))
        assertNull(a.shown(R.id.end_value))
        // Begun later, it lasts as long.
        a.setDay(day.plusDays(1))
        assertEquals("bis " + Format.mediumDate(app, day.plusDays(7)), a.shown(R.id.end_day_value))
        a.save()
        val e = Db(app).all().single()
        assertEquals(6L, Plan.extraDays(e, zone))
        assertEquals(ms(day.plusDays(1).atStartOfDay()), e.start)
    }

    /** What the text says about the end stands in its row; what was picked wins. */
    @Test fun theEndIsReadFromTheTextToo() {
        val a = writing()
        a.type("Morgen 14 bis 16 Uhr Kurs")
        assertEquals("16:00", a.shown(R.id.end_value))
        a.setEnd(LocalTime.of(17, 30))
        a.save()
        val e = Db(app).all().single()
        assertEquals("Kurs", e.title)
        assertEquals(ms(LocalDate.now().plusDays(1).atTime(17, 30)), e.end)
    }

    /** Only another end: a series goes on from its first date. */
    @Test fun anEndForASeriesKeepsItsFirstDate() {
        val first = LocalDate.now().minusDays(9).atTime(18, 0)
        val e = appointment("Yoga", first, repeat = Repeat(RepeatUnit.WEEK, 1))
        val a = editing(e)
        a.setEnd(LocalTime.of(19, 15))
        a.save()
        val saved = Db(app).get(e.id)!!
        assertEquals(ms(first), saved.start)
        assertEquals(ms(first.toLocalDate().atTime(19, 15)), saved.end)
        assertEquals(Repeat(RepeatUnit.WEEK, 1), saved.repeat)
    }

    @Test fun aReminderHasNoEnd() {
        val a = writing()
        a.type("Erinnere mich morgen um 8 an die Tabletten")
        assertNull(a.shown(R.id.end_value))
        for (id in listOf(R.id.add_end, R.id.row_all_day)) assertFalse(a.findViewById<View>(id).isShown)
        assertEquals(listOf("Zur Uhrzeit"), a.reminders())
        // It rings then or not at all: nothing to take off.
        assertFalse(a.findViewById<View>(R.id.remove_remind).isShown)
    }

    // ---------- Reminding ----------

    @Test fun anEntryCanHaveItsOwnReminders() {
        Prefs.setLeads(app, setOf(Lead.EVE, Lead.HOUR))
        val e = appointment("Zahnarzt", day.atTime(10, 0))
        val a = editing(e)
        assertEquals(listOf("Am Vorabend um 18 Uhr", "1 Stunde vorher"), a.reminders())
        a.findViewById<View>(R.id.add_remind).performClick()
        idle()
        val list = dialog().listView
        val names = (0 until list.adapter.count).map { list.adapter.getItem(it).toString().replace('\u00A0', ' ') }
        val before = names.withIndex().filter { list.isItemChecked(it.index) }.map { it.value }
        assertEquals(setOf("Am Vorabend um 18 Uhr", "1 Stunde vorher"), before.toSet())
        for (name in listOf("Am Vorabend um 18 Uhr", "1 Woche vorher")) shadowOf(list).performItemClick(names.indexOf(name))
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(listOf("1 Woche vorher", "1 Stunde vorher"), a.reminders())
        a.save()
        assertEquals(listOf(Ahead.WEEK, 60), Db(app).get(e.id)!!.remind)

        // None at all, and back to what the settings say.
        val b = editing(Db(app).get(e.id)!!)
        b.takeOffReminder("1 Woche vorher")
        assertEquals(listOf("1 Stunde vorher"), b.reminders())
        b.takeOffReminder("1 Stunde vorher")
        assertEquals(emptyList<String>(), b.reminders())
        b.save()
        assertEquals(emptyList<Int>(), Db(app).get(e.id)!!.remind)
        val c = editing(Db(app).get(e.id)!!)
        c.setRemind(null)
        c.save()
        assertNull(Db(app).get(e.id)!!.remind)
    }

    /** "Zwei Stunden vorher erinnern" in the text is shown in the row, and kept. */
    @Test fun ownTimesAreReadFromTheText() {
        val a = writing()
        a.type("Morgen um 10 Zahnarzt, zwei Stunden vorher erinnern")
        assertEquals(listOf("2 Stunden vorher"), a.reminders())
        a.save()
        val e = Db(app).all().single()
        assertEquals("Zahnarzt", e.title)
        assertEquals(listOf(120), e.remind)
    }

    /** A reminder rings on time; ahead as well when that is chosen, but never not at all. */
    @Test fun aReminderAlwaysRings() {
        val e = Store.save(app, Parsed(Kind.REMINDER, "Tabletten", day.atTime(8, 0), null, false), "x")
        val a = editing(e)
        a.setRemind(emptyList())
        assertEquals(listOf("Zur Uhrzeit"), a.reminders())
        a.setRemind(listOf(60, 0))
        assertEquals(listOf("1 Stunde vorher", "Zur Uhrzeit"), a.reminders())
        a.save()
        val saved = Db(app).get(e.id)!!
        assertEquals(ms(day.atTime(7, 0)), Plan.nextTrigger(saved, System.currentTimeMillis(), emptySet(), zone))
        assertEquals(ms(day.atTime(8, 0)), Plan.nextTrigger(saved, ms(day.atTime(7, 30)), emptySet(), zone))
    }

    // ---------- Nothing is lost ----------

    @Test fun typedTextIsNotLostByASlip() {
        val a = writing()
        a.type("Morgen um 10 Zahnarzt")
        a.onBackPressedDispatcher.onBackPressed()
        idle()
        assertFalse(a.isFinishing)
        assertEquals("Noch nicht gespeichert", (dialog().findViewById<TextView>(androidx.appcompat.R.id.alertTitle))!!.text.toString())
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertTrue(a.isFinishing)
        assertEquals("Zahnarzt", Db(app).all().single().title)
    }

    @Test fun leavingWithoutAChangeAsksNothing() {
        val empty = writing()
        empty.onBackPressedDispatcher.onBackPressed()
        idle()
        assertTrue(empty.isFinishing)

        val e = appointment("Zahnarzt", day.atTime(10, 0), day.atTime(10, 30))
        val same = editing(e)
        same.onBackPressedDispatcher.onBackPressed()
        idle()
        assertTrue(same.isFinishing)

        val changed = editing(e)
        changed.type("Zahnarzt bei Muster")
        changed.onBackPressedDispatcher.onBackPressed()
        idle()
        assertFalse(changed.isFinishing)
        dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        idle()
        assertTrue(changed.isFinishing)
        assertEquals("Zahnarzt", Db(app).get(e.id)!!.title)
    }

    /** End and reminders chosen are still there after turning the phone. */
    @Test fun whatWasChosenSurvivesTurning() {
        val e = appointment("Zahnarzt", day.atTime(10, 0))
        val c = open(EditActivity.intent(app, e.id))
        c.get().setEnd(LocalTime.of(11, 0))
        c.get().setRemind(listOf(30))
        c.recreate()
        idle()
        assertEquals("11:00", c.get().shown(R.id.end_value))
        assertEquals(listOf("30 Minuten vorher"), c.get().reminders())
        c.get().save()
        assertEquals(listOf(30), Db(app).get(e.id)!!.remind)
        assertEquals(ms(day.atTime(11, 0)), Db(app).get(e.id)!!.end)
    }

    // ---------- Several at once ----------

    @Test fun severalAppointmentsInOneText() {
        val a = writing()
        a.type("Morgen um 10 Zahnarzt und um 14 Uhr Friseur")
        assertEquals(2, a.several.size)
        val note = a.shown(R.id.edit_note)!!
        assertTrue(note, note.startsWith("Das werden 2 Einträge:") && "• Zahnarzt" in note && "• Friseur" in note)
        // Each has its own day and time: no rows for one.
        assertNull(a.shown(R.id.date_value))
        a.save()
        val t = LocalDate.now().plusDays(1)
        assertEquals(mapOf("Zahnarzt" to ms(t.atTime(10, 0)), "Friseur" to ms(t.atTime(14, 0))), Db(app).all().associate { it.title to it.start })
        assertEquals("2 Einträge gespeichert", ShadowToast.getTextOfLatestToast())
        assertTrue(a.isFinishing)
    }

    @Test fun severalBirthdaysInOneText() {
        val a = writing(Taking.BIRTHDAY)
        a.type("Anna 12. April und Ben 3. Mai 1990")
        a.save()
        assertEquals(setOf("Geburtstag Anna", "Geburtstag Ben"), Db(app).all().map { it.title }.toSet())
        assertTrue(Db(app).all().all { Plan.isBirthday(it) })
    }

    // ---------- Series ----------

    @Test fun aSeriesGetsItsLastDay() {
        val e = appointment("Kurs", day.atTime(18, 0), repeat = Repeat(RepeatUnit.WEEK, 1))
        val a = editing(e)
        a.setSeriesEnd(day.plusWeeks(8))
        assertEquals("Wöchentlich bis " + Format.dayOfBirth(app, day.plusWeeks(8)), a.shown(R.id.repeat_value))
        // Another rhythm keeps it.
        a.findViewById<View>(R.id.row_repeat).performClick()
        idle()
        val names = (0 until dialog().listView.adapter.count).map { dialog().listView.adapter.getItem(it).toString().replace('\u00A0', ' ') }
        shadowOf(dialog().listView).performItemClick(names.indexOf("Alle 2 Wochen"))
        idle()
        a.save()
        assertEquals(Repeat(RepeatUnit.WEEK, 2, day.plusWeeks(8)), Db(app).get(e.id)!!.repeat)
    }

    /** A time that is over already is pointed out before saving, not only afterwards. */
    @Test fun aTimeThatIsOverIsSaidBeforeSaving() {
        val a = writing()
        a.type("Zahnarzt")
        a.setDay(LocalDate.now().minusDays(1))
        a.setTime(LocalTime.of(10, 0))
        assertEquals("Dieser Zeitpunkt ist schon vorbei.", a.shown(R.id.edit_overlap))
        a.setDay(day)
        assertNull(a.shown(R.id.edit_overlap))
    }
}
