package de.silvertax.merks

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import de.silvertax.merks.parse.Ahead
import de.silvertax.merks.parse.AiParser
import de.silvertax.merks.parse.ModelCheck
import de.silvertax.merks.parse.Parsed
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/**
 * The settings. First only what they are about, a few names one below the other; behind each of them a page
 * with the settings themselves (see [Page]).
 */
class SettingsActivity : MerksActivity() {
    /**
     * What some of the settings are about: its name, what is behind it in a few words, its symbol, and its page.
     * [SCREEN] is not on the first page but behind a row of [WIDGETS].
     */
    enum class Page(val title: Int, val about: Int, val icon: Int, val layout: Int) {
        LOOK(R.string.section_look, R.string.about_look, R.drawable.ic_palette, R.layout.settings_look),
        WIDGETS(R.string.settings_page_widgets, R.string.about_widgets, R.drawable.ic_widgets, R.layout.settings_widgets),
        SPEAKING(R.string.section_recording, R.string.about_speaking, R.drawable.ic_mic, R.layout.settings_speaking),
        REMINDERS(R.string.section_reminders, R.string.about_reminders, R.drawable.ic_bell, R.layout.settings_reminders),
        CALENDAR(R.string.section_calendar, R.string.about_calendar, R.drawable.ic_event, R.layout.settings_calendar),
        AI(R.string.settings_page_ai, R.string.about_ai, R.drawable.ic_sparkle, R.layout.settings_ai),
        BACKUP(R.string.section_backup, R.string.about_backup, R.drawable.ic_save, R.layout.settings_backup),
        UPDATES(R.string.settings_page_updates, R.string.about_updates, R.drawable.ic_update, R.layout.settings_updates),
        SCREEN(R.string.settings_screen, R.string.settings_screen_share, R.drawable.ic_screen, R.layout.settings_screen),
    }

    /** The page this is; null for the first one, with the names of all others. */
    private var page: Page? = null

    private lateinit var root: ViewGroup

    // On the page for the AI only.
    private lateinit var key: EditText
    private lateinit var model: EditText

    /** Key and model of the last check, so leaving a field without changes costs nothing. */
    private var lastChecked: Pair<String, String>? = null

    /** Each check or test gets a number; only the newest one may write the status line. */
    private var seq = 0

    private var downX = 0f
    private var downY = 0f

