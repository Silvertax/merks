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
import android.widget.TextView
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.LocalDate

/** A question is answered from what is in Merks, and nothing is saved for it. */
@RunWith(RobolectricTestRunner::class)
class AnswersTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.now()
    private val tomorrow = today.plusDays(1)
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Before fun plans() {
        val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt bei Muster", tomorrow.atTime(10, 0), tomorrow.atTime(10, 45), false), "x")
        Store.addNote(app, visit, "Karte mitnehmen")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", tomorrow.atTime(18, 0), null, false, Repeat(RepeatUnit.WEEK, 1)), "x")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag Oma", today.plusDays(40).atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Urlaub", today.plusDays(10).atStartOfDay(), today.plusDays(14).atStartOfDay(), true), "x")
        Store.save(app, Parsed(Kind.NOTE, "Schuhgröße von Tim: 34", null, null, false), "x")
    }

    private fun answer(text: String) = Answers.to(app, text)!!

    @Test fun byItsName() {
        assertEquals(listOf("${Format.whenText(app, Db(app).all().first { it.title.startsWith("Zahnarzt") })}: Zahnarzt bei Muster (Karte mitnehmen)"), answer("Wann muss ich zum Zahnarzt?").lines)
        assertTrue(answer("Wann hat Oma Geburtstag").lines.single().endsWith(": Geburtstag Oma"))
        // In no date, but in a note.
        assertEquals(listOf("Schuhgröße von Tim: 34"), answer("Wann war das mit Tims Schuhgröße").lines)
        val nothing = answer("Wann ist der Elternabend")
        assertEquals("Dazu steht nichts in Merks.", nothing.heading)
        assertTrue(nothing.lines.isEmpty())
    }

    @Test fun byTheDay() {
        val a = answer("Was steht morgen an")
        assertEquals(Format.dayText(app, tomorrow) + ":", a.heading)
        assertEquals(listOf("10:00–10:45 Uhr Zahnarzt bei Muster (Karte mitnehmen)", "18:00 Uhr Yoga"), a.lines)
        // In the middle of the holiday: it counts.
        val inHoliday = today.plusDays(12)
        val day = java.time.format.DateTimeFormatter.ofPattern("d. MMMM", java.util.Locale.GERMAN).format(inHoliday)
        assertTrue("Urlaub" in answer("Was habe ich am $day vor").lines)
        assertEquals(Format.dayText(app, today.plusDays(4)), answer("Was ist am " + java.time.format.DateTimeFormatter.ofPattern("d. MMMM", java.util.Locale.GERMAN).format(today.plusDays(4)) + " los").heading.removePrefix("Für ").removeSuffix(" ist nichts eingetragen."))
    }

    @Test fun whatComesNextAndEverything() {
        assertEquals(1, answer("Was ist mein nächster Termin").lines.size)
        // A series once, not with each of its dates.
        assertEquals(4, answer("Welche Termine habe ich").lines.size)
        assertNull(Answers.to(app, "Morgen um 10 Friseur"))
        for (e in Db(app).all()) Db(app).delete(e.id)
        assertEquals("Es steht nichts an.", answer("Was ist mein nächster Termin").heading)
    }

    private fun ask(text: String): RecordActivity {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        fun words() = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnPartialResults(words())
        activity.findViewById<View>(R.id.stop).performClick()
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(words())
        idle()
        return activity
    }

    private fun RecordActivity.shown(id: Int) = findViewById<TextView>(id).text.toString()

    /** Asked aloud: the answer stands there, also in the small sheet, and nothing was added. */
    @Test fun askedAloud() {
        val before = Db(app).all()
        val a = ask("Was steht morgen an")
        assertEquals(Format.dayText(app, tomorrow) + ":", a.shown(R.id.status))
        // As the list has them: each a block behind its day.
        assertTrue(a.foundBlocks().toString(), a.foundBlocks().any { (title, _) -> title == "Yoga" })
        assertEquals(tomorrow, a.findViewById<BlockList>(R.id.found).items.first().day)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.keep).visibility)
        assertFalse(a.isFinishing)
        assertEquals(before, Db(app).all())
    }

    /** Taken for a question by mistake: one tap and it is saved after all. */
    @Test fun savedAllTheSame() {
        val a = ask("Wann Rezept abholen")
        assertEquals("Dazu steht nichts in Merks.", a.shown(R.id.status))
        val n = Db(app).all().size
        a.findViewById<View>(R.id.keep).performClick()
        val until = System.currentTimeMillis() + 20_000
        while (Db(app).all().size == n && System.currentTimeMillis() < until) {
            Thread.sleep(20)
            idle()
        }
        assertEquals("Wann Rezept abholen", Db(app).all().maxByOrNull { it.id }!!.title)
    }

    @Test fun typedItIsAnsweredBelowTheText() {
        val a = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup().get()
        a.findViewById<EditText>(R.id.edit_text).setText("Was steht morgen an")
        idle()
        assertTrue(a.findViewById<TextView>(R.id.edit_note).text.contains("18:00 Uhr Yoga"))
        // Nothing read into it for an entry.
        assertNull(a.recognized)
    }
}
