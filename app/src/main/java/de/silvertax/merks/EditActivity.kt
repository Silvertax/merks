package de.silvertax.merks

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import de.silvertax.merks.parse.RuleParser
import de.silvertax.merks.parse.RuleParserEn
import de.silvertax.merks.parse.Yearly
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Changes an entry by typing instead of speaking: its text, its note, its day, its time and how often it
 * comes back. For a word the speech recognition got wrong, or when speaking is not possible right now.
 *
 * Without an entry, it writes a new one: what, and when by the day and time rows, or written into the
 * text as one would say it ("Friday 3 pm hairdresser"), read with the same rules as speech.
 */
class EditActivity : MerksActivity() {
    /** The entry being changed; none when writing a new one. */
    private var entry: Entry? = null
    private val isNew get() = entry == null

    /** A new entry from the notes or the birthdays tab: a note whatever it says, or a birthday. */
    internal var taking = Taking.ANYTHING
        private set
    private lateinit var text: EditText
    private lateinit var noteText: EditText

    /** Day and time as they stand on the screen; no day for a note, no time for a whole day. */
    internal var day: LocalDate? = null
        private set
    internal var time: LocalTime? = null
        private set

    /** Only a day or time that was touched is written back, so a series keeps its first date otherwise. */
    private var whenChanged = false

    /** A new entry: what the text says about day, time and repetition, read like spoken words; null without a day. */
    internal var recognized: Parsed? = null
        private set

    /** A new entry whose words for a day and time were meant as plain text ("Monday meeting notes"). */
    private var asText = false

    /** How often it comes back, once picked by hand; until then what the entry or the text says. */
    private var repeatChosen = false
    private var repeatChoice: Repeat? = null

    /** The other entries, for another appointment at the same time. */
    private val others by lazy { Db(this).all() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(ID, NEW)
        if (id != NEW) {
            entry = Db(this).get(id)
            if (entry == null) {
                finish()
                return
            }
        }
        if (isNew) taking = Taking.from(intent.getStringExtra(Taking.EXTRA))
        setContentView(R.layout.activity_edit)
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setNavigationOnClickListener { finish() }
            if (isNew) {
                setTitle(
                    when (taking) {
                        Taking.ANYTHING -> R.string.write_title
                        Taking.NOTE -> R.string.write_note_title
                        Taking.BIRTHDAY -> R.string.write_birthday_title
                    },
                )
            }
        }
        text = findViewById(R.id.edit_text)
        noteText = findViewById(R.id.edit_note_text)

        val e = entry
        if (e == null) {
            findViewById<TextInputLayout>(R.id.edit_text_box).apply {
                hint = getString(
                    when (taking) {
                        Taking.ANYTHING -> R.string.write_what
                        Taking.NOTE -> R.string.write_note_what
                        Taking.BIRTHDAY -> R.string.write_birthday_what
                    },
                )
                placeholderText = getString(
                    when (taking) {
                        Taking.ANYTHING -> R.string.write_example
                        Taking.NOTE -> R.string.write_note_example
                        Taking.BIRTHDAY -> R.string.write_birthday_example
                    },
                )
            }
        }
        // A note keeps every word as it is: nothing to read a day from.
        if (taking == Taking.NOTE) asText = true
        if (savedInstanceState == null) {
            if (e != null) {
                text.setText(e.title)
                noteText.setText(e.note.orEmpty())
                // For a series, the date that counts is its next one.
                val zone = ZoneId.systemDefault()
                val shown = Plan.currentStart(e, System.currentTimeMillis(), zone)?.let { Instant.ofEpochMilli(it).atZone(zone) }
                day = shown?.toLocalDate()
                time = shown?.toLocalTime()?.takeIf { !e.allDay }
            } else {
                // Straight to writing.
                text.requestFocus()
                window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }
        } else {
            day = savedInstanceState.getLong(DAY, NONE).takeIf { it != NONE }?.let { LocalDate.ofEpochDay(it) }
            time = savedInstanceState.getInt(TIME, -1).takeIf { it >= 0 }?.let { LocalTime.ofSecondOfDay(it.toLong()) }
            whenChanged = savedInstanceState.getBoolean(CHANGED)
            asText = savedInstanceState.getBoolean(AS_TEXT)
            repeatChosen = savedInstanceState.containsKey(REPEAT)
            repeatChoice = savedInstanceState.getString(REPEAT)?.let { readRepeat(it) }
        }

