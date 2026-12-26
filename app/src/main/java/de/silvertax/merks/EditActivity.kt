package de.silvertax.merks

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import de.silvertax.merks.parse.Ahead
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import de.silvertax.merks.parse.Yearly
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import com.google.android.material.R as M

/**
 * Writes or changes an entry by typing instead of speaking: for a word the speech recognition got wrong, or when
 * speaking is not possible right now. One form for all of it: what it is, large on top, and below it a row for
 * each of the rest, when it is, how often it comes back, when it reminds, its note. What is not there yet asks
 * to be added.
 *
 * Without an entry, it writes a new one: what, and when by the rows, or written into the text as one would say it
 * ("Friday 3 pm hairdresser"), read with the same rules as speech.
 *
 * A birthday has rows of its own: its day without a year, the year of birth, and when it reminds.
 */
class EditActivity : MerksActivity() {
    /** The entry being changed; none when writing a new one. */
    private var entry: Entry? = null
    private val isNew get() = entry == null

    /** What a new entry is to be: as the tab it was started from says, or as chosen here. */
    internal var taking = Taking.ANYTHING
        private set

    /** The day a new entry was started for in the month: where the text names none, it is on that one. */
    private val meant by lazy { intent.getLongExtra(MEANT, NONE).takeIf { it != NONE }?.let { LocalDate.ofEpochDay(it) } }
    private lateinit var text: EditText
    private lateinit var noteText: EditText

    /** Day and time as they stand on the screen; no day for a note, no time for a whole day. */
    internal var day: LocalDate? = null
        private set
    internal var time: LocalTime? = null
        private set

    /** Only a day or time that was touched is written back, so a series keeps its first date otherwise. */
    private var whenChanged = false

    /** When it ends as it stands on the screen, with a time; null for a whole day, and when it has no end. */
    internal var endTime: LocalTime? = null
        private set

    /** The last day, where that says something: for whole days one after the first, with a time one that is not plain anyway (see [tidyEnd]). */
    internal var lastDay: LocalDate? = null
        private set
    private var endChanged = false

    /** Its time and end on [day] before it was switched to the whole day, to have them back when that was a slip. */
    private class Timed(val day: LocalDate?, val time: LocalTime, val end: LocalTime?, val lastDay: LocalDate?, val whenChanged: Boolean)
    private var before: Timed? = null

    /** When it reminds, once chosen here; until then what the entry or the text says (see [shownRemind]). */
    private var remindChosen = false
    private var remindChoice: List<Int>? = null

    /** A new entry: what the text says about day, time and repetition, read like spoken words; null without a day. */
    internal var recognized: Parsed? = null
        private set

    /** A question typed instead of an entry: what Merks has to say to it. */
    private var answer: Answers.Answer? = null

    /** What the text lacks to be saved, said below it until it is written on. */
    private var missing: Int? = null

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

    /** A note is all text: one that is there already, or a new one kept as it is written. */
    private val note get() = entry?.let { it.kind == Kind.NOTE } ?: (taking == Taking.NOTE)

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
        if (isNew) taking = Taking.from(savedInstanceState?.getString(Taking.EXTRA) ?: intent.getStringExtra(Taking.EXTRA))
        setContentView(R.layout.activity_edit)
        text = findViewById(R.id.edit_text)
        noteText = findViewById(R.id.edit_note_text)
        wholeTimes(findViewById(R.id.date_value), findViewById(R.id.end_day_value), findViewById(R.id.born_age), findViewById(R.id.edit_overlap), findViewById(R.id.edit_note))

