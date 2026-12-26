package de.silvertax.merks

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.PhotoReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate
import java.time.LocalDateTime
import com.google.android.material.R as M

/** For people who see little, or nothing: everything to tap has a name to be read out, and text stands out from what is behind it. */
@RunWith(RobolectricTestRunner::class)
class AccessibleTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        TestScreens.forgetLeftovers()
        Prefs.setLang(app, "de")
        Prefs.setAskedPermissions(app)
    }

    // ---------- Names ----------

    private fun name(v: View): String? {
        v.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        if (v is TextView) return (v.text?.toString()?.takeIf { it.isNotBlank() } ?: v.hint?.toString())?.takeIf { it.isNotBlank() }
        if (v is ViewGroup) for (i in 0 until v.childCount) name(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun nameless(v: View, out: MutableList<String> = mutableListOf()): List<String> {
        if (v.visibility != View.VISIBLE) return out
        val id = runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("?")
        // A switch whose row speaks for it is not met on its own.
        val met = v.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // What is beside a sheet closes it; Android names that itself.
        if (met && v.isClickable && v.isEnabled && id != "touch_outside" && name(v) == null) out += "${v.javaClass.simpleName} $id"
        if (v is ViewGroup) for (i in 0 until v.childCount) nameless(v.getChildAt(i), out)
        return out
    }

    private fun check(where: String, v: View) {
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(where, emptyList<String>(), nameless(v))
    }

    @Test fun everythingToTapHasAName() {
        val day = LocalDate.now().plusDays(2)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", day.atTime(10, 0), day.atTime(11, 0), false), "x", note = "Karte")
        Store.save(app, Parsed(Kind.NOTE, "Milch", null, null, false), "x")
        Store.save(app, Store.asBirthday(app, Parsed(Kind.APPOINTMENT, "Anna", day.atStartOfDay(), null, true))!!, "x")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val tabs = main.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs)
        for (i in 0 until tabs.tabCount) {
            tabs.getTabAt(i)!!.select()
            check("tab $i", main.window.decorView)
        }
        tabs.getTabAt(0)!!.select()
        main.findViewById<View>(R.id.month_toggle).performClick()
        check("month", main.window.decorView)
        main.findViewById<View>(R.id.month_toggle).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val list = main.findViewById<ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        check("sheet", ShadowDialog.getLatestDialog().window!!.decorView)
        for (entry in Db(app).all()) check("edit ${entry.title}", Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, entry.id)).setup().get().window.decorView)
        for (taking in Taking.entries) check("write $taking", Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app, taking)).setup().get().window.decorView)
        check("settings", settings().window.decorView)
        for (page in SettingsActivity.Page.entries) check("settings $page", settings(page).window.decorView)
        val model = PhotoModel().apply {
            stage = PhotoModel.Stage.REVIEW
            find = PhotoReader.read("Ihre Termine: 14.01.2027 um 9:30 Uhr, 21.01.2027 um 10:15 Uhr", LocalDateTime.now(), false)
            dates += find!!.dates
        }
        val photo = Robolectric.buildActivity(PhotoActivity::class.java).setup(Bundle().also { model.save(it) }).get()
        check("photo", photo.window.decorView)
        // Read out, a tick says which date it belongs to.
        val picks = mutableListOf<String>()
        fun find(v: View) {
            if (v.id == R.id.date_pick) picks += v.contentDescription.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))
        }
        find(photo.window.decorView)
        assertEquals(listOf("Donnerstag, 14. Januar 2027, 09:30 Uhr", "Donnerstag, 21. Januar 2027, 10:15 Uhr"), picks)
    }

    // ---------- Colours ----------

    /** Every colour of text on what it stands on, in every accent colour, light, dark and black: at least 4.5 to 1. */
    @Test fun textStandsOutInEveryColour() {
        for (dark in listOf(false, true)) for (oled in listOf(false, true)) for (accent in Appearance.ACCENTS) {
            if (oled && !dark) continue
            Prefs.setAccent(app, accent)
            Prefs.setOled(app, oled)
            RuntimeEnvironment.setQualifiers(if (dark) "+night" else "+notnight")
            val theme = android.view.ContextThemeWrapper(app, R.style.Theme_Merks).theme
            Appearance.style(theme, app, dark)
            fun color(attr: Int) = TypedValue().also { check(theme.resolveAttribute(attr, it, true)) }.data
            // The last one: the tiles of the settings.
            val behind = listOf(android.R.attr.colorBackground, M.attr.colorSurfaceContainerLowest, M.attr.colorSurfaceContainerLow, RowGroup.ground(app, dark))
            val pairs = behind.flatMap { b -> listOf(M.attr.colorOnSurface, M.attr.colorOnSurfaceVariant, M.attr.colorPrimary, M.attr.colorError).map { it to b } } + listOf(
                M.attr.colorOnPrimary to M.attr.colorPrimary,
                M.attr.colorOnPrimaryContainer to M.attr.colorPrimaryContainer,
                M.attr.colorOnSecondaryContainer to M.attr.colorSecondaryContainer,
                M.attr.colorOnError to M.attr.colorError,
                // The bar with "Undo".
                M.attr.colorOnSurfaceInverse to M.attr.colorSurfaceInverse,
                M.attr.colorPrimaryInverse to M.attr.colorSurfaceInverse,
            )
            for ((text, ground) in pairs) {
                val ratio = ColorUtils.calculateContrast(color(text), color(ground))
                assertTrue("$accent dark=$dark oled=$oled ${name(text)} on ${name(ground)}: $ratio", ratio >= 4.5)
            }
            val w = WidgetTheme.colors(app, dark, accent)
            for ((what, text, ground) in listOf(
                Triple("text", w.onSurface, w.surface), Triple("small", w.onSurfaceVariant, w.surface), Triple("accent", w.accent, w.surface),
                Triple("button", w.onPrimary, w.primary), Triple("tonal", w.onTonal, w.tonal), Triple("amber", w.onAmber, w.amber),
            )) {
                val ratio = ColorUtils.calculateContrast(text, ground)
                assertTrue("$accent dark=$dark oled=$oled widget $what: $ratio", ratio >= 4.5)
            }
        }
    }

    private fun name(attr: Int) = app.resources.getResourceEntryName(attr)
}
