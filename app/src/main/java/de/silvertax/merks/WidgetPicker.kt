package de.silvertax.merks

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * "Put on the home screen": what there is, as cards to tap (everything on one card, or each on its own:
 * the buttons to speak, to photograph and to read a file, and what comes next), and asking the home
 * screen to add the one picked. From the main screen and from the settings.
 */
class WidgetPicker(private val activity: AppCompatActivity) {
    // Set when another screen comes to the front, e.g. the home screen's "add widget?" question.
    private var paused = false

    init {
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) paused = true })
    }

    private class Choice(val icon: Int, val name: String, val text: Int, val provider: Class<*>)

    fun show() {
        val a = activity
        val choices = listOf(
            Choice(R.drawable.ic_widgets, a.getString(R.string.widget_all), R.string.widget_pick_all, AllInOneWidget::class.java),
            Choice(R.drawable.ic_mic, a.getString(R.string.speak), R.string.widget_pick_speak, SpeakWidget::class.java),
            Choice(R.drawable.ic_camera, a.getString(R.string.photo), R.string.widget_pick_photo, PhotoWidget::class.java),
            Choice(R.drawable.ic_attach, a.getString(R.string.file_widget), R.string.widget_pick_file, FileWidget::class.java),
            Choice(R.drawable.ic_event, a.getString(R.string.next_up_label), R.string.widget_pick_next, NextWidget::class.java),
            Choice(R.drawable.ic_note, a.getString(R.string.notes_widget_label), R.string.widget_pick_notes, NotesWidget::class.java),
        )
        val tones = Appearance.tones(a)
        // Cards to tap, each with its picture, name and what it does: a list of long lines read like a text.
        // With a large display size or in large print what it does gets the whole width of the card.
        val short = a.resources.configuration.let { it.screenWidthDp / it.fontScale } < 350
        val pad = ((if (short) 16 else 24) * a.resources.displayMetrics.density).toInt()
        val rows = LinearLayout(a).apply {
            id = R.id.widget_choices
            orientation = LinearLayout.VERTICAL
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 6, pad, pad / 2)
            addView(TextView(a).apply {
                setText(R.string.widget_pick_intro)
                // In line with the title above it.
                if (short) setPadding(pad / 2, 0, pad / 2, 0)
                val look = android.util.TypedValue()
                a.theme.resolveAttribute(com.google.android.material.R.attr.textAppearanceBodyMedium, look, true)
                androidx.core.widget.TextViewCompat.setTextAppearance(this, look.resourceId)
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
            addView(rows)
        }
        val dialog = MaterialAlertDialogBuilder(a)
            .setTitle(R.string.add_widget)
            .setView(androidx.core.widget.NestedScrollView(a).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        choices.forEachIndexed { i, c ->
            val row = a.layoutInflater.inflate(R.layout.item_widget_choice, rows, false)
            row.findViewById<ImageView>(R.id.choice_icon).apply {
                setImageResource(c.icon)
                // Mixed colours: each its own, as the buttons on the main screen.
                if (tones.size > 1) {
                    val tone = tones[i % tones.size]
                    backgroundTintList = ColorStateList.valueOf(tone.container)
                    imageTintList = ColorStateList.valueOf(tone.onContainer)
                }
            }
            row.findViewById<TextView>(R.id.choice_title).text = c.name
            val text = a.getString(c.text)
            row.findViewById<TextView>(R.id.choice_text).also { v ->
                v.text = text
                if (short) {
                    row.findViewById<ViewGroup>(R.id.choice_words).removeView(v)
                    row.findViewById<ViewGroup>(R.id.choice_box).addView(v)
                }
            }
            row.contentDescription = a.getString(R.string.widget_pick_add, c.name, text)
            row.setOnClickListener {
                dialog.dismiss()
                pin(c.provider, c.name)
            }
            rows.addView(row)
        }
        dialog.open()
    }

    /**
     * Asks the home screen to add the widget. Some phones (Xiaomi above all) accept the request and
     * then drop it without a word, so if nothing visible happens the way by hand is explained.
     */
    private fun pin(provider: Class<*>, name: String) {
        val a = activity
        val awm = a.getSystemService(AppWidgetManager::class.java)
        val widget = ComponentName(a, provider)
        val before = awm.getAppWidgetIds(widget).size
        val asked = awm.isRequestPinAppWidgetSupported &&
            runCatching { awm.requestPinAppWidget(widget, null, null) }.getOrDefault(false)
        if (!asked) {
            explain(name, refused = false)
            return
        }
        paused = false
        a.window.decorView.postDelayed({
            val nothingHappened = !paused && awm.getAppWidgetIds(widget).size == before
            if (nothingHappened && !a.isFinishing && !a.isDestroyed) explain(name, refused = true)
        }, 1500)
    }

    private fun explain(name: String, refused: Boolean) {
        val a = activity
        val xiaomi = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")
        val text = buildString {
            if (refused) append(a.getString(R.string.widget_refused)).append(' ')
            if (refused && xiaomi) append(a.getString(R.string.widget_xiaomi)).append(' ')
            if (refused) append("\n\n")
            append(a.getString(R.string.widget_manual, name))
        }
        val dialog = MaterialAlertDialogBuilder(a).setMessage(text).setPositiveButton(android.R.string.ok, null)
        if (refused && xiaomi) {
            dialog.setNeutralButton(R.string.widget_app_settings) { _, _ ->
                runCatching {
                    a.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", a.packageName, null)),
                    )
                }
            }
        }
        dialog.open()
    }

    companion object {
        private val PROVIDERS = listOf(
            AllInOneWidget::class.java, SpeakWidget::class.java, PhotoWidget::class.java, FileWidget::class.java, NextWidget::class.java,
            NotesWidget::class.java,
        )

        /** Whether any Merks widget is on the home screen. */
        fun anyPlaced(ctx: Context): Boolean {
            val awm = AppWidgetManager.getInstance(ctx) ?: return false
            return PROVIDERS.any { runCatching { awm.getAppWidgetIds(ComponentName(ctx, it)).isNotEmpty() }.getOrDefault(false) }
        }
    }
}