        val e = entry
        // A note keeps every word as it is: nothing to read a day from.
        if (isNew && taking == Taking.NOTE) asText = true
        if (savedInstanceState != null) {
            bringBack(savedInstanceState)
        } else if (e != null) {
            take(e)
        } else {
            // Straight to writing.
            text.requestFocus()
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        nameForm()

        text.doAfterTextChanged {
            // A new entry: what the text says about the day and time shows in the rows below as it is written.
            if (isNew) textChanged() else if (missing != null) {
                missing = null
                show()
            }
        }
        if (isNew) recognize()

        fun tapped(id: Int, then: () -> Unit) = findViewById<View>(id).setOnClickListener { then() }
        tapped(R.id.close) { leave() }
        tapped(R.id.save) { save() }
        tapped(R.id.edit_as_text) { toggleAsText() }
        tapped(R.id.row_all_day) { findViewById<CompoundButton>(R.id.all_day).toggle() }
        findViewById<CompoundButton>(R.id.all_day).setOnCheckedChangeListener { _, on -> if (!quiet) setWholeDay(on) }
        tapped(R.id.date_value) { pickDay() }
        tapped(R.id.time_value) { pickTime() }
        tapped(R.id.add_end) { if (time != null) pickEnd() else pickLastDay() }
        tapped(R.id.end_day_value) { pickLastDay() }
        tapped(R.id.end_value) { pickEnd() }
        tapped(R.id.remove_end) { removeEnd() }
        tapped(R.id.row_born) { askBorn() }
        tapped(R.id.row_repeat) { pickRepeat() }
        tapped(R.id.add_remind) { chooseRemind() }
        tapped(R.id.edit_as_appointment) { likeAnAppointment() }
        findViewById<ChipGroup>(R.id.kinds).setOnCheckedStateChangeListener { _, ids ->
            if (!quiet) ids.firstOrNull()?.let { chip -> switchTo(CHIPS.entries.first { it.value == chip }.key) }
        }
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

    /** Puts [e] into the form as it is. */
    private fun take(e: Entry) {
        text.setText(e.title)
        noteText.setText(e.note.orEmpty())
        // For a series, the date that counts is its next one.
        val zone = ZoneId.systemDefault()
        val shown = Plan.currentStart(e, System.currentTimeMillis(), zone)?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return
        day = shown.toLocalDate()
        time = shown.toLocalTime().takeIf { !e.allDay }
        if (birthday) {
            // The day itself, also of one on 29 February.
            day = Instant.ofEpochMilli(e.start!!).atZone(zone).toLocalDate()
            born = Plan.birthYear(e, zone)
        }
        if (e.start == null || e.end == null || e.end <= e.start) return
        if (e.allDay) {
            lastDay = shown.toLocalDate().plusDays(Plan.extraDays(e, zone))
        } else {
            val end = shown.plus(Duration.ofMillis(e.end - e.start))
            endTime = end.toLocalTime()
            lastDay = end.toLocalDate()
        }
        tidyEnd()
    }

    /** What stood on the screen before it was turned or redrawn. */
    private fun bringBack(state: Bundle) {
        fun day(key: String) = state.getLong(key, NONE).takeIf { it != NONE }?.let { LocalDate.ofEpochDay(it) }
        fun time(key: String) = state.getInt(key, -1).takeIf { it >= 0 }?.let { LocalTime.ofSecondOfDay(it.toLong()) }
        day = day(DAY)
        time = time(TIME)
        whenChanged = state.getBoolean(CHANGED)
        asText = state.getBoolean(AS_TEXT)
        repeatChosen = state.containsKey(REPEAT)
        repeatChoice = state.getString(REPEAT)?.let { readRepeat(it) }
        endTime = time(END)
        lastDay = day(LAST_DAY)
        endChanged = state.getBoolean(END_CHANGED)
        remindChosen = state.containsKey(REMIND)
        remindChoice = state.getIntArray(REMIND)?.toList()
        born = state.getInt(BORN, 0).takeIf { it > 0 }
        bornChosen = state.getBoolean(BORN_CHOSEN)
        asAppointment = state.getBoolean(AS_APPOINTMENT)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(Taking.EXTRA, taking.name)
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

    /** Whether there is something here that is not saved. */
    private fun unsaved(): Boolean {
        val e = entry
        val typed = text.text.toString().trim()
        val note = noteText.text.toString().trim()
        if (e == null) return typed.isNotEmpty() || note.isNotEmpty() || whenChanged
        return typed != e.title.trim() || (note != e.note.orEmpty().trim() && findViewById<View>(R.id.note_part).visibility == View.VISIBLE) ||
            whenChanged || endChanged || (repeatChosen && repeatChoice != e.repeat) || (remindChosen && remindChoice != e.remind) ||
            (bornChosen && born != Plan.birthYear(e, ZoneId.systemDefault()))
    }

    /** What the form is, read out when it opens, and what its empty lines ask for: for a birthday, whose it is. */
    private fun nameForm() {
        setTitle(
            when {
                !isNew -> if (birthday) R.string.edit_birthday_title else R.string.edit_title
                birthday -> R.string.write_birthday_title
                note -> R.string.write_note_title
                else -> R.string.write_title
            },
        )
        text.hint = getString(if (birthday) R.string.edit_add_name else if (note) R.string.edit_add_text else R.string.edit_add_title)
        TextViewCompat.setTextAppearance(text, if (note) R.style.TextAppearance_Merks_FormNote else R.style.TextAppearance_Merks_FormTitle)
        text.setTextColor(MaterialColors.getColor(text, M.attr.colorOnSurface))
        noteText.hint = getString(if (birthday) R.string.edit_add_note_birthday else R.string.edit_add_note)
    }

    /** Another kind of entry after all: what is written stays, and so does a day set by hand, unless it is to be a note. */
    internal fun switchTo(other: Taking) {
        if (!isNew || other == taking) return
        // A birthday may stand there with the day of birth; everything else is still to come.
        if (birthday) day = day?.let { Store.nextDate(it) }
        taking = other
        asText = other == Taking.NOTE
        if (other == Taking.NOTE) {
            day = null
            whenChanged = false
        }
        // The rest is read anew from the text, or set again: it does not mean the same any more.
        time = null
        endTime = null
        lastDay = null
        before = null
        endChanged = false
        repeatChosen = false
        repeatChoice = null
        remindChosen = false
        remindChoice = null
        born = null
        bornChosen = false
        missing = null
        nameForm()
        smoothly()
        recognize()
    }

    /** From the form for a birthday to the one for everything else, with what stands there already. */
    internal fun likeAnAppointment() {
        asAppointment = true
        // There the day is the next one, with its year.
        day = day?.let { Store.nextDate(it) }
        nameForm()
        smoothly()
        show()
    }

    /** Back, or the cross at the top. */
    private fun leave() {
        if (!unsaved()) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_unsaved_title)
            .setMessage(R.string.edit_unsaved_text)
            .setPositiveButton(R.string.edit_save) { _, _ -> save() }
            .setNegativeButton(R.string.edit_discard) { _, _ -> finish() }
            .open()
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

    /** When it reminds as the rows show it and as it will be saved: chosen here, as the entry or the text says; null for as the settings say. */
    internal val shownRemind: List<Int>? get() = if (remindChosen) remindChoice else entry?.remind ?: recognized?.remind

    /** A reminder needs a time to ring at; an appointment may be for the whole day, and a new birthday is. */
    private val needsTime get() = (entry?.kind ?: recognized?.kind?.takeIf { !birthday }) == Kind.REMINDER

    // A long text is read once the typing pauses: with every letter it would hold up a slow phone.
    private val readLater = Runnable { recognize() }
    private var unread = false

    private fun textChanged() {
        missing = null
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
        val all = if (typed.isEmpty() || asText || answer != null) emptyList() else Store.readAllByRules(this, typed, LocalDateTime.now(), meant).filter { it.start != null }
        several = all.takeIf { it.size > 1 && !whenChanged }.orEmpty()
        recognized = if (several.isEmpty()) all.firstOrNull() else null
        if (!whenChanged) {
            day = recognized?.start?.toLocalDate() ?: meant.takeIf { !note }
            // A birthday is the whole day.
            time = recognized?.takeIf { !it.allDay && !birthday }?.start?.toLocalTime()
            if (!endChanged) {
                endTime = recognized?.end?.toLocalTime()?.takeIf { time != null }
                lastDay = recognized?.end?.toLocalDate()?.takeIf { !birthday }
                tidyEnd()
            }
        }
        readBorn()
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
        val bg = MaterialColors.getColor(text, M.attr.colorPrimaryContainer)
        val fg = MaterialColors.getColor(text, M.attr.colorOnPrimaryContainer)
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
            entry?.id ?: -1, kind, newTitle(), entry?.raw.orEmpty(), start, end, time == null, null, System.currentTimeMillis(), repeat = shownRepeat,
        )
    }

    /** The title a new entry gets: the text without the day and time it names, as with speaking. */
    private fun newTitle(): String {
        val typed = text.text.toString().trim()
        return recognized?.title?.trim()?.takeIf { it.isNotEmpty() } ?: typed
    }

    // ---------- What the form shows ----------

    /** While a switch or a chip is set by the form itself rather than by a finger. */
    private var quiet = false

    private fun quietly(work: () -> Unit) {
        quiet = true
        work()
        quiet = false
    }

    private fun seen(id: Int, on: Boolean) {
        findViewById<View>(id).visibility = if (on) View.VISIBLE else View.GONE
    }

    /** What a row says, and the same with a word to it for those who have it read out: "Uhrzeit: 10:00 Uhr". */
    private fun say(id: Int, said: String, what: Int, full: String) = findViewById<TextView>(id).run {
        text = said
        contentDescription = getString(R.string.edit_named, getString(what), full)
    }

    /** Rows that come and go after a tap move into place instead of jumping. Not while typing, which waits for nothing. */
    private fun smoothly() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val motion = TransitionSet().addTransition(Fade()).addTransition(ChangeBounds()).setDuration(MOVE_MS)
        TransitionManager.beginDelayedTransition(findViewById(R.id.form), motion.excludeTarget(EditText::class.java, true))
    }

