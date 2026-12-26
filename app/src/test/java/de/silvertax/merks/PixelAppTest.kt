package de.silvertax.merks

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import com.google.android.material.tabs.TabLayout
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration
import java.time.LocalDate

/**
 * The screens of the app on a Pixel 7 Pro, with the display size and the print set larger and larger: titles,
 * tabs and buttons are never cut short, their words never broken, and the list keeps the most room.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixelAppTest(private val dpi: Int, private val print: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dpi, print {1}")
        fun sizes(): List<Array<Any>> = listOf(arrayOf(560, 1f), arrayOf(612, 1.3f), arrayOf(666, 1.3f), arrayOf(720, 1.3f), arrayOf(720, 2f))
    }

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val today: LocalDate = LocalDate.now()
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))

    @Before fun thePhone() {
        TestScreens.forgetLeftovers()
        // FileProvider remembers its folders for good; here every test has a cache folder of its own.
        org.robolectric.util.ReflectionHelpers.getStaticField<MutableMap<String, Any>>(androidx.core.content.FileProvider::class.java, "sCache").clear()
        val phone = PixelHome(dpi, 4).context(app, print).resources.configuration
        // Without the bars above and below.
        RuntimeEnvironment.setQualifiers("de-rDE-w${phone.screenWidthDp}dp-h${phone.screenHeightDp - 65}dp-${dpi}dpi")
        RuntimeEnvironment.setFontScale(print)
        Prefs.setAskedPermissions(app)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun entries() {
        val yearly = Repeat(RepeatUnit.YEAR, 1)
        val dentist = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt bei Doktor Mustermann", today.plusDays(1).atTime(10, 0), null, false), "x")
        Store.addNote(app, dentist, "Versichertenkarte mitnehmen")
        for (i in 2L..5L) Store.save(app, Parsed(Kind.APPOINTMENT, if (i == 3L) "Jahreshauptversammlung" else "Termin $i", today.plusDays(i).atTime(9, 0), null, false), "x")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag Oma Hildegard", today.plusDays(9).atStartOfDay(), null, true, yearly), "x")
        Store.save(app, Parsed(Kind.NOTE, "Glühbirne fürs Bad", null, null, false), "x")
    }

    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    /** What someone wrote or said may be cut short: it is all there in the details. */
    private val written = setOf(R.id.title, R.id.sub, R.id.entry_note, R.id.entry_source, R.id.spoken)

    /** Every text on the screen is there to its last letter, and no word of a title, a tab or a button is broken. */
    private fun assertWhole(what: String, root: View) {
        root as ViewGroup
        for (v in views(root)) {
            // Words that someone wrote may be cut short at the end, but not broken.
            if (v is WholeWords && v.isShown) v.layout?.let { l ->
                for (line in 0 until minOf(l.lineCount, v.maxLines) - 1) {
                    val end = l.text[l.getLineEnd(line) - 1]
                    assertTrue("$what, $dpi dpi, print $print: „${v.text}“ broken", end.isWhitespace() || end in "-–")
                }
            }
            // What is typed scrolls.
            if (v !is TextView || v is android.widget.EditText || !v.isShown || v.text.isNullOrEmpty() || v.id in written) continue
            val layout = v.layout ?: continue
            val name = if (v.id == View.NO_ID) v.javaClass.simpleName else root.resources.getResourceEntryName(v.id)
            val where = "$what, $dpi dpi, print $print: $name, „${v.text}“"
            assertEquals("$where cut short", 0, layout.getEllipsisCount(layout.lineCount - 1))
            assertTrue("$where: ${layout.height} px high in ${v.height}", layout.height + v.totalPaddingTop + v.totalPaddingBottom <= v.height + 2 || v.isVerticalScrollBarEnabled)
            if (layout.lineCount == 1) assertTrue("$where cut off", layout.getLineWidth(0) <= v.width - v.totalPaddingLeft - v.totalPaddingRight + 1)
            // The text of a button moves within it, to stand in the middle; that is no place.
            val at = Rect(v.scrollX, v.scrollY, v.scrollX + v.width, v.scrollY + v.height).also { root.offsetDescendantRectToMyCoords(v, it) }
            assertTrue("$where sticks out at the side: $at of ${root.width}", at.left >= 0 && at.right <= root.width)
            if (v !is Button && v !is OneLine && v.parent !is TitleBar && v.id != R.id.page_title) continue
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                assertTrue("$where broken", v.text[end - 1].isWhitespace() || v.text[end - 1] == '-')
            }
        }
    }

    private fun main(tab: Int): MainActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also {
        it.findViewById<TabLayout>(R.id.tabs).getTabAt(tab)!!.select()
        idle()
    }

    private fun dialog(): View = ShadowDialog.getLatestDialog().also { idle() }.window!!.decorView

    @Test fun theListHasRoomInEveryTab() {
        entries()
        for (tab in 0..2) {
            val m = main(tab)
            assertWhole("tab $tab", m.window.decorView)
            val list = m.findViewById<ListView>(R.id.list)
            val all = m.window.decorView.height
            assertTrue("tab $tab, $dpi dpi, print $print: list ${list.height} of $all px", list.height >= all * .4f)
        }
    }

    private fun right(v: View, root: View): Int = Rect(0, 0, v.width, v.height).also { (root as ViewGroup).offsetDescendantRectToMyCoords(v, it) }.right

    /** Several entries are seen at once, also in large print; and the tabs, the blocks and the buttons end in one line. */
    @Test fun theListShowsSeveralEntriesInLine() {
        entries()
        val m = main(0)
        val root = m.window.decorView
        val list = m.findViewById<ListView>(R.id.list)
        val rows = (0 until list.childCount).map { list.getChildAt(it) }.filter { it.findViewById<View>(R.id.card) != null }
        val whole = rows.count { it.bottom <= list.height }
        val least = if (print < 1.2f) 5 else if (print < 1.5f) 2 else 1
        assertTrue("$dpi dpi, print $print: $whole entries of ${list.height} px", whole >= least)
        val edges = listOf(m.findViewById(R.id.from_file), if (print < 1.2f) m.findViewById(R.id.speak) else m.findViewById(R.id.from_file), rows[0].findViewById(R.id.card), m.findViewById<View>(R.id.tabs))
            .drop(1).map { right(it, root) }
        assertTrue("$dpi dpi, print $print: $edges", edges.max() - edges.min() <= 2)
        // "Up next" only where it fits beside the countdown, which alone says enough.
        val soon = rows[0].findViewById<View>(R.id.hero_countdown)
        val label = rows[0].findViewById<View>(R.id.hero_label)
        assertTrue(soon.isShown)
        assertEquals("$dpi dpi, print $print", print < 1.5f, label.isShown)
        if (label.isShown) assertTrue("$dpi dpi, print $print", label.top < soon.bottom && soon.top < label.bottom && label.right <= soon.left)
        // What is behind the days begins in one line too.
        assertEquals(1, rows.map { it.findViewById<View>(R.id.card).left }.distinct().size)
    }

    /** Held sideways, what there is to read stands beside its buttons, and both can be seen. */
    @Test fun sidewaysTheWordsStandBesideTheButtons() {
        val phone = PixelHome(dpi, 4).context(app, print).resources.configuration
        RuntimeEnvironment.setQualifiers("de-rDE-w${phone.screenHeightDp - 65}dp-h${phone.screenWidthDp - 41}dp-land-${dpi}dpi")
        RuntimeEnvironment.setFontScale(print)
        val model = PhotoModel().apply {
            stage = PhotoModel.Stage.NOTHING
            find = de.silvertax.merks.parse.PhotoFind("Rechnung", "Danke für Ihren Einkauf", emptyList(), text = "Danke für Ihren Einkauf")
        }
        val photo = Robolectric.buildActivity(PhotoActivity::class.java).setup(Bundle().also { model.save(it) }).get().also { idle() }
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        Prefs.setCompact(app, false)
        val record = Robolectric.buildActivity(RecordActivity::class.java).setup().get().also { idle() }
        for ((a, button) in listOf(photo to R.id.retake, record to R.id.stop)) {
            val root = a.window.decorView as ViewGroup
            fun at(id: Int) = a.findViewById<View>(id).let { v -> Rect(0, 0, v.width, v.height).also { root.offsetDescendantRectToMyCoords(v, it) } }
            val said = at(R.id.status)
            val tapped = at(button)
            val where = "${a.javaClass.simpleName}, $dpi dpi, print $print: $said, $tapped of ${root.width}x${root.height}"
            assertTrue(where, said.right <= tapped.left)
            assertTrue(where, said.height() > 0 && said.bottom <= root.height && tapped.bottom <= root.height)
            assertWhole("sideways, ${a.javaClass.simpleName}", root)
        }
        // And the details of an entry keep some room for what they say.
        entries()
        val e = Db(app).all().first { it.title.startsWith("Zahnarzt") }
        Robolectric.buildActivity(MainActivity::class.java, MainActivity.entryIntent(app, e.id)).setup()
        val sheet = dialog()
        val change = sheet.findViewById<View>(R.id.change_entry)
        val edit = sheet.findViewById<View>(R.id.edit_entry)
        assertTrue(change.isShown && edit.isShown)
        if (print < 1.5f) assertTrue("one line for the buttons", IntArray(2).also { change.getLocationInWindow(it) }[0] > IntArray(2).also { edit.getLocationInWindow(it) }[0])
    }

    /** The widgets on offer, and the ways to read the screen. */
    @Test fun theChoicesFit() {
        val picker = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        picker.wayToTheWidgets()!!.performClick()
        assertWhole("widgets", dialog())
        settings(SettingsActivity.Page.WIDGETS).findViewById<View>(R.id.row_screen).performClick()
        assertWhole("ways to read the screen", dialog())
    }

    /** A letter with several dates on a photo, and the notices above the list. */
    @Test fun thePhotoAndTheNoticesFit() {
        val model = PhotoModel().apply {
            stage = PhotoModel.Stage.REVIEW
            find = de.silvertax.merks.parse.PhotoFind("Physiotherapie", "Handtuch mitbringen", emptyList(), text = "x")
            dates += listOf(2L, 4L).map { de.silvertax.merks.parse.PhotoDate(today.plusDays(it), java.time.LocalTime.of(8, 15)) }
        }
        for (stage in listOf(PhotoModel.Stage.REVIEW, PhotoModel.Stage.NOTHING, PhotoModel.Stage.READING)) {
            model.stage = stage
            val a = Robolectric.buildActivity(PhotoActivity::class.java).setup(Bundle().also { model.save(it) }).get()
            idle()
            assertWhole("photo, $stage", a.window.decorView)
        }
        entries()
        shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(false)
        val m = main(0)
        assertTrue(m.findViewById<View>(R.id.remind_banner).isShown)
        assertWhole("notice", m.window.decorView)
    }

    @Test fun nothingYetFits() = assertWhole("welcome", Robolectric.buildActivity(MainActivity::class.java).setup().get().also { idle() }.window.decorView)

    @Test fun theFormsFit() {
        entries()
        for (title in listOf("Zahnarzt", "Geburtstag", "Glühbirne")) {
            val e = Db(app).all().first { it.title.startsWith(title) }
            val a = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get()
            idle()
            assertWhole(title, a.window.decorView)
            if (title == "Glühbirne") continue
            for (row in listOfNotNull(R.id.add_remind, if (title == "Geburtstag") R.id.row_born else R.id.row_repeat)) {
                a.findViewById<View>(row).performClick()
                assertWhole("$title, dialog", dialog())
                ShadowDialog.getLatestDialog().dismiss()
            }
        }
        for (taking in Taking.entries) assertWhole("new, $taking", Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app, taking)).setup().get().also { idle() }.window.decorView)
        assertWhole("settings", settings().also { idle() }.window.decorView)
        for (page in SettingsActivity.Page.entries) assertWhole("settings, $page", settings(page).also { idle() }.window.decorView)
    }

    private fun edit(e: Entry) = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get().also { idle() }

    /** Everything a form can hold: an end, days on end, times of its own, another appointment at that time, an age. */
    @Test fun theFullFormsFit() {
        entries()
        val day = today.plusDays(23)
        val party = Store.save(app, Parsed(Kind.APPOINTMENT, "Sommerfest", day.atTime(14, 30), day.atTime(17, 0), false), "x", note = "Kuchen mitbringen")
        val holiday = Store.save(app, Parsed(Kind.APPOINTMENT, "Urlaub", day.atStartOfDay(), day.plusDays(300).atStartOfDay(), true), "x")
        val birthday = Store.saveBirthdays(app, "Oma Hildegard 30. September 1946").single()
        for (e in listOf(party, holiday, birthday)) assertWhole("full, ${e.title}", edit(e).window.decorView)
        assertWhole("own times", edit(party).also { it.setRemind(listOf(14 * 1440, 1440, 60)); it.setDay(today.plusDays(1)); it.setTime(java.time.LocalTime.of(10, 0)); idle() }.window.decorView)
        val new = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup().get()
        for (typed in listOf("Morgen um 10 Uhr Zahnarzt", "Morgen um 10 Zahnarzt und um 14 Uhr Friseur", "Was steht morgen an?")) {
            new.findViewById<android.widget.EditText>(R.id.edit_text).setText(typed)
            idle()
            assertWhole(typed, new.window.decorView)
        }
    }

    /** Each symbol stands beside the first line of its row, and the two times below each other, at the end of theirs. */
    @Test fun theRowsOfTheFormLineUp() {
        entries()
        val day = today.plusDays(23)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Sommerfest", day.atTime(14, 30), day.atTime(17, 0), false), "x", note = "Kuchen mitbringen und an die Getränke für die Kinder denken")
        val oma = Store.saveBirthdays(app, "Oma Hildegard 30. September").single()
        for (a in listOf(edit(e), edit(oma))) {
            val form = a.findViewById<ViewGroup>(R.id.form)
            var seen = 0
            for (row in views(form).filterIsInstance<IconRow>().filter { it.isShown }) {
                val icon = row.getChildAt(0)
                if (icon.visibility != View.VISIBLE) continue
                val words = views(row).filterIsInstance<TextView>().first { it.isShown }
                val line = words.totalPaddingTop + (words.layout.getLineTop(0) + words.layout.getLineBottom(0)) / 2
                val at = Rect(0, line, 0, line).also { row.offsetDescendantRectToMyCoords(words, it) }
                assertEquals("$dpi dpi, print $print: symbol beside „${words.text}“", at.top.toFloat(), icon.top + icon.height / 2f, 1.5f)
                seen++
            }
            assertTrue("$seen symbols", seen >= 4)
        }
        val a = edit(e)
        val form = a.findViewById<ViewGroup>(R.id.form)
        fun end(id: Int): Int = a.findViewById<View>(id).let { v -> Rect(0, 0, v.width, v.height).also { form.offsetDescendantRectToMyCoords(v, it) }.right }
        assertEquals(end(R.id.time_value), end(R.id.end_value))
        assertTrue(end(R.id.remove_end) <= form.width)
    }

    @Test fun theDetailsFit() {
        entries()
        for (title in listOf("Zahnarzt", "Geburtstag", "Glühbirne")) {
            val e = Db(app).all().first { it.title.startsWith(title) }
            Robolectric.buildActivity(MainActivity::class.java, MainActivity.entryIntent(app, e.id)).setup()
            assertWhole("details of $title", dialog())
        }
    }

    /** Speaking, small and on the whole screen: what is heard, the buttons, and what was saved. */
    @Test fun speakingFits() {
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        fun heard(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        for (small in listOf(true, false)) {
            Prefs.setCompact(app, small)
            val a: Activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnPartialResults(heard("Am Montag um 10 Zahnarzt bei Doktor Mustermann"))
            idle()
            assertWhole("speaking, small: $small", a.window.decorView)
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(heard("Am Montag um 10 Zahnarzt bei Doktor Mustermann"))
            // The pause to think is over.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            val until = System.currentTimeMillis() + 5000
            while (!a.findViewById<View>(R.id.undo).isShown && System.currentTimeMillis() < until) {
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertTrue(a.findViewById<View>(R.id.undo).isShown || a.isFinishing)
            if (!a.isFinishing) assertWhole("saved, small: $small", a.window.decorView)
        }
    }
}
