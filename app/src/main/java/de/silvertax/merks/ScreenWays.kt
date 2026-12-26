package de.silvertax.merks

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity

/**
 * "Appointments from the screen" in the settings: the ways there are on this phone and in this version. Each says
 * how it goes; one that is set up has a tick, any other says what it takes, with an arrow to the page of the system
 * where that is.
 */
class ScreenWays(private val activity: AppCompatActivity) {
    /** [todo]: what there is to set up first, null for nothing; [open]: where that is. */
    private class Way(val icon: Int, val title: Int, val text: Int, val todo: Int?, val ready: Boolean, val open: List<Intent>)

    fun show(rows: ViewGroup) {
        val a = activity
        val ways = buildList {
            add(Way(R.drawable.ic_share, R.string.screen_way_share, R.string.screen_way_share_text, null, true, emptyList()))
            if (ScreenSearch.assistantAvailable(a)) {
                add(Way(R.drawable.ic_power, R.string.screen_way_assistant, R.string.screen_way_assistant_text, R.string.screen_way_assistant_todo, ScreenSearch.isAssistant(a), ScreenSearch.assistantSettings()))
            }
            if (ScreenSearch.shortcutAvailable(a)) {
                add(Way(R.drawable.ic_accessibility, R.string.screen_way_shortcut, R.string.screen_way_shortcut_text, R.string.screen_way_shortcut_todo, ScreenSearch.shortcutOn(a), ScreenSearch.shortcutSettings(a)))
            }
            val bar = ScreenSearch.routedHere(a) && ScreenSearch.switchedOn(a) != false
            add(Way(R.drawable.ic_touch, R.string.screen_way_bar, R.string.screen_way_bar_text, R.string.screen_way_bar_todo, bar, listOf(Intent(Intent.ACTION_VIEW, Uri.parse(ScreenSearch.GUIDE_URL)))))
        }
        rows.removeAllViews()
        for (w in ways) {
            val row = SettingRow(a).apply {
                symbol(w.icon)
                title = a.getString(w.title)
                hint(listOfNotNull(w.text, w.todo.takeIf { !w.ready }).joinToString(" ") { a.getString(it) })
                if (w.ready) sign(R.drawable.ic_check) else sign(R.drawable.ic_chevron_right, pale = true)
                // The tick in words, for a screen reader.
                if (w.ready) contentDescription = "$title. $text ${a.getString(R.string.screen_way_ready)}"
                if (w.open.isNotEmpty()) setOnClickListener { open(w.open) } else isFocusable = true
            }
            rows.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    /** The first of [pages] the phone has. */
    private fun open(pages: List<Intent>) {
        for (page in pages) {
            try {
                activity.startActivity(page)
                return
            } catch (e: ActivityNotFoundException) {
                // The next one.
            } catch (e: SecurityException) {
                // The next one.
            }
        }
    }
}
