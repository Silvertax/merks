package de.silvertax.merks

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.LayoutInflater
import android.view.View
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.PhotoDate
import de.silvertax.merks.parse.PhotoFind
import org.junit.Assume.assumeTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Renders the screens to PNG files for design reviews and the store listing. Skipped unless
 * MERKS_SCREENSHOTS names an output folder, so normal builds never write images.
 * MERKS_SCREENSHOTS_LANG=en renders the English app, otherwise German.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ScreenshotRender {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var out: File
    private var english = false

    private fun t(de: String, en: String) = if (english) en else de

    @Before fun onlyWhenAsked() {
        val dir = System.getenv("MERKS_SCREENSHOTS")
        assumeTrue("set MERKS_SCREENSHOTS to a folder to render", !dir.isNullOrBlank())
        out = File(dir!!).apply { mkdirs() }
        english = System.getenv("MERKS_SCREENSHOTS_LANG") == "en"
        RuntimeEnvironment.setQualifiers(if (english) "+en-rUS" else "+de-rDE")
        Prefs.setAskedPermissions(app)
    }

    @After fun reset() = androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
    )

    private fun idle(ms: Long = 0) {
        val looper = shadowOf(Looper.getMainLooper())
        if (ms > 0) looper.idleFor(Duration.ofMillis(ms)) else looper.idle()
    }

    private fun save(bmp: Bitmap, name: String) {
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(view: View, name: String, background: Int? = null) {
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (background != null) canvas.drawColor(background)
        view.draw(canvas)
        save(bmp, name)
    }

    private fun shotActivity(activity: Activity, name: String) {
        idle(400)
        shot(activity.window.decorView, name)
    }

    private fun night(on: Boolean) {
        if (on) RuntimeEnvironment.setQualifiers("+night")
    }

    @Test fun settingsTopDark() {
        night(true)
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        shotActivity(activity, "7b_settings_top_dark")
    }

    /** [hour]:[minute] today, or tomorrow when that is less than half an hour away: times a person would pick. */
    private fun next(hour: Int, minute: Int = 0): LocalDateTime =
        LocalDate.now().atTime(hour, minute).let { if (it.isAfter(LocalDateTime.now().plusMinutes(30))) it else it.plusDays(1) }

    private fun sampleEntries(laundry: LocalDateTime = next(18)) {
        val today = LocalDate.now()
        val dentist = Store.save(app, Parsed(Kind.APPOINTMENT, t("Zahnarzt bei Neupert", "Dentist, Dr. Miller"), today.plusDays(1).atTime(10, 0), null, false), "x")
        Store.addNote(app, dentist, t("Versichertenkarte mitnehmen", "Bring the insurance card"))
        Store.save(app, Parsed(Kind.REMINDER, t("Wäsche aufhängen", "Hang up the laundry"), laundry, null, false), "x")
        val series = t("Jeden Montag Mülltonne rausstellen", "Every Monday take out the trash")
        Store.save(app, Store.sort(app, series), series)
        // Yearly: in the list in its last week, and with the other days of the year in the birthdays tab.
        val yearly = de.silvertax.merks.parse.Repeat(de.silvertax.merks.parse.RepeatUnit.YEAR, 1)
        Store.save(app, Parsed(Kind.APPOINTMENT, t("Geburtstag von Oma", "Grandma's birthday"), today.plusDays(5).atStartOfDay(), null, true, yearly), "x")
        Store.save(app, Parsed(Kind.APPOINTMENT, t("Hochzeitstag", "Wedding anniversary"), today.plusMonths(3).atStartOfDay(), null, true, yearly), "x")
        Store.save(app, Parsed(Kind.NOTE, t("Geschenkidee: Fotobuch vom Urlaub", "Gift idea: photo book of the holiday"), null, null, false), "x")
        val done = Store.save(app, Parsed(Kind.REMINDER, t("Rezept in der Apotheke abholen", "Pick up the prescription"), next(16, 30), null, false), "x")
        Db(app).setDone(done.id, true)
    }

    private fun main(nightMode: Boolean, withEntries: Boolean, name: String) {
        night(nightMode)
        if (withEntries) sampleEntries()
        shotActivity(Robolectric.buildActivity(MainActivity::class.java).setup().get(), name)
    }

    @Test fun mainLight() = main(false, true, "1_main_light")
    @Test fun mainDark() = main(true, true, "2_main_dark")
    @Test fun mainEmpty() = main(false, false, "3_main_empty")

    /** The end of the list: the notes without a date, each with its tick, and a note just taken off. */
    @Test fun mainNotes() {
        night(false)
        sampleEntries()
        Store.save(app, Parsed(Kind.NOTE, t("Milch und Brot kaufen", "Buy milk and bread"), null, null, false), "x")
        Store.save(app, Parsed(Kind.NOTE, t("Fenster putzen", "Clean the windows"), null, null, false), "x")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        list.setSelection(list.adapter.count - 1)
        shotActivity(main, "23_main_notes")
    }

    /** The app in another accent colour, as chosen in the settings. */
    @Test fun mainRose() {
        Prefs.setAccent(app, Appearance.ROSE)
        main(false, true, "20_main_rose")
    }

    @Test fun mainRed() {
        Prefs.setAccent(app, Appearance.RED)
        main(false, true, "20_main_red")
    }

    @Test fun mainRedDark() {
        Prefs.setAccent(app, Appearance.RED)
        main(true, true, "20_main_red_dark")
    }

    /** With a widget on the home screen: "Speak" and the three tiles only. */
    @Test fun mainRedDarkWithWidget() {
        Prefs.setAccent(app, Appearance.RED)
        shadowOf(android.appwidget.AppWidgetManager.getInstance(app)).createWidget(SpeakWidget::class.java, R.layout.widget_speak)
        main(true, true, "26_main_red_dark_widget")
    }

    @Test fun mainMixed() {
        Prefs.setAccent(app, Appearance.MIXED)
        main(false, true, "20_main_mixed")
    }

    @Test fun mainMixedDark() {
        Prefs.setAccent(app, Appearance.MIXED)
        main(true, true, "20_main_mixed_dark")
    }

    @Test fun mainLilacDark() {
        Prefs.setAccent(app, Appearance.LILAC)
        main(true, true, "20_main_lilac_dark")
    }

    @Test fun settingsRose() {
        Prefs.setAccent(app, Appearance.ROSE)
        settings(false, "20_settings_rose")
    }

    @Test fun mainOled() {
        Prefs.setOled(app, true)
        main(true, true, "2b_main_oled")
    }

    private fun listening(nightMode: Boolean, name: String) {
        night(nightMode)
        shotActivity(listeningNow(), name)
    }

    /** Merks listening, with the first words heard. */
    private fun listeningNow(): RecordActivity {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        recognizer.triggerOnPartialResults(
            Bundle().apply {
                putStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION,
                    arrayListOf(t("Morgen um 10 Zahnarzt bei Neupert", "Tomorrow at 10 dentist, Dr. Miller")),
                )
            },
        )
        recognizer.triggerOnRmsChanged(7f)
        return activity
    }

    /** After a pause: it keeps listening, with the words so far. */
    @Test fun listeningOn() {
        night(true)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(
            Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(t("Morgen um 10", "Tomorrow at 10"))) },
        )
        shotActivity(activity, "5b_listening_on_dark")
    }

    /** The mascots: in the list, empty and full, and listening along. */
    @Test fun mascotMain() {
        Prefs.setMascot(app, Mascot.FOX)
        main(false, true, "21_mascot_main")
    }

    @Test fun mascotEmpty() {
        Prefs.setMascot(app, Mascot.SEAL)
        main(true, false, "21_mascot_empty_dark")
    }

    @Test fun mascotListening() {
        Prefs.setMascot(app, Mascot.CAT)
        listening(false, "21_mascot_listening")
    }

    @Test fun mascotSettings() {
        Prefs.setMascot(app, Mascot.HEDGEHOG)
        settings(false, "21_mascot_settings")
    }

    @Test fun listeningLight() = listening(false, "4_listening_light")
    @Test fun listeningDark() = listening(true, "5_listening_dark")

    private fun settings(nightMode: Boolean, name: String) {
        night(nightMode)
        Prefs.setApiKey(app, "sk-ant-api03-••••••••")
        Prefs.setAiStatus(app, true, null)
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        idle(400)
        // The whole page, not only what fits on the screen.
        val toolbar = activity.findViewById<View>(R.id.toolbar)
        val content = activity.findViewById<View>(R.id.settings_root)
        val bmp = Bitmap.createBitmap(content.width, toolbar.height + content.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val typed = activity.theme.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
        canvas.drawColor(typed.getColor(0, Color.WHITE))
        typed.recycle()
        toolbar.draw(canvas)
        canvas.translate(0f, toolbar.height.toFloat())
        content.draw(canvas)
        save(bmp, name)
    }

    @Test fun settingsLight() = settings(false, "6_settings_light")
    @Test fun settingsDark() = settings(true, "7_settings_dark")

    @Test fun widgets() {
        val density = app.resources.displayMetrics.density
        for ((widget, size, name) in listOf(
            Triple(SpeakWidget(), 150 to 150, "8_widget_2x2"),
            Triple(SpeakWidget(), 150 to 64, "8_widget_2x1"),
            Triple(SpeakWidget(), 64 to 64, "8_widget_1x1"),
        )) {
            val v = widget.views(app, ButtonWidget.shapeFor(size.first.toFloat(), size.second.toFloat())).apply(app, null)
            val w = (size.first * density).toInt()
            val h = (size.second * density).toInt()
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            shot(v, name)
        }
    }

    /** The "Up next" widget in its three shapes, drawn from the real RemoteViews. */
    @Test fun nextWidget() {
        sampleEntries()
        val density = app.resources.displayMetrics.density
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        for ((size, name) in listOf(
            (250 to 70) to "9_next_line",
            (250 to 110) to "9_next_block",
            (250 to 170) to "9_next_list",
            (345 to 160) to "9_next_list_wide",
            // Two cells wide, as it sits next to the "Speak" button.
            (161 to 60) to "9_next_2x1_low",
            (161 to 81) to "9_next_2x1",
            (161 to 110) to "9_next_2x1_tall",
            (161 to 180) to "9_next_2x2",
        )) {
            val look = NextWidget.lookFor(size.first.toFloat(), size.second.toFloat(), app.resources.configuration.fontScale)
            val v = NextWidget.views(app, next, now, look).apply(app, null)
            val w = (size.first * density).toInt()
            val h = (size.second * density).toInt()
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            shot(v, name)
        }
    }

    /** Confirmation after a change by voice, full-screen mode. */
    @Test fun changedConfirmation() {
        night(true)
        Prefs.setCompact(app, false)
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val note = Store.save(app, Parsed(Kind.NOTE, t("Zahnarzt bei Neupert", "Dentist, Dr. Miller"), null, null, false), "x")
        val moved = Store.changeBySpeech(app, note, t("Morgen um 10", "Tomorrow at 10"))!!.entry
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        confirmOn(activity, moved, Scheduler.Confirm.CHANGED)
        shotActivity(activity, "10_changed_dark")
    }

    private fun confirmOn(activity: RecordActivity, e: Entry, how: Scheduler.Confirm, added: String? = null) {
        val confirm = RecordActivity::class.java.getDeclaredMethod("confirm", Entry::class.java, Scheduler.Confirm::class.java, String::class.java)
        confirm.isAccessible = true
        confirm.invoke(activity, e, how, added)
    }

    /** The small card after saving, when no notification can be shown: undo, change, add a note. */
    @Test fun compactConfirmations() {
        night(true)
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, t("Zahnarzt bei Neupert", "Dentist, Dr. Miller"), LocalDate.now().plusDays(1).atTime(10, 0), null, false), "x")
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        confirmOn(activity, e, Scheduler.Confirm.NEW)
        shotActivity(activity, "13_saved_compact_dark")
        val noted = Store.addNote(app, e, t("Versichertenkarte mitnehmen", "Bring the insurance card"))
        confirmOn(activity, noted, Scheduler.Confirm.NOTED, t("Versichertenkarte mitnehmen", "Bring the insurance card"))
        shotActivity(activity, "13b_noted_compact_dark")
    }

    /** The entry dialog with its "change date or time" button. */
    private fun editScreen(nightMode: Boolean, name: String) {
        night(nightMode)
        val start = LocalDate.now().plusDays(1).atTime(10, 0)
        val text = t("Zahnarzt bei Neupert", "Dentist, Dr. Miller")
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, text, start, null, false), text)
        val activity = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get()
        shotActivity(activity, name)
    }

    /** A new entry typed by hand, with the day and time read from the text. */
    private fun writeScreen(nightMode: Boolean, name: String) {
        night(nightMode)
        val activity = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup().get()
        activity.findViewById<android.widget.EditText>(R.id.edit_text).setText(t("Freitag 15 Uhr Friseur Haarscharf", "Friday 3 pm hairdresser"))
        activity.findViewById<View>(R.id.edit_text).clearFocus()
        shotActivity(activity, name)
    }

    @Test fun writeLight() = writeScreen(false, "24_write_light")
    @Test fun writeDark() = writeScreen(true, "24_write_dark")

    @Test fun editLight() = editScreen(false, "12_edit_light")
    @Test fun editDark() = editScreen(true, "12_edit_dark")

    @Test fun entryDialog() {
        night(true)
        val text = t("Zahnarzt bei Neupert", "Dentist, Dr. Miller")
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, text, LocalDate.now().plusDays(1).atTime(10, 0), null, false), t("Morgen um 10 Zahnarzt bei Neupert", "Tomorrow at 10 dentist, Dr. Miller"))
        Store.addNote(app, e, t("Versichertenkarte mitnehmen", "Bring the insurance card"))
        Store.save(app, Parsed(Kind.NOTE, t("Brot und Milch besorgen", "Get bread and milk"), null, null, false), "x")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        for ((tab, name) in listOf(0 to "11_entry_dialog_dark", 1 to "11b_note_dialog_dark")) {
            main.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs).getTabAt(tab)!!.select()
            idle()
            list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
            idle(400)
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            shot(dialog.window!!.decorView, name, android.graphics.Color.parseColor("#101418"))
            dialog.dismiss()
        }
    }

    /** "Put on the home screen": the widgets as cards to tap, in the plain colour, red at night, and mixed. */
    private fun widgetPicker(nightMode: Boolean, accent: String, name: String) {
        night(nightMode)
        Prefs.setAccent(app, accent)
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.findViewById<View>(R.id.add_widget).performClick()
        idle(400)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        shot(dialog.window!!.decorView, name, android.graphics.Color.parseColor(if (nightMode) "#101418" else "#FFFFFF"))
    }

    @Test fun widgetPickerLight() = widgetPicker(false, Appearance.TEAL, "25_widget_picker_light")
    @Test fun widgetPickerRedDark() = widgetPicker(true, Appearance.RED, "25_widget_picker_red_dark")
    @Test fun widgetPickerMixed() = widgetPicker(false, Appearance.MIXED, "25_widget_picker_mixed")

    /** An entry from a photo with many words read from it: a few lines of them, and the buttons stay. */
    @Test fun photoEntryDialog() {
        night(false)
        val words = (1..60).joinToString(" ") { t("Wort$it Beispieltext", "word$it sample text") }
        Store.save(app, Parsed(Kind.NOTE, t("Brot und Milch besorgen", "Get bread and milk"), null, null, false), Store.PHOTO_MARK + words)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs).getTabAt(1)!!.select()
        idle()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        idle(400)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        shot(dialog.window!!.decorView, "11c_photo_dialog", android.graphics.Color.WHITE)
    }

    /** The shortcuts on the app icon (long press), as a launcher draws them: round, side by side. */
    @Test fun shortcutIcons() {
        val size = 192
        val icons = listOf(R.drawable.shortcut_speak, R.drawable.shortcut_photo, R.drawable.shortcut_write, R.drawable.shortcut_file)
        val bmp = Bitmap.createBitmap(size * icons.size + 16 * (icons.size + 1), size + 32, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        icons.forEachIndexed { i, id ->
            val icon = app.getDrawable(id) as android.graphics.drawable.AdaptiveIconDrawable
            val layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(layer)
            icon.setBounds(0, 0, size, size)
            icon.draw(c)
            // The round mask most launchers use.
            val round = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val rc = Canvas(round)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            rc.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
            rc.drawBitmap(layer, 0f, 0f, paint)
            canvas.drawBitmap(round, (16 + i * (size + 16)).toFloat(), 16f, null)
        }
        save(bmp, "28_shortcut_icons")
    }

    // ---------- For the store listing and the README (MERKS_SCREENSHOTS_LANG=en) ----------

    /** What comes next a few whole hours away, so its countdown reads "in 3 hr" rather than to the minute. */
    private fun storeLaundry(): LocalDateTime {
        val soon = LocalDateTime.now().plusHours(4).withMinute(0).withSecond(0).withNano(0)
        // Not in the middle of the night, when rendered late: then the next morning.
        return if (soon.hour in 7..21) soon else (if (soon.hour >= 22) soon.toLocalDate().plusDays(1) else soon.toLocalDate()).atTime(9, 0)
    }

    private fun storeMain(nightMode: Boolean, name: String) {
        night(nightMode)
        sampleEntries(storeLaundry())
        shotActivity(Robolectric.buildActivity(MainActivity::class.java).setup().get(), name)
    }

    @Test fun storeMainLight() = storeMain(false, "store_main_light")
    @Test fun storeMainDark() = storeMain(true, "store_main_dark")

    /**
     * The details of an appointment over the list, dimmed as on the phone, with another appointment at
     * the same time pointed out.
     */
    private fun storeDetails(nightMode: Boolean, name: String) {
        night(nightMode)
        sampleEntries(storeLaundry())
        val tomorrow = LocalDate.now().plusDays(1)
        val hair = Store.save(app, Parsed(Kind.APPOINTMENT, t("Friseur Haarscharf", "Hairdresser"), tomorrow.atTime(10, 30), null, false), t("Morgen um halb 11 Friseur Haarscharf", "Tomorrow at 10:30 hairdresser"))
        Store.addNote(app, hair, t("Bild vom Schnitt zeigen", "Show the picture of the cut"))
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle(400)
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        (0 until list.adapter.count).map { list.adapter.getView(it, null, list) }
            .first { it.findViewById<android.widget.TextView>(R.id.title).text.toString() == hair.title }
            .findViewById<View>(R.id.card).performClick()
        idle(400)
        val sheet = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        val screen = main.window.decorView
        val bmp = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        screen.draw(canvas)
        // The dim behind a sheet.
        canvas.drawColor(Color.argb(if (nightMode) 120 else 82, 0, 0, 0))
        sheet.draw(canvas)
        save(bmp, name)
    }

    @Test fun storeHome() = homeScreen("store_home", storeLaundry())

    /** The settings from "Speaking" on: the pause, Merks as the calendar, and the reminders. */
    @Test fun storeSettingsDark() {
        night(true)
        Prefs.setApiKey(app, "sk-ant-api03-••••••••")
        Prefs.setAiStatus(app, true, null)
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        idle(400)
        val root = activity.findViewById<android.view.ViewGroup>(R.id.settings_root)
        var card = activity.findViewById<View>(R.id.row_pause)
        while (card.parent !== root) card = card.parent as View
        val label = root.getChildAt(root.indexOfChild(card) - 1)
        (root.parent as android.widget.ScrollView).scrollTo(0, label.top - (8 * app.resources.displayMetrics.density).toInt())
        shotActivity(activity, "store_settings_dark")
    }

    @Test fun storeDetailsLight() = storeDetails(false, "store_details_light")
    @Test fun storeDetailsDark() = storeDetails(true, "store_details_dark")

    /** Two appointments at the same time: the details sheet says so. */
    @Test fun sheetOverlap() {
        night(false)
        val day = LocalDate.now().plusDays(2)
        Store.save(app, Parsed(Kind.APPOINTMENT, t("Zahnarzt bei Neupert", "Dentist, Dr. Miller"), day.atTime(10, 0), null, false), "x")
        val hair = Store.save(app, Parsed(Kind.APPOINTMENT, t("Friseur Haarscharf", "Hairdresser"), day.atTime(10, 30), null, false), t("Übermorgen um halb 11 Friseur Haarscharf", "The day after tomorrow at 10:30 hairdresser"))
        Store.addNote(app, hair, t("Bild vom Schnitt zeigen", "Show the picture of the cut"))
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        (0 until list.adapter.count).map { list.adapter.getView(it, null, list) }
            .first { it.findViewById<android.widget.TextView>(R.id.title).text.toString() == hair.title }
            .findViewById<View>(R.id.card).performClick()
        idle(400)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        shot(dialog.window!!.decorView, "26_sheet_overlap_light", Color.WHITE)
    }

    /** Typing: the words read as day and time marked, and another appointment at that time. */
    private fun writeOverlap(nightMode: Boolean, name: String) {
        night(nightMode)
        val typed = t("Freitag 15 Uhr Friseur Haarscharf", "Friday 3 pm hairdresser")
        val day = Store.readByRules(app, typed).start!!.toLocalDate()
        Store.save(app, Parsed(Kind.APPOINTMENT, t("Fußpflege", "Foot care"), day.atTime(15, 30), null, false), "x")
        val activity = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup().get()
        activity.findViewById<android.widget.EditText>(R.id.edit_text).setText(typed)
        activity.findViewById<View>(R.id.edit_text).clearFocus()
        shotActivity(activity, name)
    }

    @Test fun writeOverlapLight() = writeOverlap(false, "27_write_overlap_light")
    @Test fun writeOverlapDark() = writeOverlap(true, "27_write_overlap_dark")

    /** The check before saving, with what a photo of a card with three treatments gave. */
    private fun photoReview(nightMode: Boolean, name: String) {
        night(nightMode)
        val today = LocalDate.now()
        val model = PhotoModel().apply {
            stage = PhotoModel.Stage.REVIEW
            find = PhotoFind(t("Physiotherapie Lößnitz", "Riverside Physiotherapy"), t("Handtuch mitbringen", "Bring a towel"), emptyList(), text = "…")
            dates += listOf(
                PhotoDate(today.plusDays(2), LocalTime.of(8, 15)),
                PhotoDate(today.plusDays(4), LocalTime.of(8, 15)),
                PhotoDate(today.plusDays(9), LocalTime.of(8, 30), chosen = false),
            )
        }
        val state = Bundle().also { model.save(it) }
        shotActivity(Robolectric.buildActivity(PhotoActivity::class.java).setup(state).get(), name)
    }

    @Test fun photoReviewLight() = photoReview(false, "14_photo_review_light")
    @Test fun photoReviewDark() = photoReview(true, "14_photo_review_dark")

    /**
     * The check before saving for a weekly plan: each appointment with its own title, the marked ones
     * ticked, a marked cell without a time for its whole day; with [all], the others shown below them.
     */
    private fun planReview(nightMode: Boolean, name: String, all: Boolean = false) {
        night(nightMode)
        val monday = LocalDate.now().plusWeeks(1).with(java.time.DayOfWeek.MONDAY)
        val dates = listOf(
            PhotoDate(monday, LocalTime.of(7, 45), title = t("Frühsport", "Morning exercise"), detail = t("Turnhalle", "Gym")),
            PhotoDate(monday, LocalTime.of(9, 0), LocalTime.of(10, 30), title = t("Töpfern", "Pottery"), detail = t("Werkraum", "Workshop"), chosen = false),
            PhotoDate(monday, LocalTime.of(14, 0), LocalTime.of(15, 0), title = t("Chor", "Choir"), detail = t("Noten mitbringen", "Bring your sheet music")),
            PhotoDate(monday.plusDays(1), LocalTime.of(8, 30), LocalTime.of(10, 0), title = t("Offene Werkstatt", "Open workshop"), chosen = false),
            PhotoDate(monday.plusDays(2), LocalTime.of(10, 0), LocalTime.of(11, 30), title = t("Malkurs", "Painting"), detail = t("Raum 12", "Room 12")),
            PhotoDate(monday.plusDays(3), null, title = t("Hausversammlung", "House meeting"), detail = t("Bitte Ausweis mitbringen", "Bring your ID")),
        )
        val model = PhotoModel().apply {
            stage = PhotoModel.Stage.REVIEW
            find = PhotoFind(t("Kursplan Familienzentrum", "Course plan"), null, dates, text = "…")
            this.dates += dates
            showAll = all
        }
        val state = Bundle().also { model.save(it) }
        val activity = Robolectric.buildActivity(PhotoActivity::class.java).setup(state).get()
        if (!all) return shotActivity(activity, name)
        // The whole list, the others under their heading at the end.
        idle(400)
        val typed = activity.theme.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
        shot(activity.findViewById(R.id.dates), name, typed.getColor(0, Color.WHITE))
        typed.recycle()
    }

    @Test fun planReviewLight() = planReview(false, "18_plan_review_light")
    @Test fun planReviewDark() = planReview(true, "18_plan_review_dark")
    @Test fun planReviewAll() = planReview(false, "18b_plan_review_all_light", all = true)

    @Test fun photoWidget() {
        val density = app.resources.displayMetrics.density
        val v = LayoutInflater.from(app).inflate(R.layout.widget_photo, null)
        val w = (150 * density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, w)
        shot(v, "8_photo_widget_2x2")
    }

    /**
     * The home screen for the store and the README: "All in one" on top, below it "Speak", "Photo"
     * and "Up next" on their own, and Merks listening at the bottom after a tap on "Speak".
     */
    private fun homeScreen(name: String, laundry: LocalDateTime = next(18)) {
        night(true)
        sampleEntries(laundry)
        val density = app.resources.displayMetrics.density
        fun px(dp: Int) = (dp * density).toInt()
        val bmp = Bitmap.createBitmap(px(411), px(891), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // A plain dark wallpaper.
        val wallpaper = android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(
                0f, 0f, 0f, bmp.height.toFloat(), Color.rgb(16, 24, 32), Color.rgb(43, 61, 71), android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(), wallpaper)
        fun place(v: View, x: Int, y: Int, w: Int, h: Int) {
            v.measure(View.MeasureSpec.makeMeasureSpec(px(w), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(px(h), View.MeasureSpec.EXACTLY))
            v.layout(0, 0, px(w), px(h))
            canvas.save()
            canvas.translate(px(x).toFloat(), px(y).toFloat())
            v.draw(canvas)
            canvas.restore()
        }
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        val fs = app.resources.configuration.fontScale
        place(AllInOneWidget.views(app, next, now, AllInOneWidget.lookFor(379f, 216f, fs)).apply(app, null), 16, 112, 379, 216)
        place(SpeakWidget().views(app, ButtonWidget.shapeFor(88f, 106f)).apply(app, null), 16, 344, 88, 106)
        place(PhotoWidget().views(app, ButtonWidget.shapeFor(88f, 106f)).apply(app, null), 113, 344, 88, 106)
        place(NextWidget.views(app, next, now, NextWidget.lookFor(185f, 106f, fs)).apply(app, null), 210, 344, 185, 106)
        val card = listeningNow().also { idle(400) }.window.decorView
        canvas.save()
        canvas.translate(0f, (bmp.height - card.height).toFloat())
        card.draw(canvas)
        canvas.restore()
        save(bmp, name)
    }

    @Test fun home() = homeScreen("15_home")

    /** A widget drawn at a size in dp, as the home screen would, in light or dark mode. */
    private class WidgetShot(val label: String, val w: Int, val h: Int, val make: (android.content.Context) -> android.widget.RemoteViews)

    /**
     * All widgets at the sizes home screens give them, on one sheet, for design reviews: light and
     * dark mode, the phone's font as on a real home screen.
     */
    private fun widgetSheet(dark: Boolean, name: String) {
        sampleEntries()
        val config = android.content.res.Configuration(app.resources.configuration)
        config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (dark) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO)
        val c = app.createConfigurationContext(config)
        val d = c.resources.displayMetrics.density
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        fun button(w: ButtonWidget, label: String, x: Int, y: Int) = WidgetShot("$label ${x}x$y", x, y) { w.views(it, ButtonWidget.shapeFor(x.toFloat(), y.toFloat())) }
        fun upNext(x: Int, y: Int) = WidgetShot("Up next ${x}x$y", x, y) { NextWidget.views(it, next, now, NextWidget.lookFor(x.toFloat(), y.toFloat())) }
        fun all(x: Int, y: Int) = WidgetShot("All in one ${x}x$y", x, y) { AllInOneWidget.views(it, next, now, AllInOneWidget.lookFor(x.toFloat(), y.toFloat())) }
        val rows = listOf(
            listOf(button(SpeakWidget(), "Speak", 64, 64), button(SpeakWidget(), "Speak", 78, 107), button(PhotoWidget(), "Photo", 78, 107), button(FileWidget(), "File", 78, 107), button(SpeakWidget(), "Speak", 150, 70), button(SpeakWidget(), "Speak", 150, 150), button(FileWidget(), "File", 150, 150)),
            listOf(upNext(140, 50), upNext(140, 70), upNext(140, 100), upNext(150, 210), upNext(236, 107), upNext(315, 150), upNext(315, 220)),
            listOf(all(150, 80), all(236, 107), all(315, 90), all(315, 107), all(394, 107)),
            listOf(all(160, 220), all(236, 220), all(315, 214), all(394, 214), all(315, 330)),
            // Two low rows, as on many Xiaomi home screens.
            listOf(all(160, 165), all(236, 160), all(345, 170), all(394, 160)),
            listOf(
                WidgetShot("Up next, nothing planned", 236, 107) { NextWidget.views(it, emptyList(), now, NextWidget.lookFor(236f, 107f)) },
                WidgetShot("All in one, nothing planned", 315, 107) { AllInOneWidget.views(it, emptyList(), now, AllInOneWidget.lookFor(315f, 107f)) },
                WidgetShot("Up next in the widget list", 236, 107) { android.widget.RemoteViews(app.packageName, R.layout.widget_next_preview) },
                WidgetShot("All in one in the widget list", 315, 214) { android.widget.RemoteViews(app.packageName, R.layout.widget_all_preview) },
            ),
        )
        drawSheet(rows.map { row -> row.map { draw(c, it) } }, dark, name)
    }

    private fun draw(c: android.content.Context, shot: WidgetShot): Pair<String, Bitmap> {
        val d = c.resources.displayMetrics.density
        val v = shot.make(c).apply(c, null)
        val w = (shot.w * d).toInt()
        val h = (shot.h * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        return shot.label to bmp
    }

    private fun drawSheet(drawn: List<List<Pair<String, Bitmap>>>, dark: Boolean, name: String) {
        val d = app.resources.displayMetrics.density
        val gap = (18 * d).toInt()
        val labelH = (16 * d).toInt()
        val width = drawn.maxOf { r -> r.sumOf { it.second.width } + gap * (r.size + 1) }
        val height = drawn.sumOf { r -> r.maxOf { it.second.height } + labelH + gap } + gap
        val sheet = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val wallpaper = android.graphics.Paint().apply {
            shader = if (dark) {
                android.graphics.LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), Color.rgb(12, 18, 24), Color.rgb(40, 56, 66), android.graphics.Shader.TileMode.CLAMP)
            } else {
                android.graphics.LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), Color.rgb(196, 214, 228), Color.rgb(232, 214, 196), android.graphics.Shader.TileMode.CLAMP)
            }
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), wallpaper)
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) Color.WHITE else Color.BLACK; textSize = 11 * d }
        var y = gap
        for (row in drawn) {
            var x = gap
            for ((label, bmp) in row) {
                canvas.drawText(label, x.toFloat(), y + 11 * d, text)
                canvas.drawBitmap(bmp, x.toFloat(), (y + labelH).toFloat(), null)
                x += bmp.width + gap
            }
            y += row.maxOf { it.second.height } + labelH + gap
        }
        save(sheet, name)
    }

    /** The seal on the "Speak" buttons: the home screen, and the widgets at their sizes in light and dark mode. */
    @Test fun mascotHome() {
        Prefs.setMascot(app, Mascot.SEAL)
        homeScreen("22_mascot_home")
    }

    @Test fun mascotWidgets() {
        sampleEntries()
        Prefs.setMascot(app, Mascot.SEAL)
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        val drawn = listOf(false, true).map { dark ->
            val config = android.content.res.Configuration(app.resources.configuration)
            config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                (if (dark) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO)
            val c = app.createConfigurationContext(config)
            fun speak(x: Int, y: Int) = WidgetShot("Speak ${x}x$y", x, y) { SpeakWidget().views(it, ButtonWidget.shapeFor(x.toFloat(), y.toFloat())) }
            fun all(x: Int, y: Int) = WidgetShot("All in one ${x}x$y", x, y) { AllInOneWidget.views(it, next, now, AllInOneWidget.lookFor(x.toFloat(), y.toFloat())) }
            listOf(
                listOf(speak(64, 64), speak(78, 107), speak(150, 70), speak(150, 150), all(150, 80), all(394, 107)),
                listOf(all(160, 220), all(315, 214), all(394, 214), all(345, 170)),
            ).map { row -> row.map { draw(c, it) } }
        }.flatten()
        drawSheet(drawn, false, "22_mascot_widgets")
    }

    @Test fun widgetsDark() = widgetSheet(true, "17_widgets_dark")
    @Test fun widgetsLight() = widgetSheet(false, "17_widgets_light")

    /** The widgets in the app's colours and designs, on a light home screen: they follow the app, not the phone. */
    @Test fun widgetsInColour() {
        sampleEntries()
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        val looks = listOf(
            Triple(Appearance.RED, Appearance.LIGHT, false), Triple(Appearance.RED, Appearance.DARK, false),
            Triple(Appearance.MIXED, Appearance.LIGHT, false), Triple(Appearance.MIXED, Appearance.DARK, false),
            Triple(Appearance.ROSE, Appearance.LIGHT, false),
            Triple(Appearance.LILAC, Appearance.LIGHT, false), Triple(Appearance.BLUE, Appearance.DARK, true),
            Triple(Appearance.GREEN, Appearance.LIGHT, false), Triple(Appearance.TEAL, Appearance.DARK, true),
        )
        val drawn = looks.map { (accent, theme, oled) ->
            Prefs.setAccent(app, accent)
            Prefs.setTheme(app, theme)
            Prefs.setOled(app, oled)
            val what = "$accent $theme" + if (oled) " OLED" else ""
            listOf(
                WidgetShot("All in one, $what", 315, 214) { AllInOneWidget.views(it, next, now, AllInOneWidget.lookFor(315f, 214f)) },
                WidgetShot("Speak", 78, 107) { SpeakWidget().views(it, ButtonWidget.shapeFor(78f, 107f)) },
                WidgetShot("File", 78, 107) { FileWidget().views(it, ButtonWidget.shapeFor(78f, 107f)) },
                WidgetShot("Up next", 236, 107) { NextWidget.views(it, next, now, NextWidget.lookFor(236f, 107f)) },
            ).map { draw(app, it) }
        }
        drawSheet(drawn, false, "19_widgets_colours")
    }

    /** What makes Merks a calendar of its own: the switch, and when appointments remind. */
    @Test fun calendarSettings() {
        night(true)
        Prefs.setOwnCalendar(app, true)
        Prefs.setLeads(app, setOf(Lead.DAY, Lead.HOUR))
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        idle(400)
        val card = activity.findViewById<View>(R.id.row_own_calendar).parent as View
        val scroll = activity.findViewById<View>(R.id.settings_root).parent as android.widget.ScrollView
        scroll.scrollTo(0, card.top - (52 * app.resources.displayMetrics.density).toInt())
        shotActivity(activity, "16_calendar_dark")
    }

    @Test fun icon() {
        val icon = app.getDrawable(app.applicationInfo.icon) as AdaptiveIconDrawable
        val bmp = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 432, 432)
        icon.draw(Canvas(bmp))
        save(bmp, "0_icon")
    }
}