    /** What is in the model field: as typed, as tidied, and a note when tidying changed it. */
    private data class ModelInput(val shown: String, val name: String, val note: String?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = intent.getStringExtra(EXTRA_PAGE)?.let { name -> Page.entries.firstOrNull { it.name == name } }
        setContentView(R.layout.activity_settings)
        root = findViewById(R.id.settings_root)
        // Read out when the page opens, and shown on top of it.
        setTitle(page?.title ?: R.string.settings)
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = this@SettingsActivity.title
            setNavigationOnClickListener { finish() }
        }
        page?.let { layoutInflater.inflate(it.layout, root) }
        when (page) {
            null -> showPages()
            Page.LOOK -> setUpLook()
            Page.WIDGETS -> setUpWidgets()
            Page.SPEAKING -> setUpSpeaking()
            Page.REMINDERS -> setUpReminders()
            Page.CALENDAR -> setUpCalendar(first = savedInstanceState == null)
            Page.AI -> setUpAi()
            Page.BACKUP -> setUpBackup()
            Page.UPDATES -> setUpUpdateCheck()
            // Its rows come with [onResume].
            Page.SCREEN -> Unit
        }
        dress()
    }

    private fun row(id: Int): SettingRow = findViewById(id)

    private fun views(v: View): Sequence<View> =
        sequenceOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).asSequence().flatMap { views(g.getChildAt(it)) } } ?: emptySequence())

    /** What the rows of a page have in common: all with their symbols or, where their words need the room, none; and with mixed colours each its own. */
    private fun dress() {
        val symbols = SettingRow.roomForSymbols(this, withSwitches = page != null)
        val tones = Appearance.tones(this)
        val rows = views(root).filterIsInstance<SettingRow>().toList()
        rows.forEachIndexed { i, r ->
            r.withSymbol = symbols
            if (tones.size > 1) r.tone(tones[i % tones.size])
        }
        views(root).filterIsInstance<SettingNote>().forEach { it.withSymbol = symbols }
    }

    // ---------- The first page ----------

    /** The names, those that go together close to one another: what one sees and does, when it reminds, and the rest. */
    private fun showPages() {
        for (group in listOf(listOf(Page.LOOK, Page.WIDGETS, Page.SPEAKING), listOf(Page.REMINDERS, Page.CALENDAR), listOf(Page.AI, Page.BACKUP, Page.UPDATES))) {
            val rows = layoutInflater.inflate(R.layout.settings_group, root, false) as ViewGroup
            for (p in group) {
                if (p == Page.UPDATES && !Updater.available) continue
                rows.addView(
                    SettingRow(this).apply {
                        tag = p
                        symbol(p.icon)
                        title = getString(p.title)
                        setOnClickListener { startActivity(intent(context, p)) }
                    },
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            root.addView(rows)
        }
    }

    /** What is behind each name; for the AI and the updates how it stands, which may have changed on their pages. */
    private fun showAbout() {
        val newer = Prefs.foundUpdate(this)?.takeIf { Versions.newer(it.tag, Updater.currentVersion(this)) }
        for (p in Page.entries) {
            val row = root.findViewWithTag<SettingRow>(p) ?: continue
            val on = Prefs.apiKey(this).isNotEmpty()
            when {
                // Something to look at.
                p == Page.AI && on && Prefs.aiAt(this) > 0 && !Prefs.aiOk(this) -> row.fault(getString(R.string.about_ai_failed))
                p == Page.UPDATES && newer != null -> row.value(getString(R.string.update_text, newer.tag.removePrefix("v")))
                p == Page.AI && on -> row.hint(getString(R.string.about_ai_on))
                p == Page.UPDATES -> row.hint(getString(p.about, Updater.currentVersion(this)))
                else -> row.hint(getString(p.about))
            }
        }
    }

    // ---------- How it looks ----------

    private fun setUpLook() {
        row(R.id.row_language).run {
            value(languageName(Prefs.lang(context)))
            setOnClickListener { chooseLanguage() }
        }
        showTheme()
        row(R.id.row_theme).setOnClickListener { chooseTheme() }
        row(R.id.row_accent).run {
            val accent = Prefs.accent(context)
            value(accentName(accent))
            instead(disc(accent))
            setOnClickListener { chooseAccent() }
        }
        row(R.id.row_oled).turns(Prefs.oled(this)) { on ->
            Prefs.setOled(this, on)
            // The widgets follow; in the light design they stay as they are.
            ButtonWidget.updateAll(this)
            // Black only shows in the dark design; then the screen is redrawn to show it.
            if (Appearance.isDark(this)) recreate()
        }
        showMascot()
        row(R.id.row_mascot).setOnClickListener { chooseMascot() }
        row(R.id.row_mascot_widget).turns(Prefs.mascotInWidgets(this)) { on ->
            Prefs.setMascotInWidgets(this, on)
            ButtonWidget.updateAll(this)
        }
    }

    /** Light, dark or as the phone is; always light, there is nothing to be black. */
    private fun showTheme() {
        val theme = Prefs.theme(this)
        row(R.id.row_theme).value(themeName(theme))
        row(R.id.row_oled).isVisible = theme != Appearance.LIGHT
    }

    // ---------- Widgets and quick start ----------

    private fun setUpWidgets() {
        val widgets = WidgetPicker(this)
        findViewById<View>(R.id.row_widgets).setOnClickListener { widgets.show() }
        findViewById<View>(R.id.row_tile).setOnClickListener { addTile() }
        findViewById<View>(R.id.row_screen).setOnClickListener { startActivity(intent(this, Page.SCREEN)) }
    }

    // ---------- Speaking ----------

    private fun setUpSpeaking() {
        row(R.id.row_compact).turns(Prefs.compact(this)) { on -> Prefs.setCompact(this, on) }
        setUpPause()
    }

    // ---------- Reminders ----------

    private fun setUpReminders() {
        showLeads()
        findViewById<View>(R.id.row_leads).setOnClickListener { chooseLeads() }
        findViewById<View>(R.id.row_birthday_leads).setOnClickListener { chooseBirthdayLeads() }
        findViewById<View>(R.id.row_birthday_time).setOnClickListener { chooseBirthdayTime() }
        // After the screen was rebuilt (turned, dark mode), an open clock has lost who listens to it.
        (supportFragmentManager.findFragmentByTag(BIRTHDAY_TIME) as? MaterialTimePicker)?.let { listenTo(it) }
        row(R.id.row_next_up).turns(Prefs.nextUpNotification(this)) { on ->
            Prefs.setNextUpNotification(this, on)
            Glance.refresh(this)
            if (on && !Scheduler.canConfirmByNotification(this)) {
                Toast.makeText(this, R.string.notifications_off, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- The calendar ----------

    private fun setUpCalendar(first: Boolean) {
        row(R.id.row_own_calendar).turns(Prefs.ownCalendar(this)) { on -> ownCalendarChanged(on) }
        row(R.id.row_show_others).turns(Prefs.ownCalendar(this) && Prefs.showToOthers(this)) { on -> showOthersChanged(on) }
        showOthersRow()
        checkOwnCalendarIsThere()
        findViewById<View>(R.id.row_import).setOnClickListener { importCalendars() }
        findViewById<View>(R.id.row_calendar_file).setOnClickListener { startActivity(PhotoActivity.pickIntent(this)) }
        // Opened for it from the empty list: straight to it, once.
        if (first && intent.getBooleanExtra(EXTRA_IMPORT, false)) {
            intent.removeExtra(EXTRA_IMPORT)
            importCalendars()
        }
    }

    // ---------- The backup ----------

    private fun setUpBackup() {
        findViewById<View>(R.id.backup_save).setOnClickListener { saveBackup.launch(Backup.fileName(this)) }
        findViewById<View>(R.id.backup_restore).setOnClickListener {
            // Some file managers call a .json file plain text or just "a file".
            openBackup.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
        }
    }

    // ---------- The AI ----------

    private fun setUpAi() {
        key = findViewById(R.id.api_key)
        model = findViewById(R.id.model)
        key.setText(Prefs.apiKey(this))
        model.setText(Prefs.model(this))
        lastChecked = Prefs.apiKey(this) to Prefs.model(this)
        showLastStatus()

        // Leaving a field (tap elsewhere or "Fertig" on the keyboard) checks key and model right away.
        for (field in listOf(key, model)) {
            // All of its row leads into it; a screen reader has the field itself.
            box(field).run {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnClickListener {
                    field.requestFocus()
                    getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
                }
            }
            field.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) checkSetup() }
            field.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) {
                    leaveField(field)
                    true
                } else {
                    false
                }
            }
        }

        row(R.id.row_test).setOnClickListener { test() }
    }

    // ---------- What the pages do ----------

    private fun languageName(choice: String): String = getString(
        when (choice) {
            Lang.GERMAN -> R.string.language_de
            Lang.ENGLISH -> R.string.language_en
            else -> R.string.settings_language_auto
        },
    )

    /**
     * Opening the app asks GitHub by itself (switch "Check automatically"); this row asks at once and says below its
     * name what it found. A version found before is offered right away, with the one button of the page.
     */
    private fun setUpUpdateCheck() {
        val check = row(R.id.check_updates)
        val get = findViewById<Button>(R.id.update_get)
        val installed = Updater.currentVersion(this)
        check.hint(getString(R.string.update_installed, installed))
        row(R.id.row_auto_updates).turns(Prefs.autoUpdates(this)) { on -> Prefs.setAutoUpdates(this, on) }
        fun offer(info: Updater.Info) {
            check.value(getString(R.string.update_text, info.tag.removePrefix("v")))
            get.setText(R.string.update_get)
            get.isEnabled = true
            get.visibility = View.VISIBLE
            get.setOnClickListener { update(info) }
        }
        Prefs.foundUpdate(this)?.takeIf { Versions.newer(it.tag, installed) }?.let { offer(it) }
        // "Update now" in the list: straight on with the download.
        updateFromIntent()?.let {
            offer(it)
            update(it)
        }
        check.setOnClickListener {
            check.isEnabled = false
            get.visibility = View.GONE
            check.hint(getString(R.string.update_checking))
            Updater.check(this) { result ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    check.isEnabled = true
                    when (result) {
                        is Updater.Result.Newer -> {
                            Prefs.setFoundUpdate(this, result.info)
                            offer(result.info)
                        }
                        Updater.Result.UpToDate -> {
                            Prefs.setFoundUpdate(this, null)
                            check.hint(getString(R.string.update_none, installed))
                        }
                        Updater.Result.Failed -> check.fault(getString(R.string.update_failed))
                    }
                }
            }
        }
    }

    /**
     * "Update now": downloads the new version here in the app and hands it to the phone's installer,
     * so nobody has to find the file on a web page. If that fails, the browser is the way left.
     */
    private fun update(info: Updater.Info) {
        val check = row(R.id.check_updates)
        val get = findViewById<Button>(R.id.update_get)
        val version = info.tag.removePrefix("v")
        check.isEnabled = false
        get.isEnabled = false
        check.value(getString(R.string.update_downloading, version))
        Updater.fetchApk(
            this, info,
            onProgress = { percent ->
                runOnUiThread {
                    if (!isDestroyed && percent >= 0) check.value(getString(R.string.update_downloading_percent, version, percent))
                }
            },
            onDone = { apk ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    check.isEnabled = true
                    get.isEnabled = true
                    if (apk == null) {
                        check.fault(getString(R.string.update_download_failed))
                        get.setText(R.string.update_get_browser)
                        // Fails only without any browser.
                        get.setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apk))) } }
                    } else {
                        install(info.tag)
                    }
                }
            },
        )
    }

    /** Hands the downloaded update to the installer; the first time, the phone wants to be allowed to. */
    private fun install(tag: String) {
        val state = row(R.id.check_updates)
        val apk = Updater.downloaded(this, tag)
        if (apk == null) {
            Prefs.setPendingUpdate(this, null)
            return
        }
        if (Updater.mayInstall(this)) {
            Prefs.setPendingUpdate(this, null)
            state.value(getString(R.string.update_installing))
            if (runCatching { startActivity(Updater.installIntent(this, apk)) }.isFailure) state.fault(getString(R.string.update_download_failed))
            return
        }
        // Said in plain words first; the phone's own notice about "unknown apps" reads like a warning.
        state.fault(getString(R.string.update_not_allowed))
        Prefs.setPendingUpdate(this, tag)
        allowDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_allow_title)
            .setMessage(R.string.update_allow_text)
            .setPositiveButton(R.string.update_allow_go) { _, _ ->
                // Kept beyond this screen: some phones restart the app when the permission is given.
                Prefs.setPendingUpdate(this, tag)
                if (runCatching { startActivity(Updater.allowIntent(this)) }.isFailure) {
                    // No such settings page: the installer then asks for it by itself.
                    Prefs.setPendingUpdate(this, null)
                    runCatching { startActivity(Updater.installIntent(this, apk)) }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> Prefs.setPendingUpdate(this, null) }
            .setOnCancelListener { Prefs.setPendingUpdate(this, null) }
            .open()
    }

    private var allowDialog: android.app.Dialog? = null

    private val saveBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let { writeBackup(it) } }

    private val openBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { askRestore(it) } }

    private fun writeBackup(uri: Uri) {
        val count = runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { Backup.write(this, it) } }.getOrNull()
        val text = if (count == null) getString(R.string.backup_failed) else resources.getQuantityString(R.plurals.backup_saved, count, count)
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    /** Says what the file holds and that it replaces what is there now, or asks whether it is to; nothing happens before that. */
    private fun askRestore(uri: Uri) {
        val content = runCatching { contentResolver.openInputStream(uri)!!.use { Backup.read(it) } }.getOrNull()
        if (content == null) {
            MaterialAlertDialogBuilder(this).setMessage(R.string.backup_not_one).setPositiveButton(android.R.string.ok, null).open()
            return
        }
        val day = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
            .withLocale(Lang.locale(this))
            .format(java.time.Instant.ofEpochMilli(content.saved).atZone(ZoneId.systemDefault()))
        val n = content.entries.size
        val replace = { bring(getString(R.string.backup_restored)) { Backup.restore(it, content); null } }
        val ask = MaterialAlertDialogBuilder(this).setTitle(R.string.backup_restore_title).setNegativeButton(android.R.string.cancel, null)
        if (Db(this).all().isEmpty()) {
            ask.setMessage(resources.getQuantityString(R.plurals.backup_restore_text, n, day, n))
                .setPositiveButton(R.string.backup_restore_go) { _, _ -> replace() }
                .open()
            return
        }
        // On a phone where Merks is in use already, the backup can also just be added to it.
        val rows = RowGroup(this)
        val dialog = ask.setView(RowGroup.inDialog(this, resources.getQuantityString(R.plurals.backup_restore_choice, n, day, n), rows)).create()
        fun choice(icon: Int, name: Int, about: Int, go: () -> Unit) = rows.addView(
            SettingRow(this).apply {
                symbol(icon)
                title = getString(name)
                hint(getString(about))
                withSymbol = SettingRow.roomForSymbols(context, withSwitches = true)
                setOnClickListener {
                    dialog.dismiss()
                    go()
                }
            },
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        choice(R.drawable.ic_add, R.string.backup_add, R.string.backup_add_hint) {
            bring("") { app -> Backup.add(app, content).let { resources.getQuantityString(R.plurals.backup_added, it, it) } }
        }
        choice(R.drawable.ic_restore, R.string.backup_replace, R.string.backup_replace_hint) { replace() }
        dialog.open()
    }

    /** Runs [work] away from the screen (the calendar is asked about each entry), then says what came of it. */
    private fun bring(done: String, work: (android.content.Context) -> String?) {
        val app = applicationContext
        Thread {
            val said = runCatching { work(app) ?: done }.getOrDefault(getString(R.string.backup_restore_failed))
            runOnUiThread {
                Toast.makeText(app, said, Toast.LENGTH_LONG).show()
                // Design, colour or language may come back different.
                if (!isDestroyed) recreate()
            }
        }.start()
    }

    /** The update to install at once, when this screen was opened by "Update now" in the list; only once. */
    private fun updateFromIntent(): Updater.Info? {
        val tag = intent.getStringExtra(EXTRA_UPDATE_TAG) ?: return null
        intent.removeExtra(EXTRA_UPDATE_TAG)
        // A screen rebuilt (turned, or after the permission) does not start the download again.
        if (startedFromIntent) return null
        startedFromIntent = true
        val found = Prefs.foundUpdate(this)?.takeIf { it.tag == tag } ?: return null
        return found.takeIf { Versions.newer(it.tag, Updater.currentVersion(this)) }
    }

    private var startedFromIntent = false

    companion object {
        private const val CALENDAR_REQUEST = 7
        private const val IMPORT_REQUEST = 8
        private const val SHOW_REQUEST = 9
        private const val BIRTHDAY_TIME = "birthday_time"
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_UPDATE_TAG = "update_tag"
        private const val EXTRA_IMPORT = "import"

        /** Opens the settings, or one page of them. */
        fun intent(ctx: Context, page: Page? = null): Intent =
            Intent(ctx, SettingsActivity::class.java).apply { if (page != null) putExtra(EXTRA_PAGE, page.name) }

        /** Opens the settings for the calendar and starts taking over the calendars' appointments: from the empty list. */
        fun importIntent(ctx: Context): Intent = intent(ctx, Page.CALENDAR).putExtra(EXTRA_IMPORT, true)

        /** Opens the page for the updates and installs [info] right away: "Update now" in the list. */
        fun updateIntent(ctx: Context, info: Updater.Info): Intent = intent(ctx, Page.UPDATES).putExtra(EXTRA_UPDATE_TAG, info.tag)
    }

    override fun onResume() {
        super.onResume()
        when (page) {
            null -> showAbout()
            Page.WIDGETS -> showScreenWays()
            // Set up meanwhile, in the phone's settings.
            Page.SCREEN -> {
                ScreenWays(this).show(findViewById(R.id.screen_ways))
                dress()
            }
            Page.UPDATES -> carryOnInstalling()
            else -> Unit
        }
    }

    /** Which ways to read the screen are set up, or what can be done without any. */
    private fun showScreenWays() {
        val ready = ScreenSearch.ready(this)
        val row = row(R.id.row_screen)
        when {
            ready.isNotEmpty() -> row.value(
                getString(
                    R.string.settings_screen_ready,
                    ready.joinToString(", ") {
                        getString(
                            when (it) {
                                ScreenSearch.Way.ASSISTANT -> R.string.screen_way_name_assistant
                                ScreenSearch.Way.SHORTCUT -> R.string.screen_way_name_shortcut
                                ScreenSearch.Way.BAR -> R.string.screen_way_name_bar
                            },
                        )
                    },
                ),
            )
            ScreenSearch.routedHere(this) -> row.fault(getString(R.string.settings_screen_off))
            else -> row.hint(getString(R.string.settings_screen_share))
        }
    }

    /** Back from the page with the permission, or restarted because of it: carry on with the installation. */
    private fun carryOnInstalling() {
        val tag = Prefs.pendingUpdate(this) ?: return
        // The explanation is still on the screen; its buttons decide.
        if (allowDialog?.isShowing == true) return
        if (Updater.mayInstall(this)) install(tag) else Prefs.setPendingUpdate(this, null)
    }

    /** Seconds as the language writes them: "1,5" in German, "1.5" in English; whole ones without a fraction. */
    private fun seconds(ms: Long): String = java.text.NumberFormat.getNumberInstance(resources.configuration.locales[0])
        .apply { maximumFractionDigits = 1 }
        .format(ms / 1000.0)

    /** "Merks waits 3 seconds for you to go on.", or until when it listens without a time. */
    internal fun pauseName(ms: Long): String =
        if (ms == 0L) getString(R.string.pause_off)
        else resources.getQuantityString(R.plurals.pause_seconds, if (ms == 1000L) 1 else 2, seconds(ms))

    /**
     * How long the recording waits for more after a pause, on a slider in half seconds: longer for people
     * who like to think it over, and all the way left off, for those who rather tap "Done speaking".
     */
    private fun setUpPause() {
        val row = row(R.id.row_pause)
        val slider = findViewById<com.google.android.material.slider.Slider>(R.id.pause_slider)
        // Its track begins and ends with the words above and below it; its ends are round.
        slider.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginStart = slider.trackHeight / 2 - slider.trackSidePadding
            marginEnd = marginStart
        }
        findViewById<TextView>(R.id.pause_max).text = getString(R.string.pause_seconds_short, seconds(Prefs.MAX_PAUSE_MS))
        // On a step of the slider, however the time was stored.
        val ms = Prefs.speechPause(this)
        slider.value = (ms / 500L) * 0.5f
        row.value(pauseName(ms))
        slider.setLabelFormatter { v ->
            val at = Math.round(v * 1000.0)
            if (at == 0L) getString(R.string.pause_off_short) else getString(R.string.pause_seconds_short, seconds(at))
        }
        slider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val at = Math.round(v * 1000.0)
            Prefs.setSpeechPause(this, at)
            row.value(pauseName(at))
        }
    }

    private fun themeName(choice: String): String = getString(
        when (choice) {
            Appearance.LIGHT -> R.string.theme_light
            Appearance.DARK -> R.string.theme_dark
            else -> R.string.theme_auto
        },
    )

    private fun accentColor(accent: String): Int = getColor(
        when (accent) {
            Appearance.RED -> R.color.red_primary
            Appearance.ROSE -> R.color.rose_primary
            Appearance.LILAC -> R.color.lilac_primary
            Appearance.BLUE -> R.color.blue_primary
            Appearance.GREEN -> R.color.green_primary
            else -> R.color.m_primary
        },
    )

    private fun accentName(accent: String): String = getString(
        when (accent) {
            Appearance.MIXED -> R.string.accent_mixed
            Appearance.RED -> R.string.accent_red
            Appearance.ROSE -> R.string.accent_rose
            Appearance.LILAC -> R.string.accent_lilac
            Appearance.BLUE -> R.string.accent_blue
            Appearance.GREEN -> R.string.accent_green
            else -> R.string.accent_teal
        },
    )

    /** An accent as a disc in its colour, as it looks in the current design; mixed colours with a slice for each. */
    private fun disc(accent: String): Disc = Disc((if (accent == Appearance.MIXED) Prefs.mixedAccents(this) else listOf(accent)).map { accentColor(it) })

    /** [name] with a [picture] of [dp] in front of it, for the lists to choose from; without one the names stay in line. */
    private fun pictured(name: String, picture: Drawable?, dp: Int): CharSequence = SpannableStringBuilder(" ").apply {
        val density = resources.displayMetrics.density
        val size = (dp * density).toInt()
        val gap = (14 * density).toInt()
        setSpan(PictureSpan(picture ?: ColorDrawable(Color.TRANSPARENT), size, gap), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        append(name)
        // In very large print a second line begins below the first word, not below the picture.
        setSpan(LeadingMarginSpan.Standard(0, size + gap), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun accentChoices(accents: List<String>): Array<CharSequence> = accents.map { pictured(accentName(it), disc(it), 26) }.toTypedArray()

    /** Asks the phone to add the "Speak" tile; where it cannot, says how. */
    private fun addTile() {
        if (!SpeakTileService.canRequest()) {
            explainTile()
            return
        }
        SpeakTileService.request(this) { result ->
            when (result) {
                SpeakTileService.Result.ADDED -> Toast.makeText(this, R.string.tile_added, Toast.LENGTH_LONG).show()
                SpeakTileService.Result.ALREADY -> Toast.makeText(this, R.string.tile_already, Toast.LENGTH_LONG).show()
                SpeakTileService.Result.DECLINED -> Unit
                SpeakTileService.Result.FAILED -> explainTile()
            }
        }
    }

    private fun explainTile() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tile_how_title)
            .setMessage(R.string.tile_how)
            .setPositiveButton(android.R.string.ok, null)
            .open()
    }

    /** Teal, red, pink, purple, blue or green, or several of them mixed, for the app and the widgets alike. */
    private fun chooseAccent() {
        val choices = Appearance.ACCENTS + Appearance.MIXED
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_accent)
            .setSingleChoiceItems(accentChoices(choices), choices.indexOf(Prefs.accent(this))) { dialog, which ->
                dialog.dismiss()
                val choice = choices[which]
                when {
                    choice == Appearance.MIXED -> chooseMix()
                    choice != Prefs.accent(this) -> setAccent(choice)
                }
            }
            .open()
    }

    /** Which colours to mix: all of them at first. With only one ticked, that one is the colour. */
    private fun chooseMix() {
        val all = Appearance.ACCENTS
        val ticked = all.map { it in Prefs.mixedAccents(this) }.toBooleanArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.accent_mix_title)
            .setMultiChoiceItems(accentChoices(all), ticked) { _, which, on -> ticked[which] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val picked = all.filterIndexed { i, _ -> ticked[i] }
                when (picked.size) {
                    0 -> {}
                    1 -> setAccent(picked.single())
                    else -> {
                        Prefs.setMixedAccents(this, picked)
                        setAccent(Appearance.MIXED)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    private fun mascotName(m: Mascot?): String = getString(m?.label ?: R.string.mascot_none)

    /** The mascot chosen in front of its name, where it also moves; and without one no question about the widgets. */
    private fun showMascot(): MascotView? {
        val m = Prefs.mascot(this)
        val row = row(R.id.row_mascot)
        val picture = m?.let {
            MascotView(this).apply {
                mascot = it
                setBackgroundResource(R.drawable.choice_circle)
            }
        }
        row.value(mascotName(m))
        row.instead(picture)
        row(R.id.row_mascot_widget).isVisible = m != null
        return picture
    }

    /** None, or one of the pixel friends, each shown next to its name. */
    private fun chooseMascot() {
        val choices = listOf<Mascot?>(null) + Mascot.entries
        val items = choices.map { m ->
            val picture = m?.let { BitmapDrawable(resources, it.bitmap(Mascot.Face.IDLE)).apply { paint.isFilterBitmap = false } }
            pictured(mascotName(m), picture, 40)
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_mascot)
            .setSingleChoiceItems(items, choices.indexOf(Prefs.mascot(this))) { dialog, which ->
                dialog.dismiss()
                Prefs.setMascot(this, choices[which])
                ButtonWidget.updateAll(this)
                showMascot()?.cheer()
            }
            .open()
    }

    private fun setAccent(accent: String) {
        Prefs.setAccent(this, accent)
        ButtonWidget.updateAll(this)
        recreate()
    }

    /** Like the phone, light or dark. AppCompat redraws the screens itself when that changes their look. */
    private fun chooseTheme() {
        val choices = arrayOf(Appearance.AUTO, Appearance.LIGHT, Appearance.DARK)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_theme)
            .setSingleChoiceItems(choices.map { themeName(it) }.toTypedArray(), choices.indexOf(Prefs.theme(this))) { dialog, which ->
                dialog.dismiss()
                val choice = choices[which]
                if (choice == Prefs.theme(this)) return@setSingleChoiceItems
                Prefs.setTheme(this, choice)
                showTheme()
                ButtonWidget.updateAll(this)
                Appearance.applyNightMode(this)
            }
            .open()
    }

    /** Automatic, Deutsch or English. AppCompat redraws all screens in the new language by itself. */
    private fun chooseLanguage() {
        val choices = arrayOf(Lang.AUTO, Lang.GERMAN, Lang.ENGLISH)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_language)
            .setSingleChoiceItems(choices.map { languageName(it) }.toTypedArray(), choices.indexOf(Prefs.lang(this))) { dialog, which ->
                dialog.dismiss()
                val choice = choices[which]
                if (choice == Prefs.lang(this)) return@setSingleChoiceItems
                Prefs.setLang(this, choice)
                // All widgets, those that show what comes next too.
                ButtonWidget.updateAll(this)
                Lang.apply(choice)
            }
            .open()
    }

    private fun leadName(lead: Lead): String = getString(
        when (lead) {
            Lead.WEEK -> R.string.lead_week
            Lead.DAY -> R.string.lead_day
            Lead.EVE -> R.string.lead_eve
            Lead.HOURS_2 -> R.string.lead_hours_2
            Lead.HOUR -> R.string.lead_hour
            Lead.MIN_30 -> R.string.lead_min_30
            Lead.MIN_15 -> R.string.lead_min_15
            Lead.START -> R.string.lead_start
        },
    )

    private fun showLeads() {
        val leads = Prefs.leads(this)
        row(R.id.row_leads).value(
            if (leads.isEmpty()) getString(R.string.leads_none)
            else Lead.entries.filter { it in leads }.joinToString("\n") { leadName(it).replaceFirstChar { c -> c.uppercase() } },
        )
        val birthdays = Ahead.sorted(Prefs.birthdayLeads(this))
        row(R.id.row_birthday_leads).value(
            if (birthdays.isEmpty()) getString(R.string.leads_none)
            else birthdays.joinToString("\n") { Format.lead(this, it, wholeDay = true).replaceFirstChar { c -> c.uppercase() } },
        )
        row(R.id.row_birthday_time).run {
            value(Format.clockTime(context, Prefs.birthdayTime(context)))
            // Without a reminder, or only on the evening before, there is no time to choose.
            isVisible = birthdays.any { it != Ahead.EVE }
        }
    }

    /** Any number of times before an appointment, e.g. a day and an hour ahead. Existing entries follow right away. */
    private fun chooseLeads() {
        val all = Lead.entries
        val checked = all.map { it in Prefs.leads(this) }.toBooleanArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_leads)
            .setMultiChoiceItems(all.map { leadName(it).replaceFirstChar { c -> c.uppercase() } }.toTypedArray(), checked) { _, which, on ->
                checked[which] = on
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                Prefs.setLeads(this, all.filterIndexed { i, _ -> checked[i] }.toSet())
                showLeads()
                Thread { Scheduler.rescheduleAll(applicationContext) }.start()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    /** The same for birthdays, on their own: any number of days ahead, and the day itself. */
    private fun chooseBirthdayLeads() {
        val now = Prefs.birthdayLeads(this)
        val all = Ahead.sorted(Lead.DAYS + now)
        val checked = all.map { it in now }.toBooleanArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_birthday_leads)
            .setMultiChoiceItems(all.map { Format.lead(this, it, wholeDay = true).replaceFirstChar { c -> c.uppercase() } }.toTypedArray(), checked) { _, which, on ->
                checked[which] = on
            }
            .setPositiveButton(android.R.string.ok) { _, _ -> setBirthdayLeads(all.filterIndexed { i, _ -> checked[i] }) }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    internal fun setBirthdayLeads(times: List<Int>) {
        Prefs.setBirthdayLeads(this, times)
        showLeads()
        Thread { Scheduler.rescheduleAll(applicationContext) }.start()
    }

    /** At what time of day birthdays remind, on the day and on the days before it. */
    private fun chooseBirthdayTime() {
        if (supportFragmentManager.findFragmentByTag(BIRTHDAY_TIME) != null) return
        val now = Prefs.birthdayTime(this)
        val picker = MaterialTimePicker.Builder()
            .setTheme(R.style.ThemeOverlay_Merks_Clock)
            .setTimeFormat(
                if (android.text.format.DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H
                else TimeFormat.CLOCK_12H,
            )
            .setHour(now.hour).setMinute(now.minute).build()
        listenTo(picker)
        picker.show(supportFragmentManager, BIRTHDAY_TIME)
    }

    private fun listenTo(picker: MaterialTimePicker) {
        picker.addOnPositiveButtonClickListener { setBirthdayTime(LocalTime.of(picker.hour, picker.minute)) }
    }

    internal fun setBirthdayTime(at: LocalTime) {
        Prefs.setBirthdayTime(this, at)
        showLeads()
        Thread { Scheduler.rescheduleAll(applicationContext) }.start()
    }

    /** "Für andere Apps sichtbar" belongs to "Merks als Kalender": without that there is nothing to show. */
    private fun showOthersRow() {
        row(R.id.row_show_others).isVisible = Prefs.ownCalendar(this)
    }

    /** The "Merks" account removed in the phone's settings takes the calendar along: then the switch is off. */
    private fun checkOwnCalendarIsThere() {
        if (!Prefs.ownCalendar(this) || !Prefs.showToOthers(this) || !Store.hasCalendarPermission(this)) return
        val app = applicationContext
        Thread {
            if (MerksCalendar.find(app) != null) return@Thread
            Prefs.setShowToOthers(app, false)
            Store.forgetMissingEvents(app)
            runOnUiThread { if (!isDestroyed) row(R.id.row_show_others).isOn = false }
        }.start()
    }

    private fun showOthersChanged(on: Boolean) {
        Prefs.setShowToOthers(this, on)
        when {
            !on -> calendarWork(R.plurals.shown_to_others) { Store.hideFromOthers(it); 0 }
            !Store.hasCalendarPermission(this) ->
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), SHOW_REQUEST)
            else -> showToOthersNow()
        }
    }

    /** Makes the calendar "Merks" and puts the appointments into it, then says how many. */
    private fun showToOthersNow() {
        val app = applicationContext
        Thread {
            val n = Store.showToOthers(app)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (n < 0) {
                    Prefs.setShowToOthers(app, false)
                    row(R.id.row_show_others).isOn = false
                    Toast.makeText(this, R.string.show_others_failed, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, resources.getQuantityString(R.plurals.shown_to_others, n, n), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /**
     * Merks as the calendar: new appointments stay in the app. What is already in the phone's calendar
     * can go, or the calendar app may remind as well. Switched off again, the appointments that are
     * only in the app can go into the calendar.
     */
    private fun ownCalendarChanged(on: Boolean) {
        Prefs.setOwnCalendar(this, on)
        showOthersRow()
        if (!on) {
            if (Prefs.showToOthers(this)) {
                // Merks's own calendar is only for "Merks als Kalender": it goes first, then the
                // appointments can go into the phone's calendar.
                Prefs.setShowToOthers(this, false)
                row(R.id.row_show_others).isOn = false
                val app = applicationContext
                Thread {
                    Store.hideFromOthers(app)
                    runOnUiThread { if (!isDestroyed) if (Store.hasCalendarPermission(this)) offerJoining() else askCalendar() }
                }.start()
                return
            }
            if (Store.hasCalendarPermission(this)) offerJoining() else askCalendar()
            return
        }
        val n = Store.inCalendar(this)
        if (n == 0 || !Store.hasCalendarPermission(this)) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.own_calendar_leave_title)
            .setMessage(resources.getQuantityString(R.plurals.own_calendar_leave_text, n, n))
            .setPositiveButton(R.string.own_calendar_leave_yes) { _, _ -> calendarWork(R.plurals.own_calendar_left) { Store.leaveCalendar(it) } }
            .setNegativeButton(R.string.own_calendar_leave_no, null)
            .open()
    }

    private fun offerJoining() {
        val n = Store.onlyInApp(this)
        if (n == 0) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.own_calendar_join_title)
            .setMessage(resources.getQuantityString(R.plurals.own_calendar_join_text, n, n))
            .setPositiveButton(R.string.own_calendar_join_yes) { _, _ -> calendarWork(R.plurals.own_calendar_joined) { Store.joinCalendar(it) } }
            .setNegativeButton(R.string.not_now, null)
            .open()
    }

    private fun askCalendar() =
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), CALENDAR_REQUEST)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == IMPORT_REQUEST) {
            if (CalendarImport.canRead(this)) importCalendars() else Toast.makeText(this, R.string.import_permission_needed, Toast.LENGTH_LONG).show()
            return
        }
        if (requestCode == SHOW_REQUEST) {
            if (Store.hasCalendarPermission(this)) {
                showToOthersNow()
            } else {
                Prefs.setShowToOthers(this, false)
                row(R.id.row_show_others).isOn = false
                Toast.makeText(this, R.string.calendar_permission_needed, Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode != CALENDAR_REQUEST) return
        if (Store.hasCalendarPermission(this)) {
            offerJoining()
        } else {
            Toast.makeText(this, R.string.calendar_permission_needed, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * "Termine übernehmen": reads the phone's calendars away from the screen, then asks which of them,
     * with how many new appointments each has. Google's ready-made calendars (holidays and the like)
     * and hidden ones are not ticked at first.
     */
    internal fun importCalendars() {
        if (!CalendarImport.canRead(this)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), IMPORT_REQUEST)
            return
        }
        val app = applicationContext
        val reading = MaterialAlertDialogBuilder(this).setMessage(R.string.import_reading).setCancelable(false).open()
        Thread {
            val found = runCatching { CalendarImport.find(app) }.getOrNull()
            runOnUiThread {
                reading.dismiss()
                if (!isDestroyed) chooseCalendars(found)
            }
        }.start()
    }

    private fun chooseCalendars(found: CalendarImport.Found?) {
        fun tell(text: Int) = MaterialAlertDialogBuilder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).open()
        when {
            found == null -> tell(R.string.import_failed)
            found.calendars.isEmpty() -> tell(R.string.import_no_calendar)
            found.taken.isEmpty() -> tell(R.string.import_nothing_new)
            else -> {
                val cals = found.calendars
                val names = cals.map { c ->
                    // Two calendars of the same name (one per account): with the account.
                    val name = if (cals.count { it.name == c.name } > 1 && c.account != c.name) "${c.name} (${c.account})" else c.name
                    val n = found.count(c.id)
                    if (n == 0) getString(R.string.import_calendar_none, name) else resources.getQuantityString(R.plurals.import_calendar_count, n, name, n)
                }
                val checked = cals.map { c -> found.count(c.id) > 0 && c.visible && !c.readyMade }.toBooleanArray()
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.import_choose)
                    .setMultiChoiceItems(names.toTypedArray(), checked) { _, which, on -> checked[which] = on }
                    .setPositiveButton(R.string.import_go) { _, _ ->
                        takeOver(found, cals.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet())
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .open()
            }
        }
    }

    private fun takeOver(found: CalendarImport.Found, chosen: Set<Long>) {
        if (chosen.isEmpty()) return
        val app = applicationContext
        Thread {
            val n = runCatching { CalendarImport.take(app, found, chosen) }.getOrDefault(-1)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val dialog = MaterialAlertDialogBuilder(this).setPositiveButton(android.R.string.ok, null)
                if (n < 0) dialog.setMessage(R.string.import_failed) else
                    dialog.setTitle(resources.getQuantityString(R.plurals.import_done, n, n)).setMessage(R.string.import_done_text)
                dialog.open()
            }
        }.start()
    }

    /** Calendar work away from the screen, then how many appointments it was. */
    private fun calendarWork(done: Int, work: (Context) -> Int) {
        val app = applicationContext
        Thread {
            val n = work(app)
            runOnUiThread {
                if (!isDestroyed && n > 0) Toast.makeText(this, resources.getQuantityString(done, n, n), Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** Key and model are kept whenever the screen is left. */
    override fun onPause() {
        if (page == Page.AI) {
            Prefs.setApiKey(this, key.text.toString())
            Prefs.setModel(this, model.text.toString())
        }
        super.onPause()
    }

    /** A tap (not a scroll) outside the text fields ends the input, as people expect. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (page == Page.AI) when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
            }
            MotionEvent.ACTION_UP -> {
                // Asked of the two fields directly; the window's own focus answer is not always there.
                val fields = listOf(key, model)
                val focused = fields.firstOrNull { it.isFocused }
                val slop = ViewConfiguration.get(this).scaledTouchSlop
                val tap = abs(ev.rawX - downX) < slop && abs(ev.rawY - downY) < slop
                // A tap into the other field just moves the focus there; that also starts the check.
                if (tap && focused != null && fields.none { hits(box(it), ev) }) leaveField(focused)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** The row a field is in; a tap anywhere on it is meant for the field. */
    private fun box(field: EditText): SettingRow = generateSequence(field.parent) { it.parent }.filterIsInstance<SettingRow>().first()

    private fun hits(v: View, ev: MotionEvent): Boolean {
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        return ev.rawX >= at[0] && ev.rawX < at[0] + v.width && ev.rawY >= at[1] && ev.rawY < at[1] + v.height
    }

    private fun leaveField(field: EditText) {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
        if (!root.requestFocus()) field.clearFocus()
    }

    /** Tidies the model field ("Sonnet 5.5" becomes "claude-sonnet-5-5"). */
    private fun takeModelInput(): ModelInput {
        val raw = model.text.toString().trim()
        val name = AiParser.normalizeModel(raw)
        if (model.text.toString() != name) model.setText(name)
        val changed = raw.isNotEmpty() && raw.lowercase(Locale.ROOT) != name
        return ModelInput(
            shown = raw.ifEmpty { name },
            name = name,
            note = if (changed) getString(R.string.ai_model_adjusted, raw, name) else null,
        )
    }

    /** How it stands with the AI: the name of its row, and whether what is said below is good news, bad or neither. */
    private enum class Ai(val title: Int) { OFF(R.string.ai_is_off), ON(R.string.ai_is_on), WORKS(R.string.ai_is_on), FAILS(R.string.ai_is_failing) }

    private fun show(how: Ai, vararg lines: String?) = row(R.id.row_ai).run {
        title = getString(how.title)
        val text = lines.filterNotNull().joinToString("\n")
        when (how) {
            Ai.WORKS -> value(text)
            Ai.FAILS -> fault(text)
            else -> hint(text)
        }
    }

    private fun onOrOff(): Ai = if (key.text.isBlank()) Ai.OFF else Ai.ON

    /** An unknown model goes back to the default, so the AI keeps working. */
    private fun resetModel(shown: String) {
        seq++ // whatever was still running is outdated now
        model.setText(AiParser.DEFAULT_MODEL)
        Prefs.setModel(this, "")
        if (shown == AiParser.DEFAULT_MODEL) show(Ai.FAILS, getString(R.string.ai_default_gone))
        else show(onOrOff(), getString(R.string.ai_model_reset, shown))
    }

    /** Asks Anthropic whether the key works and the model exists. */
    private fun checkSetup() {
        val typedKey = key.text.toString().trim()
        val input = takeModelInput()
        if (!AiParser.isPlausibleModelName(input.name)) {
            resetModel(input.shown)
            return
        }
        if (typedKey.isEmpty()) {
            show(Ai.OFF, input.note, getString(R.string.ai_status_off))
            return
        }
        if (lastChecked == typedKey to input.name) {
            if (input.note != null) show(Ai.ON, input.note)
            return
        }
        lastChecked = typedKey to input.name
        val token = ++seq
        show(Ai.ON, input.note, getString(R.string.ai_checking))
        Thread {
            val result = AiParser.checkModel(typedKey, input.name)
            runOnUiThread {
                if (isDestroyed || token != seq) return@runOnUiThread
                when (result) {
                    ModelCheck.VALID -> {
                        Prefs.setModel(this, input.name)
                        show(Ai.WORKS, input.note, getString(R.string.ai_model_valid, input.name))
                    }
                    ModelCheck.INVALID -> resetModel(input.shown)
                    ModelCheck.KEY_INVALID -> show(Ai.FAILS, input.note, getString(R.string.ai_key_invalid))
                    ModelCheck.UNKNOWN -> {
                        lastChecked = null // try again next time
                        show(Ai.ON, input.note, getString(R.string.ai_model_unchecked, input.name))
                    }
                }
            }
        }.start()
    }

    /** Whether the last real AI request worked, so a wrong key or model does not go unnoticed. */
    private fun showLastStatus() {
        val at = Prefs.aiAt(this)
        val note = Prefs.aiError(this)
        when {
            Prefs.apiKey(this).isEmpty() -> show(Ai.OFF, getString(R.string.ai_status_off))
            at == 0L -> show(Ai.ON, getString(R.string.ai_status_unused))
            Prefs.aiOk(this) -> show(Ai.ON, getString(R.string.ai_status_ok, Format.stamp(this, at)), note)
            else -> show(Ai.FAILS, getString(R.string.ai_status_failed, Format.stamp(this, at)), note)
        }
    }

    /** Sends a sample sentence with the key and model as typed; what comes of it is said at the top. */
    private fun test() {
        val row = row(R.id.row_test)
        findViewById<ScrollView>(R.id.settings_scroll).smoothScrollTo(0, 0)
        val typedKey = key.text.toString().trim()
        val input = takeModelInput()
        if (typedKey.isEmpty()) {
            show(Ai.OFF, getString(R.string.ai_test_no_key))
            return
        }
        if (!AiParser.isPlausibleModelName(input.name)) {
            resetModel(input.shown)
            return
        }
        val token = ++seq
        val sample = getString(R.string.ai_test_sample)
        row.isEnabled = false
        show(Ai.ON, getString(R.string.ai_test_running))
        Thread {
            val now = LocalDateTime.now()
            val zone = ZoneId.systemDefault()
            var used = input.name
            var result = AiParser.parse(typedKey, used, sample, now, zone)
            val reset = result.modelUnknown && used != AiParser.DEFAULT_MODEL
            if (reset) {
                // Unknown model: back to the default, and test that instead.
                used = AiParser.DEFAULT_MODEL
                result = AiParser.parse(typedKey, used, sample, now, zone)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                row.isEnabled = true
                if (token != seq) return@runOnUiThread
                if (reset) {
                    resetModel(input.shown)
                } else if (result.parsed != null) {
                    Prefs.setModel(this, used)
                    lastChecked = typedKey to used
                }
                val p = result.parsed
                val outcome = if (p != null) {
                    getString(R.string.ai_test_ok, used, sample, p.title, startText(p))
                } else {
                    getString(R.string.ai_test_failed, result.error?.text(this).orEmpty())
                }
                val first = if (reset) getString(R.string.ai_model_reset, input.shown) else input.note
                show(if (p != null) Ai.WORKS else Ai.FAILS, first, outcome)
            }
        }.start()
    }

    private fun startText(p: Parsed): String {
        val start = p.start ?: return ""
        val entry = Entry(0, p.kind, p.title, "", start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), null, p.allDay, null, 0)
        return Format.whenText(this, entry)
    }

}
