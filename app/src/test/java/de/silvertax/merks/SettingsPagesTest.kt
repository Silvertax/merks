package de.silvertax.merks

import android.accounts.AccountManager
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import org.junit.After
import org.junit.Assert.assertEquals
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
    private fun SettingsActivity.row(page: SettingsActivity.Page): View? = findViewById<View>(R.id.settings_root).findViewWithTag(page)
    private fun SettingsActivity.about(page: SettingsActivity.Page) = row(page)!!.findViewById<TextView>(R.id.page_about)
    private fun SettingsActivity.heading() = findViewById<MaterialToolbar>(R.id.toolbar).title.toString()

    @Test fun firstOnlyTheNames() {
        val first = settings()
        assertEquals("Einstellungen", first.heading())
        val names = SettingsActivity.Page.entries.mapNotNull { first.row(it) }.map { it.findViewById<TextView>(R.id.page_title).text.toString() }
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
            SettingsActivity.Page.CALENDAR to listOf(R.id.row_own_calendar, R.id.row_show_others, R.id.row_import),
            SettingsActivity.Page.AI to listOf(R.id.api_key, R.id.model, R.id.ai_status, R.id.test, R.id.save),
            SettingsActivity.Page.BACKUP to listOf(R.id.backup_save, R.id.backup_restore),
            SettingsActivity.Page.UPDATES to listOf(R.id.update_state, R.id.check_updates, R.id.row_auto_updates),
        )
        val first = settings()
        for (page in SettingsActivity.Page.entries) {
            val row = first.row(page) ?: continue
            row.performClick()
            val opened = shadowOf(first).nextStartedActivity
            assertEquals(SettingsActivity::class.java.name, opened.component!!.className)
            val screen = Robolectric.buildActivity(SettingsActivity::class.java, opened).setup().get()
            assertEquals(row.findViewById<TextView>(R.id.page_title).text.toString(), screen.heading())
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
        assertEquals("Sprache, Design, Farbe, Maskottchen", none.about(SettingsActivity.Page.LOOK).text.toString())
        assertEquals("Freiwillig, zum besseren Verstehen", none.about(SettingsActivity.Page.AI).text.toString())
        Prefs.setApiKey(app, "sk-ant-test")
        assertEquals("Eingeschaltet", settings().about(SettingsActivity.Page.AI).text.toString())
        Prefs.setAiStatus(app, false, "x")
        assertEquals("Die letzte Anfrage hat nicht geklappt", settings().about(SettingsActivity.Page.AI).text.toString())
        Prefs.setAiStatus(app, true, null)
        assertEquals("Eingeschaltet", settings().about(SettingsActivity.Page.AI).text.toString())
        if (!Updater.available) return
        assertEquals("Version ${Updater.currentVersion(app)}", none.about(SettingsActivity.Page.UPDATES).text.toString())
        Prefs.setFoundUpdate(app, Updater.Info("v9.0.0", "https://example.org"))
        val newer = settings().about(SettingsActivity.Page.UPDATES)
        assertEquals("Version 9.0.0 ist da.", newer.text.toString())
        assertEquals(MaterialColors.getColor(newer, com.google.android.material.R.attr.colorPrimary), newer.currentTextColor)
    }

    /** Coming back from a page, the first one says what was changed there. */
    @Test fun whatWasChangedShowsOnTheWayBack() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app)).setup()
        assertEquals("Freiwillig, zum besseren Verstehen", c.get().about(SettingsActivity.Page.AI).text.toString())
        c.pause()
        val ai = Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app, SettingsActivity.Page.AI)).setup()
        ai.get().findViewById<EditText>(R.id.api_key).setText("sk-ant-test")
        ai.pause()
        c.resume()
        assertEquals("Eingeschaltet", c.get().about(SettingsActivity.Page.AI).text.toString())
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
}