    private fun show() {
        showText()
        showWhen()
        showReminders()
        // A note is all text already; the extra field is for appointments and reminders, and for a
        // note that has a text of its own (a photo kept as a note).
        val e = entry
        seen(R.id.note_part, if (e == null) day != null else e.kind != Kind.NOTE || !e.note.isNullOrBlank())
        seen(R.id.appointment_part, birthday && !isNew)
    }

    /** What is below the text: how it will be saved, what it is to be, an answer, or the several entries it names. */
    private fun showText() {
        seen(R.id.kinds, isNew)
        var savedAs: String? = null
        if (isNew) {
            quietly { findViewById<ChipGroup>(R.id.kinds).check(CHIPS.getValue(taking)) }
            // What will be saved, when the text names a day or time: without those words; a birthday
            // with the word for it ("Geburtstag Ronny").
            val typed = text.text.toString().trim()
            val title = if (birthday) {
                Store.asBirthday(this, recognized ?: Parsed(Kind.APPOINTMENT, typed, LocalDate.now().atStartOfDay(), null, true))?.title
            } else {
                newTitle().takeIf { recognized != null }
            }
            savedAs = title?.takeIf { it != typed }?.let { getString(R.string.write_saved_as, it) }
            // Marked words meant as text: kept as they are with a tap, and read again with another.
            findViewById<android.widget.Button>(R.id.edit_as_text).setText(if (asText) R.string.write_read_again else R.string.write_as_text)
        }
        val lack = missing
        findViewById<TextView>(R.id.edit_below).run {
            // Read out when something is missing; how it will be saved changes with every letter.
            accessibilityLiveRegion = if (lack != null) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
            text = if (lack != null) getString(lack) else savedAs
            setTextColor(MaterialColors.getColor(this, if (lack != null) M.attr.colorError else M.attr.colorOnSurfaceVariant))
        }
        seen(R.id.edit_below, lack != null || savedAs != null)
        // A note keeps its words anyway; a birthday needs its day read.
        // Nor is there anything to keep where no words were read as a day or a time, only the day it was started for.
        val words = recognized?.let { meant == null || it.title.trim() != text.text.toString().trim() } == true
        seen(R.id.edit_as_text, isNew && taking == Taking.ANYTHING && (words || asText))
        val said = answer
        findViewById<TextView>(R.id.edit_note).text = when {
            said != null -> said.text
            several.isNotEmpty() -> resources.getQuantityString(R.plurals.write_several, several.size, several.size) +
                severalAsSaved().joinToString("") { p -> "\n• " + listOfNotNull(p.title, Format.understood(this, p, System.currentTimeMillis())).joinToString(" · ") }
            else -> null
        }
        seen(R.id.edit_note, said != null || several.isNotEmpty())
    }

