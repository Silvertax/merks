package de.silvertax.merks

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View
import android.widget.FrameLayout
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The three tabs of the main screen (what is coming up, notes, birthdays), the notes widget and its
 * button for a new note. All with made-up entries.
 */
@RunWith(RobolectricTestRunner::class)
class TabsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()
    private val today get() = LocalDate.now()
    private val yearly = Repeat(RepeatUnit.YEAR, 1)

    private fun appointment(title: String, inDays: Long, hour: Int = 10) =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, today.plusDays(inDays).atTime(hour, 0), null, false), title)

    private fun note(title: String) = Store.save(app, Parsed(Kind.NOTE, title, null, null, false), title)

    private fun birthday(title: String, day: LocalDate) =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, day.atStartOfDay(), null, true, yearly), title)

    private fun main(intent: Intent? = null): MainActivity {
        Prefs.setAskedPermissions(app)
        return Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
    }

    private fun MainActivity.tabs() = findViewById<TabLayout>(R.id.tabs)
    private fun MainActivity.list() = findViewById<ListView>(R.id.list)

    private fun MainActivity.rows(): List<View> = list().let { l -> (0 until l.adapter.count).map { l.adapter.getView(it, null, l) } }
    private fun MainActivity.titles() = rows().map { it.findViewById<TextView>(R.id.title).text.toString() }

    private fun MainActivity.tap(tab: Int) {
        tabs().getTabAt(tab)!!.view.performClick()
        idleMain()
    }

    private fun MainActivity.count(tab: Int): String? =
        tabs().getTabAt(tab)!!.customView!!.findViewById<TextView>(R.id.tab_count).takeIf { it.visibility == View.VISIBLE }?.text?.toString()

    private fun MainActivity.emptyTitle() = findViewById<TextView>(R.id.empty_title).text.toString()

    @Test fun notesAndBirthdaysHaveTabsOfTheirOwn() {
        appointment("Zahnarzt", 1)
        note("Milch kaufen")
        birthday("Geburtstag Oma", today.plusDays(3))
        birthday("Geburtstag Opa", today.plusMonths(2))
        val main = main()
        assertEquals(View.VISIBLE, main.tabs().visibility)
        assertEquals(listOf("Termine", "Notizen", "Geburtstage"), (0..2).map {
            main.tabs().getTabAt(it)!!.customView!!.findViewById<TextView>(R.id.tab_label).text.toString()
        })
        // First what is coming up: no notes, and of the birthdays only the one within a week.
        assertEquals(0, main.tabs().selectedTabPosition)
        assertEquals(listOf("Zahnarzt", "Geburtstag Oma"), main.titles())
        assertEquals(listOf("2", "1", "2"), (0..2).map { main.count(it) })
        assertEquals("Notizen, 1 Eintrag", main.tabs().getTabAt(1)!!.contentDescription)
        assertEquals("Geburtstage, 2 Einträge", main.tabs().getTabAt(2)!!.contentDescription)

        main.tap(1)
        assertEquals(listOf("Milch kaufen"), main.titles())
        // No headings among the notes.
        assertTrue(main.rows().all { it.findViewById<View>(R.id.section).visibility == View.GONE })

        main.tap(2)
        assertEquals(listOf("Geburtstag Oma", "Geburtstag Opa"), main.titles())
        val oma = main.rows()[0]
        assertEquals("In 3 Tagen", oma.findViewById<TextView>(R.id.sub).text.toString())
        // Under the name of their month, with the year only when it is not this one.
        fun month(d: LocalDate) = DateTimeFormatter.ofPattern(if (d.year == today.year) "LLLL" else "LLLL yyyy", Locale.GERMAN).format(d)
        assertEquals(month(today.plusDays(3)), oma.findViewById<TextView>(R.id.section).text.toString())
        assertEquals(month(today.plusMonths(2)), main.rows()[1].findViewById<TextView>(R.id.section).text.toString())
    }

    @Test fun eachTabSaysWhatGoesIntoIt() {
        val main = main()
        // Nothing at all: the welcome, no tabs yet.
        assertEquals(View.GONE, main.tabs().visibility)
        assertEquals("Noch nichts gemerkt", main.emptyTitle())

        note("Milch kaufen")
        val again = main()
        assertEquals(View.VISIBLE, again.tabs().visibility)
        assertEquals("Keine Termine", again.emptyTitle())
        assertEquals(View.VISIBLE, again.findViewById<View>(R.id.empty_import).visibility)
        again.tap(2)
        assertEquals("Keine Geburtstage", again.emptyTitle())
        assertTrue(again.findViewById<TextView>(R.id.empty_text).text.contains("jedes Jahr"))
        again.tap(1)
        assertEquals(View.GONE, again.findViewById<View>(R.id.empty).visibility)
        assertEquals(listOf("Milch kaufen"), again.titles())
    }

    /** From a full list to an empty tab: the list must not ask for an entry that is not there. */
    @Test fun anEmptyTabAfterAFullListOpens() {
        appointment("Zahnarzt", 1)
        appointment("Friseur", 3)
        val main = main()
        idleMain()
        assertTrue(main.list().childCount > 0)
        main.tap(1)
        assertEquals("Keine Notizen", main.emptyTitle())
        assertEquals(View.GONE, main.findViewById<View>(R.id.empty_import).visibility)
        // Tapped again: nothing to scroll.
        main.tap(1)
        main.tap(0)
        assertEquals(listOf("Zahnarzt", "Friseur"), main.titles())
        main.tap(2)
        assertEquals("Keine Geburtstage", main.emptyTitle())
        main.tap(2)
        main.tap(1)
        assertEquals("Keine Notizen", main.emptyTitle())
    }

    /** The last note ticked off in the notes tab: the tab is empty, and the note can come back. */
    @Test fun theLastNoteTickedOffLeavesAnEmptyTab() {
        appointment("Zahnarzt", 1)
        note("Milch kaufen")
        val main = main()
        main.tap(1)
        main.rows().single().findViewById<View>(R.id.note_done).performClick()
        idleMain()
        assertEquals("Keine Notizen", main.emptyTitle())
        assertEquals(View.VISIBLE, main.findViewById<View>(R.id.empty).visibility)
        main.tap(0)
        main.tap(1)
        assertEquals("Keine Notizen", main.emptyTitle())
    }

    /** A note has no symbol, nor its text: the room is the text's. An appointment keeps both. */
    @Test fun aNoteHasNoSymbols() {
        val receipt = Store.save(app, Parsed(Kind.NOTE, "Einschreiben", null, null, false), Store.PHOTO_MARK + "Einlieferungsbeleg", "Sendungsnummer RT 1234 5678 9DE")
        val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", today.plusDays(1).atTime(10, 0), null, false), "Zahnarzt", "Karte mitnehmen")
        val main = main()
        fun row(title: String) = main.rows().first { it.findViewById<TextView>(R.id.title).text == title }
        fun startOf(v: View) = (v.findViewById<View>(R.id.texts).layoutParams as android.view.ViewGroup.MarginLayoutParams).marginStart
        val appointment = row(visit.title)
        assertEquals(View.VISIBLE, appointment.findViewById<View>(R.id.badge).visibility)
        assertTrue(appointment.findViewById<TextView>(R.id.entry_note).compoundDrawablesRelative[0] != null)
        assertTrue(startOf(appointment) > 0)
        main.tap(1)
        val note = row(receipt.title)
        assertEquals(View.GONE, note.findViewById<View>(R.id.badge).visibility)
        assertEquals(View.VISIBLE, note.findViewById<View>(R.id.entry_note).visibility)
        assertEquals(null, note.findViewById<TextView>(R.id.entry_note).compoundDrawablesRelative[0])
        assertEquals(0, startOf(note))
    }

    @Test fun theNotesTabSharesTheNotes() {
        appointment("Zahnarzt", 1)
        note("Milch kaufen")
        val main = main()
        main.tap(1)
        main.findViewById<View>(R.id.share).performClick()
        val chooser = shadowOf(main).nextStartedActivity
        val text = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.getStringExtra(Intent.EXTRA_TEXT)
        assertEquals("Notizen:\n\n• Milch kaufen", text)
    }

    @Test fun somethingAddedMeanwhileIsShownInItsTab() {
        note("Milch kaufen")
        Prefs.setAskedPermissions(app)
        val screen = Robolectric.buildActivity(MainActivity::class.java).setup()
        val main = screen.get()
        main.tap(1)
        screen.pause()
        Thread.sleep(5)
        appointment("Friseur", 2)
        screen.resume()
        idleMain()
        assertEquals(0, main.tabs().selectedTabPosition)
        assertTrue("Friseur" in main.titles())
        // Only once: back on the notes it stays there.
        main.tap(1)
        screen.pause()
        screen.resume()
        assertEquals(1, main.tabs().selectedTabPosition)
    }

    @Test fun theTabStaysWhenTheScreenTurns() {
        note("Milch kaufen")
        Prefs.setAskedPermissions(app)
        val screen = Robolectric.buildActivity(MainActivity::class.java).setup()
        screen.get().tap(1)
        screen.recreate()
        assertEquals(1, screen.get().tabs().selectedTabPosition)
        assertEquals(listOf("Milch kaufen"), screen.get().titles())
    }

    /** "Up next" in the widgets and the notification goes by the same week as the list. */
    @Test fun aBirthdayFarOffIsNotWhatComesNext() {
        birthday("Geburtstag Opa", today.plusMonths(2))
        assertTrue(Glance.nextUp(app).isEmpty())
        birthday("Geburtstag Oma", today.plusDays(2))
        assertEquals(listOf("Geburtstag Oma"), Glance.nextUp(app).map { it.entry.title })
    }

    @Test fun theNotesWidgetOpensANoteAndTheNotes() {
        appointment("Zahnarzt", 1)
        val milk = note("Milch kaufen")
        Prefs.setAskedPermissions(app)
        val screen = Robolectric.buildActivity(MainActivity::class.java, MainActivity.notesIntent(app).putExtra(MainActivity.EXTRA_ENTRY, milk.id)).setup()
        val main = screen.get()
        assertEquals(1, main.tabs().selectedTabPosition)
        val sheet = ShadowDialog.getLatestDialog()
        assertTrue(sheet.isShowing)
        assertEquals("Milch kaufen", sheet.findViewById<TextView>(R.id.entry_title).text.toString())

        // Open already on what is coming up: the widget switches it to the notes.
        sheet.dismiss()
        main.tap(0)
        screen.newIntent(MainActivity.notesIntent(app))
        assertEquals(1, main.tabs().selectedTabPosition)
        assertEquals(listOf("Milch kaufen"), main.titles())
        // "Up next" opens what is coming up.
        screen.newIntent(MainActivity.tabIntent(app, MainActivity.Tab.AGENDA))
        assertEquals(0, main.tabs().selectedTabPosition)
        assertEquals(listOf("Zahnarzt"), main.titles())
    }

    @Test fun theNotesWidgetListsTheNotesNewestFirst() {
        val db = Db(app)
        val now = System.currentTimeMillis()
        db.insert(Entry(0, Kind.NOTE, "Milch kaufen", "Milch kaufen", null, null, false, null, now - 60_000))
        db.insert(Entry(0, Kind.NOTE, "Brief einwerfen", "Brief einwerfen", null, null, false, null, now))
        appointment("Zahnarzt", 1)
        val rows = Robolectric.setupService(NotesWidgetService::class.java).onGetViewFactory(Intent())
        rows.onCreate()
        rows.onDataSetChanged()
        assertEquals(2, rows.count)
        val texts = (0 until rows.count).map { rows.getViewAt(it).apply(app, FrameLayout(app)).findViewById<TextView>(R.id.note_text).text.toString() }
        assertEquals(listOf("Brief einwerfen", "Milch kaufen"), texts)

        val head = NotesWidget.views(app, 7, NotesWidget.notes(Db(app).all()), 300f, 200f)
        val shown = head.apply(app, FrameLayout(app))
        assertEquals("Notizen · 2", shown.findViewById<TextView>(R.id.notes_title).text.toString())
        assertEquals("Neue Notiz sprechen", shown.findViewById<View>(R.id.notes_speak).contentDescription)
    }

    // The button in the notes widget: what is said is a note, also with a day in it.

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

    @Test fun aNoteSaidInTheNotesWidgetStaysANote() {
        speechAvailable()
        Prefs.setCompact(app, false)
        val record = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.newNoteIntent(app)).setup().get()
        assertEquals("Sag deine Notiz, z. B. „Brot und Milch kaufen“", record.findViewById<TextView>(R.id.detail).text.toString())
        say("Notiz: morgen Brot kaufen")
        waitFor { status(record) == "Notiz gemerkt" }
        val e = Db(app).all().single()
        assertEquals(Kind.NOTE, e.kind)
        assertEquals("Morgen Brot kaufen", e.title)
        assertNull(e.start)
        assertFalse(e.done)
    }

    @Test fun onlyNotizSaysNothing() {
        speechAvailable()
        Prefs.setCompact(app, false)
        val record = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.newNoteIntent(app)).setup().get()
        say("Notiz")
        waitFor { status(record) != "Ich höre zu\u00A0…" }
        assertTrue(Db(app).all().isEmpty())
    }

    @Test fun aNoteInGermanMayStartWithAMark() {
        assertEquals("Note 2 in Mathe eintragen", Store.noteText(app, "Note 2 in Mathe eintragen"))
        assertEquals("Milch", Store.noteText(app, "neue Notiz: Milch"))
        assertEquals("", Store.noteText(app, "Notiz"))
    }
}
