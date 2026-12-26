package de.silvertax.merks

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import de.silvertax.merks.parse.Kind
import java.time.LocalDate

/**
 * Opened by the widget: listens right away, sorts what was said and confirms it.
 * With [changeIntent] it listens for a change of an existing entry instead (its day or time, its
 * name, its note, how often it comes back), with [noteIntent] for a note that goes with one.
 */
class RecordActivity : MerksActivity() {
    // A rebuild would stop the microphone; the recording is over in a few seconds anyway.
    override val followsOledChanges = false
    private var recognizer: SpeechRecognizer? = null
    private var saved: Entry? = null

    /** What was saved, when one recording named several appointments; "Undo" takes them all back. */
    private var savedAll: List<Entry> = emptyList()

    /** Those among them that were there before. */
    private var savedBefore: List<Long> = emptyList()

    /** The entry that is changed, or null when something new is spoken. */
    private var changing: Entry? = null

    /** The entry that gets a note, or null. */
    private var noteFor: Entry? = null

    /**
     * What is said is to be, by where the recording was started: from the notes tab or the notes widget
     * a note (also with a day in it), from the birthdays tab a birthday; otherwise whatever it says.
     */
    private var taking = Taking.ANYTHING

    /** The day chosen in the month, when it was started from there. */
    private var meant: LocalDate? = null

    /** The last result was a change (or a note), so "Undo" puts the old version back instead of deleting. */
    private var savedWasChange = false
    private var savedWasRemoved = false
    private var compact = false
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var spoken: TextView
    private lateinit var detail: TextView

