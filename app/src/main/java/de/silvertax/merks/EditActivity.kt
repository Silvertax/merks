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
import de.silvertax.merks.parse.Ahead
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
 * Changes an entry by typing instead of speaking: its text, its note, its day, its time, its end, how often
 * it comes back and when it reminds. For a word the speech recognition got wrong, or when speaking is not possible right now.
 *
 * Without an entry, it writes a new one: what, and when by the day and time rows, or written into the
 * text as one would say it ("Friday 3 pm hairdresser"), read with the same rules as speech.
 *
 * A birthday has a form of its own: its day without a year, the year of birth, and when it reminds.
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

    /** When it ends as it stands on the screen: a time, or for whole days the last one; neither when it has no end. */
    internal var endTime: LocalTime? = null
        private set
    internal var lastDay: LocalDate? = null
        private set
    private var endChanged = false

    /** When it reminds, once chosen here; until then what the entry or the text says (see [shownRemind]). */
    private var remindChosen = false
    private var remindChoice: List<Int>? = null

    /** A new entry: what the text says about day, time and repetition, read like spoken words; null without a day. */
    internal var recognized: Parsed? = null
        private set

    /** A question typed instead of an entry: what Merks has to say to it. */
    private var answer: Answers.Answer? = null

    /** A text that names several appointments ("morgen um 10 Zahnarzt und um 12 Friseur"): all of them; else empty. */
    internal var several: List<Parsed> = emptyList()
        private set

    /** A new entry whose words for a day and time were meant as plain text ("Monday meeting notes"). */
    private var asText = false

    /** How often it comes back, once picked by hand; until then what the entry or the text says. */
    private var repeatChosen = false
    private var repeatChoice: Repeat? = null

    /** The year of birth on a birthday, as it stands on the screen; null when it is not known. */
    internal var born: Int? = null
        private set

    /** Entered or left out by hand: what is written in the text no longer changes it. */
    private var bornChosen = false

    /** A birthday to be changed like any other entry: with its time, its end and its rhythm. */
    private var asAppointment = false

    /** Whether this is the form for a birthday: someone gets a year older. The day then stands for its day and month alone. */
    private val birthday get() = entry?.let { !asAppointment && Plan.hasAge(it) } ?: (taking == Taking.BIRTHDAY)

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
            setNavigationOnClickListener { leave() }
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
        wholeTimes(findViewById(R.id.date_value), findViewById(R.id.born_age), findViewById(R.id.end_value), findViewById(R.id.remind_value), findViewById(R.id.edit_overlap), findViewById(R.id.edit_note))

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
                if (taking == Taking.BIRTHDAY) Fit.label(this, R.string.write_birthday_what, R.string.write_birthday_what_short)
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
                if (birthday) {
                    // The day itself, also of one on 29 February.
                    day = Instant.ofEpochMilli(e.start!!).atZone(zone).toLocalDate()
                    born = Plan.birthYear(e, zone)
                }
                val length = if (e.start != null && e.end != null && e.end > e.start) e.end - e.start else null
                if (length != null && shown != null) {
                    if (e.allDay) lastDay = Plan.extraDays(e, zone).takeIf { it > 0 }?.let { shown.toLocalDate().plusDays(it) }
                    else endTime = shown.plus(java.time.Duration.ofMillis(length)).toLocalTime()
                }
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
            endTime = savedInstanceState.getInt(END, -1).takeIf { it >= 0 }?.let { LocalTime.ofSecondOfDay(it.toLong()) }
            lastDay = savedInstanceState.getLong(LAST_DAY, NONE).takeIf { it != NONE }?.let { LocalDate.ofEpochDay(it) }
            endChanged = savedInstanceState.getBoolean(END_CHANGED)
            remindChosen = savedInstanceState.containsKey(REMIND)
            remindChoice = savedInstanceState.getIntArray(REMIND)?.toList()
            born = savedInstanceState.getInt(BORN, 0).takeIf { it > 0 }
            bornChosen = savedInstanceState.getBoolean(BORN_CHOSEN)
            asAppointment = savedInstanceState.getBoolean(AS_APPOINTMENT)
        }
        if (e != null) nameForm()
        placeNote()

        // A new entry: what the text says about the day and time shows in the rows below as it is written.
        if (isNew) {
            text.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = textChanged()
            })
            recognize()
        }

        findViewById<View>(R.id.edit_as_text).setOnClickListener { toggleAsText() }
        findViewById<View>(R.id.edit_as_appointment).setOnClickListener { likeAnAppointment() }
        findViewById<View>(R.id.row_date).setOnClickListener { pickDay() }
        findViewById<View>(R.id.row_born).setOnClickListener { askBorn() }
        findViewById<View>(R.id.row_time).setOnClickListener { pickTime() }
        findViewById<View>(R.id.row_end).setOnClickListener { chooseEnd() }
        findViewById<View>(R.id.row_repeat).setOnClickListener { pickRepeat() }
        findViewById<View>(R.id.row_remind).setOnClickListener { chooseRemind() }
        findViewById<View>(R.id.remove_time).setOnClickListener { setTime(null) }
        findViewById<View>(R.id.save).setOnClickListener { save() }
        // After the screen was rebuilt (turned, dark mode), an open picker has lost who listens to it.
        (supportFragmentManager.findFragmentByTag(DAY) as? MaterialDatePicker<*>)?.let { listenTo(it, ::setDay) }
        (supportFragmentManager.findFragmentByTag(TIME) as? MaterialTimePicker)?.let { listenTo(it, ::setTime) }
        (supportFragmentManager.findFragmentByTag(LAST_DAY) as? MaterialDatePicker<*>)?.let { listenTo(it, ::setLastDay) }
        (supportFragmentManager.findFragmentByTag(END) as? MaterialTimePicker)?.let { listenTo(it, ::setEnd) }
        (supportFragmentManager.findFragmentByTag(SERIES_END) as? MaterialDatePicker<*>)?.let { listenTo(it, ::setSeriesEnd) }
        // Typed or chosen and not saved: asked before it is lost.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
        show()
    }

    /** Whether there is something here that is not saved. */
    private fun unsaved(): Boolean {
        val e = entry
        val typed = text.text.toString().trim()
        val note = noteText.text.toString().trim()
        if (e == null) return typed.isNotEmpty() || note.isNotEmpty() || whenChanged
        return typed != e.title.trim() || (note != e.note.orEmpty().trim() && findViewById<View>(R.id.edit_note_box).visibility == View.VISIBLE) ||
            whenChanged || endChanged || (repeatChosen && repeatChoice != e.repeat) || (remindChosen && remindChoice != e.remind) ||
            (bornChosen && born != Plan.birthYear(e, ZoneId.systemDefault()))
    }

    /** What is at the top, and in front of the text: for a birthday, whose it is. */
    private fun nameForm() {
        findViewById<MaterialToolbar>(R.id.toolbar).setTitle(if (birthday) R.string.edit_birthday_title else R.string.edit_title)
        findViewById<TextInputLayout>(R.id.edit_text_box).hint = getString(if (birthday) R.string.edit_birthday_name else R.string.edit_text)
    }

    /** What goes with an entry stands above its day; on a birthday below it, where the day and the year come first. */
    private fun placeNote() {
        val box = findViewById<TextInputLayout>(R.id.edit_note_box)
        val parent = box.parent as android.view.ViewGroup
        parent.removeView(box)
        parent.addView(box, parent.indexOfChild(findViewById(if (birthday) R.id.edit_as_appointment else R.id.when_label)))
        Fit.label(box, if (birthday) R.string.edit_note_field_birthday else R.string.edit_note_field, R.string.edit_note_field_short)
    }

    /** From the form for a birthday to the one for everything else, with what stands there already. */
    internal fun likeAnAppointment() {
        asAppointment = true
        // There the day is the next one, with its year.
        day = day?.let { Store.nextDate(it) }
        nameForm()
        placeNote()
        show()
    }

    /** Back, or the arrow at the top. */
    private fun leave() {
        if (!unsaved()) {
            finish()
            return
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_unsaved_title)
            .setMessage(R.string.edit_unsaved_text)
            .setPositiveButton(R.string.edit_save) { _, _ -> save() }
            .setNegativeButton(R.string.edit_discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .open()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(DAY, day?.toEpochDay() ?: NONE)
        outState.putInt(TIME, time?.toSecondOfDay() ?: -1)
        outState.putBoolean(CHANGED, whenChanged)
        outState.putBoolean(AS_TEXT, asText)
        if (repeatChosen) outState.putString(REPEAT, repeatChoice?.let { writeRepeat(it) } ?: "")
        outState.putInt(END, endTime?.toSecondOfDay() ?: -1)
        outState.putLong(LAST_DAY, lastDay?.toEpochDay() ?: NONE)
        outState.putBoolean(END_CHANGED, endChanged)
        if (remindChosen) outState.putIntArray(REMIND, remindChoice?.toIntArray())
        outState.putInt(BORN, born ?: 0)
        outState.putBoolean(BORN_CHOSEN, bornChosen)
        outState.putBoolean(AS_APPOINTMENT, asAppointment)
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
            if (birthday) return entry?.repeat ?: Repeat(RepeatUnit.YEAR, 1)
            if (repeatChosen) return repeatChoice
            entry?.let { return it.repeat }
            recognized?.repeat?.let { return it }
            val kind = recognized?.kind ?: Kind.APPOINTMENT
            return Yearly.apply(Parsed(kind, newTitle(), d.atStartOfDay(), null, time == null), timeSaid = time != null).repeat
        }

    /** When it reminds as the row shows it and as it will be saved: chosen here, as the entry or the text says; null for as the settings say. */
    internal val shownRemind: List<Int>? get() = if (remindChosen) remindChoice else entry?.remind ?: recognized?.remind

    /** A reminder needs a time to ring at; an appointment may be for the whole day, and a new birthday is. */
    private val needsTime get() = (entry?.kind ?: recognized?.kind?.takeIf { !birthday }) == Kind.REMINDER

    // A long text is read once the typing pauses: with every letter it would hold up a slow phone.
    private val readLater = Runnable { recognize() }
    private var unread = false

    private fun textChanged() {
        text.removeCallbacks(readLater)
        unread = text.length() > LONG_TEXT
        if (unread) text.postDelayed(readLater, READ_PAUSE_MS) else recognize()
    }

    /** The typed text, read like spoken words; the day and time it names fill the rows, unless set by hand. */
    private fun recognize() {
        unread = false
        val typed = text.text.toString().trim()
        // "Was steht morgen an?" is answered below the text; saved all the same, it stays a note.
        answer = if (typed.isEmpty() || asText || taking != Taking.ANYTHING || whenChanged) null else Answers.to(this, typed)
        val all = if (typed.isEmpty() || asText || answer != null) emptyList() else Store.readAllByRules(this, typed, LocalDateTime.now()).filter { it.start != null }
        several = all.takeIf { it.size > 1 && !whenChanged }.orEmpty()
        recognized = if (several.isEmpty()) all.firstOrNull() else null
        if (!whenChanged) {
            day = recognized?.start?.toLocalDate()
            // A birthday is the whole day.
            time = recognized?.takeIf { !it.allDay && !birthday }?.start?.toLocalTime()
        }
        readBorn()
        if (!endChanged) {
            val end = recognized?.end
            endTime = end?.toLocalTime()?.takeIf { time != null }
            lastDay = end?.toLocalDate()?.takeIf { time == null && it.isAfter(day) }
        }
        mark()
        show()
    }

    /** The year of birth a new birthday's text says, with its day or beside it: "Oma 3. März 1946", "Oma wird 80". */
    private fun readBorn() {
        if (!isNew || !birthday || bornChosen) return
        val said = recognized ?: day?.let { Parsed(Kind.APPOINTMENT, text.text.toString().trim(), Store.nextDate(it).atStartOfDay(), null, true) }
        born = said?.let { Store.asBirthday(this, it) }?.born?.takeIf { it > 0 }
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
        val zone = ZoneId.systemDefault()
        val start = d.atTime(time ?: LocalTime.MIDNIGHT).atZone(zone).toInstant().toEpochMilli()
        val end = Store.endOf(d, time, Store.Until(endTime, lastDay))?.atZone(zone)?.toInstant()?.toEpochMilli()
        val kind = entry?.kind?.takeIf { it != Kind.NOTE } ?: recognized?.kind ?: Kind.APPOINTMENT
        return Entry(
            entry?.id ?: -1, kind, newTitle(), "", start, end, time == null, null, System.currentTimeMillis(), repeat = shownRepeat,
        )
    }

    /** The title a new entry gets: the text without the day and time it names, as with speaking. */
    private fun newTitle(): String {
        val typed = text.text.toString().trim()
        return recognized?.title?.trim()?.takeIf { it.isNotEmpty() } ?: typed
    }

    private fun show() {
        fun seen(id: Int, on: Boolean) {
            findViewById<View>(id).visibility = if (on) View.VISIBLE else View.GONE
        }
        fun row(id: Int, line: Int, on: Boolean) {
            seen(id, on)
            seen(line, on)
        }
        // Several in one text have their days and times each; listed below instead.
        val one = several.isEmpty() && taking != Taking.NOTE
        seen(R.id.when_card, one)
        seen(R.id.when_label, one)
        // A note has no day; a birthday has one, but no time (unless it rings at one), and comes back every year anyway.
        seen(R.id.row_date, taking != Taking.NOTE)
        row(R.id.row_born, R.id.row_born_line, birthday && day != null)
        row(R.id.row_time, R.id.row_time_line, if (birthday) !isNew && needsTime else taking == Taking.ANYTHING)
        row(R.id.row_repeat, R.id.row_repeat_line, taking == Taking.ANYTHING && !birthday)
        // An end and a reminder only once there is a day; what rings at a time has no end.
        row(R.id.row_end, R.id.row_end_line, taking == Taking.ANYTHING && !birthday && day != null && !needsTime)
        findViewById<TextView>(R.id.end_value).text = when {
            time != null -> endTime?.let { Format.clockTime(this, it) } ?: getString(R.string.edit_no_end)
            else -> lastDay?.let { Format.fullDate(this, it) } ?: getString(R.string.edit_one_day)
        }
        row(R.id.row_remind, R.id.row_remind_line, taking != Taking.NOTE && day != null)
        findViewById<TextView>(R.id.remind_value).text = remindName()
        findViewById<TextView>(R.id.date_value).text =
            day?.let { if (birthday) Format.dayAndMonth(this, it) else Format.fullDate(this, it) } ?: getString(R.string.edit_no_date)
        findViewById<TextView>(R.id.born_value).text = born?.toString() ?: getString(R.string.edit_born_none)
        findViewById<TextView>(R.id.born_age).apply {
            val d = day
            val year = born
            text = if (d == null || year == null) getString(R.string.edit_born_hint) else Format.age(this@EditActivity, d, year)
            visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        seen(R.id.edit_as_appointment, birthday && !isNew)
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
                Store.asBirthday(this, recognized ?: Parsed(Kind.APPOINTMENT, typed, LocalDate.now().atStartOfDay(), null, true))?.title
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
        // Another appointment then, or a time that is over already (a slip of the finger in the day, mostly).
        val planned = asPlanned()?.takeIf { several.isEmpty() && !birthday }
        val overlap = planned?.takeIf { e == null || whenChanged || endChanged }?.let { Store.warning(this, it, others) }
            ?: planned?.let { Store.overlapWarning(this, it, others) }
        findViewById<TextView>(R.id.edit_overlap).apply {
            text = overlap
            visibility = if (overlap == null) View.GONE else View.VISIBLE
        }
        val said = answer
        val note = when {
            said != null -> said.text
            several.isNotEmpty() -> resources.getQuantityString(R.plurals.write_several, several.size, several.size) +
                severalAsSaved().joinToString("") { p -> "\n• " + listOfNotNull(p.title, Format.understood(this, p, System.currentTimeMillis())).joinToString(" · ") }
            e != null && birthday -> null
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
            // What will be saved, or an answer, is there to be read, not a hint in small print.
            val look = android.util.TypedValue()
            val large = said != null || several.isNotEmpty()
            theme.resolveAttribute(if (large) com.google.android.material.R.attr.textAppearanceBodyLarge else com.google.android.material.R.attr.textAppearanceBodyMedium, look, true)
            androidx.core.widget.TextViewCompat.setTextAppearance(this, look.resourceId)
            setTextColor(MaterialColors.getColor(this, if (large) com.google.android.material.R.attr.colorOnSurface else com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
    }

    /** The several entries as they will be saved: in the birthdays tab as birthdays. */
    private fun severalAsSaved(): List<Parsed> =
        if (taking == Taking.BIRTHDAY) several.mapNotNull { Store.asBirthday(this, it) } else several

    internal fun setDay(picked: LocalDate) {
        if (birthday) {
            setBirthday(picked)
            return
        }
        // Several days stay as many.
        lastDay = lastDay?.let { last -> day?.let { picked.plusDays(java.time.temporal.ChronoUnit.DAYS.between(it, last)) } }
        day = picked
        several = emptyList()
        if (time == null && needsTime) time = LocalTime.of(9, 0)
        whenChanged = true
        show()
    }

    /** The day and month of a birthday; [picked] in a year long gone, it is the day of birth. */
    private fun setBirthday(picked: LocalDate) {
        // The day shown, confirmed: nothing changes, not even one on 29 February, which the calendar shows on the 28th.
        if (picked == day?.let { Store.nextDate(it) }) return
        if (picked.isBefore(LocalDate.now().minusYears(1)) && picked.year >= 1900) {
            born = picked.year
            bornChosen = true
        }
        // A year in which that day was not, or is still to come: no year of birth then.
        if (born?.let { Store.canBeBorn(picked, it) } == false) {
            born = null
            bornChosen = true
        }
        day = picked
        several = emptyList()
        whenChanged = true
        readBorn()
        show()
    }

    private fun askBorn() {
        val d = day ?: return
        BirthYear.ask(this, null, d, born, ::setBorn)
    }

    internal fun setBorn(year: Int?) {
        born = year
        bornChosen = true
        show()
    }

    internal fun setTime(picked: LocalTime?) {
        if (day == null || (picked == null && needsTime) || taking == Taking.BIRTHDAY) return
        // As long as it was; without a time there is no end by the clock, with one no last day.
        val before = time
        endTime = if (picked == null || before == null) null else endTime?.let { picked.plus(java.time.Duration.between(before, it)) }
        if (picked != null) lastDay = null
        time = picked
        whenChanged = true
        show()
    }

    private fun pickDay() {
        if (supportFragmentManager.findFragmentByTag(DAY) != null) return
        val shown = (day?.let { if (birthday) Store.nextDate(it) else it } ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = MaterialDatePicker.Builder.datePicker().setTheme(R.style.ThemeOverlay_Merks_Calendar).setSelection(shown).build()
        listenTo(picker, ::setDay)
        picker.show(supportFragmentManager, DAY)
    }

    private fun listenTo(picker: MaterialDatePicker<*>, then: (LocalDate) -> Unit) {
        picker.addOnPositiveButtonClickListener { picked ->
            // The picker counts in days of UTC.
            (picked as? Long)?.let { then(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
        }
    }

    /** The end: picked right away when there is none, else changed or taken off. */
    private fun chooseEnd() {
        if (day == null) return
        if (endTime == null && lastDay == null) {
            pickEnd()
            return
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_end)
            .setItems(arrayOf(getString(R.string.edit_end_change), getString(if (time != null) R.string.edit_no_end else R.string.edit_one_day))) { _, which ->
                if (which == 0) pickEnd() else removeEnd()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    private fun pickEnd() {
        val d = day ?: return
        val t = time
        if (t != null) {
            if (supportFragmentManager.findFragmentByTag(END) != null) return
            val picker = timePicker(endTime ?: t.plusHours(1))
            listenTo(picker, ::setEnd)
            picker.show(supportFragmentManager, END)
            return
        }
        if (supportFragmentManager.findFragmentByTag(LAST_DAY) != null) return
        val picker = laterDayPicker(d, lastDay ?: d.plusDays(1))
        listenTo(picker, ::setLastDay)
        picker.show(supportFragmentManager, LAST_DAY)
    }

    /** A picker for a day not before [first]. */
    private fun laterDayPicker(first: LocalDate, shown: LocalDate): MaterialDatePicker<Long> {
        fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val from = com.google.android.material.datepicker.CalendarConstraints.Builder()
            .setValidator(com.google.android.material.datepicker.DateValidatorPointForward.from(utc(first))).build()
        return MaterialDatePicker.Builder.datePicker().setTheme(R.style.ThemeOverlay_Merks_Calendar)
            .setSelection(utc(shown)).setCalendarConstraints(from).build()
    }

    internal fun setEnd(picked: LocalTime?) {
        if (time == null) return
        endTime = picked?.takeIf { it != time }
        endChanged = true
        show()
    }

    internal fun setLastDay(picked: LocalDate) {
        val d = day ?: return
        lastDay = picked.takeIf { it.isAfter(d) }
        endChanged = true
        show()
    }

    private fun removeEnd() {
        endTime = null
        lastDay = null
        endChanged = true
        show()
    }

    /** The day itself, without a time: it reminds in the morning, not hours before. */
    private val wholeDay get() = time == null && !needsTime

    /** When it reminds unless it has times of its own, as the settings say. */
    private fun usualTimes(): List<Int> = Prefs.reminding(this).let { r ->
        Ahead.sorted(
            when {
                // The reminder of a birthday rings at its time in any case.
                birthday && needsTime -> r.birthdays.filter { it == Ahead.EVE || it >= Ahead.DAY } + 0
                birthday -> r.birthdays
                needsTime -> listOf(0)
                wholeDay -> Reminding.wholeDay(r.usual)
                else -> r.usual
            },
        )
    }

    /** "Wie eingestellt: am Vorabend um 18 Uhr, 1 Stunde vorher", "2 Stunden vorher", "Keine Erinnerung". */
    private fun remindName(): String {
        val own = shownRemind
        fun names(times: List<Int>) = times.map { leadName(it) }.distinct().joinToString(", ")
        return when {
            own != null -> if (own.isEmpty()) getString(R.string.leads_none) else names(own).replaceFirstChar { it.uppercase() }
            needsTime && !birthday -> getString(R.string.edit_remind_on_time).replaceFirstChar { it.uppercase() }
            else -> {
                val set = usualTimes()
                if (set.isEmpty()) getString(R.string.leads_none) else getString(R.string.edit_remind_default, names(set))
            }
        }
    }

    private fun leadName(minutes: Int): String = if (minutes == 0 && needsTime) getString(R.string.edit_remind_on_time) else Format.lead(this, minutes, wholeDay)

    /** When this one reminds: any of the usual times, and those said for it; or as the settings say. */
    private fun chooseRemind() {
        if (day == null) return
        val now = (shownRemind ?: usualTimes()).let { if (wholeDay) Reminding.wholeDay(it) else it }
        val choices = Ahead.sorted((if (wholeDay || birthday) Lead.DAYS else Lead.entries.map { it.code }) + now)
        val before = choices.map { it in now }.toBooleanArray()
        val ticked = before.clone()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_remind)
            .setMultiChoiceItems(choices.map { leadName(it).replaceFirstChar { c -> c.uppercase() } }.toTypedArray(), ticked) { _, which, on -> ticked[which] = on }
            // Nothing changed: still as the settings say, also when they change.
            .setPositiveButton(android.R.string.ok) { _, _ -> if (!ticked.contentEquals(before)) setRemind(choices.filterIndexed { i, _ -> ticked[i] }) }
            // Two buttons fit side by side; a third one would take the room of three choices.
            .apply {
                if (shownRemind != null) setNeutralButton(R.string.edit_remind_as_set) { _, _ -> setRemind(null) }
                else setNegativeButton(android.R.string.cancel, null)
            }
            .open()
    }

    internal fun setRemind(times: List<Int>?) {
        remindChosen = true
        // A reminder that never rings would be none: on time then.
        remindChoice = when {
            !needsTime || times == null -> times
            birthday -> times.ifEmpty { listOf(0) }
            else -> times.takeIf { it.isNotEmpty() && it != listOf(0) }
        }
        show()
    }

    private fun pickTime() {
        if (day == null || supportFragmentManager.findFragmentByTag(TIME) != null) return
        val picker = timePicker(time ?: LocalTime.of(9, 0))
        listenTo(picker, ::setTime)
        picker.show(supportFragmentManager, TIME)
    }

    private fun timePicker(shown: LocalTime): MaterialTimePicker = MaterialTimePicker.Builder()
        .setTheme(R.style.ThemeOverlay_Merks_Clock)
        .setTimeFormat(if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
        .setHour(shown.hour)
        .setMinute(shown.minute)
        .build()

    private fun listenTo(picker: MaterialTimePicker, then: (LocalTime) -> Unit) {
        picker.addOnPositiveButtonClickListener { then(LocalTime.of(picker.hour, picker.minute)) }
    }

    /** "Nie", "Jährlich", "Wöchentlich bis 3. März 2027": the rhythm as the row shows it. */
    private fun repeatName(r: Repeat?): String =
        if (r == null) getString(R.string.repeat_never) else Format.repeatText(this, r, day).replaceFirstChar { it.uppercase() }

    /** The usual rhythms to choose from; one the entry has that is not among them is offered as well. */
    internal fun repeatChoices(): List<Repeat?> {
        val d = day
        val usual = listOfNotNull(
            Repeat(RepeatUnit.DAY, 1),
            Repeat(RepeatUnit.WORKDAY, 1),
            Repeat(RepeatUnit.WEEK, 1),
            Repeat(RepeatUnit.WEEK, 2),
            Repeat(RepeatUnit.MONTH, 1),
            // "Jeden ersten Montag im Monat", and the last one when it is that.
            Repeat(RepeatUnit.NTH_WEEKDAY, 1).takeIf { d != null && Repeat.nth(d) <= 4 },
            Repeat(RepeatUnit.LAST_WEEKDAY, 1).takeIf { d != null && d.plusDays(7).month != d.month },
            Repeat(RepeatUnit.YEAR, 1),
        ).let { listOf<Repeat?>(null) + it }
        val now = shownRepeat ?: return usual
        return if (now in usual) usual else listOf(null, now) + usual.drop(1)
    }

    private fun pickRepeat() {
        if (day == null) return
        val choices = repeatChoices()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_repeat)
            .setSingleChoiceItems(choices.map { repeatName(it) }.toTypedArray(), choices.indexOf(shownRepeat)) { dialog, which ->
                // Another rhythm keeps the last day set before.
                setRepeat(choices[which]?.let { r -> r.copy(until = r.until ?: shownRepeat?.until) })
                dialog.dismiss()
            }
            .apply { if (shownRepeat != null) setNeutralButton(R.string.edit_repeat_end) { _, _ -> pickSeriesEnd() } }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    /** The last day of the series. */
    private fun pickSeriesEnd() {
        val d = day ?: return
        val r = shownRepeat ?: return
        if (supportFragmentManager.findFragmentByTag(SERIES_END) != null) return
        val picker = laterDayPicker(d, r.until?.takeIf { !it.isBefore(d) } ?: d.plusMonths(3))
        listenTo(picker, ::setSeriesEnd)
        picker.show(supportFragmentManager, SERIES_END)
    }

    internal fun setSeriesEnd(last: LocalDate) {
        val r = shownRepeat ?: return
        setRepeat(r.copy(until = last))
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
                .open()
            return
        }
        box.error = null
        // Asked again: the entry may have been ticked off or moved by a notification meanwhile.
        val current = Db(this).get(e.id)
        if (current != null) {
            // A note keeps its own text, changed here only when it has one shown (a photo kept as a note).
            val note = if (e.kind == Kind.NOTE && e.note.isNullOrBlank()) current.note else noteText.text.toString()
            val birth = day
            if (birthday && birth != null && current.start != null) {
                Store.editBirthday(this, current, title, birth, born, note, shownRemind, time)
                Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            // Another rhythm starts at the date shown, the next one; otherwise the series keeps its first date.
            val moved = whenChanged || (repeatChosen && repeatChoice != current.repeat)
            val zone = ZoneId.systemDefault()
            val first = current.start?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            // Only another end: a series keeps its first date, as many days long as it shows here.
            val start = if (moved || !endChanged) day.takeIf { moved } else first ?: day
            val last = if (start != null && day != null) lastDay?.let { start.plusDays(java.time.temporal.ChronoUnit.DAYS.between(day, it)) } else lastDay
            val saved = Store.edit(this, current, title, start, time, note, shownRepeat, shownRemind, Store.Until(endTime, last).takeIf { start != null })
            // Entered before it went on like an appointment.
            if (bornChosen && Plan.hasAge(saved)) Store.setBorn(this, saved, born)
            Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    /**
     * A new entry: with a day an appointment (a reminder, if the text asks for one), without one a note.
     * As the text has it, with its end and repetition; with a day or time set by hand, at those.
     */
    private fun saveNew() {
        if (unread) recognize()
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
        if (several.isNotEmpty()) {
            Store.saveAll(this, several.map { Store.New(it, Store.TYPED_MARK + typed) })
            Toast.makeText(this, resources.getQuantityString(R.plurals.saved_several, several.size, several.size), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val title = newTitle()
        val read = recognized
        val d = day
        val end = d?.let { Store.endOf(it, time, Store.Until(endTime, lastDay)) }
        val parsed = when {
            d == null -> Parsed(Kind.NOTE, title, null, null, false)
            read != null && !whenChanged -> read.copy(title = title, end = if (endChanged) end else read.end)
            else -> {
                val kind = if (read?.kind == Kind.REMINDER) Kind.REMINDER else Kind.APPOINTMENT
                Parsed(kind, title, d.atTime(time ?: LocalTime.MIDNIGHT), end.takeIf { kind == Kind.APPOINTMENT }, time == null, read?.repeat)
            }
        }
        val note = noteText.text.toString().takeIf { d != null }
        val saved = Store.save(this, parsed.copy(repeat = shownRepeat, remind = shownRemind), Store.TYPED_MARK + typed, note)
        Toast.makeText(this, listOfNotNull(getString(Format.savedLabel(this, saved)), Store.warning(this, saved)).joinToString("\n"), Toast.LENGTH_SHORT).show()
        finish()
    }

    /** A birthday from the birthdays tab: whose and which day, every year; without either, said where it is missing. */
    private fun saveBirthday(box: TextInputLayout) {
        val all = severalAsSaved()
        if (all.isNotEmpty()) {
            val typed = text.text.toString().trim()
            Store.saveAll(this, all.map { Store.New(it, Store.TYPED_MARK + typed) })
            Toast.makeText(this, resources.getQuantityString(R.plurals.saved_several, all.size, all.size), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val d = day
        if (d == null) {
            box.error = getString(R.string.write_birthday_needs_day)
            return
        }
        // With a day in the text, the rest of it is whose (none: asked for); with the day picked by hand, all of it.
        val name = recognized?.title ?: text.text.toString().trim()
        val new = Store.asBirthday(this, Parsed(Kind.APPOINTMENT, name, d.atStartOfDay(), null, true, remind = shownRemind, born = born ?: 0))
        if (new == null) {
            box.error = getString(R.string.write_birthday_who)
            return
        }
        val typed = text.text.toString().trim()
        val note = noteText.text.toString()
        val saved = Store.save(this, new, Store.TYPED_MARK + typed, note)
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

        /** From so many letters on a typed text is read when the typing pauses this long (see textChanged). */
        private const val LONG_TEXT = 300
        private const val READ_PAUSE_MS = 400L
        private const val REPEAT = "repeat"
        private const val END = "end"
        private const val LAST_DAY = "last_day"
        private const val END_CHANGED = "end_changed"
        private const val SERIES_END = "series_end"
        private const val REMIND = "remind"
        private const val BORN = "born"
        private const val BORN_CHOSEN = "born_chosen"
        private const val AS_APPOINTMENT = "as_appointment"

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
