package de.silvertax.merks

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/**
 * AppCompat keeps every screen it has seen in a static list and rebuilds them all when the theme or
 * the language changes. Screens left over from earlier tests are in that list too until the garbage
 * collector gets to them, and rebuilding such a dead screen breaks the simulation ("synchronization
 * barrier token") – sometimes, depending on the collector. Tests that switch the theme forget the
 * leftovers first.
 */
object TestScreens {
    fun forgetLeftovers() {
        val lock = AppCompatDelegate::class.java.getDeclaredField("sActivityDelegatesLock").apply { isAccessible = true }.get(null)
        val screens = AppCompatDelegate::class.java.getDeclaredField("sActivityDelegates").apply { isAccessible = true }.get(null)
        synchronized(lock!!) { (screens as MutableCollection<*>).clear() }
    }
}

/** The settings, or one page of them. */
internal fun settings(page: SettingsActivity.Page? = null): SettingsActivity =
    Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(RuntimeEnvironment.getApplication(), page)).setup().get()

/** A row of the settings. */
internal fun Activity.row(id: Int): SettingRow = findViewById(id)

/** What the line below the name of a row says. */
internal fun Activity.says(id: Int): String = row(id).text.toString()

/** What the form for an entry says about when it reminds: a line for each time, none when it does not. */
internal fun EditActivity.reminders(): List<String> {
    val rows = findViewById<ViewGroup>(R.id.remind_rows)
    return if (!rows.isShown) emptyList() else (0 until rows.childCount).map { rows.getChildAt(it).findViewById<TextView>(R.id.remind_value).text.toString() }
}

/** What stands below the text of the form: how it will be saved, or what it lacks; null for nothing. */
internal fun EditActivity.below(): String? = findViewById<TextView>(R.id.edit_below).run { if (visibility == View.VISIBLE) text.toString() else null }

/** The cross beside the reminder [name] on the form. */
internal fun EditActivity.takeOffReminder(name: String) {
    val rows = findViewById<ViewGroup>(R.id.remind_rows)
    (0 until rows.childCount).map { rows.getChildAt(it) }.single { it.findViewById<TextView>(R.id.remind_value).text.toString() == name }
        .findViewById<View>(R.id.remove_remind).performClick()
}