    /** What was understood, saved or found, as it stands in the list. */
    private lateinit var found: BlockList
    private val tones by lazy { Appearance.tones(this) }
    private lateinit var stop: Button
    private lateinit var retry: Button
    private lateinit var done: Button
    private lateinit var undo: Button
    private lateinit var change: Button
    private lateinit var note: Button
    private lateinit var keep: Button
    private lateinit var pulse: View
    private lateinit var mic: android.widget.ImageView
    private lateinit var words: android.widget.ScrollView
    private lateinit var mascot: MascotView

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest theme is the small floating info; the full screen is switched on here.
        compact = Prefs.compact(this)
        if (!compact) setTheme(R.style.Theme_Merks)
        super.onCreate(savedInstanceState)
        if (compact) {
            setContentView(R.layout.activity_record_compact)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM)
        } else {
            setContentView(R.layout.activity_record)
            findViewById<RoomLayout>(R.id.record_root).onRoom = ::fitMicrophone
        }
        status = findViewById(R.id.status)
        spoken = findViewById(R.id.spoken)
        detail = findViewById(R.id.detail)
        stop = findViewById(R.id.stop)
        retry = findViewById(R.id.retry)
        done = findViewById(R.id.done)
        undo = findViewById(R.id.undo)
        pulse = findViewById(R.id.pulse)
        mic = findViewById(R.id.mic)
        words = findViewById(R.id.words)
        wholeTimes(spoken, detail)
        // What has nothing to say takes no room.
        for (v in listOf(spoken, detail)) {
            v.visibility = View.GONE
            v.doAfterTextChanged { v.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE }
        }
        found = findViewById(R.id.found)
        found.over = compact
        mascot = findViewById(R.id.mascot)
        mascot.mascot = Prefs.mascot(this)

        change = findViewById(R.id.change)
        change.setOnClickListener {
            changing = saved
            noteFor = null
            taking = Taking.ANYTHING
            saved = null
            listen()
        }
        // Right after saving: say what goes with it, e.g. what to bring.
        // A question taken for one by mistake is saved after all.
        keep = findViewById(R.id.keep)
        note = findViewById(R.id.note)
        note.setOnClickListener {
            noteFor = saved
            changing = null
            taking = Taking.ANYTHING
            saved = null
            listen()
        }
        stop.setOnClickListener { stopSpeaking() }
        retry.setOnClickListener { if (microphoneAllowed()) listen() else askForMicrophone() }
        done.setOnClickListener { finish() }
        undo.setOnClickListener { takeBack() }

        start(intent)
    }

    private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    /** The microphone with its ring in a frame of [frame] dp. */
    private fun microphone(frame: Int, ring: Int, circle: Int) {
        fun size(v: View, dp: Int) = v.updateLayoutParams {
            width = px(dp)
            height = width
        }
        size(findViewById(R.id.mic_frame), frame)
        size(pulse, ring)
        size(mic, circle)
        val inside = px(circle * 26 / 100)
        mic.setPadding(inside, inside, inside, inside)
    }

    /** On the full screen: the microphone smaller where there is less [height] (dp) or the print is large, so the words stay in sight. */
    private fun fitMicrophone(height: Float) {
        val room = height / resources.configuration.fontScale.coerceIn(1f, 1.5f)
        val frame = if (room >= 700) 200 else if (room >= 450) 140 else 96
        microphone(frame, frame * 67 / 100, frame * 62 / 100)
        findViewById<View>(R.id.mic_frame).updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = px(if (room >= 700) 40 else 0) }
    }

    /** While speaking, the latest words stay in sight, however much was said before. */
    private fun followWords() {
        words.post {
            if (compact && spoken.layout != null) spoken.bringPointIntoView(spoken.length())
            words.getChildAt(0)?.let { words.scrollTo(0, maxOf(0, it.height - words.height)) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        start(intent)
    }

    /** "Undo": what was saved goes again, a change or a deletion is reversed. */
    private fun takeBack() {
        val e = saved
        val before = if (savedWasChange && e != null) Prefs.takeBefore(this, e.id) else null
        when {
            before != null && savedWasRemoved -> {
                Store.bringBack(this, before)
                Toast.makeText(this, R.string.undone_delete, Toast.LENGTH_SHORT).show()
            }
            e != null && before != null -> {
                Store.restore(this, e, before)
                Toast.makeText(this, R.string.undone_change, Toast.LENGTH_SHORT).show()
            }
            savedWasChange -> Unit
            savedAll.isNotEmpty() -> {
                Store.takeBack(this, savedAll, savedBefore)
                Toast.makeText(this, R.string.undone, Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }

    private fun start(intent: Intent) {
        saved = null
        savedAll = emptyList()
        val db = Db(this)
        val changeId = intent.getLongExtra(EXTRA_CHANGE, -1L)
        val noteId = intent.getLongExtra(EXTRA_NOTE, -1L)
        changing = if (changeId > 0) db.get(changeId) else null
        noteFor = if (noteId > 0) db.get(noteId) else null
        meant = intent.getLongExtra(EXTRA_DAY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE && changeId <= 0 && noteId <= 0 }?.let { LocalDate.ofEpochDay(it) }
        taking = when {
            changeId > 0 || noteId > 0 -> Taking.ANYTHING
            // From a notes widget placed before the tabs: a note, as then.
            intent.getBooleanExtra(EXTRA_AS_NOTE, false) -> Taking.NOTE
            else -> Taking.from(intent.getStringExtra(Taking.EXTRA))
        }
        if ((changeId > 0 && changing == null) || (noteId > 0 && noteFor == null)) {
            fail(getString(R.string.err_gone))
            show(done)
            return
        }
        if (microphoneAllowed()) listen() else askForMicrophone()
    }

    private fun microphoneAllowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // Android no longer asks after two refusals: then only the phone's settings help.
    private var micRefused = false

    /** Back from the phone's settings, or from Android's question. */
    private var askedForMic = false

    private fun askForMicrophone() {
        askedForMic = true
        if (!micRefused) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        try {
            startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)),
            )
        } catch (e: Exception) {
            Toast.makeText(this, R.string.err_mic, Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        // Interrupted (another app came in front): no answer yet, asked again when this is back.
        if (results.isEmpty()) return
        if (results.first() == PackageManager.PERMISSION_GRANTED) {
            askedForMic = false
            listen()
            return
        }
        micRefused = !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        fail(getString(R.string.err_mic), if (micRefused) getString(R.string.err_mic_settings) else "")
        (retry as TextView).setText(if (micRefused) R.string.open_phone_settings else R.string.allow)
    }

    override fun onResume() {
        super.onResume()
        // Allowed meanwhile in the phone's settings: straight on.
        if (askedForMic && ended && microphoneAllowed()) {
            askedForMic = false
            listen()
        }
    }

    private fun show(vararg visible: View) {
        for (b in listOf(stop, retry, done, undo, change, note, keep)) b.visibility = if (b in visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.after).visibility = if (listOf(undo, change, note).any { it in visible }) View.VISIBLE else View.GONE
    }

    /** Fills [found]: each entry behind its day; a note, without one, is a tile of its own. */
    private fun showFound(entries: List<Pair<Entry, Long?>>, block: (Entry, Long?) -> Block = { e, start -> Block.of(this, e, start, near = true) }) =
        found.show(entries.map { (e, start) -> BlockList.item(this, e, start, tones, block(e, start)) })

    /** The date that counts for [e]: the next one, or the one it has when that is over. */
    private fun dateOf(e: Entry): Long? = Plan.upcoming(e, System.currentTimeMillis(), java.time.ZoneId.systemDefault())?.start ?: e.start

    /** [e] as it was saved or will be; a birthday with its day of birth, to see whether that was understood. */
    private fun savedBlock(e: Entry, start: Long?, look: Block.Look = Block.look(e)) =
        Block.of(this, e, start, look, near = true, more = if (Format.turning(this, e) != null) Format.confirmed(this, e) else Block.more(this, e, start))

    /** Only language and region, e.g. "de-DE": recognisers stumble over extras such as "-u-fw-mon". */
    private fun speechTag(): String {
        val l = Lang.locale(this)
        return if (l.country.isEmpty()) l.language else l.language + "-" + l.country
    }

    // Set after the recogniser refused the language once; then it listens in its own default.
    private var plainLanguage = false

    // Set after it could not reach the internet: from then on with what is on the phone, if anything is.
    private var offline = false

    // Whether any sound arrived in this attempt. Without it, "nothing understood" would be the wrong
    // message: the microphone was busy, muted or blocked, and speaking louder does not help.
    private var heard = false
    private var micWasBusy = false

    // A first attempt that failed for a reason of the recogniser itself is tried once more by itself.
    private var retriedOnce = false

    private val audio get() = getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Another app is recording (a call, a voice message, a screen recording). Hotword listeners don't count. */
    private fun otherAppRecords(): Boolean = try {
        audio.activeRecordingConfigurations.any { it.clientAudioSource != HOTWORD_SOURCE }
    } catch (e: Exception) {
        false
    }

    /** Why no sound arrived, as far as the phone tells. */
    private fun silenceHint(): String = getString(
        when {
            audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION -> R.string.hint_call
            audio.isMicrophoneMute -> R.string.hint_muted
            micWasBusy -> R.string.hint_other_app
            else -> R.string.hint_silence
        },
    )

    /*
     * Many recognisers end after half a second of silence, whatever they are asked for, and some
     * stumble when they are started again right away. So a pause to think does not end the recording:
     * what was said so far is kept in [said], and a fresh recogniser listens on, without a word on the
     * screen changing. Only when nothing more comes for the pause chosen in the settings, or
     * "Done speaking" is tapped, it is saved. With "until I tap Done" only the button ends it.
     */
    private val said = Transcript()

    // The recording ends only with "Done speaking" (or after a long time).
    private var waitsForTap = false

    // Listening on after a pause, and whether speaking has begun again since.
    private var goingOn = false
    private var resumed = false
    private var micOpenInPause = false

    // When the current pause is over (uptime), fresh attempts in it, and pauses in this recording.
    private var pauseEnds = 0L
    private var restarts = 0
    private var pauses = 0

    // "Done speaking" was tapped while words were still coming: save with the next result.
    private var stopAsked = false

    // The recording is over (being saved, or a message is shown): late calls of a recogniser change nothing.
    private var ended = false

    private val pauseOver = Runnable { if (goingOn && !resumed && !ended) finishSpeaking() }

    // Nobody speaks for minutes into one entry: what was said is saved.
    private val timeUp = Runnable { if (!ended) stopSpeaking() }

    // Some recognisers never answer once stopped; then what was understood so far is used.
    private val stopWaited = Runnable {
        if (stopAsked && !ended) {
            said.keepPartial()
            if (said.isEmpty) fail(getString(R.string.err_nothing)) else finishSpeaking()
        }
    }

    private fun speechIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        // Listen in the app's language, which is the one people speak to it.
        .apply { if (!plainLanguage) putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechTag()) }
        .apply { if (offline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) }
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        // Asked for, though not every recogniser honours it; listening on after a pause does the rest.
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)

    /** A new recording: everything from the start. */
    private fun listen() {
        handler.removeCallbacksAndMessages(null)
        heard = false
        said.clear()
        goingOn = false
        resumed = false
        stopAsked = false
        ended = false
        retriedOnce = false
        pauses = 0
        restarts = 0
        waitsForTap = Prefs.waitsForTap(this)
        micWasBusy = otherAppRecords()
        (retry as TextView).setText(R.string.retry)
        // A pause to think can be longer than the display stays on; dark, the phone would stop listening.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // A tap beside the small sheet closes it, but not while someone is speaking: the words would be lost.
        setFinishOnTouchOutside(false)
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            fail(getString(R.string.err_no_recognizer))
            return
        }
        mic.setImageResource(R.drawable.ic_mic)
        status.setText(R.string.listening)
        spoken.text = ""
        found.show(emptyList())
        // The latest words while they are coming; what was saved is shown whole.
        if (compact) spoken.maxLines = SPOKEN_LINES
        words.scrollTo(0, 0)
        // When changing or adding a note, say what for and what to say.
        detail.text = noteFor?.let { getString(R.string.note_hint, it.title) }
            ?: changing?.let { changeHint(it) }
            ?: getString(R.string.note_new_hint).takeIf { taking == Taking.NOTE }
            ?: getString(R.string.birthday_new_hint).takeIf { taking == Taking.BIRTHDAY }
            ?: meantHint()
        show(stop)
        // Long pauses need more time in all; "until I tap Done" ends only when forgotten in a pocket.
        val limit = if (waitsForTap) MAX_WAITING_MS else maxOf(MAX_RECORDING_MS, MAX_PAUSES * Prefs.speechPause(this) + 60_000L)
        handler.postDelayed(timeUp, limit)
        startRecognizer()
    }

    /** A fresh recogniser for every attempt: some phones refuse to start the same one twice in a row. */
    private fun startRecognizer() {
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(Listener(r))
        r.startListening(speechIntent())
    }

    /** One stretch of speech is over: listen on after a pause, or save. */
    private fun afterSpeech() {
        val enough = !waitsForTap && (said.finished >= MAX_PIECES || pauses >= MAX_PAUSES)
        when {
            said.isEmpty -> fail(getString(R.string.err_nothing))
            stopAsked || enough -> finishSpeaking()
            else -> beginPause()
        }
    }

    /**
     * After a pause: keeps what was said and listens for more, with a fresh recogniser.
     * Nothing on the screen changes, so a pause to think does not look like the end.
     */
    private fun beginPause() {
        goingOn = true
        resumed = false
        micOpenInPause = false
        restarts = 0
        pauses++
        status.setText(R.string.listening)
        spoken.text = said.text
        showUnderstood()
        show(stop)
        ring(0f)
        // Counted again from when the microphone is open; this covers a recogniser that never says so.
        endPauseIn(Prefs.speechPause(this) + STARTUP_MS)
        startRecognizer()
    }

    private fun endPauseIn(ms: Long) {
        handler.removeCallbacks(pauseOver)
        if (waitsForTap) {
            pauseEnds = Long.MAX_VALUE
            return
        }
        pauseEnds = SystemClock.uptimeMillis() + ms
        handler.removeCallbacks(pauseOver)
        handler.postDelayed(pauseOver, ms)
    }

    /** Speaking has begun again after a pause: the wait is over. */
    private fun speakingAgain() {
        if (goingOn && !resumed) {
            resumed = true
            handler.removeCallbacks(pauseOver)
            status.setText(R.string.listening)
        }
    }

    /** "Done speaking": right away after a pause, otherwise with the words still being recognised. */
    private fun stopSpeaking() {
        if (goingOn && !resumed) {
            finishSpeaking()
            return
        }
        stopAsked = true
        recognizer?.stopListening()
        handler.removeCallbacks(stopWaited)
        handler.postDelayed(stopWaited, STOP_WAIT_MS)
    }

    /** The recogniser could not finish this attempt. */
    private fun failed(error: Int) {
        // What was understood so far counts, even without a final result.
        if (said.pending) {
            said.keepPartial()
            afterSpeech()
            return
        }
        if (goingOn) {
            // Without the internet in the middle of it, the phone's own recognition listens on.
            if (error in NETWORK_ERRORS) offline = true
            val soft = error in SOFT_ERRORS || error in NETWORK_ERRORS
            when {
                stopAsked -> finishSpeaking()
                // Speaking began again but nothing came of it (a cough, a noise): another pause.
                resumed && soft && (waitsForTap || pauses < MAX_PAUSES) -> beginPause()
                // Silence came too early, or the recogniser was not ready yet: try again while the pause lasts.
                !resumed && soft && restarts < MAX_RESTARTS && SystemClock.uptimeMillis() + RESTART_MS < pauseEnds -> {
                    restarts++
                    handler.postDelayed({ if (goingOn && !resumed && !ended) startRecognizer() }, RESTART_MS)
                }
                else -> finishSpeaking()
            }
            return
        }
        // Stopped by hand: no second attempt that nobody asked for, just say what happened.
        // 12/13: language not supported or not installed. Try once more in the recogniser's own language.
        if ((error == 12 || error == 13) && !plainLanguage && !stopAsked) {
            plainLanguage = true
            listen()
            return
        }
        // No internet: once more with the speech recognition on the phone itself.
        if (error in NETWORK_ERRORS && !offline && !stopAsked) {
            offline = true
            handler.postDelayed({ if (!ended) startRecognizer() }, 200)
            return
        }
        // Still busy, lost its service, or not ready yet: one fresh attempt, shortly after.
        if (error in RETRY_ERRORS && !retriedOnce && !stopAsked) {
            retriedOnce = true
            handler.postDelayed({ if (!ended) startRecognizer() }, 400)
            return
        }
        val silent = !heard && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        if (silent) {
            fail(getString(R.string.err_silence), silenceHint())
            return
        }
        fail(
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> getString(R.string.err_nothing)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> getString(R.string.err_network)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> getString(R.string.err_mic)
                SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SERVER_DISCONNECTED ->
                    getString(R.string.err_not_ready)
                else -> getString(R.string.err_generic, error)
            },
        )
    }

    /** Everything said in this recording: sorted and saved, the change made, or the note added. */
    private fun finishSpeaking() {
        if (ended) return
        ended = true
        goingOn = false
        handler.removeCallbacks(pauseOver)
        handler.removeCallbacks(stopWaited)
        handler.removeCallbacks(timeUp)
        // The microphone is free at once, and late calls of the recogniser go nowhere.
        recognizer?.destroy()
        recognizer = null
        atRest()
        said.keepPartial()
        val text = said.text.trim()
        val target = noteFor
        val old = changing
        when {
            text.isEmpty() -> fail(getString(R.string.err_nothing))
            target != null -> addNote(target, text)
            old != null -> sortAndChange(old, text)
            taking == Taking.NOTE && Store.noteText(this, text).isEmpty() -> fail(getString(R.string.err_nothing))
            taking == Taking.NOTE -> saveNote(text)
            taking == Taking.BIRTHDAY -> saveBirthday(text)
            else -> answerOrSave(text)
        }
    }

    /** "Was steht morgen an?" is answered, not saved; everything else is a new entry. */
    private fun answerOrSave(text: String) {
        val answer = Answers.to(this, text)
        if (answer == null) {
            sortAndSave(text)
            return
        }
        status.text = answer.heading
        spoken.text = getString(R.string.quoted, text)
        showFound(answer.found)
        detail.text = answer.more.orEmpty()
        words.scrollTo(0, 0)
        tell(answer.heading, answer.lines.joinToString(". "))
        keep.setOnClickListener {
            handler.removeCallbacksAndMessages(null)
            sortAndSave(text)
        }
        show(retry, done, keep)
        (retry as TextView).setText(R.string.answer_ask_again)
        handler.postDelayed({ finish() }, readingTime(15_000 + 2000 * answer.lines.size.coerceAtMost(12)))
    }

    /** Calls of an earlier recogniser, or after the recording ended, are ignored. */
    private inner class Listener(private val owner: SpeechRecognizer) : RecognitionListener {
        private val stale get() = owner !== recognizer || ended

        override fun onPartialResults(b: Bundle?) {
            if (stale) return
            // Some recognisers send the words they are not sure of yet apart from the rest.
            val unstable = b?.getStringArrayList(UNSTABLE_TEXT)?.firstOrNull()
            if (said.partial(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull(), unstable)) {
                heard = true
                speakingAgain()
                spoken.text = said.text
                showUnderstood()
                followWords()
            }
        }

        override fun onResults(b: Bundle?) {
            if (stale) return
            // Some recognisers end with nothing although words were shown while speaking,
            // or with only the last words: the transcript keeps what was shown.
            said.result(best(b))
            afterSpeech()
        }

        override fun onError(error: Int) {
            if (!stale) failed(error)
        }

        override fun onReadyForSpeech(params: Bundle?) {
            if (stale) return
            // The microphone is open again: from now on the full pause counts, however long the start took.
            if (goingOn && !resumed && !micOpenInPause) {
                micOpenInPause = true
                endPauseIn(Prefs.speechPause(this@RecordActivity))
            }
            // It works again: trouble before does not count against the next attempts.
            restarts = 0
        }

        override fun onBeginningOfSpeech() {
            if (stale) return
            heard = true
            speakingAgain()
        }

        // Roughly -2 dB in silence and up to 10 dB when speaking up.
        override fun onRmsChanged(rmsdB: Float) {
            if (stale) return
            if (rmsdB > 1f) heard = true
            ring((rmsdB + 2f) / 12f)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            if (!stale) ring(0f)
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun best(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    /** The ring around the microphone follows the voice: bigger when louder, resting when quiet. */
    private fun ring(level: Float) {
        val scale = 1f + 0.45f * level.coerceIn(0f, 1f)
        pulse.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
        mascot.listen(level)
    }

    private fun fail(message: String, hint: String = "") {
        ended = true
        goingOn = false
        handler.removeCallbacks(pauseOver)
        handler.removeCallbacks(stopWaited)
        handler.removeCallbacks(timeUp)
        recognizer?.destroy()
        recognizer = null
        atRest()
        ring(0f)
        status.text = message
        found.show(emptyList())
        detail.text = hint
        show(retry, done)
        tell(message, hint)
    }

    /** Not listening any more: the display may go off again, and a tap beside the small sheet closes it. */
    private fun atRest() {
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setFinishOnTouchOutside(compact)
    }

    /** Read out by the phone's screen reader; not while listening, when it would hear itself. */
    private fun tell(vararg what: String) {
        status.announceForAccessibility(what.filter { it.isNotBlank() }.joinToString(". "))
    }

    /**
     * Shows "One moment …" while [work] runs in the background, then hands its result to [then]. When
     * this screen was closed meanwhile, [away] gets it instead: what was saved is still confirmed.
     */
    private fun <T> working(text: String, work: () -> T?, away: (T) -> Unit = {}, then: (T?) -> Unit) {
        ring(0f)
        status.setText(R.string.working)
        spoken.text = text
        show()
        Thread {
            val result = try {
                work()
            } catch (e: Exception) {
                null
            }
            // Not with this screen's own handler: what waits there is dropped when it closes.
            Handler(Looper.getMainLooper()).post { if (!isFinishing && !isDestroyed) then(result) else if (result != null) away(result) }
        }.start()
    }

    /** "Für Freitag, 8. Januar": what is said is for the day chosen in the month, unless it names another. */
    private fun meantHint(): String = meant?.let { getString(R.string.meant_day, Format.dayText(this, it)) }.orEmpty()

    /** What can be said to change [e], by example. */
    private fun changeHint(e: Entry): String = getString(if (Plan.hasAge(e)) R.string.edit_hint_birthday else R.string.edit_hint, e.title)

    /** What was said changes [old]: its day or time, its name, its note, how often it comes back, or deletes it. */
    private fun sortAndChange(old: Entry, text: String) = working(
        text,
        // Asked again: the entry may have changed meanwhile.
        work = { Db(this).get(old.id)?.let { Store.changeBySpeech(this, it, text) } },
        away = { Scheduler.confirm(applicationContext, it.entry, howOf(it), added = addedOf(it)) },
    ) { result ->
        when {
            result == null -> fail(getString(R.string.err_no_change), changeHint(old))
            compact && Scheduler.canConfirmByNotification(this) -> {
                Scheduler.confirm(this, result.entry, howOf(result), added = addedOf(result))
                finish()
            }
            else -> confirm(result.entry, howOf(result), added = addedOf(result))
        }
    }

    private fun howOf(c: Store.Changed) = when {
        c.removed -> Scheduler.Confirm.REMOVED
        c.leftOut != null -> Scheduler.Confirm.LEFT_OUT
        c.noteOnly -> Scheduler.Confirm.NOTED
        else -> Scheduler.Confirm.CHANGED
    }

    /** What the confirmation adds: the note, or the date that was left out. */
    private fun addedOf(c: Store.Changed): String? = c.leftOut?.let { Format.dayText(this, it) } ?: c.added

    /** What was said goes with [target] as a note; nothing is sorted. */
    private fun addNote(target: Entry, text: String) = working(
        text,
        // Asked again: the entry may have changed meanwhile.
        work = {
            Db(this).get(target.id)?.let {
                Prefs.rememberBefore(this, it)
                Store.addNote(this, it, text)
            }
        },
        away = { Scheduler.confirm(applicationContext, it, Scheduler.Confirm.NOTED, added = text) },
    ) { result ->
        when {
            result == null -> fail(getString(R.string.err_gone))
            compact && Scheduler.canConfirmByNotification(this) -> {
                Scheduler.confirm(this, result, Scheduler.Confirm.NOTED, added = text)
                finish()
            }
            else -> confirm(result, Scheduler.Confirm.NOTED, added = text)
        }
    }

    private fun confirmAway(entries: List<Entry>) = entries.forEach { Scheduler.confirm(applicationContext, it) }

    /** One recording may name several appointments: each becomes an entry of its own. */
    private fun sortAndSave(text: String) =
        working(text, { Store.saveAll(this, Store.sortAll(this, text, meant).map { Store.New(it, text) }) }, ::confirmAway) { afterSaving(it) }

    /** A new note from the notes widget: the words as they were said, nothing read into them. */
    private fun saveNote(text: String) = working(text, { listOfNotNull(Store.saveNote(this, text)) }, ::confirmAway) { afterSaving(it) }

    /** Birthdays from the birthdays tab: who and on which day, every year; without either, asked again. */
    private fun saveBirthday(text: String) = working(text, { Store.saveBirthdays(this, text) }, ::confirmAway) { entries ->
        if (entries.isNullOrEmpty()) fail(getString(R.string.birthday_not_understood), getString(R.string.birthday_new_hint)) else afterSaving(entries)
    }

    private fun afterSaving(entries: List<Entry>?) {
        // Birthdays that were there already, and now have their year, were changed rather than made.
        savedBefore = entries.orEmpty().map { it.id }.filter { Prefs.hasBefore(this, it) }
        when {
            entries.isNullOrEmpty() -> fail(getString(R.string.err_save))
            // Small mode: the info disappears and a notification says what was saved.
            compact && Scheduler.canConfirmByNotification(this) -> {
                entries.forEach { Scheduler.confirm(this, it) }
                finish()
            }
            entries.size == 1 -> confirm(entries.single(), if (savedBefore.isEmpty()) Scheduler.Confirm.NEW else Scheduler.Confirm.CHANGED)
            else -> confirmAll(entries)
        }
    }

    /** Saved, seen at a glance: a tick in place of the microphone. */
    private fun showSaved() {
        mic.setImageResource(R.drawable.ic_check)
        spoken.maxLines = Int.MAX_VALUE
        words.scrollTo(0, 0)
        mascot.cheer()
    }

    /** Several at once: all of them listed, with one "Undo" for all. */
    private fun confirmAll(entries: List<Entry>) {
        saved = null
        savedAll = entries
        savedWasChange = false
        savedWasRemoved = false
        taking = Taking.ANYTHING
        status.text = resources.getQuantityString(R.plurals.saved_several, entries.size, entries.size)
        spoken.text = ""
        showSaved()
        showFound(entries.map { it to dateOf(it) }.sortedBy { it.second ?: Long.MAX_VALUE }) { e, start -> savedBlock(e, start) }
        detail.text = ""
        tell(status.text.toString(), entries.joinToString(". ") { Format.oneLine(this, it) })
        show(done, undo)
        closeLater(entries.size)
    }

    /**
     * While speaking: what was understood so far, read with the built-in rules, as the block it will be in the list,
     * so it is seen before anything is saved. Several in one go stand below each other, so it is seen that they are
     * kept apart. A note has no day to show; without a date the hint stays.
     */
    private fun showUnderstood() {
        if (noteFor != null || taking == Taking.NOTE) return
        val text = said.text.trim()
        changing?.let { old ->
            val read = if (text.isEmpty()) null else understoodChange(old, text)
            detail.text = read?.let { getString(R.string.understood, it) } ?: changeHint(old)
            return
        }
        // A question: the answer is there while it is still being asked.
        if (taking == Taking.ANYTHING) Answers.to(this, text)?.let { a ->
            showFound(a.found)
            detail.text = if (a.found.isEmpty()) a.heading else a.more.orEmpty()
            return
        }
        val read = if (text.isEmpty()) emptyList() else Store.readAllByRules(this, text, on = meant)
        val now = System.currentTimeMillis()
        // A birthday: whose, and the day it comes back on.
        val shown = (if (taking == Taking.BIRTHDAY) read.mapNotNull { Store.asBirthday(this, it) } else read)
            .filter { it.start != null }.map { Format.preview(it, now) }
        showFound(shown.map { it to dateOf(it) }) { e, start -> savedBlock(e, start) }
        detail.text = if (shown.isNotEmpty()) "" else if (taking == Taking.BIRTHDAY) getString(R.string.birthday_new_hint) else meantHint()
    }

    /**
     * While a change is spoken: what it would do, read with the built-in rules ("„Fenster putzen“",
     * "Mo., 10:00 Uhr", "Notiz: Eimer mitnehmen"); the AI may read it better once it is finished.
     */
    private fun understoodChange(e: Entry, text: String): String? {
        // The year of birth on a birthday: how old that makes someone.
        Store.birthSaid(e, text)?.let { year -> return Format.turning(this, e.copy(born = year)) ?: year.toString() }
        val before = Store.current(e)
        val r = de.silvertax.merks.parse.SpokenChange.read(text, before, java.time.LocalDateTime.now(), english = !Lang.isGerman(this))
            ?: return null
        r.addNote?.let { return getString(R.string.understood_note, it) }
        if (r.clearNote) return getString(R.string.understood_no_note)
        if (r.remove) return getString(if (r.oneDate && e.repeat != null) R.string.understood_left_out else R.string.understood_delete)
        val after = r.entry
        return listOfNotNull(
            getString(R.string.quoted, after.title).takeIf { after.title != before.title },
            Format.understood(this, after, System.currentTimeMillis())
                .takeIf { after.start != before.start || after.allDay != before.allDay || after.repeat != before.repeat },
            Format.leads(this, after.remind, after.allDay).takeIf { after.remind != before.remind },
            getString(R.string.kind_note).takeIf { after.kind == Kind.NOTE && before.kind != Kind.NOTE },
        ).joinToString(" · ").ifEmpty { null }
    }

    private fun confirm(e: Entry, how: Scheduler.Confirm = Scheduler.Confirm.NEW, added: String? = null) {
        saved = e
        savedAll = listOf(e)
        savedWasChange = how != Scheduler.Confirm.NEW
        savedWasRemoved = how == Scheduler.Confirm.REMOVED
        changing = null
        noteFor = null
        taking = Taking.ANYTHING
        status.setText(
            when (how) {
                Scheduler.Confirm.NEW -> Format.savedLabel(this, e)
                Scheduler.Confirm.CHANGED -> R.string.changed_label
                Scheduler.Confirm.NOTED -> R.string.note_added
                Scheduler.Confirm.REMOVED -> R.string.removed_label
                Scheduler.Confirm.LEFT_OUT -> R.string.left_out_label
            },
        )
        // One date less: which one, in words. Everything else is shown as it stands in the list now, or stood there.
        val gone = how == Scheduler.Confirm.LEFT_OUT
        spoken.text = if (gone) e.title else ""
        showSaved()
        if (gone) found.show(emptyList())
        else showFound(listOf(e to dateOf(e))) { it, start -> savedBlock(it, start, if (how == Scheduler.Confirm.REMOVED) Block.Look.DONE else Block.look(it)) }
        // With another appointment at the same time, or a time that is over, said right away, in the colour of a warning.
        detail.text = when (how) {
            Scheduler.Confirm.NOTED, Scheduler.Confirm.REMOVED -> ""
            Scheduler.Confirm.LEFT_OUT -> added.orEmpty()
            else -> {
                val shown = android.text.SpannableStringBuilder(Format.leads(this, e.remind, e.allDay).orEmpty())
                Store.warning(this, e)?.let { warning ->
                    val color = com.google.android.material.color.MaterialColors.getColor(detail, com.google.android.material.R.attr.colorError)
                    if (shown.isNotEmpty()) shown.append("\n")
                    shown.append(warning, android.text.style.ForegroundColorSpan(color), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                shown
            }
        }
        tell(status.text.toString(), e.title, if (gone || how == Scheduler.Confirm.NOTED) added.orEmpty() else Format.confirmed(this, e), detail.text.toString().takeIf { !gone }.orEmpty())
        // A note goes with an appointment or a reminder, not with a note.
        when {
            how == Scheduler.Confirm.REMOVED -> show(done, undo)
            e.kind == Kind.NOTE -> show(done, undo, change)
            else -> show(done, undo, change, note)
        }
        closeLater(1)
    }

    /** Closes by itself after a while: longer with more to read, and as long as the phone is set to for people who need more time. */
    private fun closeLater(entries: Int) {
        handler.postDelayed({ finish() }, readingTime(8000 + 2000 * (entries - 1).coerceIn(0, 10)))
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        super.onDestroy()
    }

    companion object {
        // MediaRecorder.AudioSource.HOTWORD, not public: "Hey Google" waiting in the background.
        private const val HOTWORD_SOURCE = 1999
        private const val EXTRA_CHANGE = "change_id"
        private const val EXTRA_NOTE = "note_id"
        private const val EXTRA_DAY = "day"
        // Kept for notes widgets placed with 0.24: their button still says so until they are drawn again.
        private const val EXTRA_AS_NOTE = "as_note"

        /** On the small sheet, so many lines of what is being said. */
        private const val SPOKEN_LINES = 3

        /** How long to think a "normal" pause allows before what was said is saved. */
        const val PAUSE_MS = 3000L

        /** What a fresh recogniser may take until the microphone is open. */
        const val STARTUP_MS = 1000L

        /** How long "Done speaking" waits for the last words before it saves what it has. */
        const val STOP_WAIT_MS = 2500L

        // SpeechRecognizer.ERROR_TOO_MANY_REQUESTS and ERROR_SERVER_DISCONNECTED, named only from Android 12 on; older phones never send them.
        private const val TOO_MANY_REQUESTS = 10
        private const val SERVER_DISCONNECTED = 11

        private const val RESTART_MS = 300L
        private const val MAX_RESTARTS = 5

        /** Parts and pauses in one recording; more than that is not one entry any more. */
        private const val MAX_PIECES = 8
        private const val MAX_PAUSES = 12
        private const val MAX_RECORDING_MS = 120_000L

        /** With "until I tap Done": a recording forgotten in a pocket still ends some time. */
        private const val MAX_WAITING_MS = 300_000L

        // The words a recogniser is not sure of yet, sent apart by some (Google's among them); not public.
        private const val UNSTABLE_TEXT = "android.speech.extra.UNSTABLE_TEXT"

        /** Errors after a pause that only mean "nothing (yet)": silence, or a recogniser not ready. */
        private val SOFT_ERRORS = setOf(
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SERVER_DISCONNECTED,
            TOO_MANY_REQUESTS,
        )

        private val NETWORK_ERRORS = setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT)

        /** Errors of the recogniser itself, for which a first attempt is tried once more. */
        private val RETRY_ERRORS = setOf(
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SERVER_DISCONNECTED,
            TOO_MANY_REQUESTS,
        )

        /** Opens the recording to speak a new date or time for entry [id]. */
        fun changeIntent(ctx: Context, id: Long): Intent = Intent(ctx, RecordActivity::class.java).putExtra(EXTRA_CHANGE, id)

        /** Opens the recording to speak a note for entry [id], e.g. what to bring. */
        fun noteIntent(ctx: Context, id: Long): Intent = Intent(ctx, RecordActivity::class.java).putExtra(EXTRA_NOTE, id)

        /** Opens the recording for [taking]: a note from the notes tab or widget, a birthday from the birthdays tab; for the day chosen in the month ([on]). */
        fun takingIntent(ctx: Context, taking: Taking, on: LocalDate? = null): Intent =
            Intent(ctx, RecordActivity::class.java).putExtra(Taking.EXTRA, taking.name).apply { if (on != null) putExtra(EXTRA_DAY, on.toEpochDay()) }

        /** Opens the recording to speak a new note, as the notes widget's button does. */
        fun newNoteIntent(ctx: Context): Intent = takingIntent(ctx, Taking.NOTE)
    }
}
