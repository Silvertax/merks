package de.silvertax.merks

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import androidx.core.widget.TextViewCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * "Appointments from the screen" in the settings: the ways there are on this phone and in this version,
 * each saying whether it is set up, and a tap takes to the page of the system where it is set up.
 */
class ScreenWays(private val activity: AppCompatActivity) {
    private class Way(val icon: Int, val title: Int, val text: Int, val ready: Boolean, val open: List<Intent>)

    fun show() {
        val a = activity
        val ways = buildList {
            add(Way(R.drawable.ic_share, R.string.screen_way_share, R.string.screen_way_share_text, true, emptyList()))
            if (ScreenSearch.assistantAvailable(a)) {
                add(Way(R.drawable.ic_power, R.string.screen_way_assistant, R.string.screen_way_assistant_text, ScreenSearch.isAssistant(a), ScreenSearch.assistantSettings()))
            }
            if (ScreenSearch.shortcutAvailable(a)) {
                add(Way(R.drawable.ic_accessibility, R.string.screen_way_shortcut, R.string.screen_way_shortcut_text, ScreenSearch.shortcutOn(a), ScreenSearch.shortcutSettings(a)))
            }
            val bar = ScreenSearch.routedHere(a) && ScreenSearch.switchedOn(a) != false
            add(Way(R.drawable.ic_touch, R.string.screen_way_bar, R.string.screen_way_bar_text, bar, listOf(Intent(Intent.ACTION_VIEW, Uri.parse(ScreenSearch.GUIDE_URL)))))
        }
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val rows = RowGroup(a).apply {
            id = R.id.screen_ways
            over = true
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 6, pad, pad / 2)
            addView(TextView(a).apply {
                setText(R.string.screen_ways_intro)
                // In line with the title above it.
                setPadding(pad / 2, 0, pad / 2, pad * 3 / 4)
                val look = android.util.TypedValue()
                a.theme.resolveAttribute(com.google.android.material.R.attr.textAppearanceBodyMedium, look, true)
                TextViewCompat.setTextAppearance(this, look.resourceId)
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
            addView(rows)
        }
        val dialog = MaterialAlertDialogBuilder(a)
            .setTitle(R.string.settings_screen)
            .setView(NestedScrollView(a).apply { addView(box) })
            .setPositiveButton(android.R.string.ok, null)
            .create()
        for (w in ways) {
            val row = a.layoutInflater.inflate(R.layout.item_widget_choice, rows, false)
            row.findViewById<ImageView>(R.id.choice_icon).setImageResource(w.icon)
            row.findViewById<TextView>(R.id.choice_title).setText(w.title)
            val state = when {
                w.ready -> a.getString(R.string.screen_way_ready)
                w.open.isNotEmpty() -> a.getString(R.string.screen_way_set_up)
                else -> ""
            }
            val text = listOf(a.getString(w.text), state).filter { it.isNotEmpty() }.joinToString(" ")
            row.findViewById<TextView>(R.id.choice_text).text = text
            row.findViewById<ImageView>(R.id.choice_add).apply {
                // A tick for what works; a plus for what can be set up.
                setImageResource(if (w.ready) R.drawable.ic_check else R.drawable.ic_add)
                visibility = if (w.ready || w.open.isNotEmpty()) View.VISIBLE else View.GONE
            }
            row.contentDescription = a.getString(w.title) + ". " + text
            if (w.open.isNotEmpty()) {
                row.setOnClickListener {
                    dialog.dismiss()
                    open(w.open)
                }
            } else {
                row.isClickable = false
                row.isFocusable = false
            }
            rows.addView(row)
        }
        dialog.open()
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
