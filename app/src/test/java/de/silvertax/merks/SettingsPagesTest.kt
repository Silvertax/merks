package de.silvertax.merks

import android.accounts.AccountManager
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The settings: a first page with nothing but names, and behind each of them the settings themselves. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de-rDE-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsPagesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @After fun nothingFound() = Prefs.setFoundUpdate(app, null)

    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun SettingsActivity.row(page: SettingsActivity.Page): SettingRow? = findViewById<View>(R.id.settings_root).findViewWithTag(page)
    private fun SettingsActivity.about(page: SettingsActivity.Page): String = row(page)!!.text.toString()
    private fun SettingsActivity.heading() = findViewById<MaterialToolbar>(R.id.toolbar).title.toString()

    @Test fun firstOnlyTheNames() {
        val first = settings()
        assertEquals("Einstellungen", first.heading())
        val names = SettingsActivity.Page.entries.mapNotNull { first.row(it) }.map { it.title.toString() }
        assertEquals(listOf("Darstellung", "Widgets und Schnellstart", "Sprechen", "Erinnerungen", "Kalender", "KI", "Sichern") + listOf("Updates").filter { Updater.available }, names)
        // Nothing to set here yet.
        val all = views(first.window.decorView)
        assertTrue(all.none { it is CompoundButton || it is EditText })
        // All of them at a glance, on a phone with the usual sizes.
        val scroll = first.findViewById<View>(R.id.settings_scroll)
        assertTrue("${first.findViewById<View>(R.id.settings_root).height} in ${scroll.height}", first.findViewById<View>(R.id.settings_root).height <= scroll.height)
    }

    /** A tap on a name opens its page, under that name, and there is what belongs to it and nothing else. */
    @Test fun behindEachNameItsPage() {
        val belongs = mapOf(
            SettingsActivity.Page.LOOK to listOf(R.id.row_language, R.id.row_theme, R.id.row_accent, R.id.row_oled, R.id.row_mascot),
            SettingsActivity.Page.WIDGETS to listOf(R.id.row_widgets, R.id.row_tile, R.id.row_screen),
            SettingsActivity.Page.SPEAKING to listOf(R.id.row_pause, R.id.row_compact),
            SettingsActivity.Page.REMINDERS to listOf(R.id.row_leads, R.id.row_birthday_leads, R.id.row_birthday_time, R.id.row_next_up),
            SettingsActivity.Page.CALENDAR to listOf(R.id.row_own_calendar, R.id.row_import),
            SettingsActivity.Page.AI to listOf(R.id.row_ai, R.id.api_key, R.id.model, R.id.row_test),
            SettingsActivity.Page.BACKUP to listOf(R.id.backup_save, R.id.backup_restore),
            SettingsActivity.Page.UPDATES to listOf(R.id.check_updates, R.id.row_auto_updates),
        )
        val first = settings()
        for (page in SettingsActivity.Page.entries) {
            val row = first.row(page) ?: continue
            row.performClick()
            val opened = shadowOf(first).nextStartedActivity
            assertEquals(SettingsActivity::class.java.name, opened.component!!.className)
            val screen = Robolectric.buildActivity(SettingsActivity::class.java, opened).setup().get()
            assertEquals(row.title.toString(), screen.heading())
            assertEquals(screen.heading(), screen.title.toString())
            for ((of, ids) in belongs) for (id in ids) {
                val there = screen.findViewById<View>(id)
                val name = app.resources.getResourceEntryName(id)
                if (of == page) assertTrue("$name on $page", there != null && there.isShown) else assertEquals("$name on $page", null, there)
            }
            // The arrow leads back.
            val bar = screen.findViewById<MaterialToolbar>(R.id.toolbar)
            views(bar).first { it is android.widget.ImageButton }.performClick()
            assertTrue(screen.isFinishing)
        }
    }

    /** Below the name is what is behind it; the AI and the updates say how they stand. */
    @Test fun theNamesSayWhatIsBehindThem() {
        val none = settings()
        assertEquals("Sprache, Design, Farbe, Maskottchen", none.about(SettingsActivity.Page.LOOK))
        assertEquals("Freiwillig, zum besseren Verstehen", none.about(SettingsActivity.Page.AI))
        Prefs.setApiKey(app, "sk-ant-test")
        assertEquals("Eingeschaltet", settings().about(SettingsActivity.Page.AI))
        Prefs.setAiStatus(app, false, "x")
        assertEquals("Die letzte Anfrage hat nicht geklappt", settings().about(SettingsActivity.Page.AI))
        Prefs.setAiStatus(app, true, null)
        assertEquals("Eingeschaltet", settings().about(SettingsActivity.Page.AI))
        if (!Updater.available) return
        assertEquals("Version ${Updater.currentVersion(app)}", none.about(SettingsActivity.Page.UPDATES))
        Prefs.setFoundUpdate(app, Updater.Info("v9.0.0", "https://example.org"))
        val newer = settings()
        assertEquals("Version 9.0.0 ist verfügbar", newer.about(SettingsActivity.Page.UPDATES))
        val line = newer.row(SettingsActivity.Page.UPDATES)!!.findViewById<TextView>(R.id.row_line)
        assertEquals(MaterialColors.getColor(line, com.google.android.material.R.attr.colorPrimary), line.currentTextColor)
    }

    /** Coming back from a page, the first one says what was changed there. */
    @Test fun whatWasChangedShowsOnTheWayBack() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app)).setup()
        assertEquals("Freiwillig, zum besseren Verstehen", c.get().about(SettingsActivity.Page.AI))
        c.pause()
        val ai = Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app, SettingsActivity.Page.AI)).setup()
        ai.get().findViewById<EditText>(R.id.api_key).setText("sk-ant-test")
        ai.pause()
        c.resume()
        assertEquals("Eingeschaltet", c.get().about(SettingsActivity.Page.AI))
        assertEquals("sk-ant-test", Prefs.apiKey(app))
    }

    /** Ways straight to a page: "Add account" in the phone's settings leads to the calendar. */
    @Test fun theAccountLeadsToTheCalendar() {
        val service = Robolectric.buildService(MerksAccountService::class.java).create().get()
        val authenticator = service.javaClass.getDeclaredMethod("getAuthenticator").apply { isAccessible = true }.invoke(service) as android.accounts.AbstractAccountAuthenticator
        @Suppress("DEPRECATION")
        val next = authenticator.addAccount(null, null, null, null, null).getParcelable<Intent>(AccountManager.KEY_INTENT)!!
        val screen = Robolectric.buildActivity(SettingsActivity::class.java, next).setup().get()
        assertEquals("Kalender", screen.heading())
        assertNotNull(screen.findViewById<View>(R.id.row_own_calendar))
    }

    /** The rows of a group stand on tiles: rounder at the ends of the group than between, and none for what is hidden. */
    @Test fun rowsOnTiles() {
        val screen = settings(SettingsActivity.Page.LOOK)
        val row = screen.findViewById<View>(R.id.row_language)
        val group = row.parent as RowGroup
        val picture = Bitmap.createBitmap(group.width, group.height, Bitmap.Config.ARGB_8888).also { group.draw(Canvas(it)) }
        fun tile(x: Int, y: Int) = picture.getPixel(x, y) ushr 24 == 255
        val step = (4 * app.resources.displayMetrics.density).toInt()
        assertTrue(!tile(step, step) && tile(group.width / 2, step))
        // The next one begins with a slight corner only, after a small gap.
        val theme = screen.findViewById<View>(R.id.row_theme)
        assertTrue(theme.top > row.bottom)
        assertTrue(tile(step, theme.top + step))
        val last = screen.findViewById<View>(R.id.row_oled)
        assertTrue(!tile(step, last.bottom - step) && tile(group.width / 2, last.bottom - step))
        assertNotEquals(0, picture.getPixel(group.width / 2, row.height / 2))

        // Without a mascot its second row is hidden, and the first one is round at both ends.
        val mascot = screen.findViewById<View>(R.id.row_mascot)
        val other = mascot.parent as RowGroup
        assertEquals(View.GONE, screen.findViewById<View>(R.id.row_mascot_widget).visibility)
        assertEquals(other.height, mascot.height)
        val alone = Bitmap.createBitmap(other.width, other.height, Bitmap.Config.ARGB_8888).also { other.draw(Canvas(it)) }
        assertEquals(0, alone.getPixel(step, alone.height - step) ushr 24)
    }

    // ---------- The rows ----------

    /** A row with a switch is one thing: a tap anywhere on it turns it, and a screen reader has its name and its state at once. */
    @Test fun aRowSpeaksForItsSwitch() {
        val row = settings(SettingsActivity.Page.SPEAKING).row(R.id.row_compact)
        fun node() = AccessibilityNodeInfo.obtain().also { row.onInitializeAccessibilityNodeInfo(it) }
        assertEquals("android.widget.Switch", node().className)
        assertTrue(node().isCheckable && node().isChecked && Prefs.compact(app))
        row.performClick()
        assertFalse(node().isChecked || Prefs.compact(app))
        val switch = views(row).single { it is CompoundButton }
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, switch.importantForAccessibility)
        assertFalse(switch.isFocusable)
        // Set by the screen itself, nobody is asked anything.
        var told = 0
        row.turns(true) { told++ }
        row.isOn = false
        assertEquals(0, told)
        row.performClick()
        assertEquals(1, told)
        assertTrue(row.isOn)
        // Others are no switch.
        val other = AccessibilityNodeInfo.obtain().also { settings(SettingsActivity.Page.LOOK).row(R.id.row_language).onInitializeAccessibilityNodeInfo(it) }
        assertFalse(other.isCheckable)
    }

    /** All rows of a page begin alike: with their symbols, or in large print none of them; and the notes begin with their words. */
    @Test fun theWordsOfAPageAreInLine() {
        for ((width, print, symbols) in listOf(Triple(411, 1f, true), Triple(411, 1.3f, true), Triple(346, 1.3f, false), Triple(320, 2f, false))) {
            RuntimeEnvironment.setQualifiers("de-rDE-w${width}dp-h780dp")
            RuntimeEnvironment.setFontScale(print)
            for (page in SettingsActivity.Page.entries) {
                val screen = settings(page)
                val root = screen.findViewById<ViewGroup>(R.id.settings_root)
                fun left(v: View) = Rect().also { root.offsetDescendantRectToMyCoords(v, it) }.left
                val rows = views(root).filterIsInstance<SettingRow>().filter { it.isShown }
                assertTrue("$page", rows.isNotEmpty())
                val words = rows.map { it.findViewById<View>(R.id.row_words) } + views(root).filterIsInstance<SettingNote>().map { it.findViewById(R.id.note_text) }
                assertEquals("$page, $width dp, print $print", 1, words.map { left(it) }.distinct().size)
                for (r in rows) assertEquals("$page, $width dp, print $print: ${r.title}", symbols, r.getChildAt(0).isShown)
            }
            // The first page has no switches and room for its symbols longer.
            assertEquals(print < 2f, settings().row(SettingsActivity.Page.LOOK)!!.getChildAt(0).isShown)
        }
    }

    /** With mixed colours the rows have one each, as the buttons on the main screen. */
    @Test fun mixedColoursOnTheRows() {
        fun grounds() = SettingsActivity.Page.entries.mapNotNull { settings().row(it) }.map { it.findViewById<View>(R.id.row_symbol).backgroundTintList!!.defaultColor }
        assertEquals(1, grounds().distinct().size)
        Prefs.setMixedAccents(app, listOf(Appearance.RED, Appearance.BLUE, Appearance.GREEN))
        Prefs.setAccent(app, Appearance.MIXED)
        assertEquals(3, grounds().distinct().size)
        // The colour chosen stands in front of its row: a disc with a slice for each.
        val picture = Bitmap.createBitmap(90, 90, Bitmap.Config.ARGB_8888)
        Disc(listOf(Color.RED, Color.BLUE)).apply { setBounds(0, 0, 90, 90) }.draw(Canvas(picture))
        assertEquals(listOf(Color.RED, Color.BLUE, Color.TRANSPARENT), listOf(70 to 45, 20 to 45, 2 to 2).map { (x, y) -> picture.getPixel(x, y) })
        assertFalse(settings(SettingsActivity.Page.LOOK).row(R.id.row_accent).findViewById<View>(R.id.row_symbol).isShown)
    }

    /** The slider begins and ends with the words above it. */
    @Test fun theSliderIsInLineWithTheWords() {
        val screen = settings(SettingsActivity.Page.SPEAKING)
        val slider = screen.findViewById<Slider>(R.id.pause_slider)
        val words = slider.parent as View
        val track = slider.trackSidePadding - slider.trackHeight / 2
        assertEquals(0, slider.left + track)
        assertEquals(words.width, slider.right - track)
    }

    // ---------- How it stands with the AI ----------

    @Test fun theAiSaysHowItStands() {
        fun row() = settings(SettingsActivity.Page.AI).row(R.id.row_ai)
        fun colour(r: SettingRow) = r.findViewById<TextView>(R.id.row_line).currentTextColor
        fun colour(attr: Int) = MaterialColors.getColor(row(), attr)
        assertEquals("KI ist aus", row().title.toString())
        assertTrue(row().text.startsWith("Klare Angaben versteht Merks auch so."))
        Prefs.setApiKey(app, "sk-ant-test")
        assertEquals("KI ist an" to "Noch nicht benutzt", row().run { title.toString() to text.toString() })
        Prefs.setAiStatus(app, true, null)
        assertTrue(row().text.endsWith("hat geklappt."))
        assertEquals(colour(com.google.android.material.R.attr.colorOnSurfaceVariant), colour(row()))
        Prefs.setAiStatus(app, false, "Der Schlüssel stimmt nicht.")
        assertEquals("KI klappt gerade nicht", row().title.toString())
        assertTrue(row().text.endsWith("\nDer Schlüssel stimmt nicht."))
        assertEquals(colour(androidx.appcompat.R.attr.colorError), colour(row()))
    }

    /** Without a key there is nothing to test, and it says so where the state stands. */
    @Test fun testingNeedsAKey() {
        val screen = settings(SettingsActivity.Page.AI)
        screen.row(R.id.row_test).performClick()
        assertEquals("KI ist aus" to "Zum Testen bitte erst einen Schlüssel eintragen.", screen.row(R.id.row_ai).run { title.toString() to text.toString() })
        assertTrue(screen.row(R.id.row_test).isEnabled)
    }
}