    /** Several in one text have their days and times each, a new note has none, and a question gets its answer: no rows for one. */
    private val hasRows get() = several.isEmpty() && answer == null && !(isNew && note)

    /** The day it ends on; null when it has no end. */
    private val endDay: LocalDate?
        get() {
            val d = day ?: return null
            val t = time ?: return lastDay
            val end = endTime ?: return null
            return lastDay ?: Store.endDay(d, t, end)
        }

    private fun showWhen() {
        seen(R.id.when_part, hasRows)
        val d = day
        val t = time
        // What rings at a time is not for the whole day, and a birthday always is. The first row has the symbol.
        val choice = d != null && !birthday && !needsTime
        seen(R.id.row_all_day, choice)
        quietly { findViewById<CompoundButton>(R.id.all_day).isChecked = t == null }
        findViewById<ImageView>(R.id.start_icon).run {
            setImageResource(if (birthday) R.drawable.ic_cake else R.drawable.ic_clock)
            visibility = if (choice) View.INVISIBLE else View.VISIBLE
        }
        findViewById<TextView>(R.id.date_value).run {
            if (d == null) {
                setText(R.string.edit_add_day)
                contentDescription = null
            } else {
                val whole = if (birthday) Format.dayAndMonth(context, d) else Format.fullDate(context, d)
                say(id, if (birthday) whole else Format.mediumDate(context, d), R.string.edit_date, whole)
            }
            entered(d != null)
        }
        seen(R.id.time_part, d != null && t != null)
        if (t != null) say(R.id.time_value, Format.plainClock(this, t), R.string.edit_time, Format.clockTime(this, t))
        // What rings at a time has no end.
        val last = endDay.takeIf { choice }
        seen(R.id.add_end, choice && last == null)
        seen(R.id.row_end, last != null)
        seen(R.id.time_gap, last != null)
        seen(R.id.end_value, t != null)
        if (last != null) {
            say(R.id.end_day_value, getString(R.string.until_day, Format.mediumDate(this, last)), R.string.edit_last_day, Format.fullDate(this, last))
            endTime?.let { say(R.id.end_value, Format.plainClock(this, it), R.string.edit_end, Format.clockTime(this, it)) }
        }
        val year = born
        seen(R.id.row_born, birthday && d != null)
        findViewById<TextView>(R.id.born_value).run {
            text = if (year == null) getString(R.string.born_add) else getString(R.string.edit_born_year, year)
            setTextColor(MaterialColors.getColor(this, if (year == null) M.attr.colorOnSurfaceVariant else M.attr.colorOnSurface))
        }
        val age = if (!birthday || d == null || year == null) null else Format.turning(this, d, year)
        findViewById<TextView>(R.id.born_age).text = age
        seen(R.id.born_age, age != null)
        findViewById<PartsRow>(R.id.start_parts).below = birthday
        // Only something with a day can come back.
        val rhythm = shownRepeat
        seen(R.id.row_repeat, d != null && !birthday)
        findViewById<TextView>(R.id.repeat_value).text = if (rhythm == null) getString(R.string.edit_once) else repeatName(rhythm)
        // Another appointment then, or a time that is over already (a slip of the finger in the day, mostly).
        val planned = asPlanned()?.takeIf { several.isEmpty() && !birthday }
        val overlap = planned?.takeIf { isNew || whenChanged || endChanged }?.let { Store.warning(this, it, others) }
            ?: planned?.let { Store.overlapWarning(this, it, others) }
        findViewById<TextView>(R.id.edit_overlap).text = overlap
        seen(R.id.row_overlap, overlap != null)
        val hint = when {
            isNew && d == null -> if (birthday) R.string.write_birthday_hint else R.string.write_hint
            !isNew && note -> R.string.edit_note_hint
            // A series moves as a whole: the day chosen is its next date.
            !isNew && !birthday && rhythm != null && whenChanged -> R.string.edit_series_day
            else -> null
        }
        hint?.let { findViewById<TextView>(R.id.edit_hint).setText(it) }
        seen(R.id.edit_hint, hint != null)
    }

