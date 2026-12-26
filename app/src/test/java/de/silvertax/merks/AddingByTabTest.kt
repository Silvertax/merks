package de.silvertax.merks

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.google.android.material.tabs.TabLayout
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
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * What is added from the notes tab is a note, from the birthdays tab a birthday, spoken or typed; and a
 * single day that went in as an appointment can be made a birthday afterwards. Made-up entries only.
 */
@RunWith(RobolectricTestRunner::class)
class AddingByTabTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()
    private val yearly = Repeat(RepeatUnit.YEAR, 1)
    private fun day(e: Entry): LocalDate = Instant.ofEpochMilli(e.start!!).atZone(ZoneId.systemDefault()).toLocalDate()

    // Store: what a birthday from the tab is made of.

    @Test fun aBirthdayIsTheDayEveryYearWithWhoseItIs() {
        val at = LocalDateTime.of(2027, 2, 14, 15, 0)
        val ronny = Store.asBirthday(app, Parsed(Kind.REMINDER, "Ronny", at, at.plusHours(1), false))!!
        assertEquals(Kind.APPOINTMENT, ronny.kind)
        assertEquals("Geburtstag Ronny", ronny.title)
        // The whole day, every year: no time, no end.
        assertEquals(at.toLocalDate().atStartOfDay(), ronny.start)
        assertNull(ronny.end)
        assertTrue(ronny.allDay)
        assertEquals(yearly, ronny.repeat)
        // Named so already: kept, without what was left around it.
        assertEquals("Geburtstag Oma", Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Oma hat Geburtstag", at, null, true))!!.title)
        assertEquals("Hochzeitstag", Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Hochzeitstag", at, null, true))!!.title)
        assertEquals("Geburtstag Oma", Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Die Oma", at, null, true))!!.title)
        // Without a day or without whose: none.
        assertNull(Store.asBirthday(app, Parsed(Kind.NOTE, "Ronny", null, null, false)))
        assertNull(Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "", at, null, true)))
    }

    @Test @org.robolectric.annotation.Config(qualifiers = "en-rUS")
    fun aBirthdayInEnglishIsSomeonesBirthday() {
        val at = LocalDateTime.of(2027, 2, 14, 0, 0)
        assertEquals("Ronny’s birthday", Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Ronny", at, null, true))!!.title)
        assertEquals("Mom's birthday", Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Mom's birthday", at, null, true))!!.title)
        assertNull(Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Appointment", at, null, true)))
    }

    // The main screen: what the buttons open in each tab.

    private fun main(): MainActivity {
        Prefs.setAskedPermissions(app)
        return Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    private fun MainActivity.tap(tab: Int) {
        findViewById<TabLayout>(R.id.tabs).getTabAt(tab)!!.view.performClick()
        idleMain()
    }

    @Test fun theButtonsAddWhatTheTabHolds() {
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val main = main()
        fun opened(button: Int): Pair<String, Taking> {
            main.findViewById<View>(button).performClick()
            val started = shadowOf(main).nextStartedActivity
            return started.component!!.className to Taking.from(started.getStringExtra(Taking.EXTRA))
        }
        assertEquals(RecordActivity::class.java.name to Taking.ANYTHING, opened(R.id.speak))
        assertEquals(EditActivity::class.java.name to Taking.ANYTHING, opened(R.id.write))
        main.tap(1)
        assertEquals(RecordActivity::class.java.name to Taking.NOTE, opened(R.id.speak))
        assertEquals(EditActivity::class.java.name to Taking.NOTE, opened(R.id.write))
        main.tap(2)
        assertEquals(RecordActivity::class.java.name to Taking.BIRTHDAY, opened(R.id.speak))
        assertEquals(EditActivity::class.java.name to Taking.BIRTHDAY, opened(R.id.write))
    }

    // Speaking in the birthdays tab.

    private fun speechAvailable() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        val pm = shadowOf(app.packageManager)
        pm.addServiceIfNotPresent(service)
        pm.addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    private fun say(text: String) {
        val results = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(results)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(RecordActivity.PAUSE_MS + 2000))
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            idleMain()
            if (condition()) return
            Thread.sleep(25)
        }
        throw AssertionError("timed out")
    }

    private fun status(a: android.app.Activity) = a.findViewById<TextView>(R.id.status).text.toString()
    private fun detail(a: android.app.Activity) = a.findViewById<TextView>(R.id.detail).text.toString()

    private fun recordBirthday(): RecordActivity {
        speechAvailable()
        Prefs.setCompact(app, false)
        return Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.takingIntent(app, Taking.BIRTHDAY)).setup().get()
    }

    @Test fun aNameAndADaySaidAmongTheBirthdaysIsABirthday() {
        val record = recordBirthday()
        assertEquals("Sag, wer wann Geburtstag hat, z.\u00A0B. „Ronny am 14. Februar 1985“", detail(record))
        say("Ronny 14. Februar")
        waitFor { Db(app).all().isNotEmpty() }
        val e = Db(app).all().single()
        assertEquals("Geburtstag Ronny", e.title)
        assertEquals(Kind.APPOINTMENT, e.kind)
        assertTrue(e.allDay)
        assertEquals(yearly, e.repeat)
        assertEquals(2, day(e).monthValue)
        assertEquals(14, day(e).dayOfMonth)
        assertTrue(Plan.isBirthday(e))
        assertEquals("Ronny 14. Februar", e.raw)
    }

    /** While it is being said: the day it comes back on in front, and the year that was understood on the block. */
    @Test fun aBirthdayBeingSaidShowsItsNextDayAndTheYear() {
        val record = recordBirthday()
        val words = android.os.Bundle().apply { putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Oma Hildegard 14. Februar 1948")) }
        shadowOf(org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnPartialResults(words)
        idleMain()
        val next = LocalDate.now().let { today -> LocalDate.of(today.year, 2, 14).let { if (it.isBefore(today)) it.plusYears(1) else it } }
        val item = record.findViewById<BlockList>(R.id.found).items.single()
        assertEquals("Geburtstag Oma Hildegard", item.block.title.toString())
        assertEquals(next, item.day)
        assertEquals("14. Februar 1948 · wird ${next.year - 1948}", item.block.more.toString())
        // The hint has done its part.
        assertEquals(View.GONE, record.findViewById<View>(R.id.detail).visibility)
    }

    @Test fun aBirthdayWithATimeIsStillTheWholeDay() {
        val record = recordBirthday()
        say("Am 3. März um 15 Uhr Oma")
        waitFor { Db(app).all().isNotEmpty() }
        val e = Db(app).all().single()
        assertEquals("Geburtstag Oma", e.title)
        assertTrue(e.allDay)
        assertTrue(Plan.isBirthday(e))
        assertFalse(record.isFinishing && status(record).isEmpty())
    }

    @Test fun withoutADayTheBirthdayIsAskedFor() {
        val record = recordBirthday()
        say("Ronny")
        // Read first ("Einen Moment …"), then asked again.
        waitFor { status(record) == "Wessen Geburtstag, und wann?" }
        assertEquals("Sag, wer wann Geburtstag hat, z.\u00A0B. „Ronny am 14. Februar 1985“", detail(record))
        assertTrue(Db(app).all().isEmpty())
    }

    // Typing in the notes and birthdays tabs.

    private fun writing(taking: Taking): EditActivity =
        Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app, taking)).setup().get()

    private fun EditActivity.type(text: String) = findViewById<EditText>(R.id.edit_text).setText(text)

    @Test fun aBirthdayTypedAmongTheBirthdays() {
        val edit = writing(Taking.BIRTHDAY)
        assertEquals("Neuer Geburtstag", edit.title.toString())
        // A day, but no time and no rhythm to choose: every year, the whole day.
        assertEquals("Tag hinzufügen", edit.findViewById<TextView>(R.id.date_value).text.toString())
        for (id in listOf(R.id.row_all_day, R.id.time_part, R.id.add_end, R.id.row_repeat)) assertEquals(View.GONE, edit.findViewById<View>(id).visibility)
        assertTrue(edit.findViewById<TextView>(R.id.edit_hint).text.startsWith("Du kannst den Tag gleich mitschreiben"))

        edit.type("Ronny 14. Februar um 15 Uhr")
        // Saved with the word for it.
        assertEquals("Wird gespeichert als „Geburtstag Ronny“", edit.below())
        assertNull(edit.time)
        assertEquals(14, edit.day!!.dayOfMonth)
        assertEquals("14. Februar", edit.findViewById<TextView>(R.id.date_value).text.toString())
        assertEquals(View.GONE, edit.findViewById<View>(R.id.edit_hint).visibility)
        edit.findViewById<View>(R.id.save).performClick()
        assertTrue(edit.isFinishing)
        val e = Db(app).all().single()
        assertEquals("Geburtstag Ronny", e.title)
        assertTrue(e.allDay)
        assertEquals(yearly, e.repeat)
        assertEquals(Store.TYPED_MARK + "Ronny 14. Februar um 15 Uhr", e.raw)
        assertTrue(Plan.isBirthday(e))
    }

    @Test fun aBirthdayTypedWithoutDayOrName() {
        val edit = writing(Taking.BIRTHDAY)
        edit.type("Ronny")
        edit.findViewById<View>(R.id.save).performClick()
        assertFalse(edit.isFinishing)
        assertEquals("Ein Geburtstag braucht seinen Tag: schreib ihn dazu oder tippe auf „Tag hinzufügen“.", edit.below())
        edit.type("14. Februar")
        edit.findViewById<View>(R.id.save).performClick()
        assertFalse(edit.isFinishing)
        assertEquals("Wessen Geburtstag ist es? Schreib den Namen dazu.", edit.below())
        // The day picked by hand: all the words are whose.
        edit.type("Tante Erika")
        edit.setDay(LocalDate.now().plusMonths(2))
        edit.findViewById<View>(R.id.save).performClick()
        assertTrue(edit.isFinishing)
        assertEquals("Geburtstag Tante Erika", Db(app).all().single().title)
    }

    @Test fun aNoteTypedAmongTheNotesKeepsItsDay() {
        val edit = writing(Taking.NOTE)
        assertEquals("Neue Notiz", edit.title.toString())
        // All of it is text: no day, no reminder, no other note.
        for (id in listOf(R.id.when_part, R.id.remind_part, R.id.note_part)) assertEquals(View.GONE, edit.findViewById<View>(id).visibility)
        edit.type("Morgen Brot kaufen")
        assertNull(edit.day)
        assertEquals(View.GONE, edit.findViewById<View>(R.id.edit_as_text).visibility)
        edit.findViewById<View>(R.id.save).performClick()
        assertTrue(edit.isFinishing)
        val e = Db(app).all().single()
        assertEquals(Kind.NOTE, e.kind)
        assertEquals("Morgen Brot kaufen", e.title)
        assertNull(e.start)
    }

    /** A photo kept as a note has a text of its own: it can be changed with the rest. */
    @Test fun aPhotoNoteKeepsItsTextWhenChanged() {
        val receipt = Store.save(app, Parsed(Kind.NOTE, "Einschreiben", null, null, false), Store.PHOTO_MARK + "Einlieferungsbeleg", "Sendungsnummer RT 1234 5678 9DE")
        val plain = Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        fun edit(e: Entry) = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get()
        val withText = edit(receipt)
        assertEquals(View.VISIBLE, withText.findViewById<View>(R.id.note_part).visibility)
        assertEquals("Sendungsnummer RT 1234 5678 9DE", withText.findViewById<EditText>(R.id.edit_note_text).text.toString())
        withText.findViewById<EditText>(R.id.edit_note_text).setText("Sendungsnummer RT 1234 5678 9DE, abgegeben in Dresden")
        withText.findViewById<View>(R.id.save).performClick()
        assertEquals("Sendungsnummer RT 1234 5678 9DE, abgegeben in Dresden", Db(app).get(receipt.id)!!.note)
        // A note that is all text has no second field.
        assertEquals(View.GONE, edit(plain).findViewById<View>(R.id.note_part).visibility)
    }

    // An appointment that is someone's day, made a birthday afterwards.

    @Test fun aSingleDayCanBeMadeABirthday() {
        val ronny = Store.save(app, Parsed(Kind.APPOINTMENT, "Ronny", LocalDate.now().plusMonths(2).atStartOfDay(), null, true), "Ronny")
        val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", LocalDate.now().plusDays(3).atTime(10, 0), null, false), "Zahnarzt")
        val main = main()
        fun open(title: String): com.google.android.material.bottomsheet.BottomSheetDialog {
            main.entryRow(title).findViewById<View>(R.id.card).performClick()
            return ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        }
        // An appointment at a time is not someone's day.
        val visitSheet = open(visit.title)
        assertEquals(View.GONE, visitSheet.findViewById<View>(R.id.birthday_entry)!!.visibility)
        visitSheet.dismiss()

        val sheet = open(ronny.title)
        val button = sheet.findViewById<IconRow>(R.id.birthday_entry)!!
        assertEquals(View.VISIBLE, button.visibility)
        assertEquals("Als Geburtstag eintragen", (button.getChildAt(1) as TextView).text.toString())
        button.performClick()
        idleMain()
        val e = Db(app).get(ronny.id)!!
        assertEquals("Geburtstag Ronny", e.title)
        assertEquals(yearly, e.repeat)
        assertTrue(e.allDay)
        assertTrue(Plan.isBirthday(e))
        // Two months off: no longer among what is coming up, but with the birthdays.
        assertEquals(listOf("Zahnarzt"), main.entryTitles())
        main.tap(2)
        assertEquals(listOf("Geburtstag Ronny"), main.entryTitles())
    }
}
