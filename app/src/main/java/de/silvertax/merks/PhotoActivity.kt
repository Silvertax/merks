package de.silvertax.merks

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.PhotoDate
import de.silvertax.merks.parse.PhotoFind
import de.silvertax.merks.parse.PhotoNote
import de.silvertax.merks.parse.PhotoReader
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * "Termin fotografieren": opens the camera, reads the photo and shows what it found, to check and
 * change before it goes into the calendar. The photo is deleted as soon as it has been read; only the
 * words a date was read from stay with the entry.
 *
 * The same for what comes from elsewhere: a picture, a PDF, a calendar file or a text passed on from
 * another app ("Share" → Merks), or picked with "From a picture or file". Copies are read and
 * deleted; the original stays as it is.
 */
class PhotoActivity : MerksActivity() {
    // The screen is rebuilt only by Android itself; the model carries the photo being read over that.
    override val followsOledChanges = false

    private lateinit var model: PhotoModel
    private val handler = Handler(Looper.getMainLooper())
    private val camera = registerForActivityResult(TakePhoto()) { taken -> photoTaken(taken) }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> picked(uri) }

    private lateinit var message: View
    private lateinit var icon: ImageView
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var progress: View
    private lateinit var retake: Button
    private lateinit var byHand: Button
    private lateinit var done: Button
    private lateinit var showText: Button
    private lateinit var undo: Button
    private lateinit var asNote: Button

    private lateinit var review: View
    private lateinit var label: TextView
    private lateinit var titleMissing: View
    private lateinit var noteBox: View
    private lateinit var save: Button

    /** What was saved, as it stands in the list. */
    private lateinit var found: BlockList
    private lateinit var titleText: EditText
    private lateinit var noteText: EditText
    private lateinit var rows: LinearLayout
    private lateinit var pickAll: MaterialCheckBox
    private lateinit var sourceHint: TextView

    /** Where the camera puts the photo: a folder of its own in the cache, emptied before each photo. */
    private val shot get() = File(File(cacheDir, PHOTO_DIR), "shot.jpg")

    private val close = Runnable { if (!isFinishing) finish() }

    private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    /** A large display size or large print: little room for words in a line. */
    private val shortLines get() = resources.configuration.let { it.screenWidthDp / it.fontScale < 340 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this)[PhotoModel::class.java]
        whole = savedInstanceState != null
        // Android ended the app while the camera was open: the model is new, the saved state is not.
        if (model.stage == PhotoModel.Stage.START && savedInstanceState != null) model.restore(savedInstanceState)
        setContentView(R.layout.activity_photo)
        // Little room, or large print: a smaller picture above the message, and the buttons below it are in sight.
        findViewById<RoomLayout>(R.id.photo_root).onRoom = { height ->
            val small = height / resources.configuration.fontScale.coerceIn(1f, 1.5f) < 650
            icon.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
                width = px(if (small) 64 else 112)
                this.height = width
                topMargin = px(if (small) 8 else 24)
            }
            px(if (small) 16 else 28).let { icon.setPadding(it, it, it, it) }
        }
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { leave() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })

        message = findViewById(R.id.message)
        icon = findViewById(R.id.message_icon)
        status = findViewById(R.id.status)
        detail = findViewById(R.id.detail)
        progress = findViewById(R.id.progress)
        retake = findViewById(R.id.retake)
        byHand = findViewById(R.id.by_hand)
        done = findViewById(R.id.done)
        showText = findViewById(R.id.show_text)
        undo = findViewById(R.id.undo)
        asNote = findViewById(R.id.as_note)
        review = findViewById(R.id.review)
        label = findViewById(R.id.review_label)
        titleMissing = findViewById(R.id.photo_title_missing)
        save = findViewById(R.id.save)
        found = findViewById(R.id.found)
        noteBox = findViewById(R.id.photo_note_box)
        titleText = findViewById(R.id.photo_title)
        noteText = findViewById(R.id.photo_note)
        rows = findViewById(R.id.dates)
        pickAll = findViewById(R.id.pick_all)
        // What is ticked lives in the model.
        pickAll.isSaveEnabled = false
        pickAll.setOnCheckedChangeListener { _, on -> if (!marking) chooseAll(on) }
        // Short lines: closer to the edges, as the list has it.
        if (shortLines) rows.setPaddingRelative(px(6), rows.paddingTop, px(10), rows.paddingBottom)
        sourceHint = findViewById(R.id.source_hint)

        retake.setOnClickListener { again() }
        findViewById<View>(R.id.review_retake).setOnClickListener { again() }
        byHand.setOnClickListener {
            if (birthdays) {
                // Whose it is matters as much as when: typed in one go.
                startActivity(EditActivity.newIntent(this, Taking.BIRTHDAY))
                finish()
            } else {
                model.editing = -1
                pickDay(LocalDate.now())
            }
        }
        done.setOnClickListener { finish() }
        showText.setOnClickListener { showRead() }
        findViewById<View>(R.id.review_show_text).setOnClickListener { showRead() }
        undo.setOnClickListener { undoAll() }
        findViewById<View>(R.id.review_remind).setOnClickListener { findViewById<CompoundButton>(R.id.review_remind_on).toggle() }
        findViewById<CompoundButton>(R.id.review_remind_on).setOnCheckedChangeListener { _, on ->
            model.fileReminders = on
            showReminders()
        }
        // What was read kept as a note instead, e.g. a postal receipt: nothing to put in a calendar.
        asNote.setOnClickListener { toNote() }
        // From the dates to a note, and from the note back to the dates.
        findViewById<View>(R.id.review_as_note).setOnClickListener { if (model.stage == PhotoModel.Stage.NOTE) toDates() else toNote() }
        save.setOnClickListener { if (model.stage == PhotoModel.Stage.NOTE) saveNote() else saveAll() }
        titleText.doAfterTextChanged { titleMissing.visibility = View.GONE }

        // After a rebuild an open picker has lost who listens to it.
        (supportFragmentManager.findFragmentByTag(DAY) as? MaterialDatePicker<*>)?.let { listenTo(it) }
        (supportFragmentManager.findFragmentByTag(TIME) as? MaterialTimePicker)?.let { listenTo(it) }

        model.onDone = { if (!isFinishing && !isDestroyed) show() }
        when (model.stage) {
            PhotoModel.Stage.START -> begin()
            // The app was ended while reading or saving: read again if the photo is still there.
            PhotoModel.Stage.READING -> if (!model.busy) {
                when {
                    model.source == PhotoModel.Source.FILE || model.source == PhotoModel.Source.TEXT -> model.readShared(this, model.uris, model.shared)
                    shot.length() > 0 -> model.read(this, shot)
                    model.source == PhotoModel.Source.SCREEN -> model.fail(R.string.screen_unreadable)
                    else -> openCamera()
                }
            }
            PhotoModel.Stage.SAVING -> if (!model.busy) model.stage = if (model.noting) PhotoModel.Stage.NOTE else PhotoModel.Stage.REVIEW
            else -> {}
        }
        show()
    }

    /** Another file while this one is still on the screen, as some apps pass it on: now it is about that one. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        model.startOver()
        begin()
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        model.save(outState)
    }

    /** From the birthdays tab: what is read is a list of birthdays. */
    private val birthdays get() = model.taking == Taking.BIRTHDAY

    private fun toNote() {
        keepTyped()
        model.toNote()
        show()
    }

    private fun toDates() {
        keepTyped()
        model.toDates()
        show()
    }

    /** What is in the fields, for when this side comes back. */
    private fun keepTyped() {
        if (model.filled) model.typed[model.stage] = titleText.text.toString() to noteText.text.toString()
    }

    /**
     * Back, or the arrow at the top: from the note to the dates it was chosen instead of; else out, but
     * what was found and not saved is asked about first, as it looks as if it were in already.
     */
    private fun leave() {
        val stage = model.stage
        when {
            stage == PhotoModel.Stage.NOTE && model.insteadOfDates -> toDates()
            stage == PhotoModel.Stage.REVIEW || stage == PhotoModel.Stage.NOTE -> MaterialAlertDialogBuilder(this)
                .setTitle(R.string.edit_unsaved_title)
                .setMessage(R.string.photo_unsaved_text)
                .setPositiveButton(R.string.edit_save) { _, _ -> if (stage == PhotoModel.Stage.NOTE) saveNote() else saveAll() }
                .setNegativeButton(R.string.edit_discard) { _, _ -> finish() }
                .open()
            else -> finish()
        }
    }

    override fun onDestroy() {
        model.onDone = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** What this screen was opened for: something passed on from another app, picking a file, or the camera. */
    private fun begin() {
        // From the notes tab: what is read becomes a note; from the birthdays tab, birthdays.
        model.taking = Taking.from(intent.getStringExtra(Taking.EXTRA))
        val (uris, text) = passedOn(intent)
        val shared = intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW)
        when {
            intent.action == ACTION_SCREEN_SEARCH || intent.action == ACTION_READ_SCREEN -> readScreen()
            uris.isNotEmpty() || text != null -> {
                model.source = if (uris.isEmpty()) PhotoModel.Source.TEXT else PhotoModel.Source.FILE
                model.uris = uris
                model.shared = text
                model.readShared(this, uris, text)
            }
            shared -> {
                model.source = PhotoModel.Source.FILE
                model.fail(R.string.photo_file_unreadable)
            }
            intent.getBooleanExtra(EXTRA_PICK, false) || intent.action == ACTION_PICK -> {
                model.source = PhotoModel.Source.FILE
                openPicker()
            }
            else -> openCamera()
        }
    }

    /**
     * A picture of the screen as it was, to be read: from the long press on the bar at the bottom,
     * where the phone is set up to hand that to Merks instead of its own screen search, or from Merks
     * as the assistant or from its accessibility shortcut ([readScreenIntent]).
     */
    private fun readScreen() {
        model.source = PhotoModel.Source.SCREEN
        val bar = intent.action == ACTION_SCREEN_SEARCH
        val picture = if (bar) {
            IntentCompat.getParcelableExtra(intent, EXTRA_SCREENSHOT, Bitmap::class.java)
        } else {
            ScreenSearch.take(intent.getLongExtra(EXTRA_SCREEN_KEY, 0L))
        }
        if (picture == null) {
            // A screen that keeps itself out of screenshots, as banking apps do, comes without a picture;
            // the assistant gets none also when "Use screenshot" is off.
            val assistant = !bar && intent.getStringExtra(EXTRA_SCREEN_WAY) == ScreenSearch.Way.ASSISTANT.name
            model.fail(if (assistant) R.string.screen_unreadable_assistant else R.string.screen_unreadable)
            return
        }
        File(cacheDir, PHOTO_DIR).apply { mkdirs() }.listFiles()?.forEach { it.delete() }
        model.readScreen(this, picture, shot)
    }

    /** The files and the text another app passed on, as "Share" and "Open with" do. */
    private fun passedOn(intent: Intent): Pair<List<Uri>, String?> {
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            Intent.ACTION_VIEW -> intent.data?.let { uris += it }
            else -> return emptyList<Uri>() to null
        }
        // Some apps put what they pass on only here.
        if (uris.isEmpty()) intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it } }
        // A mail's subject often says what it is about; the text then says when.
        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n").ifEmpty { null }
            ?.takeIf { intent.action == Intent.ACTION_SEND }
        return uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.distinct() to text
    }

    /** "Try again": a new photo, or another file. */
    private fun again() = if (model.source == PhotoModel.Source.CAMERA) openCamera() else openPicker()

    private fun openPicker() {
        model.stage = PhotoModel.Stage.PICKING
        try {
            picker.launch(PICKED)
        } catch (e: ActivityNotFoundException) {
            model.fail(R.string.photo_no_picker)
        }
        show()
    }

    private fun picked(uri: Uri?) {
        if (uri == null) {
            // Nothing picked: back to what was there before, or out.
            if (model.find == null) {
                finish()
                return
            }
            model.stage = if (model.dates.isEmpty()) PhotoModel.Stage.NOTHING else PhotoModel.Stage.REVIEW
        } else {
            model.source = PhotoModel.Source.FILE
            model.uris = listOf(uri)
            model.shared = null
            model.readShared(this, listOf(uri), null)
        }
        show()
    }

    private fun openCamera() {
        val dir = File(cacheDir, PHOTO_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        model.source = PhotoModel.Source.CAMERA
        model.stage = PhotoModel.Stage.CAMERA
        try {
            camera.launch(FileProvider.getUriForFile(this, "$packageName.files", shot))
        } catch (e: ActivityNotFoundException) {
            model.fail(R.string.photo_no_camera)
        } catch (e: SecurityException) {
            model.fail(R.string.photo_no_camera)
        }
        show()
    }

    private fun photoTaken(taken: Boolean) {
        when {
            taken && shot.length() > 0 -> model.read(this, shot)
            taken -> model.fail(R.string.photo_unreadable)
            // Camera closed without a photo: back to what was there before, or out.
            model.find == null -> {
                finish()
                return
            }
            else -> model.stage = if (model.dates.isEmpty()) PhotoModel.Stage.NOTHING else PhotoModel.Stage.REVIEW
        }
        show()
    }

    private fun only(vararg visible: View) {
        for (b in listOf(retake, asNote, byHand, done, showText, undo)) b.visibility = if (b in visible) View.VISIBLE else View.GONE
    }

    @SuppressLint("SetTextI18n") // only the title and the dates of what was saved, one per line
    private fun show() {
        val stage = model.stage
        val find = model.find
        val form = stage == PhotoModel.Stage.REVIEW || stage == PhotoModel.Stage.NOTE
        review.visibility = if (form) View.VISIBLE else View.GONE
        message.visibility = if (form) View.GONE else View.VISIBLE
        progress.visibility = if (stage == PhotoModel.Stage.READING || stage == PhotoModel.Stage.SAVING) View.VISIBLE else View.GONE
        val camera = model.source == PhotoModel.Source.CAMERA
        // Saved: a tick in the app's full colour, as after speaking; else the symbol in the light one.
        fun tint(attr: Int) = android.content.res.ColorStateList.valueOf(com.google.android.material.color.MaterialColors.getColor(icon, attr))
        val saved = stage == PhotoModel.Stage.SAVED
        icon.backgroundTintList = tint(if (saved) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorPrimaryContainer)
        icon.imageTintList = tint(if (saved) com.google.android.material.R.attr.colorOnPrimary else com.google.android.material.R.attr.colorOnPrimaryContainer)
        if (!saved) found.show(emptyList())
        icon.setImageResource(
            when {
                stage == PhotoModel.Stage.SAVED -> R.drawable.ic_check
                camera -> R.drawable.ic_camera
                model.source == PhotoModel.Source.SCREEN -> R.drawable.ic_screen
                else -> R.drawable.ic_attach
            },
        )
        // Nothing to take again from a screen or a text: they were as they were.
        val again = model.source == PhotoModel.Source.CAMERA || model.source == PhotoModel.Source.FILE
        val name = getString(
            when {
                // Kept as a note, or read for one from the notes tab.
                stage == PhotoModel.Stage.NOTE || (model.taking == Taking.NOTE && stage != PhotoModel.Stage.REVIEW) -> R.string.photo_note_title
                birthdays -> R.string.photo_title_birthdays
                model.source == PhotoModel.Source.CAMERA -> R.string.photo_title
                model.source == PhotoModel.Source.FILE -> R.string.photo_title_file
                model.source == PhotoModel.Source.TEXT -> R.string.photo_title_text
                else -> R.string.photo_title_screen
            },
        )
        // Read out when it opens; beside "Save" only where there is room for both.
        title = name
        save.visibility = if (form) View.VISIBLE else View.GONE
        findViewById<MaterialToolbar>(R.id.toolbar).run {
            title = if (form && resources.configuration.let { it.screenWidthDp / it.fontScale } < 360) "" else name
            setNavigationIcon(if (form) R.drawable.ic_close else R.drawable.ic_arrow_back)
            setNavigationContentDescription(if (form) R.string.close else R.string.back)
        }
        val (other, sign) = if (camera) R.string.photo_retake to R.drawable.ic_camera else R.string.photo_pick_other to R.drawable.ic_attach
        retake.setText(other)
        (retake as com.google.android.material.button.MaterialButton).setIconResource(sign)
        findViewById<TextView>(R.id.review_retake_text).setText(other)
        findViewById<ImageView>(R.id.review_retake_icon).setImageResource(sign)
        findViewById<View>(R.id.review_retake).visibility = if (again) View.VISIBLE else View.GONE
        byHand.setText(if (birthdays) R.string.photo_birthday_by_hand else R.string.photo_by_hand)
        handler.removeCallbacks(close)
        when (stage) {
            PhotoModel.Stage.START, PhotoModel.Stage.CAMERA, PhotoModel.Stage.PICKING -> {
                status.text = ""
                detail.text = ""
                only()
            }
            PhotoModel.Stage.READING -> {
                status.setText(
                    when (model.source) {
                        PhotoModel.Source.CAMERA -> R.string.photo_reading
                        PhotoModel.Source.FILE -> R.string.photo_reading_file
                        PhotoModel.Source.TEXT -> R.string.photo_reading_text
                        PhotoModel.Source.SCREEN -> R.string.photo_reading_screen
                    },
                )
                detail.text = if (Prefs.apiKey(this).isNotEmpty()) getString(R.string.photo_reading_ai) else ""
                only()
            }
            PhotoModel.Stage.SAVING -> {
                status.setText(R.string.working)
                detail.text = ""
                only()
            }
            PhotoModel.Stage.NOTHING -> {
                // A calendar file is read to the letter: there is nothing in it that is still to come, or nothing at all.
                val calendar = find != null && find.exact && !birthdays
                val noText = find == null || (!find.byAi && find.text.isBlank())
                status.setText(
                    when {
                        calendar -> if (find!!.over > 0) R.string.photo_calendar_over else R.string.photo_calendar_empty
                        noText -> R.string.photo_no_text
                        birthdays -> R.string.photo_no_birthday
                        else -> R.string.photo_no_date
                    },
                )
                detail.text = if (calendar) {
                    if (find!!.over > 0) resources.getQuantityString(R.plurals.photo_calendar_over_text, find.over, find.over) else ""
                } else if (birthdays && !noText) getString(R.string.photo_tip_birthdays) else when (model.source) {
                    PhotoModel.Source.CAMERA -> listOfNotNull(
                        getString(R.string.photo_tip),
                        getString(R.string.photo_tip_handwriting).takeIf { Prefs.apiKey(this).isEmpty() },
                    ).joinToString("\n\n")
                    PhotoModel.Source.FILE -> getString(R.string.photo_tip_file)
                    PhotoModel.Source.TEXT -> ""
                    PhotoModel.Source.SCREEN -> getString(R.string.photo_tip_screen)
                }
                val tryAgain = if (again) retake else null
                // Something read, but no date in it: it can still be kept, as a note.
                val keep = if (find != null && !calendar && model.noteWorthy(find)) asNote else null
                val text = if (find != null && !calendar && find.text.isNotBlank()) showText else null
                only(*listOfNotNull(keep, tryAgain, byHand, text).toTypedArray())
            }
            PhotoModel.Stage.SAVED -> {
                val entries = model.saved.mapNotNull { Db(this).get(it) }
                status.text = when {
                    entries.size == 1 -> getString(Format.savedLabel(this, entries[0]))
                    else -> resources.getQuantityString(R.plurals.photo_saved, entries.size, entries.size)
                }
                showSaved(entries)
                only(done, undo)
                handler.postDelayed(close, readingTime(CLOSE_AFTER_MS + 1000 * entries.size.coerceAtMost(20)))
            }
            PhotoModel.Stage.FAILED -> {
                status.setText(model.failure.takeIf { it != 0 } ?: R.string.photo_unreadable)
                detail.text = when (model.failure) {
                    R.string.photo_file_kind -> getString(R.string.photo_file_kinds)
                    // Some apps pass a file on without letting others read it; from the phone's own files it works.
                    R.string.photo_file_unreadable -> getString(R.string.photo_file_unreadable_tip)
                    else -> ""
                }
                when {
                    model.failure == R.string.photo_no_camera || model.failure == R.string.photo_no_picker -> only(done)
                    !again -> only(done)
                    else -> only(retake, done)
                }
            }
            PhotoModel.Stage.REVIEW -> fillReview()
            PhotoModel.Stage.NOTE -> fillNote()
        }
    }

    /** What was saved, as it stands in the list; of a whole calendar how many of each name. A double booking last, in the colour of a warning. */
    private fun showSaved(entries: List<Entry>) {
        val now = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        val text = android.text.SpannableStringBuilder()
        if (entries.size > PhotoReader.MAX_DATES) {
            found.show(emptyList())
            val lines = entries.groupBy { it.title }.map { (name, own) ->
                name + " · " + if (own.size == 1) Format.whenText(this, own[0]) else resources.getQuantityString(R.plurals.photo_group, own.size, own.size)
            }
            val more = lines.size - PhotoReader.MAX_DATES
            text.append((lines.take(PhotoReader.MAX_DATES) + listOfNotNull(resources.getQuantityString(R.plurals.answer_more, more, more).takeIf { more > 0 })).joinToString("\n"))
        } else {
            val tones = Appearance.tones(this)
            found.show(entries.map { e -> e to (Plan.upcoming(e, now, zone)?.start ?: e.start) }.sortedBy { it.second ?: Long.MAX_VALUE }.map { (e, start) -> BlockList.item(this, e, start, tones) })
        }
        val all = Db(this).all()
        val color = com.google.android.material.color.MaterialColors.getColor(detail, com.google.android.material.R.attr.colorError)
        entries.asSequence().mapNotNull { Store.overlapWarning(this, it, all) }.distinct().take(3).forEach {
            if (text.isNotEmpty()) text.append("\n")
            text.append(it, android.text.style.ForegroundColorSpan(color), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        detail.text = text
    }

    /**
     * The read text as a note: a title and the text worth keeping, both to change before saving. The
     * AI's summary when it gave one, else the lines that are plainly words.
     */
    private fun fillNote() {
        val f = model.find ?: return
        if (!model.filled) {
            val typed = model.typed[PhotoModel.Stage.NOTE]
            titleText.setText(typed?.first ?: f.title.ifBlank { PhotoNote.title(f.text) }.ifBlank { getString(R.string.photo_note_title) })
            noteText.setText(typed?.second ?: model.noteText(f))
            model.filled = true
        }
        noteBox.visibility = View.VISIBLE
        showReminders()
        label.setText(R.string.photo_note_label)
        titleText.visibility = View.VISIBLE
        coming?.let { handler.removeCallbacks(it) }
        rows.removeAllViews()
        rows.visibility = View.GONE
        pickAll.visibility = View.GONE
        findViewById<View>(R.id.more_dates).visibility = View.GONE
        noteText.setHint(R.string.edit_add_text)
        // Dates were found too: back to them, should it have been a slip of the finger.
        instead(model.dates.isNotEmpty(), if (model.insteadOfDates) R.string.photo_back_to_dates else R.string.photo_as_dates_instead, R.drawable.ic_event)
        sourceHint.text = if (f.byAi) getString(R.string.photo_by_ai) else ""
        sourceHint.visibility = if (sourceHint.text.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.review_show_text).visibility = if (f.text.isBlank()) View.GONE else View.VISIBLE
    }

    /** The row that leads from the dates to a note, or back. */
    private fun instead(shown: Boolean, words: Int, sign: Int) {
        findViewById<View>(R.id.review_as_note).visibility = if (shown) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.review_as_note_text).setText(words)
        findViewById<ImageView>(R.id.review_as_note_icon).setImageResource(sign)
    }

    private fun saveNote() {
        val title = titleText.text.toString().trim()
        val text = noteText.text.toString().trim()
        if (title.isEmpty() && text.isEmpty()) {
            titleMissing.visibility = View.VISIBLE
            return
        }
        model.storeNote(this, title.ifEmpty { PhotoNote.title(text).ifEmpty { text.lines().first() } }, text)
        show()
    }

    private fun fillReview() {
        val f = model.find ?: return
        // Back from nothing: the parts a note leaves out are there again.
        rows.visibility = View.VISIBLE
        noteText.setHint(R.string.edit_add_note)
        // With dates found, it can still be kept as a note instead.
        instead(model.noteWorthy(f), R.string.photo_as_note_instead, R.drawable.ic_note)
        // A birthday needs no note.
        noteBox.visibility = if (birthdays) View.GONE else View.VISIBLE
        findViewById<View>(R.id.note_line).visibility = noteBox.visibility
        showReminders()
        // Only the first time: afterwards the fields hold what was typed, also after turning the phone.
        if (!model.filled) {
            val typed = model.typed[PhotoModel.Stage.REVIEW]
            titleText.setText(typed?.first ?: f.title.ifEmpty { getString(R.string.photo_default_title) })
            noteText.setText(typed?.second ?: f.note.orEmpty())
            model.filled = true
        }
        // A plan whose own appointments are marked: say why the others are not ticked.
        val marked = f.dates.size > 1 && f.dates.all { it.title != null } && f.dates.any { it.chosen } && f.dates.any { !it.chosen }
        // Then only the marked ones are listed, and a button brings the others.
        val folded = marked && !model.showAll
        val shown = if (folded) f.dates.count { it.chosen } else model.dates.size
        val known = model.dates.count { it.known }
        val found = resources.getQuantityString(
            when {
                birthdays -> R.plurals.photo_found_birthdays
                folded -> R.plurals.photo_found_marked_only
                marked -> R.plurals.photo_found_marked
                else -> R.plurals.photo_found
            },
            shown,
            shown,
        )
        // Photographed before: said on top, and not ticked again.
        label.text = listOfNotNull(
            found,
            resources.getQuantityString(R.plurals.photo_known_some, known, known).takeIf { known > 0 && model.dates.size > 1 },
            resources.getQuantityString(R.plurals.photo_left, f.left, f.left).takeIf { f.left > 0 },
        ).joinToString(" ")
        findViewById<Button>(R.id.more_dates).apply {
            val rest = model.dates.size - shown
            visibility = if (folded) View.VISIBLE else View.GONE
            text = resources.getQuantityString(R.plurals.photo_more_dates, rest, rest)
            setOnClickListener {
                model.showAll = true
                fillReview()
            }
        }
        // When every date has its own title, a common one is not needed.
        titleText.visibility = if (model.dates.isNotEmpty() && model.dates.all { it.title != null }) View.GONE else View.VISIBLE
        if (titleText.visibility == View.GONE) titleMissing.visibility = View.GONE
        sourceHint.text = when {
            f.byAi -> getString(R.string.photo_by_ai)
            // The AI was asked for this photo and its answer did not come.
            Prefs.apiKey(this).isNotEmpty() && !Prefs.aiOk(this) -> getString(R.string.photo_ai_failed)
            else -> ""
        }
        sourceHint.visibility = if (sourceHint.text.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.review_show_text).visibility = if (f.text.isBlank()) View.GONE else View.VISIBLE
        others = Db(this).all()
        fun wasMarked(i: Int) = f.dates.getOrNull(i)?.chosen ?: true
        val groups = model.byName()
        // One after the other, each adding its row: see [list].
        val build = ArrayList<() -> Unit>()
        fun single(i: Int) { build += { rows.addView(row(i, model.dates[i]) { markAll() }) } }
        if (groups != null) {
            for ((name, own) in groups) if (model.bundled(own)) build += group(name, own) else own.forEach(::single)
        } else if (marked && !folded) {
            // All shown: the marked ones stay on top, the others follow under a heading of their own.
            model.dates.indices.filter { wasMarked(it) }.forEach(::single)
            build += { rows.addView(layoutInflater.inflate(R.layout.item_photo_section, rows, false).also { androidx.core.view.ViewCompat.setAccessibilityHeading(it, true) }) }
            model.dates.indices.filterNot { wasMarked(it) }.forEach(::single)
        } else {
            model.dates.indices.filter { !folded || wasMarked(it) }.forEach(::single)
        }
        // The kinds in it count, not the dates one of them was opened to show.
        val tiles = groups?.sumOf { (_, own) -> if (model.bundled(own)) 1 else own.size } ?: build.size
        pickAll.visibility = if (!folded && tiles > PhotoReader.MAX_DATES) View.VISIBLE else View.GONE
        markAll()
        list(build)
    }

    /**
     * When the calendar file says to remind, and the switch for it: "Am Tag selbst um 09:00 Uhr". Off, it is as
     * the settings say. Birthdays have times of their own there.
     */
    private fun showReminders() {
        val said = model.dates.mapNotNull { d -> d.remind?.map { Format.lead(this, it, d.time == null) }?.distinct() }
        val row = findViewById<View>(R.id.review_remind)
        row.visibility = if (said.isEmpty() || birthdays || model.stage != PhotoModel.Stage.REVIEW) View.GONE else View.VISIBLE
        if (row.visibility == View.GONE) return
        findViewById<CompoundButton>(R.id.review_remind_on).isChecked = model.fileReminders
        val same = said.distinct().singleOrNull()?.joinToString(", ")
        findViewById<TextView>(R.id.review_remind_text).text = when {
            !model.fileReminders -> getString(R.string.photo_remind_off)
            same == null -> resources.getQuantityString(R.plurals.photo_remind_various, said.size, said.size)
            said.size == model.dates.size -> same.replaceFirstChar { it.titlecase(Lang.locale(this)) }
            else -> resources.getQuantityString(R.plurals.photo_remind_some, said.size, said.size, same)
        }
    }

    /** The rest of a long list, on its way. */
    private var coming: Runnable? = null

    /** The list is to be there in one go, once. */
    private var whole = false

    /**
     * Fills the list with what [build] adds, row by row. The hundreds of a whole calendar would hold the screen up
     * for seconds, so the first ones are there at once and the others follow in small lots; as many as there were
     * before stay, so that the page does not jump after a change far down.
     */
    private fun list(build: List<() -> Unit>) {
        coming?.let { handler.removeCallbacks(it) }
        // Turned round, the page goes back to where it was: then all of it has to be there.
        val before = if (whole) build.size else rows.childCount
        whole = false
        rows.removeAllViews()
        val rest = build.iterator()
        fun some(n: Int) {
            repeat(n) { if (rest.hasNext()) rest.next()() }
            coming = if (rest.hasNext()) Runnable { some(LOT) }.also { handler.post(it) } else null
        }
        some(maxOf(FIRST_LOT, before))
    }

    // What is in Merks already is not ticked along with the others, unless it is all of them.
    private fun meant(own: Collection<Int>) = own.filterNot { model.dates[it].known }.ifEmpty { own.toList() }

    private var marking = false

    /** The tick above a long list: for all of them, for none, or for some. */
    private fun markAll() {
        if (marking) return
        val all = meant(model.dates.indices.toList())
        marking = true
        pickAll.checkedState = state(all.count { model.dates[it].chosen }, all.size)
        marking = false
    }

    private fun state(on: Int, all: Int) = when (on) {
        0 -> MaterialCheckBox.STATE_UNCHECKED
        all -> MaterialCheckBox.STATE_CHECKED
        else -> MaterialCheckBox.STATE_INDETERMINATE
    }

    /** All of a whole calendar, or none, when only a few are wanted from it. */
    private fun chooseAll(on: Boolean) {
        for (i in meant(model.dates.indices.toList())) model.dates[i] = model.dates[i].copy(chosen = on)
        if (model.byName() != null) return fillReview()
        // The rows stay as they are but for their ticks: building hundreds anew would take its time.
        marking = true
        for (k in 0 until rows.childCount) rows.getChildAt(k).findViewById<MaterialCheckBox>(R.id.date_pick)?.run { isChecked = model.dates[tag as Int].chosen }
        marking = false
        markAll()
    }

    // What is in Merks already, for the hints beside the dates.
    private var others: List<Entry> = emptyList()

    /** Beside a date before it is saved: that it is in already, or that something else is at that time. */
    private fun hint(d: PhotoDate): Pair<String, Boolean>? {
        if (d.known) return getString(R.string.photo_known) to false
        val p = d.toParsed("")
        val zone = java.time.ZoneId.systemDefault()
        fun millis(t: java.time.LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        val e = Entry(-1, p.kind, p.title, "", millis(p.start), millis(p.end), p.allDay, null, 0, repeat = p.repeat)
        return Store.overlapWarning(this, e, others)?.let { it to true }
    }

    /**
     * The many dates of one name in a calendar file as one row: "Restabfall, 26 Termine, 5. Januar bis 21.
     * Dezember", to be ticked or not all at once. The arrow shows them one by one below.
     */
    private fun group(name: String, own: List<Int>): List<() -> Unit> {
        val v = layoutInflater.inflate(R.layout.item_photo_date, rows, false)
        wholeTimes(v.findViewById(R.id.date_day), v.findViewById(R.id.date_time))
        val dates = own.map { model.dates[it] }
        val open = name in model.open
        val pick = v.findViewById<MaterialCheckBox>(R.id.date_pick)
        pick.isSaveEnabled = false
        val meant = meant(own)
        fun mark() {
            marking = true
            pick.checkedState = state(meant.count { model.dates[it].chosen }, meant.size)
            marking = false
            markAll()
        }
        mark()
        pick.setOnCheckedChangeListener { _, on ->
            if (marking) return@setOnCheckedChangeListener
            for (i in meant) model.dates[i] = model.dates[i].copy(chosen = on)
            markAll()
            if (open) fillReview() else paint(v, on)
        }
        val number = resources.getQuantityString(R.plurals.photo_group, own.size, own.size)
        // One time for all of them is said here; else each has its own below.
        val time = dates.map { it.copy(day = dates[0].day, source = "", detail = null, known = false, chosen = true, remind = null) }.distinct().singleOrNull()
            ?.takeIf { it.time != null }?.let { Format.photoTime(this, it) }
        val span = listOfNotNull(Format.span(this, dates.first().day, dates.last().day), time).joinToString(" · ")
        v.findViewById<TextView>(R.id.date_title).apply {
            text = name
            visibility = View.VISIBLE
        }
        v.findViewById<TextView>(R.id.date_day).text = number
        v.findViewById<TextView>(R.id.date_time).text = span
        // Many days: none in front.
        v.findViewById<View>(R.id.date_mark).visibility = View.GONE
        paint(v, dates.any { it.chosen })
        pick.contentDescription = listOf(name, number, span).joinToString(", ")
        val detail = dates.map { it.detail }.distinct().singleOrNull()
        v.findViewById<TextView>(R.id.date_detail).apply {
            text = detail.orEmpty()
            visibility = if (detail == null) View.GONE else View.VISIBLE
        }
        val known = dates.count { it.known }
        v.findViewById<TextView>(R.id.date_hint).apply {
            text = resources.getQuantityString(R.plurals.photo_known_some, known, known)
            visibility = if (known == 0) View.GONE else View.VISIBLE
        }
        v.findViewById<View>(R.id.date_row).setOnClickListener { pick.toggle() }
        v.findViewById<android.widget.ImageButton>(R.id.date_change).apply {
            setImageResource(R.drawable.ic_expand)
            rotation = if (open) 180f else 0f
            contentDescription = getString(if (open) R.string.photo_group_close else R.string.photo_group_open)
            androidx.appcompat.widget.TooltipCompat.setTooltipText(this, contentDescription)
            setOnClickListener {
                if (!model.open.remove(name)) model.open += name
                fillReview()
            }
        }
        val itself = listOf { rows.addView(v) }
        if (!open) return itself
        val side = (24 * resources.displayMetrics.density).toInt()
        return itself + own.map { i ->
            {
                val one = row(i, model.dates[i]) { mark() }
                // Its name stands above, and what goes for all of them.
                one.findViewById<View>(R.id.date_title).visibility = View.GONE
                if (detail != null) one.findViewById<View>(R.id.date_detail).visibility = View.GONE
                (one.layoutParams as android.view.ViewGroup.MarginLayoutParams).marginStart = side
                rows.addView(one)
            }
        }
    }

    private fun row(i: Int, d: PhotoDate, onPick: () -> Unit = {}): View {
        val v = layoutInflater.inflate(R.layout.item_photo_date, rows, false)
        // The day stands at the first of its dates, if that is right above.
        val above = rows.getChildAt(rows.childCount - 1)?.findViewById<View>(R.id.date_mark)?.tag
        v.findViewById<View>(R.id.date_mark).tag = d.day
        wholeTimes(v.findViewById(R.id.date_day), v.findViewById(R.id.date_time))
        val several = model.dates.size > 1
        val pick = v.findViewById<MaterialCheckBox>(R.id.date_pick)
        // The rows share their ids; what is ticked lives in the model, not in the saved view state.
        pick.isSaveEnabled = false
        pick.visibility = if (several) View.VISIBLE else View.GONE
        pick.isChecked = d.chosen
        pick.tag = i
        v.findViewById<View>(R.id.date_words).updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> { marginStart = px(if (!several) 10 else if (shortLines) 0 else 2) }
        // All of the words that fit: closer to the pencil, which can be hit beside it too.
        if (shortLines) v.findViewById<View>(R.id.date_change).updateLayoutParams { width = px(40) }
        pick.setOnCheckedChangeListener { _, on ->
            model.dates[i] = model.dates[i].copy(chosen = on)
            paint(v, on)
            onPick()
        }
        // Of a birthday the day, and the year when it is that of birth; the weekday then says nothing.
        val day = when {
            !birthdays -> Format.dayText(this, d.day)
            d.day.isBefore(LocalDate.now()) -> Format.dayOfBirth(this, d.day)
            else -> Format.dayAndMonth(this, d.day)
        }
        v.findViewById<DayMark>(R.id.date_mark).show(d.day.takeIf { it != above }?.let { if (birthdays) comingBack(it, LocalDate.now()) else it }, named = true)
        v.findViewById<TextView>(R.id.date_day).run {
            text = day
            // The day in front says it, unless it is in another year, or someone's day of birth.
            visibility = if (birthdays || d.day.year != LocalDate.now().year) View.VISIBLE else View.GONE
        }
        // From a plan or a calendar file a date can bring its own title and room, and be a series.
        val time = listOfNotNull(Format.photoTime(this, d).takeIf { !birthdays }, d.repeat?.let { Format.repeatText(this, it, d.day) }).joinToString(" · ")
        v.findViewById<TextView>(R.id.date_time).run {
            // On a line of its own.
            text = time.replaceFirstChar { it.titlecase(Lang.locale(context)) }
            visibility = if (time.isEmpty()) View.GONE else View.VISIBLE
        }
        // Read out: which date is ticked, not just that something is.
        pick.contentDescription = listOfNotNull(d.title, day, time.ifEmpty { null }).joinToString(", ")
        v.findViewById<TextView>(R.id.date_title).apply {
            text = d.title.orEmpty()
            visibility = if (d.title == null) View.GONE else View.VISIBLE
        }
        v.findViewById<TextView>(R.id.date_detail).apply {
            text = d.detail.orEmpty()
            visibility = if (d.detail == null) View.GONE else View.VISIBLE
        }
        val hint = hint(d)
        v.findViewById<TextView>(R.id.date_hint).apply {
            text = hint?.first
            visibility = if (hint == null) View.GONE else View.VISIBLE
            tag = hint?.second
        }
        paint(v, d.chosen || !several)
        v.findViewById<View>(R.id.date_row).setOnClickListener { if (several) pick.toggle() else change(i) }
        v.findViewById<View>(R.id.date_change).setOnClickListener { change(i) }
        return v
    }

    /** A date in the colour it will have in the list when it is [chosen]; when not, only its outline, and quieter. */
    private fun paint(v: View, chosen: Boolean) {
        fun colour(attr: Int) = com.google.android.material.color.MaterialColors.getColor(v, attr)
        val m = com.google.android.material.R.attr.colorPrimaryContainer to com.google.android.material.R.attr.colorOnPrimaryContainer
        val (ground, on) = if (birthdays) R.attr.merksBirthday to R.attr.merksOnBirthday else m
        val ink = colour(if (chosen) on else com.google.android.material.R.attr.colorOnSurfaceVariant)
        v.findViewById<com.google.android.material.card.MaterialCardView>(R.id.date_card).run {
            setCardBackgroundColor(if (chosen) colour(ground) else android.graphics.Color.TRANSPARENT)
            strokeColor = colour(com.google.android.material.R.attr.colorOutlineVariant)
            strokeWidth = if (chosen) 0 else (resources.displayMetrics.density).toInt()
        }
        for (id in listOf(R.id.date_title, R.id.date_day, R.id.date_time, R.id.date_detail)) v.findViewById<TextView>(id).setTextColor(ink)
        v.findViewById<TextView>(R.id.date_hint).run { setTextColor(if (tag == true) colour(com.google.android.material.R.attr.colorError) else ink) }
        v.findViewById<ImageView>(R.id.date_change).imageTintList = android.content.res.ColorStateList.valueOf(ink)
    }

    /** The day and the time; of a date with a name of its own (in a plan, on a list) also the name, as it may be misread. */
    private fun change(i: Int) {
        val d = model.dates.getOrNull(i) ?: return
        fun whenToo() {
            model.editing = i
            pickDay(d.day)
        }
        if (d.title == null) {
            whenToo()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(d.title)
            .setItems(arrayOf(getString(R.string.photo_change_text), getString(R.string.photo_change_when))) { _, which -> if (which == 0) changeText(i) else whenToo() }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    private fun changeText(i: Int) {
        val field = EditText(this).apply {
            setText(model.dates.getOrNull(i)?.title.orEmpty())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSelection(length())
        }
        val side = (24 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply {
            setPadding(side, side / 3, side, 0)
            addView(field)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.photo_change_text)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ -> named(i, field.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    /** Date [i] goes by [title] from now on; also the way in for tests. */
    internal fun named(i: Int, title: String) {
        val d = model.dates.getOrNull(i) ?: return
        val name = title.trim().ifEmpty { return }
        model.dates[i] = model.recognised(this, d.copy(title = if (birthdays) Store.birthdayTitle(this, name) else name, chosen = true, known = false))
        show()
    }

    private fun pickDay(shown: LocalDate) {
        if (supportFragmentManager.findFragmentByTag(DAY) != null) return
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTheme(R.style.ThemeOverlay_Merks_Calendar)
            .setSelection(shown.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            .build()
        listenTo(picker)
        picker.show(supportFragmentManager, DAY)
    }

    private fun listenTo(picker: MaterialDatePicker<*>) {
        picker.addOnPositiveButtonClickListener { picked ->
            // The picker counts in days of UTC.
            (picked as? Long)?.let {
                model.pickedDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                // A birthday has no time.
                if (birthdays) setWhen(null) else pickTime()
            }
        }
    }

    private fun pickTime() {
        if (supportFragmentManager.findFragmentByTag(TIME) != null) return
        val shown = model.dates.getOrNull(model.editing)?.time ?: LocalTime.of(9, 0)
        val picker = MaterialTimePicker.Builder()
            .setTheme(R.style.ThemeOverlay_Merks_Clock)
            .setTimeFormat(if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
            .setHour(shown.hour)
            .setMinute(shown.minute)
            .build()
        listenTo(picker)
        picker.show(supportFragmentManager, TIME)
    }

    private fun listenTo(picker: MaterialTimePicker) {
        picker.addOnPositiveButtonClickListener { setWhen(LocalTime.of(picker.hour, picker.minute)) }
        picker.addOnNegativeButtonClickListener { setWhen(null) }
        picker.addOnCancelListener { setWhen(null) }
    }

    /** What the two pickers end with for [row] (-1: a new date); also the way in for tests. */
    internal fun picked(row: Int, day: LocalDate, time: LocalTime?) {
        model.editing = row
        model.pickedDay = day
        setWhen(time)
    }

    /** The day from the date picker with [time]; null keeps the time a date had, or makes a new one whole-day. */
    private fun setWhen(time: LocalTime?) {
        val day = model.pickedDay ?: return
        model.pickedDay = null
        val old = model.dates.getOrNull(model.editing)
        if (old == null) {
            model.dates += PhotoDate(day, time, chosen = true)
            if (model.find == null) model.find = PhotoFind("", null, emptyList())
            model.stage = PhotoModel.Stage.REVIEW
        } else {
            val t = time ?: old.time
            // Moved to another day, a stay keeps its length; a new start keeps the appointment's length.
            val last = if (t == null) old.lastDay?.plusDays(ChronoUnit.DAYS.between(old.day, day)) else null
            // Also past midnight, as the clock goes round.
            val end = if (t != null && old.time != null && old.end != null) t.plus(Duration.between(old.time, old.end)) else null
            model.dates[model.editing] = model.recognised(this, old.copy(day = day, time = t, end = end, lastDay = last, chosen = true, known = false))
        }
        show()
    }

    private fun saveAll() {
        val title = titleText.text.toString().trim()
        if (title.isEmpty() && model.dates.any { (it.chosen || model.dates.size == 1) && it.title == null }) {
            titleMissing.visibility = View.VISIBLE
            return
        }
        if (model.dates.size > 1 && model.dates.none { it.chosen }) {
            Toast.makeText(this, R.string.photo_pick_one, Toast.LENGTH_LONG).show()
            return
        }
        model.store(this, title, noteText.text.toString())
        show()
    }

    private fun undoAll() {
        undo.isEnabled = false
        done.isEnabled = false
        model.takeBack(this) {
            Toast.makeText(this, R.string.undone, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun showRead() {
        val text = model.find?.text.orEmpty().trim()
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(
                when (model.source) {
                    PhotoModel.Source.CAMERA -> R.string.photo_text_title
                    PhotoModel.Source.SCREEN -> R.string.photo_text_title_screen
                    else -> R.string.photo_text_title_file
                },
            )
            .setMessage(text)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.photo_copy) { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.photo_text_title_file), text))
                // Android 13 shows itself what was copied.
                if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.photo_copied, Toast.LENGTH_SHORT).show()
            }
            .open()
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    companion object {
        /** The day on which someone born on [day] has the next birthday, as the list will have it: 29 February is itself again in a leap year. */
        internal fun comingBack(day: LocalDate, today: LocalDate): LocalDate =
            (0..1).map { day.plusYears((today.year - day.year + it).toLong()) }.first { !it.isBefore(today) }

        const val PHOTO_DIR = "photo"

        /** Where copies of what came from elsewhere are read; emptied before and after. */
        const val IMPORT_DIR = "import"

        /** Opens the screen for picking a picture or a file instead of the camera. */
        const val EXTRA_PICK = "pick"

        /**
         * Opens the file picker right away. Its own action keeps it apart from the camera when both
         * sit on the home screen: Android would otherwise take the two for the same tap.
         */
        fun pickIntent(ctx: Context): Intent =
            Intent(ctx, PhotoActivity::class.java).setAction(ACTION_PICK).putExtra(EXTRA_PICK, true)

        private const val ACTION_PICK = "de.silvertax.merks.action.PICK_FILE"

        /**
         * What the phone sends its screen search ("Circle to Search") on a long press on the bar at the
         * bottom, and the picture of the screen with it. Merks gets it where the phone is set up to send
         * it to Merks, which takes a module on a rooted phone (see the README).
         */
        const val ACTION_SCREEN_SEARCH = "android.app.contextualsearch.action.LAUNCH_CONTEXTUAL_SEARCH"
        const val EXTRA_SCREENSHOT = "android.app.contextualsearch.extra.SCREENSHOT"

        /** A picture of the screen from Merks as the assistant or from its accessibility shortcut. */
        const val ACTION_READ_SCREEN = "de.silvertax.merks.action.READ_SCREEN"
        private const val EXTRA_SCREEN_KEY = "screen_key"
        private const val EXTRA_SCREEN_WAY = "screen_way"

        /** Opens the photo screen to read [picture], taken on the [way] it came; null when none came. */
        fun readScreenIntent(ctx: Context, picture: Bitmap?, way: ScreenSearch.Way): Intent =
            Intent(ctx, PhotoActivity::class.java).setAction(ACTION_READ_SCREEN)
                .putExtra(EXTRA_SCREEN_KEY, picture?.let { ScreenSearch.handOver(it) } ?: 0L)
                .putExtra(EXTRA_SCREEN_WAY, way.name)

        /**
         * What the file picker offers. Many web sites hand out calendar files (refuse collections, matches)
         * as "some data", or under a name of their own: what is really in a file is looked at when it is read.
         * An archive is how Google hands out its calendars.
         */
        private val PICKED = arrayOf(
            "image/*", "application/pdf", "text/calendar", "text/*",
            "application/ics", "application/x-ics", "application/ical", "application/calendar", "application/icalendar",
            "application/octet-stream", "binary/octet-stream", "application/force-download", "application/x-download", "application/download",
            "application/unknown", "application/x-unknown", "application/zip", "application/x-zip-compressed",
        )
        private const val DAY = "photo_day"
        private const val TIME = "photo_time"
        private const val CLOSE_AFTER_MS = 10_000

        /** So many rows are there at once, more than any screen shows, and the others come so many at a time. */
        private const val FIRST_LOT = 40
        private const val LOT = 10
    }
}

/** What the photo screen is doing. Outlives turning the phone, and is saved for a restart. */
class PhotoModel : ViewModel() {
    enum class Stage { START, CAMERA, PICKING, READING, REVIEW, NOTHING, SAVING, SAVED, FAILED, NOTE }

    /** Where it came from: the camera, a file, a text another app passed on, or the screen. */
    enum class Source { CAMERA, FILE, TEXT, SCREEN }

    var stage = Stage.START
    var source = Source.CAMERA

    /** From the notes tab: what is read becomes a note, dates or not; from the birthdays tab, birthdays. */
    var taking = Taking.ANYTHING

    /** What was typed into the two fields on the side left, dates or note, for when it comes back. */
    val typed = mutableMapOf<Stage, Pair<String, String>>()

    /** What is being saved is a note, not dates: where to go back to when saving was cut off. */
    var noting = false

    /** What came from elsewhere, kept for reading it once more after Android ended the app. */
    var uris: List<Uri> = emptyList()
    var shared: String? = null
    var find: PhotoFind? = null

    /** The dates as shown, with what was ticked and changed. */
    val dates = mutableListOf<PhotoDate>()

    /** Why it failed, a string resource. */
    var failure = 0
    var saved: List<Long> = emptyList()

    /** Those among them that were there before: birthdays that only gained their year. */
    private var savedBefore: List<Long> = emptyList()

    /** The row whose day and time are being changed; -1 for a date added by hand. */
    var editing = -1

    /** The day picked for [editing], waiting for its time. */
    var pickedDay: LocalDate? = null

    /** Title and note were put into the fields once. */
    var filled = false

    /** On a plan with marked appointments: also the ones that are not marked are listed. */
    var showAll = false

    /** Whether to remind when the calendar file says so, not as the settings do. */
    var fileReminders = true

    /** The names in a calendar file whose dates are shown one by one (see [byName]). */
    val open = mutableSetOf<String>()

    /**
     * A calendar file with many dates under few names, as of a year's refuse collections: the numbers of
     * the [dates] by name, in the order they come. Null when each is better shown by itself: few dates, or
     * ones read from a photo, where every single one needs a look.
     */
    fun byName(): List<Pair<String, List<Int>>>? {
        val f = find ?: return null
        if (!f.exact || dates.size <= PhotoReader.MAX_DATES) return null
        val names = dates.indices.groupBy { dates[it].title ?: f.title }.toList()
        return names.takeIf { it.any { (_, own) -> bundled(own) } }
    }

    /** Whether the dates [own] of one name are one row. */
    fun bundled(own: List<Int>) = own.size >= GROUP

    /** Reading or saving runs in the background. */
    @Volatile
    var busy = false
        private set

    /** Told when background work is over; null while the screen is being rebuilt. */
    var onDone: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())

    /** Counts what was begun here: what an earlier one still brings after [startOver] is of no interest any more. */
    private var round = 0

    /** Forgets what is on the screen, for another file. */
    fun startOver() {
        round++
        busy = false
        stage = Stage.START
        source = Source.CAMERA
        find = null
        dates.clear()
        typed.clear()
        noting = false
        insteadOfDates = false
        uris = emptyList()
        shared = null
        failure = 0
        saved = emptyList()
        savedBefore = emptyList()
        editing = -1
        pickedDay = null
        filled = false
        showAll = false
        fileReminders = true
        open.clear()
    }

    fun fail(why: Int) {
        failure = why
        stage = Stage.FAILED
    }

    /** Reads the photo in [file] (or the picture of the screen) in the background and deletes it afterwards, whatever happens. */
    fun read(ctx: Context, file: File) = work(ctx, R.string.photo_unreadable, { file.delete() }) {
        if (source == Source.SCREEN) PhotoScan.readScreen(ctx.applicationContext, file)
        else PhotoScan.read(ctx.applicationContext, file, birthdays = taking == Taking.BIRTHDAY)
    }

    /**
     * Reads a picture of the screen in the background. It is written to [file] first, to be read like a
     * photo (and once more, should Android end the app meanwhile), and deleted afterwards.
     */
    fun readScreen(ctx: Context, picture: Bitmap, file: File) = work(ctx, R.string.screen_unreadable, { file.delete() }) {
        file.parentFile?.mkdirs()
        // A picture straight from the graphics memory is copied first; compressing reads its pixels.
        val plain = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        file.outputStream().use { plain.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        PhotoScan.readScreen(ctx.applicationContext, file)
    }

    /**
     * Reads what another app passed on or what was picked: [uris] are copied into the cache first,
     * since the right to read them ends with this screen, and the copies are deleted afterwards.
     * Only what other apps hand over is read: not the app's own files, not plain paths.
     */
    fun readShared(ctx: Context, uris: List<Uri>, text: String?) {
        val app = ctx.applicationContext
        // A folder of its own: cleaning up after an earlier file must not take this one away.
        val dir = File(File(app.cacheDir, PhotoActivity.IMPORT_DIR), "$round")
        work(ctx, R.string.photo_file_unreadable, { dir.deleteRecursively() }) {
            dir.parentFile?.deleteRecursively()
            dir.mkdirs()
            val files = uris.take(MAX_FILES).mapIndexedNotNull { i, uri -> copy(app, uri, File(dir, "in$i")) }
            if (files.isEmpty() && text.isNullOrBlank()) throw PhotoScan.Unreadable(R.string.photo_file_unreadable)
            PhotoScan.readAll(app, files, text, birthdays = taking == Taking.BIRTHDAY)
        }
    }

    private fun copy(ctx: Context, uri: Uri, to: File): File? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority == "${ctx.packageName}.files") return null
        return try {
            val complete = ctx.contentResolver.openInputStream(uri)?.use { input ->
                to.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        // A film or a whole archive is no letter: stop rather than fill the phone.
                        if (total > MAX_FILE_BYTES) return@use false
                        out.write(buffer, 0, n)
                    }
                    true
                }
            } ?: false
            to.takeIf { complete && it.length() > 0 }
        } catch (e: Exception) {
            null
        }
    }

    /** Runs [reading] in the background, then [cleanUp] whatever happens, and shows what was found. */
    private fun work(ctx: Context, unreadable: Int, cleanUp: () -> Unit, reading: () -> PhotoFind) {
        val app = ctx.applicationContext
        val mine = round
        stage = Stage.READING
        busy = true
        Thread {
            var found: PhotoFind? = null
            var shown: List<PhotoDate> = emptyList()
            var why = unreadable
            try {
                found = reading().let { if (taking == Taking.BIRTHDAY) it.copy(dates = birthdays(app, it.dates, it.title)) else it }
                val all = Db(app).all()
                shown = found.dates.map { recognised(app, it, all, found.title) }
            } catch (e: PhotoScan.Unreadable) {
                why = e.why
            } catch (e: Throwable) {
                why = unreadable
            } finally {
                runCatching(cleanUp)
            }
            main.post {
                if (mine != round) return@post
                busy = false
                val f = found
                if (f == null) {
                    fail(why)
                } else {
                    find = f
                    dates.clear()
                    dates += shown
                    typed.clear()
                    filled = false
                    showAll = false
                    fileReminders = true
                    open.clear()
                    stage = when {
                        // A calendar file is about dates, wherever it was opened from.
                        taking == Taking.NOTE && noteWorthy(f) && !(f.exact && f.dates.isNotEmpty()) -> Stage.NOTE
                        f.dates.isEmpty() -> Stage.NOTHING
                        else -> Stage.REVIEW
                    }
                }
                onDone?.invoke()
            }
        }.start()
    }

    /** Whose day it is and when, as birthdays every year; what names nobody stays out. */
    private fun birthdays(ctx: Context, dates: List<PhotoDate>, title: String): List<PhotoDate> = dates.mapNotNull { d ->
        // The only one in a calendar file has its name above it.
        Store.asBirthday(ctx, d.toParsed(title))?.let { b ->
            d.copy(title = b.title, time = null, end = null, lastDay = null, repeat = b.repeat, chosen = true, remind = null)
        }
    }

    /**
     * [d] with whether it is in Merks already, among [all]: then said, and not ticked. One alone is
     * saved with a tap on the button anyway, tick or not.
     */
    fun recognised(ctx: Context, d: PhotoDate, all: List<Entry> = Db(ctx).all(), title: String = find?.title.orEmpty()): PhotoDate {
        val known = Store.isKnown(d.toParsed(title), all)
        return d.copy(known = known, chosen = d.chosen && !known)
    }

    /** Whether [f] holds anything to keep as a note: a summary, a title or text read. */
    fun noteWorthy(f: PhotoFind) = !f.summary.isNullOrBlank() || f.title.isNotBlank() || PhotoNote.clean(f.text).isNotEmpty()

    /** The text a note of [f] starts with: the AI's summary, else the lines that are plainly words. */
    fun noteText(f: PhotoFind): String =
        f.summary?.takeIf { it.isNotBlank() } ?: PhotoNote.clean(f.text).ifEmpty { f.note.orEmpty() }

    /** The note was chosen on the page with the dates found, so back leads there again. */
    var insteadOfDates = false
        private set

    /** Shows what was read as a note to save instead. */
    fun toNote() {
        insteadOfDates = stage == Stage.REVIEW
        filled = false
        stage = Stage.NOTE
    }

    /** Back from the note to the dates found. */
    fun toDates() {
        filled = false
        stage = Stage.REVIEW
    }

    private fun mark() = when (source) {
        Source.CAMERA -> Store.PHOTO_MARK
        Source.SCREEN -> Store.SCREEN_MARK
        else -> Store.FILE_MARK
    }

    /** Saves a note with [title] and [text]; the whole text read stays with it, as where it came from. */
    fun storeNote(ctx: Context, title: String, text: String) {
        val app = ctx.applicationContext
        val read = find?.text?.trim().orEmpty().ifEmpty { text }.take(PhotoNote.MAX * 2)
        val from = mark() + read.ifEmpty { title }
        noting = true
        val mine = round
        stage = Stage.SAVING
        busy = true
        Thread {
            val id = try {
                Store.save(app, Parsed(Kind.NOTE, title, null, null, false), from, text.ifEmpty { null }).id
            } catch (e: Exception) {
                null
            }
            main.post {
                if (mine != round) return@post
                busy = false
                if (id == null) {
                    fail(R.string.err_save)
                } else {
                    saved = listOf(id)
                    stage = Stage.SAVED
                }
                onDone?.invoke()
            }
        }.start()
    }

    /** Saves the ticked dates under [title], each as an appointment with [note]. */
    fun store(ctx: Context, title: String, note: String) {
        val app = ctx.applicationContext
        // One alone has no tick to set: it is what the button is about.
        val picked = dates.filter { it.chosen || dates.size == 1 }
        val reminders = fileReminders
        val mark = mark()
        noting = false
        val mine = round
        stage = Stage.SAVING
        busy = true
        Thread {
            val ids = try {
                Store.saveAll(
                    app,
                    picked.map { d ->
                        // The room or remark of this date first, then what goes for all of them.
                        val own = listOfNotNull(d.detail, note.trim().ifEmpty { null }).joinToString("\n")
                        val parsed = d.toParsed(title).let { if (reminders) it else it.copy(remind = null) }
                        Store.New(parsed, mark + d.source.ifEmpty { d.title ?: title }, own, d.without)
                    },
                ).map { it.id }
            } catch (e: Exception) {
                null
            }
            main.post {
                if (mine != round) return@post
                busy = false
                if (ids == null) {
                    fail(R.string.err_save)
                } else {
                    saved = ids
                    savedBefore = ids.filter { Prefs.hasBefore(app, it) }
                    stage = Stage.SAVED
                }
                onDone?.invoke()
            }
        }.start()
    }

    /** Takes back what was saved and calls [then]; a hundred at once take a moment, so that is done in the background. */
    fun takeBack(ctx: Context, then: () -> Unit) {
        val app = ctx.applicationContext
        val ids = saved
        val before = savedBefore
        fun work() = Db(app).let { db -> Store.takeBack(app, ids.mapNotNull { db.get(it) }, before) }
        saved = emptyList()
        if (ids.size <= PhotoReader.MAX_DATES) {
            work()
            then()
            return
        }
        Thread {
            runCatching { work() }
            main.post(then)
        }.start()
    }

    override fun onCleared() {
        onDone = null
    }

    fun save(out: Bundle) {
        val f = find
        val o = JSONObject()
            .put("stage", stage.name)
            .put("source", source.name)
            .put("taking", taking.name)
            .put("noting", noting)
            .put("insteadOfDates", insteadOfDates)
            .put("uris", JSONArray(uris.map { it.toString() }))
            .put("shared", shared ?: JSONObject.NULL)
            .put("failure", failure)
            .put("editing", editing)
            .put("filled", filled)
            .put("showAll", showAll)
            .put("fileReminders", fileReminders)
            .put("open", JSONArray(open.toList()))
            .put("picked", pickedDay?.toEpochDay() ?: JSONObject.NULL)
            .put("saved", JSONArray(saved))
            .put("savedBefore", JSONArray(savedBefore))
            .put("typed", JSONObject().also { t -> typed.forEach { (s, v) -> t.put(s.name, JSONArray(listOf(v.first, v.second))) } })
            .put("dates", JSONArray(dates.map { dateJson(it) }))
        if (f != null) {
            o.put("title", f.title).put("note", f.note ?: JSONObject.NULL).put("text", f.text).put("ai", f.byAi)
                .put("exact", f.exact).put("left", f.left).put("over", f.over)
                .put("summary", f.summary ?: JSONObject.NULL)
                // What the page itself had marked, apart from what is ticked by now.
                .put("marked", JSONArray(f.dates.map { it.chosen }))
        }
        // Packed: with the hundreds of dates of a whole calendar it is more than Android likes to keep.
        val packed = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(packed).use { it.write(o.toString().toByteArray()) }
        out.putByteArray(STATE, packed.toByteArray())
    }

    fun restore(from: Bundle) {
        val o = from.getByteArray(STATE)?.let { packed ->
            runCatching { JSONObject(java.util.zip.GZIPInputStream(packed.inputStream()).use { String(it.readBytes()) }) }.getOrNull()
        } ?: return
        stage = runCatching { Stage.valueOf(o.getString("stage")) }.getOrDefault(Stage.START)
        source = runCatching { Source.valueOf(o.getString("source")) }.getOrDefault(Source.CAMERA)
        taking = Taking.from(o.optString("taking"))
        noting = o.optBoolean("noting")
        insteadOfDates = o.optBoolean("insteadOfDates")
        uris = o.optJSONArray("uris")?.let { a -> (0 until a.length()).map { Uri.parse(a.getString(it)) } }.orEmpty()
        shared = if (o.isNull("shared")) null else o.optString("shared")
        failure = o.optInt("failure")
        editing = o.optInt("editing", -1)
        pickedDay = if (o.isNull("picked")) null else LocalDate.ofEpochDay(o.getLong("picked"))
        saved = o.optJSONArray("saved")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()
        savedBefore = o.optJSONArray("savedBefore")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()
        dates.clear()
        o.optJSONArray("dates")?.let { a -> for (i in 0 until a.length()) dates += dateFrom(a.getJSONObject(i)) }
        if (o.has("title")) {
            val marked = o.optJSONArray("marked")
            find = PhotoFind(
                o.getString("title"),
                if (o.isNull("note")) null else o.getString("note"),
                dates.mapIndexed { i, d -> d.copy(chosen = marked?.optBoolean(i, true) ?: d.chosen, known = false) },
                o.optString("text"),
                o.optBoolean("ai"),
                if (o.isNull("summary")) null else o.optString("summary").ifEmpty { null },
                o.optBoolean("exact"),
                o.optInt("left"),
                o.optInt("over"),
            )
        }
        // Once filled, the fields keep what was typed: Android puts it back by itself.
        filled = o.optBoolean("filled")
        o.optJSONObject("typed")?.let { t ->
            for (s in Stage.entries) t.optJSONArray(s.name)?.let { typed[s] = it.optString(0) to it.optString(1) }
        }
        showAll = o.optBoolean("showAll")
        fileReminders = o.optBoolean("fileReminders", true)
        open.clear()
        o.optJSONArray("open")?.let { a -> for (i in 0 until a.length()) open += a.getString(i) }
    }

    private fun dateJson(d: PhotoDate) = JSONObject()
        .put("title", d.title ?: JSONObject.NULL)
        .put("detail", d.detail ?: JSONObject.NULL)
        .put("repeat", d.repeat?.let { "${it.unit.name}:${it.every}:${it.until?.toEpochDay() ?: ""}" } ?: JSONObject.NULL)
        .put("known", d.known)
        .put("day", d.day.toEpochDay())
        .put("time", d.time?.toSecondOfDay() ?: -1)
        .put("end", d.end?.toSecondOfDay() ?: -1)
        .put("last", d.lastDay?.toEpochDay() ?: JSONObject.NULL)
        .put("source", d.source)
        .put("chosen", d.chosen)
        .put("without", if (d.without.isEmpty()) JSONObject.NULL else JSONArray(d.without.map { it.toEpochDay() }))
        .put("remind", d.remind?.let { JSONArray(it) } ?: JSONObject.NULL)

    private fun dateFrom(o: JSONObject) = PhotoDate(
        LocalDate.ofEpochDay(o.getLong("day")),
        o.optInt("time", -1).takeIf { it >= 0 }?.let { LocalTime.ofSecondOfDay(it.toLong()) },
        o.optInt("end", -1).takeIf { it >= 0 }?.let { LocalTime.ofSecondOfDay(it.toLong()) },
        if (o.isNull("last")) null else LocalDate.ofEpochDay(o.getLong("last")),
        o.optString("source"),
        o.optBoolean("chosen", true),
        if (o.isNull("title")) null else o.optString("title").ifEmpty { null },
        if (o.isNull("repeat")) null else runCatching {
            o.optString("repeat").split(':').let { (unit, every, until) -> Repeat(RepeatUnit.valueOf(unit), every.toInt(), until.toLongOrNull()?.let(LocalDate::ofEpochDay)) }
        }.getOrNull(),
        if (o.isNull("detail")) null else o.optString("detail").ifEmpty { null },
        o.optBoolean("known"),
        o.optJSONArray("without")?.let { a -> (0 until a.length()).map { LocalDate.ofEpochDay(a.getLong(it)) } }.orEmpty(),
        o.optJSONArray("remind")?.let { a -> (0 until a.length()).map { a.getInt(it) } },
    )

    private companion object {
        const val STATE = "photo_state"

        /** From so many dates of one name on they are one row (see [byName]). */
        const val GROUP = 3

        /** A letter, a few photos, the pages of a booking or a handful of invitations: more at once is something else. */
        const val MAX_FILES = 25
        const val MAX_FILE_BYTES = 30L * 1024 * 1024
    }
}

/**
 * Has the camera app take a photo into a file of Merks. Says itself that the camera may write there: from Android 18 on
 * the system no longer does.
 */
internal class TakePhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = android.content.ClipData.newRawUri(null, input)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}
