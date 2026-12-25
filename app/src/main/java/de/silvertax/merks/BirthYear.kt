package de.silvertax.merks

import android.app.Activity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.time.LocalDate
import java.time.MonthDay

/** Asks for the year of birth on a birthday, and says at once how old it makes someone. */
internal object BirthYear {
    /** The year [typed]: all four digits, or the last two, of someone born by now ("56" is 1956, "15" is 2015). Null for anything else. */
    fun read(typed: String, today: LocalDate = LocalDate.now()): Int? {
        val text = typed.trim()
        val n = text.toIntOrNull() ?: return null
        return when (text.length) {
            4 -> n.takeIf { it >= 1900 }
            2 -> (today.year / 100 * 100 + n).let { if (it > today.year) it - 100 else it }
            else -> null
        }
    }

    /** What is wrong with [year] for a birthday on [day], to be shown; null when nothing is. */
    private fun problem(activity: Activity, day: LocalDate, year: Int?): String? = when {
        year == null -> activity.getString(R.string.born_bad)
        year > LocalDate.now().year -> activity.getString(R.string.born_ahead)
        !MonthDay.from(day).isValidYear(year) -> activity.getString(R.string.born_no_leap, year)
        !Store.canBeBorn(day, year) -> activity.getString(R.string.born_ahead)
        else -> null
    }

    /**
     * Asks for the year of birth of the birthday [title] on [day]; [now] is the one known so far, which can be
     * left out again. [then] gets the new one, null for none.
     */
    fun ask(activity: Activity, title: String?, day: LocalDate, now: Int?, then: (Int?) -> Unit): AlertDialog {
        val content = activity.layoutInflater.inflate(R.layout.dialog_birth_year, null)
        val box = content.findViewById<TextInputLayout>(R.id.birth_year_box)
        val field = content.findViewById<EditText>(R.id.birth_year)
        now?.let {
            field.setText(it.toString())
            field.selectAll()
        }
        fun age() {
            box.error = null
            val year = read(field.text.toString())
            // Two digits may be the first ones of four: only the full year is judged while typing.
            val wrong = if (field.length() == 4) problem(activity, day, year) else null
            if (wrong != null) box.error = wrong
            box.helperText = if (year == null || wrong != null) null else listOfNotNull(year.toString().takeIf { field.length() < 4 }, Format.age(activity, day, year)).joinToString(": ").ifEmpty { null }
        }
        // Whose it is on top, where that is not to be seen behind it; then the field says what it is for.
        if (title != null) box.hint = activity.getString(R.string.edit_born)
        box.isHintEnabled = title != null
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title ?: activity.getString(R.string.edit_born))
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .apply { if (now != null) setNeutralButton(R.string.born_remove) { _, _ -> then(null) } }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.open()
        fun done() {
            val year = read(field.text.toString())
            val wrong = problem(activity, day, year)
            if (wrong != null) {
                // Stays open, with what is wrong.
                box.error = wrong
                return
            }
            dialog.dismiss()
            then(year)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { done() }
        field.doAfterTextChanged { age() }
        field.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) done() } }
        age()
        field.requestFocus()
        return dialog
    }
}