    /** Entered, or still to be added: bold, or plain and quieter. */
    private fun TextView.entered(yes: Boolean) {
        if (tag == yes) return
        tag = yes
        val look = android.util.TypedValue()
        theme.resolveAttribute(if (yes) M.attr.textAppearanceTitleMedium else M.attr.textAppearanceBodyLarge, look, true)
        TextViewCompat.setTextAppearance(this, look.resourceId)
        setTextColor(MaterialColors.getColor(this, if (yes) M.attr.colorOnSurface else M.attr.colorOnSurfaceVariant))
    }

    /** The several entries as they will be saved: in the birthdays tab as birthdays. */
    private fun severalAsSaved(): List<Parsed> =
        if (birthday) several.mapNotNull { Store.asBirthday(this, it) } else several

    // ---------- When it is ----------

    internal fun setDay(picked: LocalDate) {
        if (birthday) {
            setBirthday(picked)
            return
        }
        // Several days stay as many.
        lastDay = lastDay?.let { last -> day?.let { picked.plusDays(ChronoUnit.DAYS.between(it, last)) } }
        smoothly()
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
        smoothly()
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
        smoothly()
        born = year
        bornChosen = true
        show()
    }

    /** The switch: the whole day, or a time again, the one it had before or one to be picked now. */
    internal fun setWholeDay(on: Boolean) {
        if (day == null || on == (time == null)) return
        val t = time
        if (on && t != null) {
            before = Timed(day, t, endTime, lastDay, whenChanged)
            setTime(null)
            return
        }
        val had = before
        if (had == null) {
            pickTime()
            return
        }
        before = null
        setTime(had.time)
        endTime = had.end
        // On another day by now, it lasts as long.
        lastDay = had.lastDay?.let { last -> day!!.plusDays(ChronoUnit.DAYS.between(had.day, last)) }
        whenChanged = had.whenChanged || day != had.day
        tidyEnd()
        show()
    }