        // A new entry: what the text says about the day and time shows in the rows below as it is written.
        if (isNew) {
            text.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = recognize()
            })
            recognize()
        }

        findViewById<View>(R.id.edit_as_text).setOnClickListener { toggleAsText() }
        findViewById<View>(R.id.row_date).setOnClickListener { pickDay() }
        findViewById<View>(R.id.row_time).setOnClickListener { pickTime() }
        findViewById<View>(R.id.row_repeat).setOnClickListener { pickRepeat() }
        findViewById<View>(R.id.remove_time).setOnClickListener { setTime(null) }
        findViewById<View>(R.id.save).setOnClickListener { save() }
        // After the screen was rebuilt (turned, dark mode), an open picker has lost who listens to it.
        (supportFragmentManager.findFragmentByTag(DAY) as? MaterialDatePicker<*>)?.let { listenTo(it) }
        (supportFragmentManager.findFragmentByTag(TIME) as? MaterialTimePicker)?.let { listenTo(it) }
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(DAY, day?.toEpochDay() ?: NONE)
        outState.putInt(TIME, time?.toSecondOfDay() ?: -1)
        outState.putBoolean(CHANGED, whenChanged)
        outState.putBoolean(AS_TEXT, asText)
        if (repeatChosen) outState.putString(REPEAT, repeatChoice?.let { writeRepeat(it) } ?: "")
    }

    /**
     * How often the entry comes back, as the row shows it and as it will be saved: picked by hand, as
     * the entry has it, or as the text says. A birthday given a day by hand comes back every year, as
     * when the day is in the text. Nothing without a day.
     */
    internal val shownRepeat: Repeat?
        get() {
            val d = day ?: return null
            // A birthday comes back every year, whatever else.
            if (taking == Taking.BIRTHDAY) return Repeat(RepeatUnit.YEAR, 1)
            if (repeatChosen) return repeatChoice
            entry?.let { return it.repeat }
            recognized?.repeat?.let { return it }
            val kind = recognized?.kind ?: Kind.APPOINTMENT
            return Yearly.apply(Parsed(kind, newTitle(), d.atStartOfDay(), null, time == null), timeSaid = time != null).repeat
        }

    /** A reminder needs a time to ring at; an appointment may be for the whole day. */
    private val needsTime get() = (entry?.kind ?: recognized?.kind) == Kind.REMINDER

    /** The typed text, read like spoken words; the day and time it names fill the rows, unless set by hand. */
    private fun recognize() {
        val typed = text.text.toString().trim()
        val read = if (typed.isEmpty() || asText) null else Store.readByRules(this, typed, LocalDateTime.now())
        recognized = read?.takeIf { it.start != null }
        if (!whenChanged) {
            day = recognized?.start?.toLocalDate()
            // A birthday is the whole day.
            time = recognized?.takeIf { !it.allDay && taking != Taking.BIRTHDAY }?.start?.toLocalTime()
        }
        mark()
        show()
    }

    /** Marks the words read as day and time in the text, as they are typed. */
    private fun mark() {
        val editable = text.editableText
        editable.getSpans(0, editable.length, Recognized::class.java).forEach { editable.removeSpan(it) }
        val title = recognized?.title ?: return
        val bg = MaterialColors.getColor(text, com.google.android.material.R.attr.colorPrimaryContainer)
        val fg = MaterialColors.getColor(text, com.google.android.material.R.attr.colorOnPrimaryContainer)
        for (range in readWords(editable.toString(), title)) {
            editable.setSpan(Recognized(bg, fg), range.first, range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Keeps the words for a day and time as plain text, or reads them again. */
    private fun toggleAsText() {
        asText = !asText
        if (asText && !whenChanged) {
            day = null
            time = null
        }
        recognize()
    }

    /** What the entry would be with the day and time shown, for another appointment at the same time. */
    private fun asPlanned(): Entry? {
        val d = day ?: return null
        val t = time ?: return null
        val start = d.atTime(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val e = entry
        return if (e != null) {
            val length = e.end?.let { end -> e.start?.let { end - it } }
            e.copy(start = start, end = length?.let { start + it }, allDay = false)
        } else {
            val read = recognized?.takeIf { !whenChanged }
            val end = read?.end?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
            Entry(-1, read?.kind ?: Kind.APPOINTMENT, newTitle(), "", start, end, false, null, System.currentTimeMillis())
        }
    }

    /** The title a new entry gets: the text without the day and time it names, as with speaking. */
    private fun newTitle(): String {
        val typed = text.text.toString().trim()
        return recognized?.title?.trim()?.takeIf { it.isNotEmpty() } ?: typed
    }

    private fun show() {
        // A note has no day; a birthday has one, but no time, and comes back every year anyway.
        findViewById<View>(R.id.row_date).visibility = if (taking == Taking.NOTE) View.GONE else View.VISIBLE
        findViewById<View>(R.id.row_time).visibility = if (taking == Taking.ANYTHING) View.VISIBLE else View.GONE
        findViewById<View>(R.id.row_repeat).visibility = if (taking == Taking.ANYTHING) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.date_value).text = day?.let { Format.fullDate(this, it) } ?: getString(R.string.edit_no_date)
        findViewById<TextView>(R.id.time_value).text = time?.let { Format.clockTime(this, it) } ?: getString(R.string.edit_no_time)
        // Without a day there is nothing a time could belong to.
        findViewById<View>(R.id.row_time).apply {
            isEnabled = day != null
            alpha = if (day != null) 1f else 0.5f
        }
        findViewById<View>(R.id.remove_time).visibility = if (time != null && !needsTime) View.VISIBLE else View.GONE
        // Only something with a day can come back.
        findViewById<View>(R.id.row_repeat).apply {
            isEnabled = day != null
            alpha = if (day != null) 1f else 0.5f
        }
        findViewById<TextView>(R.id.repeat_value).text = repeatName(shownRepeat)
        val e = entry
        // A note is all text already; the extra field is for appointments and reminders, and for a
        // note that has a text of its own (a photo kept as a note).
        findViewById<View>(R.id.edit_note_box).visibility =
            if ((e == null && day == null) || (e?.kind == Kind.NOTE && e.note.isNullOrBlank())) View.GONE else View.VISIBLE
        if (e == null) {
            // What will be saved, when the text names a day or time: without those words; a birthday
            // with the word for it ("Geburtstag Ronny").
            val typed = text.text.toString().trim()
            val title = if (taking == Taking.BIRTHDAY) {
                (recognized?.title ?: typed).let { Yearly.tidy(it) }.takeIf { it.isNotEmpty() }?.let { Store.birthdayTitle(this, it) }
            } else {
                newTitle().takeIf { recognized != null }
            }
            findViewById<TextInputLayout>(R.id.edit_text_box).helperText =
                if (title != null && title != typed && (recognized != null || taking == Taking.BIRTHDAY)) getString(R.string.write_saved_as, title) else null
            // Marked words meant as text: kept as they are with a tap, and read again with another.
            findViewById<android.widget.Button>(R.id.edit_as_text).apply {
                setText(if (asText) R.string.write_read_again else R.string.write_as_text)
                // A note keeps its words anyway; a birthday needs its day read.
                visibility = if (taking == Taking.ANYTHING && (recognized != null || asText)) View.VISIBLE else View.GONE
            }
        }
        val overlap = asPlanned()?.let { Store.overlapWarning(this, it, others) }
        findViewById<TextView>(R.id.edit_overlap).apply {
            text = overlap
            visibility = if (overlap == null) View.GONE else View.VISIBLE
        }
        val note = when {
            // A series moves as a whole: the day chosen is its next date.
            e != null && shownRepeat != null -> getString(R.string.edit_series_day)
            e == null && taking == Taking.NOTE -> null
            e == null && taking == Taking.BIRTHDAY -> getString(if (day == null) R.string.write_birthday_needs_day else R.string.write_birthday_every_year)
            e == null && day == null -> getString(R.string.write_note_hint)
            e?.kind == Kind.NOTE -> getString(R.string.edit_note_hint)
            else -> null
        }
        findViewById<TextView>(R.id.edit_note).apply {
            this.text = note
            visibility = if (note == null) View.GONE else View.VISIBLE
        }
    }

    internal fun setDay(picked: LocalDate) {
        day = picked
        if (time == null && needsTime) time = LocalTime.of(9, 0)
        whenChanged = true
        show()
    }

    internal fun setTime(picked: LocalTime?) {
        if (day == null || (picked == null && needsTime) || taking == Taking.BIRTHDAY) return
        time = picked
        whenChanged = true
        show()
    }

    private fun pickDay() {
        if (supportFragmentManager.findFragmentByTag(DAY) != null) return
        val shown = (day ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = MaterialDatePicker.Builder.datePicker().setSelection(shown).build()
        listenTo(picker)
        picker.show(supportFragmentManager, DAY)
    }

    private fun listenTo(picker: MaterialDatePicker<*>) {
        picker.addOnPositiveButtonClickListener { picked ->
            // The picker counts in days of UTC.
            (picked as? Long)?.let { setDay(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
        }
    }

    private fun pickTime() {
        if (day == null || supportFragmentManager.findFragmentByTag(TIME) != null) return
        val shown = time ?: LocalTime.of(9, 0)
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
            .setHour(shown.hour)
            .setMinute(shown.minute)
            .build()
        listenTo(picker)
        picker.show(supportFragmentManager, TIME)
    }

    private fun listenTo(picker: MaterialTimePicker) {
        picker.addOnPositiveButtonClickListener { setTime(LocalTime.of(picker.hour, picker.minute)) }
    }

    /** "Nie", "Jährlich", "Wöchentlich bis 3. März 2027": the rhythm as the row shows it. */
    private fun repeatName(r: Repeat?): String =
        if (r == null) getString(R.string.repeat_never) else Format.repeatText(this, r, day).replaceFirstChar { it.uppercase() }

    /** The usual rhythms to choose from; one the entry has that is not among them is offered as well. */
    internal fun repeatChoices(): List<Repeat?> {
        val usual = listOf(
            null,
            Repeat(RepeatUnit.DAY, 1),
            Repeat(RepeatUnit.WORKDAY, 1),
            Repeat(RepeatUnit.WEEK, 1),
            Repeat(RepeatUnit.WEEK, 2),
            Repeat(RepeatUnit.MONTH, 1),
            Repeat(RepeatUnit.YEAR, 1),
        )
        val now = shownRepeat ?: return usual
        return if (now in usual) usual else listOf(null, now) + usual.drop(1)
    }

    private fun pickRepeat() {
        if (day == null) return
        val choices = repeatChoices()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_repeat)
            .setSingleChoiceItems(choices.map { repeatName(it) }.toTypedArray(), choices.indexOf(shownRepeat)) { dialog, which ->
                setRepeat(choices[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    internal fun setRepeat(picked: Repeat?) {
        if (day == null) return
        repeatChosen = true
        repeatChoice = picked
        show()
    }
    private fun save() {
        val title = text.text.toString().trim()
        val box = findViewById<TextInputLayout>(R.id.edit_text_box)
        val e = entry
        if (e == null) {
            saveNew()
            return
        }
        if (title.isEmpty()) {
            // All the text taken out: most likely the entry is meant to go. Asked first, so a slip costs nothing.
            box.error = getString(R.string.edit_empty)
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setMessage(R.string.edit_empty_delete)
                .setPositiveButton(R.string.delete) { _, _ ->
                    Db(this).get(e.id)?.let { Store.remove(this, it) }
                    finish()
                }
                .setNegativeButton(R.string.edit_keep, null)
                .show()
            return
        }
        box.error = null
        // Asked again: the entry may have been ticked off or moved by a notification meanwhile.
        val current = Db(this).get(e.id)
        if (current != null) {
            // A note keeps its own text, changed here only when it has one shown (a photo kept as a note).
            val note = if (e.kind == Kind.NOTE && e.note.isNullOrBlank()) current.note else noteText.text.toString()
            // Another rhythm starts at the date shown, the next one; otherwise the series keeps its first date.
            val moved = whenChanged || (repeatChosen && repeatChoice != current.repeat)
            Store.edit(this, current, title, day.takeIf { moved }, time, note, shownRepeat)
            Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    /**
     * A new entry: with a day an appointment (a reminder, if the text asks for one), without one a note.
     * As the text has it, with its end and repetition; with a day or time set by hand, at those.
     */
    private fun saveNew() {
        val typed = text.text.toString().trim()
        val box = findViewById<TextInputLayout>(R.id.edit_text_box)
        if (typed.isEmpty()) {
            box.error = getString(R.string.edit_empty)
            return
        }
        box.error = null
        if (taking == Taking.BIRTHDAY) {
            saveBirthday(box)
            return
        }
        val title = newTitle()
        val read = recognized
        val d = day
        val parsed = when {
            d == null -> Parsed(Kind.NOTE, title, null, null, false)
            read != null && !whenChanged -> read.copy(title = title)
            else -> Parsed(
                if (read?.kind == Kind.REMINDER) Kind.REMINDER else Kind.APPOINTMENT,
                title, d.atTime(time ?: LocalTime.MIDNIGHT), null, time == null, read?.repeat,
            )
        }
        val note = noteText.text.toString().takeIf { d != null }
        val saved = Store.save(this, parsed.copy(repeat = shownRepeat), Store.TYPED_MARK + typed, note)
        Toast.makeText(this, getString(Format.savedLabel(this, saved)), Toast.LENGTH_SHORT).show()
        finish()
    }

    /** A birthday from the birthdays tab: whose and which day, every year; without either, said where it is missing. */
    private fun saveBirthday(box: TextInputLayout) {
        val d = day
        if (d == null) {
            box.error = getString(R.string.write_birthday_needs_day)
            return
        }
        // With a day in the text, the rest of it is whose (none: asked for); with the day picked by hand, all of it.
        val name = recognized?.title ?: text.text.toString().trim()
        val birthday = Store.asBirthday(this, Parsed(Kind.APPOINTMENT, name, d.atStartOfDay(), null, true))
        if (birthday == null) {
            box.error = getString(R.string.write_birthday_who)
            return
        }
        val typed = text.text.toString().trim()
        val note = noteText.text.toString()
        val saved = Store.save(this, birthday, Store.TYPED_MARK + typed, note)
        Toast.makeText(this, getString(Format.savedLabel(this, saved)), Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        private const val ID = "id"
        private const val DAY = "day"
        private const val TIME = "time"
        private const val CHANGED = "changed"
        private const val NONE = Long.MIN_VALUE
        private const val NEW = -1L
        private const val AS_TEXT = "as_text"
        private const val REPEAT = "repeat"

        /** "YEAR:1" or "WEEK:1:2027-03-03", to keep a picked rhythm when the screen is rebuilt; "" is none. */
        private fun writeRepeat(r: Repeat) = listOfNotNull(r.unit.name, r.every.toString(), r.until?.toString()).joinToString(":")

        private fun readRepeat(s: String): Repeat? = runCatching {
            val parts = s.split(':')
            Repeat(RepeatUnit.valueOf(parts[0]), parts[1].toInt(), parts.getOrNull(2)?.let { LocalDate.parse(it) })
        }.getOrNull()

        fun intent(ctx: Context, id: Long): Intent = Intent(ctx, EditActivity::class.java).putExtra(ID, id)

        /** Writes a new entry by hand; from the notes or the birthdays tab, that ([taking]). */
        fun newIntent(ctx: Context, taking: Taking = Taking.ANYTHING): Intent =
            Intent(ctx, EditActivity::class.java).putExtra(Taking.EXTRA, taking.name)
    }
}

/** The look of the words read as day and time while typing. */
internal class Recognized(private val background: Int, private val foreground: Int) :
    android.text.style.CharacterStyle(), android.text.style.UpdateAppearance {
    override fun updateDrawState(paint: android.text.TextPaint) {
        paint.bgColor = background
        paint.color = foreground
    }
}

/**
 * Where in [typed] the words are that the rules read as day and time: those not in [title], which is the
 * text without them. Neighbouring words make one stretch. Nothing when the two do not line up word by word.
 */
internal fun readWords(typed: String, title: String): List<IntRange> {
    fun norm(w: String) = w.lowercase().trim { !it.isLetterOrDigit() }
    val words = Regex("\\S+").findAll(typed).toList()
    val kept = Regex("\\S+").findAll(title).map { norm(it.value) }.filter { it.isNotEmpty() }.toList()
    var k = 0
    val read = mutableListOf<IntRange>()
    for (w in words) {
        val n = norm(w.value)
        when {
            k < kept.size && n == kept[k] -> k++
            n.isEmpty() && read.isEmpty() -> Unit
            else -> read += w.range
        }
    }
    if (k < kept.size) return emptyList()
    val joined = mutableListOf<IntRange>()
    for (r in read) {
        val last = joined.lastOrNull()
        if (last != null && typed.substring(last.last + 1, r.first).isBlank()) joined[joined.size - 1] = last.first..r.last else joined += r
    }
    return joined
}
