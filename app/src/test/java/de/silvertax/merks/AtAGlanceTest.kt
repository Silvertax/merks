package de.silvertax.merks

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import android.provider.MediaStore
import android.service.quicksettings.Tile
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.xmlpull.v1.XmlPullParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The main screen at a glance, the details sheet, two appointments at once, and the quick ways in. */
@RunWith(RobolectricTestRunner::class)
class AtAGlanceTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    private fun appointment(title: String, at: LocalDateTime, end: LocalDateTime? = null): Entry =
        Store.save(app, Parsed(Kind.APPOINTMENT, title, at, end, false), title)

    private fun main(): MainActivity {
        Prefs.setAskedPermissions(app)
        return Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    private fun rows(main: MainActivity): List<View> {
        val list = main.findViewById<ListView>(R.id.list)
        return (0 until list.adapter.count).map { list.adapter.getView(it, null, list) }
    }

    /** The text of a view in [this], or null when it is not shown. */
    private fun View.shown(id: Int): String? =
        findViewById<TextView>(id).let { if (it.visibility == View.VISIBLE) it.text.toString() else null }

    private fun open(main: MainActivity, title: String): BottomSheetDialog {
        rows(main).first { it.shown(R.id.title) == title }.findViewById<View>(R.id.card).performClick()
        return ShadowDialog.getLatestDialog() as BottomSheetDialog
    }

    // ---------- The main screen ----------

    /** Today's day at the top, in big letters, in place of the app's name. */
    @Test fun theHeaderSaysWhatDayItIs() {
        val today = LocalDate.now()
        val m = main()
        assertEquals(
            "Heute ist " + DateTimeFormatter.ofPattern("EEEE", Locale.GERMAN).format(today),
            m.findViewById<TextView>(R.id.today_weekday).text.toString(),
        )
        assertEquals(DateTimeFormatter.ofPattern("d. MMMM", Locale.GERMAN).format(today), m.findViewById<TextView>(R.id.today_date).text.toString())
    }

    /** What comes next is bigger, with how long until it; the time stands big on the right of each card. */
    @Test fun whatComesNextStandsOut() {
        val day = LocalDate.now().plusDays(2)
        appointment("Friseur", day.atTime(15, 0))
        appointment("Zahnarzt", day.atTime(10, 0))
        val rows = rows(main())
        assertEquals(listOf("Zahnarzt", "Friseur"), rows.map { it.shown(R.id.title) })
        assertEquals(View.VISIBLE, rows[0].findViewById<View>(R.id.hero_head).visibility)
        assertEquals("in 2 Tagen", rows[0].shown(R.id.hero_countdown))
        assertEquals(View.GONE, rows[1].findViewById<View>(R.id.hero_head).visibility)
        assertEquals(listOf("10:00", "15:00"), rows.map { it.shown(R.id.entry_time) })
        // The day is in the tile and the time beside it: the small line has nothing more to say.
        assertEquals(listOf(null, null), rows.map { it.shown(R.id.sub) })
        // Read out as one, starting with what it is.
        val said = rows[0].findViewById<View>(R.id.card).contentDescription.toString()
        assertTrue(said, said.startsWith("Als Nächstes, Zahnarzt, Termin, "))
    }

    /** Notes only: nothing is "next". */
    @Test fun notesAreNeverNext() {
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val main = main()
        // Notes have their own tab; not among what is coming up.
        assertTrue(rows(main).isEmpty())
        main.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs).getTabAt(1)!!.view.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val row = rows(main).single()
        assertEquals(View.GONE, row.findViewById<View>(R.id.hero_head).visibility)
        assertNull(row.shown(R.id.entry_time))
    }

    @Test fun theCountdownSaysHowLongUntil() {
        val now = millis(LocalDate.now().atTime(8, 0))
        fun inMinutes(m: Long) = now + m * 60_000
        val e = Entry(1, Kind.APPOINTMENT, "x", "x", now, null, false, null, now)
        fun countdown(m: Long) = Format.countdown(app, e, inMinutes(m), now)
        assertEquals("Jetzt", countdown(0))
        assertEquals("Jetzt", countdown(-20))
        assertEquals("in 45 Min.", countdown(45))
        assertEquals("in 1 Std. 30 Min.", countdown(90))
        assertEquals("in 2 Std.", countdown(120))
        assertEquals("in 5 Std.", countdown(5 * 60 + 20))
        assertEquals("in 22 Std.", countdown(22 * 60))
        assertEquals("Morgen", countdown(26 * 60))
        assertEquals("in 3 Tagen", countdown(3 * 24 * 60))
        val allDay = e.copy(allDay = true)
        assertEquals("Heute", Format.countdown(app, allDay, millis(LocalDate.now().atStartOfDay()), now))
        assertEquals("Morgen", Format.countdown(app, allDay, millis(LocalDate.now().plusDays(1).atStartOfDay()), now))
    }

    /** The small line under the title: only what neither the tile nor the time already say. */
    @org.robolectric.annotation.Config(qualifiers = "de-rDE-w411dp-h891dp")
    @Test fun theCardLineSaysOnlyWhatIsLeft() {
        val day = LocalDate.now().plusDays(3)
        val plain = appointment("Zahnarzt", day.atTime(10, 0))
        assertEquals("", Format.cardLine(app, plain, plain.start))
        val withEnd = appointment("Kurs", day.atTime(10, 0), day.atTime(12, 0))
        assertEquals("bis 12:00 Uhr", Format.cardLine(app, withEnd, withEnd.start))
        val reminder = Store.save(app, Parsed(Kind.REMINDER, "Tabletten", day.atTime(8, 0), null, false), "x")
        assertEquals("Erinnerung", Format.cardLine(app, reminder, reminder.start))
        val birthday = Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag", day.atStartOfDay(), null, true), "x")
        assertEquals("ganztägig", Format.cardLine(app, birthday, birthday.start))
        // On the card, a line of its own starts with a capital.
        val rows = rows(main())
        assertEquals("Ganztägig", rows.first { it.shown(R.id.title) == "Geburtstag" }.shown(R.id.sub))
        val course = rows.first { it.shown(R.id.title) == "Kurs" }
        assertEquals("Bis 12:00 Uhr", course.shown(R.id.sub))
        assertEquals("10:00", course.shown(R.id.entry_time))
        // Beside the title, not among the lines below it.
        assertTrue(course.findViewById<View>(R.id.entry_time).parent !== course.findViewById<View>(R.id.texts))
    }

    /** On a small phone or with large print the time goes below the title, from when until when in one. */
    @org.robolectric.annotation.Config(qualifiers = "de-rDE-w320dp-h568dp")
    @Test fun withShortLinesTheTimeStandsBelowTheTitle() {
        val day = LocalDate.now().plusDays(3)
        appointment("Zahnarzt", day.atTime(8, 0))
        appointment("Kurs", day.atTime(10, 0), day.atTime(12, 0))
        val rows = rows(main())
        val course = rows.first { it.shown(R.id.title) == "Kurs" }
        val texts = course.findViewById<ViewGroup>(R.id.texts)
        assertEquals(1, texts.indexOfChild(course.findViewById(R.id.entry_time)))
        assertEquals("10:00–12:00", course.shown(R.id.entry_time))
        // Said already.
        assertEquals(null, course.shown(R.id.sub))
        assertEquals("08:00", rows.first { it.shown(R.id.title) == "Zahnarzt" }.shown(R.id.entry_time))
    }

    // ---------- Days and times ----------

    @Test fun aYearIsSaidWhereItIsNeeded() {
        val today = LocalDate.now()
        fun text(day: LocalDate) = appointment("x", day.atTime(10, 0)).let { Format.whenText(app, it) }
        fun hasYear(day: LocalDate) = text(day).contains(day.year.toString())
        assertFalse(hasYear(today.plusDays(1)))
        // Next January is plain in December.
        assertFalse(hasYear(today.plusDays(60)))
        assertTrue(hasYear(today.plusMonths(11).plusDays(1)))
        assertTrue(hasYear(today.plusYears(2)))
        assertTrue(hasYear(today.minusYears(1)))
    }

    @Test fun aNightOutEndsPastMidnight() {
        val day = LocalDate.now().plusDays(3)
        val party = appointment("Feier", day.atTime(20, 0), day.plusDays(1).atTime(1, 0))
        assertTrue(Format.whenText(app, party).endsWith(", 20:00–01:00 Uhr"))
        assertEquals("bis 01:00 Uhr", Format.cardLine(app, party, party.start))
        assertEquals("20:00–01:00", Format.clocks(app, party, party.start!!))
        // After midnight only its end matters.
        val later = millis(day.plusDays(1).atTime(0, 30))
        assertEquals("bis 01:00 Uhr", Format.compactWhen(app, party, party.start!!, later))
    }

    @Test fun someDaysWithTimesSayBothDays() {
        val day = LocalDate.now().plusDays(3)
        val end = day.plusDays(2)
        val congress = appointment("Kongress", day.atTime(18, 0), end.atTime(12, 0))
        val last = DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMANY).format(end)
        assertTrue(Format.whenText(app, congress).endsWith(", 18:00 Uhr – $last, 12:00 Uhr"))
        assertEquals("bis $last, 12:00 Uhr", Format.cardLine(app, congress, congress.start))
        assertEquals("18:00", Format.clocks(app, congress, congress.start!!))
        // Going on since yesterday: until when.
        assertEquals("bis $last", Format.compactWhen(app, congress, congress.start!!, millis(day.plusDays(1).atTime(9, 0))))
    }

    /** In a widget "14." alone would be taken for the next 14th. */
    @Test fun aDayFarAheadHasItsMonthInTheWidget() {
        val now = millis(java.time.LocalDate.of(2026, 12, 22).atTime(9, 0))
        fun day(d: LocalDate) = Format.rowDay(app, millis(d.atTime(10, 0)), now)
        assertEquals("Do 14.", day(LocalDate.of(2027, 1, 14)))
        assertEquals("14. Feb", day(LocalDate.of(2027, 2, 14)))
    }

    /** With the year of birth said, how old someone turns; without it nothing is guessed. */
    @Test fun aBirthdaySaysHowOldSomeoneTurns() {
        val today = LocalDate.now()
        val soon = today.plusDays(3)
        fun birthday(title: String, first: LocalDate, raw: String = "x") = Store.save(
            app, Parsed(Kind.APPOINTMENT, title, first.atStartOfDay(), null, true, de.silvertax.merks.parse.Repeat(de.silvertax.merks.parse.RepeatUnit.YEAR, 1)), raw,
        )
        val next = millis(soon.atStartOfDay())
        assertEquals("wird 80", Format.turning(app, birthday("Geburtstag Oma", soon.minusYears(80)), next))
        assertEquals(null, Format.turning(app, birthday("Geburtstag Opa", soon), next))
        assertEquals(null, Format.turning(app, birthday("Hochzeitstag", soon.minusYears(20)), next))
        // A calendar may begin its series in any year.
        assertEquals(null, Format.turning(app, birthday("Geburtstag Mia", soon.minusYears(40), Store.CALENDAR_MARK + "Geburtstage"), next))
        val m = main()
        assertTrue(rows(m).any { it.shown(R.id.title) == "Geburtstag Oma" && it.shown(R.id.sub)!!.startsWith("Wird 80") })
    }

    // ---------- The details ----------

    @Test fun theDetailsAreASheetWithEverythingAtHand() {
        val day = LocalDate.now().plusDays(2)
        appointment("Zahnarzt", day.atTime(10, 0))
        val hair = appointment("Friseur", day.atTime(10, 30))
        appointment("Yoga", day.plusDays(1).atTime(10, 0))
        val m = main()
        val sheet = open(m, "Friseur")
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, sheet.behavior.state)
        assertEquals("Friseur", sheet.findViewById<TextView>(R.id.entry_title)!!.text.toString())
        assertEquals("Termin", sheet.findViewById<TextView>(R.id.entry_about)!!.text.toString())
        assertTrue(sheet.findViewById<TextView>(R.id.entry_when)!!.text.toString().endsWith("10:30 Uhr"))
        // Two at once is pointed out.
        val overlap = sheet.findViewById<TextView>(R.id.entry_overlap)!!
        assertEquals(View.VISIBLE, overlap.visibility)
        assertEquals("Gleichzeitig: „Zahnarzt“ um 10:00\u00A0Uhr", overlap.text.toString())
        // A row each, with a symbol and a few plain words.
        val actions = sheet.findViewById<ViewGroup>(R.id.entry_actions)!!
        assertEquals(
            listOf("Per Sprache ändern", "Schriftlich ändern", "Notiz dazu sprechen", "Teilen", "Löschen"),
            (0 until actions.childCount).map { actions.getChildAt(it) }.filter { it.visibility == View.VISIBLE }.map { (it as TextView).text.toString() },
        )
        // "Erledigt" ticks it off and closes.
        sheet.findViewById<View>(R.id.done_entry)!!.performClick()
        assertFalse(sheet.isShowing)
        assertTrue(Db(app).get(hair.id)!!.done)

        // A day without another appointment at that time: no warning.
        val yoga = open(m, "Yoga")
        assertEquals(View.GONE, yoga.findViewById<View>(R.id.entry_overlap)!!.visibility)
        // What is ticked off warns of nothing either.
        val done = open(m, "Friseur")
        assertEquals(View.GONE, done.findViewById<View>(R.id.entry_overlap)!!.visibility)
        assertEquals("Wieder offen", done.findViewById<TextView>(R.id.done_entry)!!.text.toString())
    }

    // ---------- Two appointments at once ----------

    @Test fun theConfirmationWarnsOfAnotherAppointmentAtTheSameTime() {
        val tomorrow = LocalDate.now().plusDays(1)
        appointment("Zahnarzt", tomorrow.atTime(10, 0))
        val hair = appointment("Friseur", tomorrow.atTime(10, 0))
        Scheduler.confirm(app, hair)
        val n = notifications.allNotifications.single { it.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "Termin gemerkt (nicht im Kalender)" }
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.endsWith("10:00 Uhr Friseur · Gleichzeitig: „Zahnarzt“ um 10:00\u00A0Uhr"))
        val big = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.endsWith("10:00 Uhr Friseur\nGleichzeitig: „Zahnarzt“ um 10:00\u00A0Uhr"))
    }

    private fun speechAvailable() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        val pm = shadowOf(app.packageManager)
        pm.addServiceIfNotPresent(service)
        pm.addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    private fun say(text: String) {
        val results = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(results)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(RecordActivity.PAUSE_MS + 2000))
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            idleMain()
            if (condition()) return
            Thread.sleep(25)
        }
        throw AssertionError("timed out")
    }

    /** On the big confirmation, the warning comes below the date. */
    @Test fun speakingWarnsOfAnotherAppointmentAtTheSameTime() {
        appointment("Zahnarzt", LocalDate.now().plusDays(1).atTime(10, 0))
        speechAvailable()
        Prefs.setCompact(app, false)
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        say("Morgen um 10:30 Friseur")
        waitFor { Db(app).all().size == 2 && activity.findViewById<View>(R.id.undo).visibility == View.VISIBLE }
        val detail = activity.findViewById<TextView>(R.id.detail).text.toString()
        assertTrue(detail, detail.endsWith("10:30 Uhr\nGleichzeitig: „Zahnarzt“ um 10:00\u00A0Uhr"))
    }

    private fun writing(): EditActivity = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup().get()
    private fun EditActivity.type(text: String) = findViewById<EditText>(R.id.edit_text).setText(text)

    @Test fun typingWarnsOfAnotherAppointmentAtTheSameTime() {
        appointment("Zahnarzt", LocalDate.now().plusDays(1).atTime(10, 0))
        val edit = writing()
        val warning = edit.findViewById<TextView>(R.id.edit_overlap)
        edit.type("Morgen um 10:30 Friseur")
        assertEquals(View.VISIBLE, warning.visibility)
        assertEquals("Gleichzeitig: „Zahnarzt“ um 10:00\u00A0Uhr", warning.text.toString())
        edit.type("Morgen um 12 Friseur")
        assertEquals(View.GONE, warning.visibility)
        // A reminder at that time is no double booking.
        edit.type("Morgen um 10 an die Tabletten erinnern")
        assertEquals(View.GONE, warning.visibility)
    }

    /** Moved onto another appointment by hand: the warning shows before saving; the entry itself never counts. */
    @Test fun movingWarnsOfAnotherAppointmentAtTheSameTime() {
        val day = LocalDate.now().plusDays(2)
        appointment("Zahnarzt", day.atTime(10, 0))
        val hair = appointment("Friseur", day.atTime(15, 0))
        val edit = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, hair.id)).setup().get()
        val warning = edit.findViewById<TextView>(R.id.edit_overlap)
        assertEquals(View.GONE, warning.visibility)
        edit.setTime(LocalTime.of(10, 15))
        assertEquals("Gleichzeitig: „Zahnarzt“ um 10:00\u00A0Uhr", warning.text.toString())
        edit.setTime(LocalTime.of(15, 0))
        assertEquals(View.GONE, warning.visibility)
    }

    // ---------- What was understood ----------

    private fun EditActivity.marked(): List<String> {
        val text = findViewById<EditText>(R.id.edit_text).text
        return text.getSpans(0, text.length, Recognized::class.java)
            .sortedBy { text.getSpanStart(it) }
            .map { text.substring(text.getSpanStart(it), text.getSpanEnd(it)) }
    }

    @Test fun typedDayAndTimeAreMarked() {
        val edit = writing()
        edit.type("Morgen um 10 Zahnarzt")
        assertEquals(listOf("Morgen um 10"), edit.marked())
        edit.type("Zahnarzt")
        assertEquals(emptyList<String>(), edit.marked())
    }

    @Test fun theMarkedWordsAreFound() {
        assertEquals(listOf(0..11), readWords("Morgen um 10 Zahnarzt", "Zahnarzt"))
        assertEquals(listOf(9..20), readWords("Zahnarzt morgen um 10", "Zahnarzt"))
        val typed = "Am Montag Treffen mit Anna um 15 Uhr"
        assertEquals(listOf("Am Montag", "um 15 Uhr"), readWords(typed, "Treffen mit Anna").map { typed.substring(it) })
        // The title written differently (capitals, a comma) still lines up.
        assertEquals(listOf(0..5), readWords("morgen zahnarzt, bitte", "Zahnarzt bitte"))
        // Not lined up word by word: nothing is marked rather than the wrong words.
        assertEquals(emptyList<IntRange>(), readWords("Morgen um 10 Zahnarzt", "Arzt"))
    }

    /** "Monday" can be part of the text: then it stays text, and the entry a note. */
    @Test fun dayWordsCanStayText() {
        val edit = writing()
        edit.type("Montag Protokoll schreiben")
        val button = edit.findViewById<TextView>(R.id.edit_as_text)
        assertEquals(View.VISIBLE, button.visibility)
        assertEquals("Als Text lassen", button.text.toString())
        assertEquals(listOf("Montag"), edit.marked())

        button.performClick()
        assertEquals("Tag und Uhrzeit aus dem Text lesen", button.text.toString())
        assertEquals(emptyList<String>(), edit.marked())
        assertEquals("Kein Tag", edit.findViewById<TextView>(R.id.date_value).text.toString())
        assertNull(edit.recognized)

        // And back: read again.
        button.performClick()
        assertEquals(listOf("Montag"), edit.marked())
        button.performClick()

        edit.findViewById<View>(R.id.save).performClick()
        val saved = Db(app).all().single()
        assertEquals(Kind.NOTE, saved.kind)
        assertEquals("Montag Protokoll schreiben", saved.title)
    }

    /** Nothing read as day or time: no button. */
    @Test fun noKeepAsTextWithoutADay() {
        val edit = writing()
        edit.type("Milch kaufen")
        assertEquals(View.GONE, edit.findViewById<View>(R.id.edit_as_text).visibility)
    }

    // ---------- Quick ways in ----------

    private val androidNs = "http://schemas.android.com/apk/res/android"

    /** Long press on the app icon: Speak, Photo, Type and File, each to a screen of the app. */
    @Test fun theAppIconOffersShortcuts() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), PackageManager.GET_META_DATA)
        assertEquals(R.xml.shortcuts, info.metaData.getInt("android.app.shortcuts"))

        data class Shortcut(val id: String, val short: Int, val long: Int, val action: String, val target: String)
        val found = mutableListOf<Shortcut>()
        val parser = app.resources.getXml(R.xml.shortcuts)
        var id = ""
        var short = 0
        var long = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "shortcut" -> {
                    id = parser.getAttributeValue(androidNs, "shortcutId")
                    short = parser.getAttributeResourceValue(androidNs, "shortcutShortLabel", 0)
                    long = parser.getAttributeResourceValue(androidNs, "shortcutLongLabel", 0)
                }
                "intent" -> {
                    assertEquals(app.packageName, parser.getAttributeValue(androidNs, "targetPackage"))
                    found += Shortcut(id, short, long, parser.getAttributeValue(androidNs, "action"), parser.getAttributeValue(androidNs, "targetClass"))
                }
            }
        }
        assertEquals(listOf("speak", "photo", "write", "file"), found.map { it.id })
        assertEquals(listOf("Sprechen", "Foto", "Schreiben", "Datei"), found.map { app.getString(it.short) })
        val english = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.ENGLISH) })
        for (context in listOf(app, english)) {
            for (s in found) {
                // What launchers show without cutting off.
                assertTrue(context.getString(s.short), context.getString(s.short).length <= 10)
                assertTrue(context.getString(s.long), context.getString(s.long).length <= 25)
            }
        }
        for (s in found) app.packageManager.getActivityInfo(ComponentName(app.packageName, s.target), 0)
        assertEquals(MainActivity.ACTION_WRITE, found.single { it.id == "write" }.action)
    }

    /** "Type" goes through the list, so that after saving the entry is seen in it. */
    @Test fun typeFromTheAppIconOpensTheFormOverTheList() {
        Prefs.setAskedPermissions(app)
        val intent = Intent(MainActivity.ACTION_WRITE).setClass(app, MainActivity::class.java)
        val main = Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
        val started = shadowOf(main).nextStartedActivity
        assertEquals(EditActivity::class.java.name, started.component!!.className)
        assertEquals(-1L, started.getLongExtra("id", -1))
        // Opened the usual way, it does not.
        val plain = main()
        assertNull(shadowOf(plain).nextStartedActivity)
    }

    @Test fun photoAndFileFromTheAppIcon() {
        val camera = Robolectric.buildActivity(PhotoActivity::class.java, Intent("de.silvertax.merks.action.PHOTO").setClass(app, PhotoActivity::class.java)).setup().get()
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, shadowOf(camera).nextStartedActivityForResult.intent.action)
        val file = Robolectric.buildActivity(PhotoActivity::class.java, Intent("de.silvertax.merks.action.PICK_FILE").setClass(app, PhotoActivity::class.java)).setup().get()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, shadowOf(file).nextStartedActivityForResult.intent.action)
    }

    /** The tile in the quick settings: "Sprechen", with the app's name below, and to speaking when tapped. */
    @Test fun theQuickSettingsTileLeadsToSpeaking() {
        val service = Robolectric.buildService(SpeakTileService::class.java).create().get()
        service.onStartListening()
        val tile = service.qsTile
        assertEquals("Sprechen", tile.label.toString())
        assertEquals("Merks", tile.subtitle.toString())
        assertEquals(Tile.STATE_INACTIVE, tile.state)
        val intent = SpeakTileService.intent(app)
        assertEquals(RecordActivity::class.java.name, intent.component!!.className)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        // Only the phone's quick settings may bind it.
        val info = app.packageManager.getServiceInfo(ComponentName(app, SpeakTileService::class.java), 0)
        assertEquals(Manifest.permission.BIND_QUICK_SETTINGS_TILE, info.permission)
        assertTrue(SpeakTileService.canRequest())
    }

    @Test fun theSettingsOfferTheTile() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val row = settings.findViewById<ViewGroup>(R.id.row_tile)
        assertEquals(View.VISIBLE, row.visibility)
        assertTrue(row.isClickable)
    }
}