    internal fun setTime(picked: LocalTime?) {
        val d = day
        if (d == null || (picked == null && needsTime) || birthday && isNew) return
        smoothly()
        val was = time
        val end = endTime
        if (picked == null) {
            // Without a time there is no end by the clock; days it goes on for stay.
            endTime = null
        } else if (was == null) {
            // Several days: until the last of them, at the same time for now.
            endTime = picked.takeIf { lastDay != null }
        } else if (end != null) {
            // As long as it was.
            val until = d.atTime(picked).plus(Duration.between(d.atTime(was), endDay!!.atTime(end)))
            endTime = until.toLocalTime()
            lastDay = until.toLocalDate()
        }
        time = picked
        tidyEnd()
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

    private fun pickTime() {
        if (day == null || supportFragmentManager.findFragmentByTag(TIME) != null) return
        val picker = timePicker(time ?: LocalTime.of(9, 0))
        listenTo(picker, ::setTime)
        picker.show(supportFragmentManager, TIME)
    }

    private fun listenTo(picker: MaterialDatePicker<*>, then: (LocalDate) -> Unit) {
        picker.addOnPositiveButtonClickListener { picked ->
            // The picker counts in days of UTC.
            (picked as? Long)?.let { then(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
        }
    }

    private fun timePicker(shown: LocalTime): MaterialTimePicker = MaterialTimePicker.Builder()
        .setTheme(R.style.ThemeOverlay_Merks_Clock)
        .setTimeFormat(if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
        .setHour(shown.hour)
        .setMinute(shown.minute)
        .build()

    private fun listenTo(picker: MaterialTimePicker, then: (LocalTime) -> Unit) {
        picker.addOnPositiveButtonClickListener { then(LocalTime.of(picker.hour, picker.minute)) }
        // Closed without a time: the switch for the whole day goes back to where it was.
        picker.addOnDismissListener { show() }
    }

    // ---------- When it ends ----------

    /**
     * The last day is kept only where it says something the day and the times do not: for whole days one after
     * the first; with an end by the clock one later than the day that falls on anyway, past midnight the next.
     */
    private fun tidyEnd() {
        val d = day
        val t = time
        val end = endTime
        lastDay = lastDay?.takeIf { d != null && it.isAfter(if (t == null || end == null) d else Store.endDay(d, t, end)) }
    }

    /** At what time it ends. */
    private fun pickEnd() {
        val t = time ?: return
        if (supportFragmentManager.findFragmentByTag(END) != null) return
        val picker = timePicker(endTime ?: t.plusHours(1))
        listenTo(picker, ::setEnd)
        picker.show(supportFragmentManager, END)
    }

    /** On which day it ends. */
    private fun pickLastDay() {
        val d = day ?: return
        if (supportFragmentManager.findFragmentByTag(LAST_DAY) != null) return
        val picker = laterDayPicker(d, endDay ?: d.plusDays(1))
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

    internal fun setEnd(picked: LocalTime) {
        val t = time ?: return
        smoothly()
        // The time it begins at is no end, unless some days later.
        endTime = picked.takeIf { it != t || lastDay != null }
        tidyEnd()
        endChanged = true
        show()
    }

    internal fun setLastDay(picked: LocalDate) {
        val d = day ?: return
        val t = time
        smoothly()
        lastDay = picked
        // Back to the day it begins on: there it ends later than it begins.
        if (t != null && picked == d && endTime?.isAfter(t) != true) endTime = if (t.hour < 23) t.plusHours(1) else LocalTime.of(23, 59)
        tidyEnd()
        endChanged = true
        show()
    }

    internal fun removeEnd() {
        smoothly()
        endTime = null
        lastDay = null
        endChanged = true
        show()
    }

    // ---------- When it reminds ----------

    /** The day itself, without a time: it reminds in the morning, not hours before. */
    private val wholeDay get() = time == null && !needsTime

    /** Whether it reminds as birthdays do: a birthday, and a wedding day or the like; seen to whenever the rows are shown. */
    private var asBirthdaysDo = false

    /** When it reminds unless it has times of its own, as the settings say. */
    private fun usualTimes(): List<Int> = Prefs.reminding(this).let { r ->
        val birthdays = asBirthdaysDo
        when {
            // The reminder of a birthday rings at its time in any case.
            birthdays && needsTime -> r.birthdays.filter { it == Ahead.EVE || it >= Ahead.DAY } + 0
            birthdays -> r.birthdays
            needsTime -> listOf(0)
            wholeDay -> Reminding.wholeDay(r.usual)
            else -> r.usual
        }
    }

    /** One row for each time it reminds, with a cross to take it off, and one to add another. */
    private fun showReminders() {
        seen(R.id.remind_part, hasRows && day != null)
        asBirthdaysDo = birthday || asPlanned()?.let { Plan.isBirthday(it) } == true
        val rows = findViewById<ViewGroup>(R.id.remind_rows)
        val times = remindTimes()
        val names = times.map { remindText(it) }.distinct()
        // What rings at its time and nothing else keeps that: it would not ring at all.
        val fixed = needsTime && times == listOf(0)
        val there = (0 until rows.childCount).map { rows.getChildAt(it) }.associateBy { it.tag }
        there.filterKeys { it !in names }.values.forEach { rows.removeView(it) }
        names.forEachIndexed { i, name ->
            val row = there[name] ?: layoutInflater.inflate(R.layout.item_edit_remind, rows, false).also {
                it.tag = name
                it.findViewById<TextView>(R.id.remind_value).run {
                    text = name
                    wholeTimes(this)
                }
                it.setOnClickListener { chooseRemind() }
                it.findViewById<View>(R.id.remove_remind).run {
                    contentDescription = getString(R.string.edit_remove_remind, name)
                    setOnClickListener { setRemind(remindTimes().filter { t -> remindText(t) != name }) }
                }
                rows.addView(it, i)
            }
            row.findViewById<View>(R.id.remind_icon).visibility = if (i == 0) View.VISIBLE else View.INVISIBLE
            row.findViewById<View>(R.id.remove_remind).visibility = if (fixed) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.add_remind_icon).visibility = if (names.isEmpty()) View.VISIBLE else View.INVISIBLE
    }

    private fun remindTimes(): List<Int> = Ahead.sorted(shownRemind ?: usualTimes())

    /** "1 Stunde vorher", "Am Vorabend um 18 Uhr"; for a whole day with the time of day, "Am Tag selbst um 08:00 Uhr". */
    private fun remindText(minutes: Int): String {
        val name = leadName(minutes)
        val at = if (asBirthdaysDo) Prefs.birthdayTime(this) else Reminding.MORNING
        return (if (wholeDay && minutes >= 0) getString(R.string.lead_at, name, Format.clockTime(this, at)) else name).replaceFirstChar { it.uppercase() }
    }

    private fun leadName(minutes: Int): String = if (minutes == 0 && needsTime) getString(R.string.edit_remind_on_time) else Format.lead(this, minutes, wholeDay)

    /** When this one reminds: any of the usual times, and those said for it; or as the settings say. */
    private fun chooseRemind() {
        if (day == null) return
        val now = (shownRemind ?: usualTimes()).let { if (wholeDay) Reminding.wholeDay(it) else it }
        val choices = Ahead.sorted((if (wholeDay || birthday) Lead.DAYS else Lead.entries.map { it.code }) + now)
        val before = choices.map { it in now }.toBooleanArray()
        val ticked = before.clone()
        // Beside one of the same day with a time of its own, the usual one says at what time it rings, too.
        val timed = choices.mapNotNull { Ahead.dayAndMinute(it)?.first }
        fun name(minutes: Int) = wholeTimes(if (minutes >= 0 && minutes / Ahead.DAY in timed) remindText(minutes) else leadName(minutes).replaceFirstChar { it.uppercase() })
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_remind)
            .setMultiChoiceItems(choices.map { name(it) }.toTypedArray(), ticked) { _, which, on -> ticked[which] = on }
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
        smoothly()
        remindChosen = true
        // A reminder that never rings would be none: on time then.
        remindChoice = when {
            !needsTime || times == null -> times
            birthday -> times.ifEmpty { listOf(0) }
            else -> times.takeIf { it.isNotEmpty() && it != listOf(0) }
        }
        show()
    }

    // ---------- How often ----------

    /** "Nie", "Jährlich", "Wöchentlich bis 3. März 2027": the rhythm as the choice shows it. */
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
        MaterialAlertDialogBuilder(this)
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

    // ---------- Saving ----------

    private fun lacks(what: Int) {
        missing = what
        show()
    }

    private fun save() {
        val title = text.text.toString().trim()
        val e = entry
        if (e == null) {
            saveNew()
            return
        }
        if (title.isEmpty()) {
            // All the text taken out: most likely the entry is meant to go. Asked first, so a slip costs nothing.
            lacks(R.string.edit_empty)
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.edit_empty_delete)
                .setPositiveButton(R.string.delete) { _, _ ->
                    Db(this).get(e.id)?.let { Store.remove(this, it) }
                    finish()
                }
                .setNegativeButton(R.string.edit_keep, null)
                .open()
            return
        }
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
            val last = if (start != null && day != null) lastDay?.let { start.plusDays(ChronoUnit.DAYS.between(day, it)) } else lastDay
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
        if (typed.isEmpty()) {
            lacks(R.string.edit_empty)
            return
        }
        if (birthday) {
            saveBirthday()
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

    /** A new birthday: whose and which day, every year; without either, said where it is missing. */
    private fun saveBirthday() {
        val typed = text.text.toString().trim()
        val all = severalAsSaved()
        if (all.isNotEmpty()) {
            Store.saveAll(this, all.map { Store.New(it, Store.TYPED_MARK + typed) })
            Toast.makeText(this, resources.getQuantityString(R.plurals.saved_several, all.size, all.size), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val d = day
        if (d == null) {
            lacks(R.string.write_birthday_needs_day)
            return
        }
        // With a day in the text, the rest of it is whose (none: asked for); with the day picked by hand, all of it.
        val name = recognized?.title ?: typed
        val new = Store.asBirthday(this, Parsed(Kind.APPOINTMENT, name, d.atStartOfDay(), null, true, remind = shownRemind, born = born ?: 0))
        if (new == null) {
            lacks(R.string.write_birthday_who)
            return
        }
        val saved = Store.save(this, new, Store.TYPED_MARK + typed, noteText.text.toString())
        Toast.makeText(this, getString(Format.savedLabel(this, saved)), Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        private const val ID = "id"
        private const val DAY = "day"
        private const val TIME = "time"
        private const val CHANGED = "changed"
        private const val NONE = Long.MIN_VALUE
        private const val MEANT = "meant"
        private const val NEW = -1L
        private const val AS_TEXT = "as_text"

        /** From so many letters on a typed text is read when the typing pauses this long (see textChanged). */
        private const val LONG_TEXT = 300
        private const val READ_PAUSE_MS = 400L

        /** How long rows take to move into place. */
        private const val MOVE_MS = 160L
        private const val REPEAT = "repeat"
        private const val END = "end"
        private const val LAST_DAY = "last_day"
        private const val END_CHANGED = "end_changed"
        private const val SERIES_END = "series_end"
        private const val REMIND = "remind"
        private const val BORN = "born"
        private const val BORN_CHOSEN = "born_chosen"
        private const val AS_APPOINTMENT = "as_appointment"

        /** The chips that say what a new entry is to be. */
        private val CHIPS = mapOf(Taking.ANYTHING to R.id.kind_anything, Taking.NOTE to R.id.kind_note, Taking.BIRTHDAY to R.id.kind_birthday)

        /** "YEAR:1" or "WEEK:1:2027-03-03", to keep a picked rhythm when the screen is rebuilt; "" is none. */
        private fun writeRepeat(r: Repeat) = listOfNotNull(r.unit.name, r.every.toString(), r.until?.toString()).joinToString(":")

        private fun readRepeat(s: String): Repeat? = runCatching {
            val parts = s.split(':')
            Repeat(RepeatUnit.valueOf(parts[0]), parts[1].toInt(), parts.getOrNull(2)?.let { LocalDate.parse(it) })
        }.getOrNull()

        fun intent(ctx: Context, id: Long): Intent = Intent(ctx, EditActivity::class.java).putExtra(ID, id)

        /** Writes a new entry by hand; from the notes or the birthdays tab, that ([taking]); for the day chosen in the month ([on]). */
        fun newIntent(ctx: Context, taking: Taking = Taking.ANYTHING, on: LocalDate? = null): Intent =
            Intent(ctx, EditActivity::class.java).putExtra(Taking.EXTRA, taking.name).apply { if (on != null) putExtra(MEANT, on.toEpochDay()) }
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
