package de.silvertax.merks

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import de.silvertax.merks.parse.RuleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Runs the app's screens, receivers, database and alarms in a simulated Android (Robolectric),
 * the way they are used on the phone. Nothing here goes to the network.
 */
@RunWith(RobolectricTestRunner::class)
class AppSmokeTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    /** The notes are in a tab of their own: tapped, as on the phone. */
    private fun MainActivity.showNotes() {
        findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs).getTabAt(1)!!.view.performClick()
        idleMain()
    }
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    /** Stands in for the phone's calendar and records what the app writes into it. */
    class FakeCalendar : ContentProvider() {
        val inserted = mutableListOf<ContentValues>()
        val deleted = mutableListOf<Uri>()
        val updated = mutableListOf<Pair<Uri, ContentValues>>()

        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
            if (uri.pathSegments[0] == "calendars") return MatrixCursor(arrayOf(CalendarContract.Calendars._ID)).apply { addRow(arrayOf<Any>(7L)) }
            val event = inserted.getOrNull((uri.lastPathSegment?.toLongOrNull() ?: 0L).toInt() - 101)
            return MatrixCursor(p!!).apply { event?.let { e -> addRow(p.map { e.get(it) }.toTypedArray()) } }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            inserted += ContentValues(values ?: ContentValues())
            return ContentUris.withAppendedId(uri, 100L + inserted.size)
        }
        override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int {
            deleted += uri
            return 1
        }
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int {
            updated += uri to ContentValues(v ?: ContentValues())
            return 1
        }
        override fun getType(uri: Uri): String? = null
    }

    private fun fakeCalendar(): FakeCalendar {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        return Robolectric.setupContentProvider(FakeCalendar::class.java, CalendarContract.AUTHORITY)
    }

    // ---------- Update from an older version ----------

    /**
     * The step from 0.22 to 0.26.1 (database version 4), as it happens on a phone in use: everything stays
     * as it was, nothing old rings, nothing is written into the phone's calendar a second time, and nobody
     * is asked about anything.
     */
    @Test fun version4DatabaseGoesOnAsItWas() {
        val phone = PhoneCalendar.onPhone()
        val old = object : SQLiteOpenHelper(app, "merks.db", null, 4) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, raw TEXT, " +
                        "start INTEGER, end_ INTEGER, all_day INTEGER, cal_id INTEGER, created INTEGER, " +
                        "done INTEGER NOT NULL DEFAULT 0, snooze INTEGER, repeat_unit TEXT, repeat_every INTEGER, note TEXT, " +
                        "repeat_until INTEGER, source TEXT)",
                )
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        val today = LocalDate.now()
        fun utc(d: LocalDate) = d.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        val dentist = millis(today.plusDays(3).atTime(10, 0))
        val choir = millis(today.minusWeeks(20).atTime(19, 0))
        val born = LocalDate.of(1950, 5, 3)
        // What 0.26.1 wrote into the phone's calendar for them, and an appointment entered there, taken over into Merks.
        val inCalendar = listOf(
            phone.add("Zahnarzt", dentist) { put(CalendarContract.Events.DESCRIPTION, "Am Freitag um 10 Zahnarzt") },
            phone.add("Chor", choir, null) { put(CalendarContract.Events.DURATION, "PT3600S"); put(CalendarContract.Events.RRULE, "FREQ=WEEKLY") },
            phone.add("Geburtstag Oma", utc(born), null) {
                put(CalendarContract.Events.ALL_DAY, 1); put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                put(CalendarContract.Events.DURATION, "P1D"); put(CalendarContract.Events.RRULE, "FREQ=YEARLY")
            },
            phone.add("Urlaub", utc(today.plusDays(9)), utc(today.plusDays(14))) {
                put(CalendarContract.Events.ALL_DAY, 1); put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            },
        )
        val copied = phone.add("Elternabend", millis(today.plusDays(8).atTime(19, 30)))
        fun row(kind: String, title: String, start: Long?, end: Long?, allDay: Int, cal: Long?, done: Int, repeat: String?, source: String? = null) =
            old.writableDatabase.execSQL(
                "INSERT INTO entries(kind,title,raw,start,end_,all_day,cal_id,created,done,repeat_unit,repeat_every,note,source) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                arrayOf(kind, title, title, start, end, allDay, cal, System.currentTimeMillis() - 86_400_000L, done, repeat, repeat?.let { 1 }, null, source),
            )
        row("APPOINTMENT", "Zahnarzt", dentist, null, 0, inCalendar[0], 0, null)
        row("APPOINTMENT", "Chor", choir, null, 0, inCalendar[1], 0, "WEEK")
        row("APPOINTMENT", "Geburtstag Oma", millis(born.atStartOfDay()), null, 1, inCalendar[2], 0, "YEAR")
        row("APPOINTMENT", "Urlaub", millis(today.plusDays(9).atStartOfDay()), millis(today.plusDays(13).atStartOfDay()), 1, inCalendar[3], 0, null)
        row("APPOINTMENT", "Elternabend", millis(today.plusDays(8).atTime(19, 30)), millis(today.plusDays(8).atTime(20, 30)), 0, null, 0, null, "cal:$copied")
        // Its appointment was deleted in the calendar long ago.
        row("APPOINTMENT", "Reifenwechsel", millis(today.plusDays(4).atTime(8, 0)), null, 0, 999, 0, null)
        row("REMINDER", "Tabletten", millis(LocalDateTime.now().minusHours(5)), null, 0, null, 0, "DAY")
        row("REMINDER", "Wäsche", millis(LocalDateTime.now().minusHours(2)), null, 0, null, 0, null)
        row("NOTE", "Milch kaufen", null, null, 0, null, 0, null)
        old.close()

        val before = Db(app).all()
        assertEquals(9, before.size)
        Upkeep.run(app)
        assertTrue(notifications.allNotifications.joinToString { it.title().orEmpty() }, notifications.allNotifications.isEmpty())
        assertTrue(phone.inserted.isEmpty() && phone.updated.isEmpty() && phone.deleted.isEmpty())
        val after = Db(app).all()
        assertEquals(before.map { it.copy(calendarState = null) }, after.map { it.copy(calendarState = null).let { e -> if (e.title == "Reifenwechsel") e.copy(calendarEventId = 999) else e } })
        // Known from now on, so a change in the calendar is seen; what was gone before the update is no news.
        for (e in after.filter { it.calendarEventId != null || it.source != null }) assertNotNull(e.title, e.calendarState)
        assertNull(after.single { it.title == "Reifenwechsel" }.calendarState)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNull(ShadowDialog.getLatestDialog())
        assertNotNull(main.findViewById<View>(R.id.list))
        // The next look finds nothing to do either.
        assertFalse(CalendarSync.run(app))
    }

    /** Entries saved with 0.7 to 0.21 (database version 3) keep everything; there is room for an end and an origin. */
    @Test fun version3DatabaseGetsSeriesEnds() {
        val old = object : SQLiteOpenHelper(app, "merks.db", null, 3) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, raw TEXT, " +
                        "start INTEGER, end_ INTEGER, all_day INTEGER, cal_id INTEGER, created INTEGER, " +
                        "done INTEGER NOT NULL DEFAULT 0, snooze INTEGER, repeat_unit TEXT, repeat_every INTEGER, note TEXT)",
                )
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        old.writableDatabase.execSQL(
            "INSERT INTO entries(kind,title,raw,start,end_,all_day,cal_id,created,done,repeat_unit,repeat_every,note) " +
                "VALUES ('APPOINTMENT','Chor','Jeden Mittwoch Chor',1763024400000,NULL,0,NULL,1762970000000,0,'WEEK',1,'Noten')",
        )
        old.close()

        val choir = Db(app).all().single()
        assertEquals(Repeat(RepeatUnit.WEEK, 1), choir.repeat)
        assertEquals("Noten", choir.note)
        assertNull(choir.source)
        val until = LocalDate.now().plusMonths(2)
        Db(app).replace(choir.copy(repeat = Repeat(RepeatUnit.WEEK, 1, until), source = "cal:5"))
        assertEquals(Repeat(RepeatUnit.WEEK, 1, until), Db(app).get(choir.id)!!.repeat)
        assertEquals("cal:5", Db(app).get(choir.id)!!.source)
    }

    /** A series with an end says so, and the phone's calendar gets the end in its rule. */
    @Test fun aSeriesEndIsShownAndWritten() {
        val r = Repeat(RepeatUnit.WEEK, 1, LocalDate.of(2027, 1, 19))
        assertEquals("wöchentlich bis 19. Januar 2027", Format.repeatText(app, r))
        assertEquals("FREQ=WEEKLY;UNTIL=20270119", Store.rrule(r, allDay = true))
        // Until the end of that day, in UTC.
        assertEquals("FREQ=WEEKLY;UNTIL=20270119T225959Z", Store.rrule(r, zone = ZoneId.of("Europe/Berlin")))
        assertEquals("FREQ=YEARLY", Store.rrule(Repeat(RepeatUnit.YEAR, 1)))
    }

    /**
     * Alarms only for the coming 30 days, as Android allows an app a few hundred at most; once a night
     * the alarms are looked at again, so what is further ahead gets its alarm in time.
     */
    @Test fun alarmsAreSetForTheComingWeeksOnly() {
        val soon = LocalDate.now().plusDays(10).atTime(9, 0)
        val later = LocalDate.now().plusDays(60).atTime(9, 0)
        val near = Store.save(app, Parsed(Kind.APPOINTMENT, "Bald", soon, null, false), "x")
        assertEquals(1, alarms.scheduledAlarms.size)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Später", later, null, false), "x")
        val lookAhead = alarms.scheduledAlarms.filter { shadowOf(it.operation).savedIntent.action == Scheduler.ACTION_LOOK_AHEAD }
        assertEquals(1, lookAhead.size)
        assertEquals(3, java.time.Instant.ofEpochMilli(lookAhead.single().triggerAtMs).atZone(zone).hour)
        // The entry far ahead has none of its own.
        assertEquals(1, alarms.scheduledAlarms.count { shadowOf(it.operation).savedIntent.component?.className == AlarmReceiver::class.java.name })
        // The look ahead sets the alarms anew; a far one that was near before loses its alarm.
        Db(app).replace(near.copy(start = millis(later.plusDays(1))))
        BootReceiver().onReceive(app, shadowOf(lookAhead.single().operation).savedIntent)
        assertEquals(0, alarms.scheduledAlarms.count { shadowOf(it.operation).savedIntent.component?.className == AlarmReceiver::class.java.name })
        assertEquals(1, alarms.scheduledAlarms.count { shadowOf(it.operation).savedIntent.action == Scheduler.ACTION_LOOK_AHEAD })
    }

    /** Entries saved with 0.3 to 0.6 (database version 2) keep everything and can get a note. */
    @Test fun version2DatabaseGetsNotes() {
        val old = object : SQLiteOpenHelper(app, "merks.db", null, 2) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, raw TEXT, " +
                        "start INTEGER, end_ INTEGER, all_day INTEGER, cal_id INTEGER, created INTEGER, " +
                        "done INTEGER NOT NULL DEFAULT 0, snooze INTEGER, repeat_unit TEXT, repeat_every INTEGER)",
                )
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        old.writableDatabase.execSQL(
            "INSERT INTO entries(kind,title,raw,start,end_,all_day,cal_id,created,done,repeat_unit,repeat_every) " +
                "VALUES ('APPOINTMENT','Chor','Jeden Mittwoch Chor',1763024400000,NULL,0,NULL,1762970000000,0,'WEEK',1)",
        )
        old.close()

        val choir = Db(app).all().single()
        assertEquals("Chor", choir.title)
        assertEquals(Repeat(RepeatUnit.WEEK, 1), choir.repeat)
        assertNull(choir.note)
        Store.addNote(app, choir, "noten mitbringen")
        assertEquals("Noten mitbringen", Db(app).get(choir.id)!!.note)
    }

    /** Entries saved with 0.1 / 0.2 (database version 1) must survive the update to 0.3. */
    @Test fun oldDatabaseIsUpgradedWithoutLosingEntries() {
        val old = object : SQLiteOpenHelper(app, "merks.db", null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, raw TEXT, " +
                        "start INTEGER, end_ INTEGER, all_day INTEGER, cal_id INTEGER, created INTEGER)",
                )
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        old.writableDatabase.execSQL(
            "INSERT INTO entries(kind,title,raw,start,end_,all_day,cal_id,created) " +
                "VALUES ('APPOINTMENT','Zahnarzt','Morgen um 10 Zahnarzt',1763024400000,NULL,0,55,1762970000000)",
        )
        old.writableDatabase.execSQL(
            "INSERT INTO entries(kind,title,raw,start,end_,all_day,cal_id,created) " +
                "VALUES ('NOTE','Milch kaufen','Milch kaufen',NULL,NULL,0,NULL,1762970001000)",
        )
        old.close()

        val all = Db(app).all()
        assertEquals(2, all.size)
        val dentist = all.first { it.title == "Zahnarzt" }
        assertEquals(1763024400000L, dentist.start)
        assertEquals(55L, dentist.calendarEventId)
        assertFalse(dentist.done)
        assertNull(dentist.snooze)
        assertNull(dentist.repeat)
        assertNull(dentist.note)
        // The new columns work on the upgraded database.
        Db(app).setDone(dentist.id, true)
        assertTrue(Db(app).get(dentist.id)!!.done)
    }

    // ---------- Speaking: widget tap to confirmation ----------

    private fun speechAvailable() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        val pm = shadowOf(app.packageManager)
        pm.addServiceIfNotPresent(service)
        pm.addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    /** The recogniser hears [text] and ends, as after a short pause. */
    private fun sayPart(text: String) {
        val recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        val results = Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
        }
        shadowOf(recognizer).triggerOnResults(results)
    }

    /** Says [text] and then nothing more, so the app stops waiting for more and goes on. */
    private fun say(text: String) {
        sayPart(text)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(RecordActivity.PAUSE_MS + 2000))
    }

    /** Saving runs on a background thread and reports back to the screen; wait for both. */
    private fun waitFor(condition: () -> Boolean) {
        // By the clock: a busy build server can take seconds for what takes milliseconds here.
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            idleMain()
            if (condition()) return
            Thread.sleep(25)
        }
        throw AssertionError("timed out")
    }

    private val shortDate = DateTimeFormatter.ofPattern("dd.MM.yy", Locale.GERMAN)

    @Test fun speakingSavesAndConfirmsWithANotification() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        assertEquals("Ich höre zu\u00A0…", activity.findViewById<TextView>(R.id.status).text.toString())

        say("Morgen um 10 Zahnarzt")
        waitFor { activity.isFinishing }

        val tomorrow = LocalDate.now().plusDays(1)
        val entry = Db(app).all().single()
        assertEquals(Kind.APPOINTMENT, entry.kind)
        assertEquals("Zahnarzt", entry.title)
        assertEquals(millis(tomorrow.atTime(10, 0)), entry.start)

        // Small mode: the info is gone and a notification says what was saved.
        val n = notifications.allNotifications.single()
        assertEquals("Termin gemerkt (nicht im Kalender)", n.title())
        assertEquals("${shortDate.format(tomorrow)}, 10:00 Uhr Zahnarzt", n.text())
        assertEquals(listOf("Rückgängig", "Ändern", "Notiz dazu"), n.actions.map { it.title.toString() })
        // "Ändern" opens the recording for a new date of this entry, "Notiz dazu" for a note to it.
        val change = shadowOf(n.actions[1].actionIntent).savedIntent
        assertEquals(entry.id, change.getLongExtra("change_id", -1))
        assertEquals(-1L, change.getLongExtra("note_id", -1))
        val note = shadowOf(n.actions[2].actionIntent).savedIntent
        assertEquals(entry.id, note.getLongExtra("note_id", -1))
        assertEquals(-1L, note.getLongExtra("change_id", -1))

        // "Rückgängig" in the notification removes it again.
        UndoReceiver().onReceive(app, shadowOf(n.actions[0].actionIntent).savedIntent)
        assertTrue(Db(app).all().isEmpty())
        assertTrue(notifications.allNotifications.isEmpty())
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    /** The recogniser now in use: every attempt gets a fresh one. */
    private fun latest() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    private fun words(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    private fun idleFor(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    /** A pause to think does not end the recording: it listens on and puts the parts together. */
    @Test fun aPauseToThinkDoesNotEndTheRecording() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()

        sayPart("Morgen um 10")
        // No question in a pause: the words stay, with the day and time understood so far as a block.
        assertEquals("Ich höre zu\u00A0…", status(activity))
        assertEquals("Morgen um 10", activity.findViewById<TextView>(R.id.spoken).text.toString())
        assertEquals(listOf("Morgen, 10:00 Uhr"), activity.foundBlocks().map { it.second })
        assertEquals(LocalDate.now().plusDays(1), activity.findViewById<BlockList>(R.id.found).items.single().day)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.stop).visibility)
        assertTrue(Db(app).all().isEmpty())
        // A fresh recogniser listens on; the first one is let go.
        assertTrue(ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== first)
        assertTrue(shadowOf(first).isDestroyed)

        // The microphone open again, two seconds of thinking: still waiting.
        latest().triggerOnReadyForSpeech(Bundle())
        idleFor(2000)
        assertFalse(activity.isFinishing)
        assertTrue(Db(app).all().isEmpty())

        // Speaking again: the words so far stay on the screen.
        latest().triggerOnPartialResults(words("Zahn"))
        assertEquals("Ich höre zu\u00A0…", status(activity))
        assertEquals("Morgen um 10 Zahn", activity.findViewById<TextView>(R.id.spoken).text.toString())
        idleFor(10_000)
        assertTrue(Db(app).all().isEmpty())

        // Then nothing more: both parts become one entry.
        say("Zahnarzt")
        waitFor { activity.isFinishing }
        val entry = Db(app).all().single()
        assertEquals("Zahnarzt", entry.title)
        assertEquals(millis(LocalDate.now().plusDays(1).atTime(10, 0)), entry.start)
        assertEquals("Morgen um 10 Zahnarzt", entry.raw)
    }

    /**
     * Some phones refuse to start listening again at once (error 5), others give up on silence early.
     * During the pause that is no reason to stop: it tries again until the pause is over.
     */
    @Test fun troubleWhileListeningOnIsNoReasonToStop() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        sayPart("Morgen um 10")
        val second = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        shadowOf(second).triggerOnError(SpeechRecognizer.ERROR_CLIENT)
        idleFor(400)
        assertEquals("Ich höre zu\u00A0…", status(activity))
        assertEquals("Morgen um 10", activity.findViewById<TextView>(R.id.spoken).text.toString())
        val third = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertTrue(third !== second)

        // A late call of the one before changes nothing.
        shadowOf(second).triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        shadowOf(second).triggerOnResults(words("Unsinn"))
        assertEquals("Morgen um 10", activity.findViewById<TextView>(R.id.spoken).text.toString())

        shadowOf(third).triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        idleFor(400)
        assertTrue(Db(app).all().isEmpty())

        // Speaking on still works.
        say("Zahnarzt")
        waitFor { activity.isFinishing }
        assertEquals("Morgen um 10 Zahnarzt", Db(app).all().single().raw)
    }

    /** The words shown while speaking count, even when the recogniser ends without a result. */
    @Test fun wordsSoFarCountWhenTheRecogniserFails() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        latest().triggerOnPartialResults(words("Milch kaufen"))
        latest().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals("Ich höre zu\u00A0…", status(activity))
        assertEquals("Milch kaufen", activity.findViewById<TextView>(R.id.spoken).text.toString())
        idleFor(RecordActivity.PAUSE_MS + 2000)
        waitFor { activity.isFinishing }
        assertEquals("Milch kaufen", Db(app).all().single().title)
    }

    /** "Done speaking" during the wait saves at once. */
    @Test fun doneSpeakingDuringThePauseSavesAtOnce() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        sayPart("Milch kaufen")
        activity.findViewById<View>(R.id.stop).performClick()
        waitFor { activity.isFinishing }
        assertEquals("Milch kaufen", Db(app).all().single().title)
    }

    /** "Done speaking" while talking, and the recogniser never answers: the words so far are saved. */
    @Test fun doneSpeakingWhileTalkingKeepsTheWordsSoFar() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        latest().triggerOnPartialResults(words("Brot kaufen"))
        activity.findViewById<View>(R.id.stop).performClick()
        idleFor(1000)
        assertTrue(Db(app).all().isEmpty())
        idleFor(RecordActivity.STOP_WAIT_MS)
        waitFor { activity.isFinishing }
        assertEquals("Brot kaufen", Db(app).all().single().title)
    }

    /** "Error 5" at the start: tried once more without a word, then named in plain words. */
    @Test fun recogniserNotReadyIsTriedOnceMoreThenNamed() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        shadowOf(first).triggerOnError(SpeechRecognizer.ERROR_CLIENT)
        idleFor(500)
        assertEquals("Ich höre zu\u00A0…", status(activity))
        val second = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertTrue(second !== first)
        shadowOf(second).triggerOnError(SpeechRecognizer.ERROR_CLIENT)
        idleFor(500)
        assertEquals("Die Spracherkennung war gerade nicht bereit. Bitte noch einmal versuchen.", status(activity))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.retry).visibility)
    }

    /** "Done speaking" at once and the recogniser complains: no second attempt, just the message. */
    @Test fun doneSpeakingIsNotUndoneByARetry() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        activity.findViewById<View>(R.id.stop).performClick()
        shadowOf(first).triggerOnError(SpeechRecognizer.ERROR_CLIENT)
        idleFor(1000)
        assertTrue(ShadowSpeechRecognizer.getLatestSpeechRecognizer() === first)
        assertEquals("Die Spracherkennung war gerade nicht bereit. Bitte noch einmal versuchen.", status(activity))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.retry).visibility)
        idleFor(RecordActivity.STOP_WAIT_MS)
        assertTrue(Db(app).all().isEmpty())
    }

    /** People who like to think it over can choose a longer pause. */
    @Test fun aLongPauseCanBeChosen() {
        speechAvailable()
        Prefs.setSpeechPause(app, 6000L)
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        sayPart("Morgen um 10 Zahnarzt")
        latest().triggerOnReadyForSpeech(Bundle())
        idleFor(5000)
        assertFalse(activity.isFinishing)
        assertTrue(Db(app).all().isEmpty())
        idleFor(1500)
        waitFor { activity.isFinishing }
        assertEquals(1, Db(app).all().size)
    }

    /** The longest pause on the slider, 20 seconds, is waited through; then what was said is saved. */
    @Test fun twentySecondsToThink() {
        speechAvailable()
        Prefs.setSpeechPause(app, Prefs.MAX_PAUSE_MS)
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        sayPart("Morgen um 10 Zahnarzt")
        latest().triggerOnReadyForSpeech(Bundle())
        idleFor(19_000)
        assertFalse(activity.isFinishing)
        assertTrue(Db(app).all().isEmpty())
        idleFor(1500)
        waitFor { activity.isFinishing }
        assertEquals(1, Db(app).all().size)
    }

    /** What was chosen before the slider still counts: from the settings, or from an older backup. */
    @Test fun earlierPauseChoicesStillCount() {
        fun stored(value: String?): Long {
            app.getSharedPreferences("merks", android.content.Context.MODE_PRIVATE).edit().putString("pause", value).commit()
            return Prefs.speechPause(app)
        }
        assertEquals(1500L, stored("short"))
        assertEquals(3000L, stored("normal"))
        assertEquals(6000L, stored("long"))
        assertEquals(0L, stored("manual"))
        assertTrue(Prefs.waitsForTap(app))
        assertEquals(3000L, stored(null))
        assertEquals(3000L, stored("irgendwas"))
        assertEquals(12_500L, stored("12500"))
        assertEquals(20_000L, stored("25000"))
        assertEquals(0L, stored("-5"))
    }

    /**
     * The settings set the pause on a slider in half seconds, from off (until "Done speaking" is tapped)
     * up to 20 seconds; the text above it says what is set.
     */
    @Test fun pauseLengthInTheSettings() {
        val settings = settings(SettingsActivity.Page.SPEAKING)
        val value = settings.findViewById<TextView>(R.id.pause_value)
        val slider = settings.findViewById<com.google.android.material.slider.Slider>(R.id.pause_slider)
        assertEquals("3 Sekunden", value.text.toString())
        assertEquals(3f, slider.value)
        assertEquals(0f, slider.valueFrom)
        assertEquals(20f, slider.valueTo)
        assertEquals("20 s", settings.findViewById<TextView>(R.id.pause_max).text.toString())
        // As with the arrow keys: each press one step of half a second.
        fun press(key: Int, times: Int) = repeat(times) { slider.onKeyDown(key, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key)) }
        val right = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        val left = android.view.KeyEvent.KEYCODE_DPAD_LEFT

        press(right, 6)
        assertEquals("6 Sekunden", value.text.toString())
        assertEquals(6000L, Prefs.speechPause(app))
        assertFalse(Prefs.waitsForTap(app))
        press(left, 9)
        assertEquals("1,5 Sekunden", value.text.toString())
        assertEquals(1500L, Prefs.speechPause(app))
        press(left, 1)
        assertEquals("1 Sekunde", value.text.toString())
        press(left, 2)
        assertEquals("Aus: bis ich auf „Fertig gesprochen“ tippe", value.text.toString())
        assertTrue(Prefs.waitsForTap(app))
        press(left, 1)
        assertEquals(0f, slider.value)
        press(right, 50)
        assertEquals("20 Sekunden", value.text.toString())
        assertEquals(20_000L, Prefs.speechPause(app))

        // Opened again: where it was left.
        val again = settings(SettingsActivity.Page.SPEAKING)
        assertEquals(20f, again.findViewById<com.google.android.material.slider.Slider>(R.id.pause_slider).value)
        assertEquals("20 Sekunden", again.findViewById<TextView>(R.id.pause_value).text.toString())
    }

    /**
     * "Until I tap Done": pauses of any length and silence that makes the recogniser give up
     * do not end the recording; only the button does.
     */
    @Test fun untilTapListensOnThroughLongPauses() {
        speechAvailable()
        Prefs.setSpeechPause(app, 0L)
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        sayPart("Morgen um 10")
        latest().triggerOnReadyForSpeech(Bundle())
        idleFor(30_000)
        assertFalse(activity.isFinishing)
        // Silence again and again: a fresh recogniser every time, the words stay.
        repeat(8) {
            latest().triggerOnReadyForSpeech(Bundle())
            latest().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            idleFor(400)
        }
        assertFalse(activity.isFinishing)
        assertTrue(Db(app).all().isEmpty())
        assertEquals("Ich höre zu\u00A0…", status(activity))
        assertEquals("Morgen um 10", activity.findViewById<TextView>(R.id.spoken).text.toString())

        sayPart("Zahnarzt")
        idleFor(60_000)
        assertTrue(Db(app).all().isEmpty())
        activity.findViewById<View>(R.id.stop).performClick()
        waitFor { activity.isFinishing }
        assertEquals("Morgen um 10 Zahnarzt", Db(app).all().single().raw)
    }

    /**
     * Some recognisers start their words over after a short breath, or end with only the last ones:
     * the words before stay on the screen and in the entry.
     */
    @Test fun wordsDoNotVanishWhenTheRecogniserStartsOver() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val spoken = activity.findViewById<TextView>(R.id.spoken)
        latest().triggerOnPartialResults(words("Morgen um 10"))
        latest().triggerOnPartialResults(words("Zahn"))
        assertEquals("Morgen um 10 Zahn", spoken.text.toString())
        latest().triggerOnPartialResults(words("Zahnarzt"))
        assertEquals("Morgen um 10 Zahnarzt", spoken.text.toString())
        // Unsure words sent apart are shown with the rest.
        latest().triggerOnPartialResults(
            words("Zahnarzt").apply { putStringArrayList("android.speech.extra.UNSTABLE_TEXT", arrayListOf("Dr. Weber")) },
        )
        assertEquals("Morgen um 10 Zahnarzt Dr. Weber", spoken.text.toString())
        say("Zahnarzt Dr. Weber")
        waitFor { activity.isFinishing }
        assertEquals("Morgen um 10 Zahnarzt Dr. Weber", Db(app).all().single().raw)
    }

    @Test fun speakingInFullScreenModeConfirmsOnScreen() {
        speechAvailable()
        val calendar = fakeCalendar()
        Prefs.setCompact(app, false)
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()

        say("Jeden Montag Mülltonne rausstellen")
        waitFor { Db(app).all().isNotEmpty() && activity.findViewById<View>(R.id.undo).visibility == View.VISIBLE }

        assertEquals("Termin im Kalender eingetragen", activity.findViewById<TextView>(R.id.status).text.toString())
        // As it stands in the list now; the words that were said have done their part.
        val block = activity.findViewById<BlockList>(R.id.found).items.single().block
        assertEquals("Mülltonne rausstellen", block.title.toString())
        assertTrue(block.more.toString(), block.more!!.endsWith("wöchentlich"))
        assertEquals(View.GONE, activity.findViewById<View>(R.id.spoken).visibility)
        assertEquals("FREQ=WEEKLY", calendar.inserted.single().getAsString(CalendarContract.Events.RRULE))
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test fun nothingUnderstoodOffersToTryAgain() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        recognizer.triggerOnRmsChanged(6f) // a voice was there
        recognizer.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        idleMain()
        assertEquals("Ich habe nichts verstanden.", activity.findViewById<TextView>(R.id.status).text.toString())
        assertEquals("", activity.findViewById<TextView>(R.id.detail).text.toString())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.retry).visibility)
        assertTrue(Db(app).all().isEmpty())
    }

    /** Taps "Put on the home screen" and picks all in one (0), the button to speak (1), to photograph (2), to read a file (3), "Up next" (4) or the notes (5). */
    /** The widgets on offer, as tiles to tap; [which] is tapped. */
    private fun pickWidget(main: MainActivity, which: Int): android.app.Dialog {
        main.wayToTheWidgets()!!.performClick()
        val chooser = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val rows = chooser.findViewById<android.view.ViewGroup>(R.id.widget_choices)!!
        assertEquals(6, rows.childCount)
        val row = rows.getChildAt(which)
        assertTrue(row.isClickable)
        row.performClick()
        assertFalse(chooser.isShowing)
        return chooser
    }

    /**
     * "Put on the home screen" is with the welcome, later at the end of the list, only until a Merks widget is on the
     * home screen; then it waits in the settings, which offer the same.
     */
    @Config(qualifiers = "de-rDE-w411dp-h891dp")
    @Test fun theWidgetButtonGoesOnceAWidgetIsPlaced() {
        Prefs.setAskedPermissions(app)
        fun main() = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(R.id.empty_widget, main().wayToTheWidgets()!!.id)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", LocalDate.now().plusDays(2).atTime(9, 0), null, false), "Friseur")
        val listed = main()
        assertEquals(R.id.add_widget, listed.wayToTheWidgets()!!.id)
        // Only with what is coming up, not below the notes.
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        listed.showNotes()
        assertNull(listed.wayToTheWidgets())

        shadowOf(android.appwidget.AppWidgetManager.getInstance(app)).createWidget(SpeakWidget::class.java, R.layout.widget_speak)
        assertNull(main().wayToTheWidgets())

        val settings = settings(SettingsActivity.Page.WIDGETS)
        settings.findViewById<View>(R.id.row_widgets).performClick()
        val chooser = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertEquals(6, chooser.findViewById<android.view.ViewGroup>(R.id.widget_choices)!!.childCount)
    }

    /** Appointments from the screen: every way there is, whether it is set up, and where to set it up. */
    @Test fun settingsShowTheWaysToReadTheScreen() {
        val settings = settings(SettingsActivity.Page.WIDGETS)
        fun hint() = settings.findViewById<android.widget.TextView>(R.id.screen_hint).text.toString()
        assertEquals("Ein Bildschirmfoto mit Merks teilen, und Merks liest die Termine darauf.", hint())

        fun ways(): android.view.ViewGroup {
            settings.findViewById<View>(R.id.row_screen).performClick()
            val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertTrue(dialog.isShowing)
            return dialog.findViewById(R.id.screen_ways)!!
        }
        fun text(row: View) = row.findViewById<android.widget.TextView>(R.id.choice_title).text.toString() + " | " +
            row.findViewById<android.widget.TextView>(R.id.choice_text).text.toString()
        val rows = ways()
        assertEquals(4, rows.childCount)
        assertTrue(text(rows.getChildAt(0)), text(rows.getChildAt(0)).startsWith("Bildschirmfoto teilen | "))
        assertTrue(text(rows.getChildAt(1)), text(rows.getChildAt(1)).startsWith("Ein-Taste gedrückt halten | "))
        assertTrue(text(rows.getChildAt(1)), text(rows.getChildAt(1)).endsWith("Tippen, um es einzurichten."))
        assertTrue(text(rows.getChildAt(2)), text(rows.getChildAt(2)).startsWith("Beide Lautstärketasten gedrückt halten | "))
        assertTrue(text(rows.getChildAt(3)), text(rows.getChildAt(3)).startsWith("Lange auf die Leiste unten drücken | "))

        // Each opens the page of the system where it is set up.
        rows.getChildAt(1).performClick()
        assertEquals(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS, shadowOf(settings).nextStartedActivity.action)
        ways().getChildAt(2).performClick()
        val access = shadowOf(settings).nextStartedActivity
        assertEquals("android.settings.ACCESSIBILITY_DETAILS_SETTINGS", access.action)
        assertEquals("de.silvertax.merks/de.silvertax.merks.ScreenAccess", access.getStringExtra(android.content.Intent.EXTRA_COMPONENT_NAME))
        ways().getChildAt(3).performClick()
        assertEquals(ScreenSearch.GUIDE_URL, shadowOf(settings).nextStartedActivity.dataString)

        // Set up in the system's settings: said so, on coming back.
        shadowOf(app.getSystemService(android.app.role.RoleManager::class.java)).addHeldRole(android.app.role.RoleManager.ROLE_ASSISTANT)
        android.provider.Settings.Secure.putString(
            app.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.example.other/.Service:de.silvertax.merks/de.silvertax.merks.ScreenAccess",
        )
        settings(SettingsActivity.Page.WIDGETS).let { again ->
            assertEquals(
                "Eingerichtet: Ein-Taste, Lautstärketasten. Ein Bildschirmfoto teilen geht auch.",
                again.findViewById<android.widget.TextView>(R.id.screen_hint).text.toString(),
            )
        }
        val set = ways()
        assertTrue(text(set.getChildAt(1)), text(set.getChildAt(1)).endsWith("Eingerichtet."))
        assertTrue(text(set.getChildAt(2)), text(set.getChildAt(2)).endsWith("Eingerichtet."))
    }

    /** A home screen that adds the button: nothing to explain. */
    @Test fun widgetButtonStaysQuietWhenThePhoneAddsIt() {
        Prefs.setAskedPermissions(app)
        shadowOf(app.getSystemService(android.appwidget.AppWidgetManager::class.java)).setRequestPinAppWidgetSupported(true)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val chooser = pickWidget(main, 0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertTrue(ShadowDialog.getLatestDialog() === chooser)
        assertFalse(chooser.isShowing)
    }

    /** All five widgets are on offer, all in one first, and the way by hand names the one that was picked. */
    @Test fun widgetButtonOffersUpNextToo() {
        Prefs.setAskedPermissions(app)
        shadowOf(app.getSystemService(android.appwidget.AppWidgetManager::class.java)).setRequestPinAppWidgetSupported(false)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val chooser = pickWidget(main, 4)
        val rows = chooser.findViewById<android.view.ViewGroup>(R.id.widget_choices)!!
        fun title(i: Int) = rows.getChildAt(i).findViewById<TextView>(R.id.choice_title).text.toString()
        fun text(i: Int) = rows.getChildAt(i).findViewById<TextView>(R.id.choice_text).text.toString()
        assertEquals(listOf("Alles in einem", "Sprechen", "Foto", "Datei lesen", "Als Nächstes"), (0 until 5).map { title(it) })
        assertTrue(text(0).startsWith("Was als Nächstes ansteht, dazu die Knöpfe"))
        assertEquals("Ein großer Knopf: ein Tipp, dann sprechen", text(1))
        // Each card says on its own what a tap does.
        assertEquals("Sprechen auf den Startbildschirm legen. Ein großer Knopf: ein Tipp, dann sprechen", rows.getChildAt(1).contentDescription.toString())
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val text = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()
        assertTrue(text, text.endsWith("„Merks“ suchen und „Als Nächstes“ hinzufügen."))
    }

    @Test fun widgetButtonOffersThePhotoButton() {
        Prefs.setAskedPermissions(app)
        shadowOf(app.getSystemService(android.appwidget.AppWidgetManager::class.java)).setRequestPinAppWidgetSupported(false)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        pickWidget(main, 2)
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val text = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()
        assertTrue(text, text.endsWith("„Merks“ suchen und „Foto“ hinzufügen."))
    }

    /** Xiaomi's home screen takes the request and drops it silently: then the app explains the way by hand. */
    @org.robolectric.annotation.Config(shadows = [SilentHomeScreen::class])
    @Test fun widgetButtonExplainsWhenThePhoneDoesNothing() {
        Prefs.setAskedPermissions(app)
        shadowOf(app.getSystemService(android.appwidget.AppWidgetManager::class.java)).setRequestPinAppWidgetSupported(true)
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", "Xiaomi")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val chooser = pickWidget(main, 0)
        assertTrue(ShadowDialog.getLatestDialog() === chooser)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val text = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()
        assertTrue(text, text.startsWith("Das Handy hat es nicht von selbst hinzugefügt. Bei Xiaomi"))
        assertTrue(text, text.endsWith("„Widgets“ wählen, „Merks“ suchen und „Alles in einem“ hinzufügen."))
        assertEquals("App-Einstellungen", dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).text.toString())
    }

    @Test fun widgetButtonWithoutSupportExplainsRightAway() {
        Prefs.setAskedPermissions(app)
        shadowOf(app.getSystemService(android.appwidget.AppWidgetManager::class.java)).setRequestPinAppWidgetSupported(false)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        pickWidget(main, 0)
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val text = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()
        assertTrue(text, text.startsWith("Lange auf eine freie Stelle"))
    }

    /** No sound at all: the microphone was busy or blocked. Say that, not "nothing understood". */
    @Test fun silenceIsNamedAsSilence() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        recognizer.triggerOnRmsChanged(-2f) // silence only
        recognizer.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        idleMain()
        assertEquals("Ich habe nichts gehört.", activity.findViewById<TextView>(R.id.status).text.toString())
        assertEquals(
            "Vom Mikrofon kam kein Ton. Ist es gesperrt, oder nutzt es gerade eine andere App?",
            activity.findViewById<TextView>(R.id.detail).text.toString(),
        )
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.retry).visibility)
    }

    @Test fun silenceDuringACallNamesTheCall() {
        speechAvailable()
        (app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager).mode =
            android.media.AudioManager.MODE_IN_COMMUNICATION
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        idleMain()
        assertEquals("Ich habe nichts gehört.", activity.findViewById<TextView>(R.id.status).text.toString())
        assertEquals(
            "Gerade läuft ein Anruf. Solange ist das Mikrofon besetzt.",
            activity.findViewById<TextView>(R.id.detail).text.toString(),
        )
    }

    /** A recogniser that is still busy gets one fresh attempt by itself, then the error is shown. */
    @Test fun busyRecogniserIsTriedOnceMore() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        shadowOf(first).triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals("Ich höre zu\u00A0…", activity.findViewById<TextView>(R.id.status).text.toString())
        val second = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertTrue(second !== first)
        shadowOf(second).triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.retry).visibility)
    }

    // ---------- Calendar ----------

    @Test fun singleAppointmentGoesIntoCalendarForOneHour() {
        val calendar = fakeCalendar()
        val start = LocalDate.now().plusDays(3).atTime(14, 30)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt bei Neupert", start, null, false), "x")

        assertEquals(101L, e.calendarEventId)
        val v = calendar.inserted.single()
        assertEquals(7L, v.getAsLong(CalendarContract.Events.CALENDAR_ID))
        assertEquals("Zahnarzt bei Neupert", v.getAsString(CalendarContract.Events.TITLE))
        assertEquals(millis(start), v.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(millis(start.plusHours(1)), v.getAsLong(CalendarContract.Events.DTEND))
        assertNull(v.getAsString(CalendarContract.Events.RRULE))

        // Deleting the entry in the app deletes the calendar event too.
        Store.remove(app, e)
        assertEquals("101", calendar.deleted.single().lastPathSegment)
    }

    @Test fun seriesGoesIntoCalendarAsRepeatingEvent() {
        val calendar = fakeCalendar()
        val text = "Alle zwei Wochen freitags um 15 Uhr Fußpflege"
        Store.save(app, RuleParser.parse(text, LocalDateTime.now()), text)

        val v = calendar.inserted.single()
        assertEquals("Fußpflege", v.getAsString(CalendarContract.Events.TITLE))
        assertEquals("FREQ=WEEKLY;INTERVAL=2", v.getAsString(CalendarContract.Events.RRULE))
        assertEquals("PT3600S", v.getAsString(CalendarContract.Events.DURATION))
        assertNull(v.getAsLong(CalendarContract.Events.DTEND))
    }

    @Test fun rangeGoesIntoCalendarWithItsEnd() {
        val calendar = fakeCalendar()
        val start = LocalDate.now().plusDays(3).atTime(10, 0)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Handwerker", start, start.withHour(12), false), "x")

        val v = calendar.inserted.single()
        assertEquals(millis(start), v.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(millis(start.withHour(12)), v.getAsLong(CalendarContract.Events.DTEND))
        assertTrue(Format.whenText(app, e), Format.whenText(app, e).endsWith("10:00–12:00 Uhr"))
    }

    @Test fun severalDaysGoIntoCalendarAsOneLongEvent() {
        val calendar = fakeCalendar()
        val first = LocalDate.now().plusDays(3)
        val text = "Urlaub"
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, text, first.atStartOfDay(), first.plusDays(4).atStartOfDay(), true), text)

        val v = calendar.inserted.single()
        assertEquals(1, v.getAsInteger(CalendarContract.Events.ALL_DAY))
        val days = (v.getAsLong(CalendarContract.Events.DTEND) - v.getAsLong(CalendarContract.Events.DTSTART)) / (24 * 3600_000L)
        assertEquals(5L, days)
        assertTrue(Format.whenText(app, e), Format.whenText(app, e).contains(" – "))

        // Once it has begun, "Up next" shows until when it lasts.
        val ongoing = e.copy(start = millis(LocalDate.now().minusDays(1).atStartOfDay()), end = millis(LocalDate.now().plusDays(2).atStartOfDay()))
        val shown = Format.compactWhen(app, ongoing, ongoing.start!!, System.currentTimeMillis())
        assertTrue(shown, shown.startsWith("bis "))
    }

    @Test fun workdaySeriesGoesIntoCalendarMondayToFriday() {
        val calendar = fakeCalendar()
        val text = "Werktags um 7 Uhr Hund ausführen"
        val e = Store.save(app, RuleParser.parse(text, LocalDateTime.now()), text)

        assertEquals("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", calendar.inserted.single().getAsString(CalendarContract.Events.RRULE))
        assertTrue(Format.whenText(app, e), Format.whenText(app, e).endsWith("werktags (Mo–Fr)"))
        assertTrue(java.time.Instant.ofEpochMilli(e.start!!).atZone(zone).dayOfWeek.value <= 5)
    }

    // ---------- Reminders and their buttons ----------

    @Test fun appointmentAlarmComesTheEveningBeforeOrAnHourAhead() {
        val start = LocalDate.now().plusDays(3).atTime(14, 30)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", start, null, false), "x")
        assertEquals(millis(start.toLocalDate().minusDays(1).atTime(18, 0)), alarms.peekNextScheduledAlarm()!!.triggerAtMs)

        // Without the evening before, the alarm moves; after a reboot it is set again the same way.
        Prefs.setLeads(app, setOf(Lead.HOUR))
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1, alarms.scheduledAlarms.size)
        assertEquals(millis(start.minusHours(1)), alarms.peekNextScheduledAlarm()!!.triggerAtMs)
    }

    @Test fun reminderNotificationButtonsWork() {
        // A reminder that is due right now, as when its alarm has just gone off.
        val e = Store.save(app, Parsed(Kind.REMINDER, "Wäsche", LocalDateTime.now().minusMinutes(1), null, false), "x")
        AlarmReceiver().onReceive(app, Intent(app, AlarmReceiver::class.java).putExtra("id", e.id))

        val n = notifications.allNotifications.single()
        assertEquals("Wäsche", n.title())
        assertEquals(listOf("Erledigt", "In 15 Min.", "In 1 Std."), n.actions.map { it.title.toString() })

        // "In 15 Min.": remembered, alarm set, notification gone.
        val before = System.currentTimeMillis()
        ActionReceiver().onReceive(app, shadowOf(n.actions[1].actionIntent).savedIntent)
        val snooze = Db(app).get(e.id)!!.snooze!!
        assertTrue(snooze in before + 15 * 60_000L..System.currentTimeMillis() + 15 * 60_000L)
        assertEquals(snooze, alarms.peekNextScheduledAlarm()!!.triggerAtMs)
        assertTrue(notifications.allNotifications.isEmpty())

        // "Erledigt": ticked off, nothing more to come.
        ActionReceiver().onReceive(app, shadowOf(n.actions[0].actionIntent).savedIntent)
        assertTrue(Db(app).get(e.id)!!.done)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun doneOnASeriesKeepsTheSeriesGoing() {
        val first = LocalDate.now().plusDays(1).atTime(8, 0)
        val e = Store.save(
            app, Parsed(Kind.REMINDER, "Tabletten", first, null, false, Repeat(RepeatUnit.DAY, 1)), "x",
        )
        ActionReceiver().onReceive(app, Intent(app, ActionReceiver::class.java).putExtra("id", e.id))
        assertFalse(Db(app).get(e.id)!!.done)
        assertEquals(millis(first), alarms.peekNextScheduledAlarm()!!.triggerAtMs)
    }

    // ---------- Settings ----------

    private fun tapOn(activity: android.app.Activity, view: View) {
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        val x = at[0] + view.width / 2f
        val y = at[1] + view.height / 2f
        val t = SystemClock.uptimeMillis()
        activity.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        activity.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0))
        idleMain()
    }

    @Test fun settingsCheckTheModelWhenTheFieldIsLeft() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app, SettingsActivity.Page.AI)).setup()
        val activity = controller.get()
        idleMain()
        val model = activity.findViewById<EditText>(R.id.model)
        val status = activity.findViewById<TextView>(R.id.ai_status)
        val elsewhere = activity.findViewById<View>(R.id.ai_status)
        assertEquals("claude-haiku-5-5", model.text.toString())

        // A spelling is tidied as soon as one taps elsewhere (no key yet, so nothing is sent).
        model.requestFocus()
        model.setText("Sonnet 5.5")
        tapOn(activity, elsewhere)
        assertFalse(model.hasFocus())
        assertEquals("claude-sonnet-5-5", model.text.toString())
        assertTrue(status.text.toString().startsWith("„Sonnet 5.5“ als „claude-sonnet-5-5“ übernommen."))

        // A name that cannot exist goes back to Haiku 5.5, also via "Fertig" on the keyboard.
        model.requestFocus()
        model.setText("ä")
        model.onEditorAction(EditorInfo.IME_ACTION_DONE)
        assertFalse(model.hasFocus())
        assertEquals("claude-haiku-5-5", model.text.toString())
        assertEquals("Eingabe ungültig („ä“), zurückgesetzt auf Haiku 5.5.", status.text.toString())

        // A tap into the other field simply moves the focus there.
        val key = activity.findViewById<EditText>(R.id.api_key)
        model.requestFocus()
        tapOn(activity, key)
        assertTrue(key.hasFocus())
        assertFalse(model.hasFocus())

        // Whatever is typed is kept when the screen is left, without pressing a button.
        model.setText("Claude Opus 5.5")
        controller.pause()
        assertEquals("claude-opus-5-5", Prefs.model(app))
    }

    @Test fun defaultModelIsStoredAsEmptySoLaterDefaultsApply() {
        Prefs.setModel(app, "claude-haiku-5-5")
        assertEquals("", Prefs.prefs(app).getString("model", null))
        assertEquals("claude-haiku-5-5", Prefs.model(app))
    }

    // ---------- Changing by voice ----------

    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun status(a: android.app.Activity) = a.findViewById<TextView>(R.id.status).text.toString()

    @Test fun aNoteGetsADateByVoiceAndBecomesAnAppointment() {
        val calendar = fakeCalendar()
        speechAvailable()
        Prefs.setCompact(app, false)
        val note = Store.save(app, Parsed(Kind.NOTE, "Zahnarzt bei Neupert", null, null, false), "Zahnarzt bei Neupert")

        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.changeIntent(app, note.id)).setup().get()
        assertEquals("Ich höre zu\u00A0…", status(activity))
        assertEquals(
            "Was ändert sich bei „Zahnarzt bei Neupert“? Z.\u00A0B. „Freitag um 10“, „Heißt Fenster putzen“ oder „Notiz: Eimer mitnehmen“",
            activity.findViewById<TextView>(R.id.detail).text.toString(),
        )
        say("morgen um 10")
        waitFor { status(activity) == "Geändert" }

        val changed = Db(app).get(note.id)!!
        assertEquals(1, Db(app).all().size)
        assertEquals(Kind.APPOINTMENT, changed.kind)
        assertEquals("Zahnarzt bei Neupert", changed.title)
        assertEquals(ms(LocalDate.now().plusDays(1).atTime(10, 0)), changed.start)
        assertEquals("Zahnarzt bei Neupert → morgen um 10", changed.raw)
        assertEquals(1, calendar.inserted.size)
        assertEquals("Zahnarzt bei Neupert", calendar.inserted.single().getAsString(CalendarContract.Events.TITLE))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.change).visibility)

        // "Undo" brings the note back, and the calendar entry goes again.
        activity.findViewById<View>(R.id.undo).performClick()
        val back = Db(app).get(note.id)!!
        assertEquals(Kind.NOTE, back.kind)
        assertNull(back.start)
        assertNull(back.calendarEventId)
        assertEquals(1, calendar.deleted.size)
    }

    @Test fun anAppointmentMovesWithItsCalendarEntry() {
        val calendar = fakeCalendar()
        speechAvailable()
        val now = LocalDateTime.now()
        val text = "Freitag um 15 Uhr Friseur"
        val first = Store.save(app, RuleParser.parse(text, now), text)
        assertEquals(1, calendar.inserted.size)
        val firstCalendarId = first.calendarEventId!!

        // Small mode: the info closes and a notification says what changed.
        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.changeIntent(app, first.id)).setup().get()
        say("Samstag um 11")
        waitFor { activity.isFinishing }

        val moved = Db(app).get(first.id)!!
        assertEquals("Friseur", moved.title)
        assertEquals(ms(RuleParser.parse("Samstag um 11", now).start!!), moved.start)
        // Changed in the calendar too, not made anew: a place or guests added there stay.
        assertEquals(firstCalendarId, moved.calendarEventId)
        assertTrue(calendar.updated.single().first.toString().endsWith("/$firstCalendarId"))
        assertEquals(moved.start, calendar.updated.single().second.getAsLong(CalendarContract.Events.DTSTART))
        val n = notifications.allNotifications.single { it.title() == "Geändert" }
        assertTrue(n.text()!!.endsWith("Friseur"))
        assertEquals(listOf("Rückgängig", "Ändern", "Notiz dazu"), n.actions.map { it.title.toString() })

        // "Undo" in the notification puts the old time back.
        UndoReceiver().onReceive(app, Intent(app, UndoReceiver::class.java).putExtra("id", first.id).putExtra("changed", true))
        val back = Db(app).get(first.id)!!
        assertEquals(first.start, back.start)
        assertEquals(first.start, calendar.updated.last().second.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(1, calendar.inserted.size)
        assertTrue(calendar.deleted.isEmpty())
        assertEquals(1, Db(app).all().size)
    }

    @Test fun neverMindChangesNothing() {
        speechAvailable()
        Prefs.setCompact(app, false)
        val note = Store.save(app, Parsed(Kind.NOTE, "Oma anrufen", null, null, false), "Oma anrufen")
        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.changeIntent(app, note.id)).setup().get()
        say("ach egal")
        waitFor { status(activity) == "Daraus konnte ich keine Änderung machen." }
        assertEquals(note, Db(app).get(note.id))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.retry).visibility)
    }

    /** One sentence changes anything: here the name and the time; "Undo" puts both back. */
    @Test fun aNameAndATimeInOneGo() {
        val calendar = fakeCalendar()
        speechAvailable()
        Prefs.setCompact(app, false)
        val day = LocalDate.now().plusDays(3)
        val first = Store.save(app, Parsed(Kind.APPOINTMENT, "Putzen", day.atStartOfDay(), null, true), Store.FILE_MARK + "Putzen")
        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.changeIntent(app, first.id)).setup().get()
        say("Heißt Fenster putzen, um 10 Uhr")
        waitFor { status(activity) == "Geändert" }
        val changed = Db(app).get(first.id)!!
        assertEquals("Fenster putzen", changed.title)
        assertEquals(ms(day.atTime(10, 0)), changed.start)
        assertFalse(changed.allDay)
        assertEquals("Fenster putzen", calendar.updated.last().second.getAsString(CalendarContract.Events.TITLE))

        activity.findViewById<View>(R.id.undo).performClick()
        val back = Db(app).get(first.id)!!
        assertEquals("Putzen", back.title)
        assertTrue(back.allDay)
    }

    /** Something to bring, said as a change, goes into the note; the date stays. */
    @Test fun aNoteByVoiceInTheChange() {
        speechAvailable()
        Prefs.setCompact(app, false)
        val day = LocalDate.now().plusDays(2).atTime(9, 0)
        val first = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", day, null, false), "Zahnarzt")
        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.changeIntent(app, first.id)).setup().get()
        say("Versichertenkarte mitnehmen")
        waitFor { status(activity) == "Notiz hinzugefügt" }
        val changed = Db(app).get(first.id)!!
        assertEquals("Versichertenkarte mitnehmen", changed.note)
        assertEquals(first.start, changed.start)
        assertEquals("Zahnarzt", changed.title)
    }

    @Test fun anEntryThatIsGoneSaysSo() {
        speechAvailable()
        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.changeIntent(app, 4711)).setup().get()
        assertEquals("Diesen Eintrag gibt es nicht mehr.", status(activity))
    }

    /** A note without a date goes with one tap on its tick, and comes back with "Undo"; appointments have no tick. */
    @Test fun aNoteGoesWithOneTap() {
        Prefs.setAskedPermissions(app)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", LocalDate.now().plusDays(1).atTime(10, 0), null, false), "Zahnarzt")
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun row(title: String): View? = main.entryRows().firstOrNull { it.findViewById<TextView>(R.id.title).text == title }
        assertEquals(View.GONE, row("Zahnarzt")!!.findViewById<View>(R.id.note_done).visibility)
        main.showNotes()
        val tick = row("Milch kaufen")!!.findViewById<View>(R.id.note_done)
        assertEquals(View.VISIBLE, tick.visibility)
        assertEquals("Erledigt: „Milch kaufen“ entfernen", tick.contentDescription)

        tick.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(row("Milch kaufen"))
        assertEquals(listOf("Zahnarzt"), Db(app).all().map { it.title })
        fun find(v: View, id: Int): View? = v.findViewById(id)
        val root = main.window.decorView
        assertEquals("„Milch kaufen“ entfernt", find(root, com.google.android.material.R.id.snackbar_text)!!.let { (it as TextView).text.toString() })

        find(root, com.google.android.material.R.id.snackbar_action)!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(row("Milch kaufen"))
        assertEquals(setOf("Zahnarzt", "Milch kaufen"), Db(app).all().map { it.title }.toSet())
    }

    /**
     * An entry from a photo carries the words read from it, which can be long: "Delete" and "Close" must
     * still be there, and the words show only a few lines until tapped.
     */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @org.robolectric.annotation.Config(qualifiers = "de-rDE-w411dp-h891dp-xhdpi")
    @Test fun aLongTextLeavesTheDialogsButtons() {
        Prefs.setAskedPermissions(app)
        val words = (1..80).joinToString(" ") { "Wort$it Beispieltext" }
        Store.save(app, Parsed(Kind.NOTE, "Brot und Milch besorgen", null, null, false), Store.PHOTO_MARK + words)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.showNotes()
        val list = main.findViewById<ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        for (id in listOf(R.id.change_entry, R.id.edit_entry, R.id.share_entry, R.id.delete_entry, R.id.close_entry)) {
            val button = dialog.findViewById<View>(id)!!
            // Wholly on the screen, not laid out below the dialog's edge.
            val seen = android.graphics.Rect()
            assertTrue(app.resources.getResourceEntryName(id), button.isShown && button.height > 0 && button.getGlobalVisibleRect(seen) && seen.height() == button.height)
        }
        val source = dialog.findViewById<TextView>(R.id.entry_source)!!
        assertEquals(3, source.maxLines)
        dialog.findViewById<View>(R.id.row_source)!!.performClick()
        assertEquals(Int.MAX_VALUE, source.maxLines)

        dialog.findViewById<View>(R.id.delete_entry)!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(Db(app).all().isEmpty())
    }

    /** "Type it in" on the main screen opens an empty form for a new entry. */
    @Test fun writingStartsFromTheMainScreen() {
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val write = main.findViewById<android.widget.Button>(R.id.write)
        assertEquals("Schreiben", write.text.toString())
        assertEquals("Selbst schreiben", write.contentDescription.toString())
        write.performClick()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(EditActivity::class.java.name, started.component!!.className)
        assertFalse(started.hasExtra("id"))
    }

    private fun writing(): EditActivity = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup().get()
    private fun EditActivity.type(text: String) = findViewById<EditText>(R.id.edit_text).setText(text)

    /**
     * Written as one would say it: the day and time show in their rows while typing, the title is saved
     * without them, and the entry says it was typed.
     */
    @Test fun aWrittenAppointmentIsReadLikeSpeech() {
        val edit = writing()
        assertEquals("Selbst schreiben", edit.title.toString())
        // Without a day it would be a note: said below the rows, and no extra note field.
        assertEquals(View.GONE, edit.findViewById<View>(R.id.note_part).visibility)
        assertTrue(edit.findViewById<TextView>(R.id.edit_hint).text.endsWith("Ohne Tag wird es eine Notiz."))

        edit.type("Morgen um 10 Zahnarzt")
        val tomorrow = LocalDate.now().plusDays(1)
        assertEquals(tomorrow, edit.day)
        assertEquals(LocalTime.of(10, 0), edit.time)
        assertEquals(Format.mediumDate(app, tomorrow), edit.findViewById<TextView>(R.id.date_value).text.toString())
        assertEquals("Wird gespeichert als „Zahnarzt“", edit.below())
        assertEquals(View.VISIBLE, edit.findViewById<View>(R.id.note_part).visibility)
        assertEquals(View.GONE, edit.findViewById<View>(R.id.edit_hint).visibility)
        edit.findViewById<EditText>(R.id.edit_note_text).setText("Versichertenkarte mitnehmen")
        edit.findViewById<View>(R.id.save).performClick()
        assertTrue(edit.isFinishing)

        val saved = Db(app).all().single()
        assertEquals(Kind.APPOINTMENT, saved.kind)
        assertEquals("Zahnarzt", saved.title)
        assertEquals(tomorrow.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), saved.start)
        assertFalse(saved.allDay)
        assertEquals("Versichertenkarte mitnehmen", saved.note)
        assertEquals(Store.TYPED_MARK + "Morgen um 10 Zahnarzt", saved.raw)
        assertEquals(app.getString(Format.savedLabel(app, saved)), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())

        // The details say it was typed, not said.
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<ListView>(R.id.list)
        (0 until list.adapter.count).map { list.adapter.getView(it, null, list) }
            .first { it.findViewById<TextView>(R.id.title)?.text == "Zahnarzt" }
            .findViewById<View>(R.id.card).performClick()
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        assertEquals("Geschrieben: „Morgen um 10 Zahnarzt“", dialog.findViewById<TextView>(R.id.entry_source)!!.text.toString())
    }

    /** Without a day, what is written becomes a note; nothing written, nothing saved. */
    @Test fun writtenWithoutADayIsANote() {
        val edit = writing()
        edit.findViewById<View>(R.id.save).performClick()
        assertEquals("Bitte einen Text eingeben.", edit.below())
        assertFalse(edit.isFinishing)
        assertNull(ShadowDialog.getLatestDialog())

        edit.type("Milch und Brot kaufen")
        assertNull(edit.day)
        assertNull(edit.below())
        edit.findViewById<View>(R.id.save).performClick()
        assertTrue(edit.isFinishing)
        val saved = Db(app).all().single()
        assertEquals(Kind.NOTE, saved.kind)
        assertEquals("Milch und Brot kaufen", saved.title)
        assertNull(saved.start)
        assertNull(saved.note)
    }

    /**
     * A day and time picked by hand count over what the text says, also when writing on; the title
     * still loses the words for the day.
     */
    @Test fun aWrittenAppointmentCanHaveItsDayPicked() {
        val edit = writing()
        edit.type("Friseur")
        val day = LocalDate.now().plusDays(3)
        edit.setDay(day)
        edit.setTime(LocalTime.of(15, 30))
        edit.type("Freitag Friseur")
        assertEquals(day, edit.day)
        assertEquals(LocalTime.of(15, 30), edit.time)
        assertEquals("Wird gespeichert als „Friseur“", edit.below())
        edit.findViewById<View>(R.id.save).performClick()
        val saved = Db(app).all().single()
        assertEquals(Kind.APPOINTMENT, saved.kind)
        assertEquals("Friseur", saved.title)
        assertEquals(day.atTime(15, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), saved.start)

        // Only a day, no time: the whole day.
        val whole = writing()
        whole.type("Oma Geburtstag")
        whole.setDay(day)
        whole.findViewById<View>(R.id.save).performClick()
        val birthday = Db(app).all().single { it.title == "Oma Geburtstag" }
        assertTrue(birthday.allDay)
        assertEquals(day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), birthday.start)
        // A birthday comes back every year, also with the day picked by hand.
        assertEquals(Repeat(RepeatUnit.YEAR, 1), birthday.repeat)
    }

    /** A reminder and a series, written as one would say them, are saved as such. */
    @Test fun writtenRemindersAndSeries() {
        val reminder = writing()
        reminder.type("In 2 Stunden Tabletten nehmen")
        // A reminder rings at a time: it cannot be for the whole day.
        assertEquals(View.GONE, reminder.findViewById<View>(R.id.row_all_day).visibility)
        reminder.findViewById<View>(R.id.save).performClick()
        val pills = Db(app).all().single()
        assertEquals(Kind.REMINDER, pills.kind)
        assertEquals("Tabletten nehmen", pills.title)

        val series = writing()
        series.type("Jeden zweiten Mittwoch Chor um 18 Uhr")
        assertEquals("Alle 2 Wochen", series.findViewById<TextView>(R.id.repeat_value).text.toString())
        series.findViewById<View>(R.id.save).performClick()
        val choir = Db(app).all().single { it.title == "Chor" }
        assertEquals(Repeat(RepeatUnit.WEEK, 2), choir.repeat)
        assertEquals(LocalTime.of(18, 0), java.time.Instant.ofEpochMilli(choir.start!!).atZone(ZoneId.systemDefault()).toLocalTime())
    }

    /** All the text taken out in the edit screen: it asks whether the entry should go, and keeps it if not. */
    @Test fun anEmptiedEntryCanGo() {
        val note = Store.save(app, Parsed(Kind.NOTE, "Fenster putzen", null, null, false), "Fenster putzen")
        fun emptied(): Pair<EditActivity, androidx.appcompat.app.AlertDialog> {
            val edit = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, note.id)).setup().get()
            edit.findViewById<EditText>(R.id.edit_text).setText("  ")
            edit.findViewById<View>(R.id.save).performClick()
            val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertEquals("Kein Text mehr da. Diesen Eintrag löschen?", dialog.findViewById<TextView>(android.R.id.message)!!.text.toString())
            return edit to dialog
        }
        val (kept, keep) = emptied()
        keep.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(kept.isFinishing)
        assertEquals(note, Db(app).get(note.id))

        val (gone, delete) = emptied()
        delete.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(gone.isFinishing)
        assertNull(Db(app).get(note.id))
    }

    @Test fun theEntryDialogOffersToChangeByVoice() {
        Prefs.setAskedPermissions(app)
        val note = Store.save(app, Parsed(Kind.NOTE, "Zahnarzt", null, null, false), "Zahnarzt")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.showNotes()
        val list = main.findViewById<ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        val button = dialog.findViewById<TextView>(R.id.change_entry)!!
        assertEquals("Per Sprache ändern", button.text.toString())
        button.performClick()
        assertFalse(dialog.isShowing)
        val started = shadowOf(main).nextStartedActivity
        assertEquals(RecordActivity::class.java.name, started.component!!.className)
        assertEquals(note.id, started.getLongExtra("change_id", -1))
    }

    // ---------- What comes next, at a glance ----------

    @Test fun theQuietNotificationShowsWhatComesNext() {
        val tomorrow = LocalDate.now().plusDays(1).atTime(10, 0)
        // Off unless switched on.
        val first = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", tomorrow, null, false), "Morgen um 10 Zahnarzt")
        assertNull(notifications.getNotification(Glance.NOTIFICATION_ID))

        Prefs.setNextUpNotification(app, true)
        Glance.refresh(app)
        val n = notifications.getNotification(Glance.NOTIFICATION_ID)!!
        assertEquals("Zahnarzt", n.title())
        assertEquals("Morgen, 10:00 Uhr", n.text())
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility)

        // Something sooner comes first.
        val today = LocalDateTime.now().plusMinutes(90)
        val sooner = Store.save(app, Parsed(Kind.REMINDER, "Tabletten nehmen", today, null, false), "Tabletten")
        assertEquals("Tabletten nehmen", notifications.getNotification(Glance.NOTIFICATION_ID)!!.title())

        Store.remove(app, sooner)
        Store.remove(app, first)
        assertNull(notifications.getNotification(Glance.NOTIFICATION_ID))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theUpNextWidgetShowsWhatComesNext() {
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        val id = widgets.createWidget(NextWidget::class.java, R.layout.widget_next)
        // The simulation draws the smallest size, where everything shares one line.
        assertEquals("Nichts geplant", widgets.getViewFor(id).findViewById<TextView>(R.id.next_title).text.toString())

        Store.save(app, Parsed(Kind.APPOINTMENT, "Fußpflege", LocalDate.now().plusDays(1).atTime(9, 0), null, false), "Fußpflege")
        val line = widgets.getViewFor(id).findViewById<TextView>(R.id.next_title).text.toString()
        assertTrue(line, line.endsWith("09:00 · Fußpflege"))
    }

    /**
     * Wide enough, the date tile stands in front, as in the list. Two cells wide there is no room for
     * it: the day goes on top and the time below, and the entries after it have their day above the
     * title. Lower, day and time share a line; lowest, everything does. Nothing is cut off.
     */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theUpNextWidgetFitsItsSize() {
        val day = LocalDate.now().plusDays(5)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Fußpflege", day.atTime(9, 0), null, false), "Fußpflege")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Oma zu Besuch", day.plusDays(1).atStartOfDay(), null, true), "Oma")
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        fun visible(v: View): Boolean = v.visibility == View.VISIBLE && ((v.parent as? View)?.let { visible(it) } ?: true)
        fun texts(w: Float, h: Float, fontScale: Float = 1f): List<String> {
            val c = app.createConfigurationContext(Configuration(app.resources.configuration).apply { this.fontScale = fontScale })
            val v = NextWidget.views(c, next, now, w, h).apply(c, null)
            fun text(id: Int) = v.findViewById<TextView>(id).let { if (visible(it)) it.text.toString() else "" }
            return listOf(
                text(R.id.next_badge_day), text(R.id.next_day), text(R.id.next_title), text(R.id.next_when),
                text(R.id.next_row2_day) + text(R.id.next_stack2_day), text(R.id.next_line2) + text(R.id.next_stack2_title),
            )
        }
        val date = java.time.format.DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMANY).format(day)
        val short = java.time.format.DateTimeFormatter.ofPattern("d.M.", Locale.GERMANY).format(day)
        val tile = day.dayOfMonth.toString()
        fun weekday(d: LocalDate) = java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.GERMANY).format(d).trimEnd('.')
        val after = java.time.format.DateTimeFormatter.ofPattern("EEE d.", Locale.GERMANY).format(day.plusDays(1)).replace(". ", " ")

        // Wide: the tile in front, beside it the time; taller, the one after it too.
        assertEquals(listOf(tile, "", "Fußpflege", "09:00 Uhr", "", ""), texts(250f, 100f))
        assertEquals(listOf(tile, "", "Fußpflege", "09:00 Uhr", after, "Oma zu Besuch"), texts(250f, 200f))
        // Two cells: the day on top, the title, the time; taller, the one after it, its day above it.
        assertEquals(listOf("", date, "Fußpflege", "09:00 Uhr", "", ""), texts(150f, 100f))
        assertEquals(listOf("", date, "Fußpflege", "09:00 Uhr", after, "Oma zu Besuch"), texts(150f, 200f))
        // Too low for three lines: day and time share one; lower still, the title joins them, after the time.
        assertEquals(listOf("", "", "Fußpflege", "$short, 09:00 Uhr", "", ""), texts(150f, 60f))
        assertEquals(listOf("", "", "Fußpflege", "$short, 09:00 Uhr", "", ""), texts(150f, 52f))
        assertEquals(listOf("", "", "${weekday(day)} 09:00 · Fußpflege", "", "", ""), texts(160f, 40f))
        // Larger print needs more room before three lines fit.
        assertEquals(listOf("", "", "Fußpflege", "$short, 09:00", "", ""), texts(150f, 85f, fontScale = 1.3f))
    }

    /** As in the list, a block has the colour of what it is; in a small widget the card itself is the block. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theBlocksTellAppointmentsFromRemindersAndBirthdays() {
        fun widget(w: Float, h: Float) = NextWidget.views(app, Glance.nextUp(app), System.currentTimeMillis(), w, h).apply(app, null)
        fun colour(v: View, id: Int) = v.findViewById<View>(id).backgroundTintList!!.defaultColor
        val card = app.getColor(R.color.w_surface)
        assertEquals("nothing planned", card, colour(widget(150f, 60f), android.R.id.background))

        val day = LocalDate.now().plusDays(2)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Fußpflege", day.atTime(9, 0), null, false), "Fußpflege")
        assertEquals(app.getColor(R.color.w_tonal), colour(widget(250f, 120f), R.id.next_texts))
        assertEquals(card, colour(widget(250f, 120f), android.R.id.background))
        assertEquals(app.getColor(R.color.w_tonal), colour(widget(150f, 60f), android.R.id.background))
        Store.save(app, Parsed(Kind.REMINDER, "Blumen gießen", LocalDate.now().plusDays(1).atTime(18, 0), null, false), "Blumen")
        Store.saveBirthdays(app, "Oma Hildegard " + Format.dayAndMonth(app, day.plusDays(1)) + " 1946")
        val tall = widget(250f, 200f)
        assertEquals(app.getColor(R.color.w_amber), colour(tall, R.id.next_texts))
        assertEquals(app.getColor(R.color.w_tonal), colour(tall, R.id.next_row2_block))
        assertEquals(app.getColor(R.color.m_birthday), colour(tall, R.id.next_row3_block))
        assertEquals(app.getColor(R.color.w_amber), colour(widget(150f, 60f), android.R.id.background))
    }

    /** Today stands in a circle, without its month; and a tall widget lists as many as fit. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aTallWidgetListsAsManyAsFit() {
        val today = LocalDate.now()
        // Begun yesterday and going on: under today, as in the list.
        Store.save(app, Parsed(Kind.APPOINTMENT, "Besuch", today.minusDays(1).atStartOfDay(), today.plusDays(1).atStartOfDay(), true), "x")
        for (i in 1L..6L) Store.save(app, Parsed(Kind.APPOINTMENT, "Kurs $i", today.plusDays(i).atTime(10, 0), null, false), "x")
        fun widget(h: Float) = NextWidget.views(app, Glance.nextUp(app), System.currentTimeMillis(), 300f, h).apply(app, null)
        val rows = listOf(R.id.next_line2, R.id.next_line3, R.id.next_line4, R.id.next_line5, R.id.next_line6)
        fun titles(v: View) = rows.map { v.findViewById<TextView>(it) }.filter { (it.parent.parent as View).visibility == View.VISIBLE }.map { it.text.toString() }
        val tall = widget(320f)
        assertEquals("Besuch", tall.findViewById<TextView>(R.id.next_title).text.toString())
        assertEquals(today.dayOfMonth.toString(), tall.findViewById<TextView>(R.id.next_badge_day).text.toString())
        assertEquals(View.GONE, tall.findViewById<View>(R.id.next_badge_month).visibility)
        assertEquals((1..5).map { "Kurs $it" }, titles(tall))
        assertEquals(listOf("Kurs 1", "Kurs 2"), titles(widget(150f)))
        assertEquals(emptyList<String>(), titles(widget(70f)))
    }

    // ---------- All in one ----------

    @Test fun theAllInOneWidgetSpeaksPhotographsAndOpensTheList() {
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        val id = widgets.createWidget(AllInOneWidget::class.java, R.layout.widget_all)
        val view = widgets.getViewFor(id)
        assertEquals("Sprechen", view.findViewById<View>(R.id.all_speak).contentDescription?.toString())
        assertEquals("Foto", view.findViewById<View>(R.id.all_photo).contentDescription?.toString())
        view.findViewById<View>(R.id.all_speak).performClick()
        assertEquals(RecordActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
        view.findViewById<View>(R.id.all_photo).performClick()
        val photo = shadowOf(app).nextStartedActivity
        assertEquals(PhotoActivity::class.java.name, photo?.component?.className)
        assertFalse(photo!!.getBooleanExtra(PhotoActivity.EXTRA_PICK, false))
        // Wide enough, a third button reads a file: the picker, not the camera.
        val wide = AllInOneWidget.views(app, Glance.nextUp(app), System.currentTimeMillis(), 394f, 219f).apply(app, null)
        assertEquals("Datei lesen", wide.findViewById<View>(R.id.all_file).contentDescription?.toString())
        wide.findViewById<View>(R.id.all_file).performClick()
        val file = shadowOf(app).nextStartedActivity
        assertEquals(PhotoActivity::class.java.name, file?.component?.className)
        assertTrue(file!!.getBooleanExtra(PhotoActivity.EXTRA_PICK, false))
        view.findViewById<View>(android.R.id.background).performClick()
        assertEquals(MainActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
    }

    /** The "Read file" widget opens the file picker; the camera widget beside it stays the camera. */
    @Test fun theFileWidgetOpensThePicker() {
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        val photo = widgets.getViewFor(widgets.createWidget(PhotoWidget::class.java, R.layout.widget_photo))
        val file = widgets.getViewFor(widgets.createWidget(FileWidget::class.java, R.layout.widget_file))
        assertEquals("Datei lesen", file.findViewById<View>(android.R.id.background).contentDescription?.toString())
        file.findViewById<View>(android.R.id.background).performClick()
        assertTrue(shadowOf(app).nextStartedActivity!!.getBooleanExtra(PhotoActivity.EXTRA_PICK, false))
        photo.findViewById<View>(android.R.id.background).performClick()
        assertFalse(shadowOf(app).nextStartedActivity!!.getBooleanExtra(PhotoActivity.EXTRA_PICK, false))
        file.findViewById<View>(android.R.id.background).performClick()
        assertTrue(shadowOf(app).nextStartedActivity!!.getBooleanExtra(PhotoActivity.EXTRA_PICK, false))
    }

    /** The note to the next appointment shows where "Up next" or a following entry would be. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theWidgetsShowTheNote() {
        val day = LocalDate.now().plusDays(1)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Fußpflege", day.atTime(9, 0), null, false), "Fußpflege")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", day.plusDays(1).atTime(9, 0), null, false), "Friseur")
        Store.addNote(app, e, "Handtuch mitbringen")
        val now = System.currentTimeMillis()
        fun shown(v: View, id: Int) = v.findViewById<View>(id).visibility == View.VISIBLE
        fun note(v: View) = v.findViewById<TextView>(R.id.next_note).let { if (it.visibility == View.VISIBLE) it.text.toString() else "" }

        // Wide with "Up next" above: the note takes its line.
        val wide = NextWidget.views(app, Glance.nextUp(app), now, 250f, 140f).apply(app, null)
        assertEquals("Handtuch mitbringen", note(wide))
        assertFalse(shown(wide, R.id.next_label))
        // Narrow with a following entry: the note takes its place.
        val narrow = NextWidget.views(app, Glance.nextUp(app), now, 150f, 170f).apply(app, null)
        assertEquals("Handtuch mitbringen", note(narrow))
        assertFalse(shown(narrow, R.id.next_more))
        // No line to spare: no note.
        assertEquals("", note(NextWidget.views(app, Glance.nextUp(app), now, 250f, 84f).apply(app, null)))
        // The all-in-one widget too.
        val all = AllInOneWidget.views(app, Glance.nextUp(app), now, 394f, 219f).apply(app, null)
        assertEquals("Handtuch mitbringen", note(all))
    }

    /** The widgets take the app's look: dark when the app is, black with OLED, in the chosen colour. */
    @Test fun theWidgetsFollowTheAppsLook() {
        fun card(v: View) = v.findViewById<View>(android.R.id.background).backgroundTintList!!.defaultColor
        fun speak(v: View) = v.findViewById<View>(R.id.all_speak).backgroundTintList!!.defaultColor
        fun render(): View = AllInOneWidget.views(app, Glance.nextUp(app), System.currentTimeMillis(), 394f, 219f).apply(app, null)
        fun color(id: Int, dark: Boolean) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            },
        ).getColor(id)

        // Like the phone, which is light here: as before.
        assertEquals(color(R.color.w_surface, false), card(render()))
        assertEquals(color(R.color.w_primary, false), speak(render()))
        // The app set to dark: dark on a light phone.
        Prefs.setTheme(app, Appearance.DARK)
        assertEquals(color(R.color.w_surface, true), card(render()))
        Prefs.setOled(app, true)
        assertEquals(0xFF000000.toInt(), card(render()))
        // Pink.
        Prefs.setAccent(app, Appearance.ROSE)
        assertEquals(color(R.color.rose_primary, true), speak(render()))
        Prefs.setTheme(app, Appearance.LIGHT)
        assertEquals(color(R.color.rose_w_surface, false), card(render()))
        assertEquals(color(R.color.rose_primary, false), speak(render()))
        // The button widgets too, their circle and the card.
        val button = SpeakWidget().views(app, ButtonWidget.Companion.Shape.TALL).apply(app, null)
        assertEquals(color(R.color.rose_primary, false), button.findViewById<View>(R.id.widget_icon).backgroundTintList!!.defaultColor)
        assertEquals(color(R.color.rose_w_surface, false), card(button))
    }

    /** Two rows high: what comes next and the one after it, the long buttons with their words below. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theAllInOneWidgetShowsWhatComesNext() {
        val day = LocalDate.now().plusDays(1)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Fußpflege", day.atTime(9, 0), null, false), "Fußpflege")
        Store.save(app, Parsed(Kind.REMINDER, "Blumen gießen", day.plusDays(1).atTime(18, 0), null, false), "Blumen")
        val next = Glance.nextUp(app)
        val now = System.currentTimeMillis()
        fun visible(v: View): Boolean = v.visibility == View.VISIBLE && ((v.parent as? View)?.let { visible(it) } ?: true)
        fun texts(v: View) = listOf(R.id.next_badge_day, R.id.next_label, R.id.next_title, R.id.next_when, R.id.next_line2, R.id.next_row2_time, R.id.all_speak_label)
            .map { id -> v.findViewById<TextView>(id)?.takeIf { visible(it) }?.text?.toString().orEmpty() }

        val tall = AllInOneWidget.views(app, next, now, 394f, 219f).apply(app, null)
        assertEquals(listOf(day.dayOfMonth.toString(), "Als Nächstes", "Fußpflege", "Morgen, 09:00 Uhr", "Blumen gießen", "18:00", "Sprechen"), texts(tall))
        // Beside "Speak", photo and file with their symbols only.
        assertEquals(View.VISIBLE, tall.findViewById<View>(R.id.all_file).visibility)
        // Three cells wide the buttons keep their symbols only.
        val narrower = AllInOneWidget.views(app, next, now, 236f, 219f).apply(app, null)
        assertEquals("", texts(narrower).last())
        assertEquals(View.VISIBLE, narrower.findViewById<View>(R.id.all_file).visibility)
        // Two cells: all three where they fit, else those for speaking and photographing.
        val twoCells = AllInOneWidget.views(app, next, now, 179f, 219f).apply(app, null)
        assertEquals(View.VISIBLE, twoCells.findViewById<View>(R.id.all_file).visibility)
        val narrowest = AllInOneWidget.views(app, next, now, 140f, 219f).apply(app, null)
        assertEquals(View.GONE, narrowest.findViewById<View>(R.id.all_file).visibility)
        assertEquals(View.VISIBLE, narrowest.findViewById<View>(R.id.all_photo).visibility)
        // One row: the round buttons beside it.
        val row = AllInOneWidget.views(app, next, now, 394f, 107f).apply(app, null)
        assertEquals(listOf(day.dayOfMonth.toString(), "", "Fußpflege", "Morgen, 09:00 Uhr", "", "", ""), texts(row))
        assertNotNull(row.findViewById<View>(R.id.all_speak))
        // Too narrow for what comes next: only the two buttons.
        val buttons = AllInOneWidget.views(app, next, now, 150f, 80f).apply(app, null)
        assertEquals(View.GONE, buttons.findViewById<View>(R.id.next_head).visibility)
    }

    /** Like "Up next", it is redrawn when what comes next changes, so a wake-up is kept for it. */
    @Test fun theAllInOneWidgetKeepsUpToDate() {
        val alarms = shadowOf(app.getSystemService(android.app.AlarmManager::class.java))
        fun planned() = alarms.scheduledAlarms.any { shadowOf(it.operation).savedIntent.component?.className == GlanceReceiver::class.java.name }
        Glance.refresh(app)
        assertFalse(planned())
        shadowOf(AppWidgetManager.getInstance(app)).createWidget(AllInOneWidget::class.java, R.layout.widget_all)
        assertTrue(planned())
    }

    // ---------- Main list ----------

    /** Every mascot is a whole picture in each face: 32 x 32 pixels, a colour for every letter used. */
    @Test fun mascotsAreWholePictures() {
        for (a in MascotArt.entries) for (rows in listOf(a.idle, a.blink, a.happy)) {
            assertEquals(Mascot.SIZE, rows.size)
            for (row in rows) {
                assertEquals(Mascot.SIZE, row.length)
                assertTrue(row.all { it == '.' || it in a.palette })
            }
        }
        for (m in Mascot.entries) for (f in Mascot.Face.entries) {
            val b = m.bitmap(f)
            assertEquals(Mascot.SIZE, b.width)
            // Something is drawn, and the top corners are clear.
            assertTrue((0 until Mascot.SIZE).any { x -> (0 until Mascot.SIZE).any { y -> b.getPixel(x, y) != 0 } })
            assertEquals(0, b.getPixel(0, 0))
            assertEquals(0, b.getPixel(Mascot.SIZE - 1, 0))
        }
    }

    /** No mascot at first; chosen in the settings, it shows in the list and while listening. */
    @Config(qualifiers = "de-rDE-w411dp-h891dp")
    @Test fun mascotIsChosenAndShown() {
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(View.GONE, main.findViewById<View>(R.id.mascot).visibility)
        assertEquals(View.VISIBLE, main.findViewById<View>(R.id.empty_picture).visibility)

        val settings = settings(SettingsActivity.Page.LOOK)
        assertEquals("Keins", settings.findViewById<TextView>(R.id.mascot_value).text.toString())
        settings.findViewById<View>(R.id.row_mascot).performClick()
        val list = (ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).listView
        assertEquals(1 + Mascot.entries.size, list.adapter.count)
        assertTrue(list.adapter.getItem(3).toString().endsWith("Fuchs"))
        list.performItemClick(list.adapter.getView(3, null, list), 3, list.adapter.getItemId(3))
        assertEquals(Mascot.FOX, Prefs.mascot(app))
        assertEquals("Fuchs", settings.findViewById<TextView>(R.id.mascot_value).text.toString())

        // Nothing in the list yet: big in place of the logo, not in the header as well.
        val empty = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(View.VISIBLE, empty.findViewById<View>(R.id.empty_mascot).visibility)
        assertEquals(View.GONE, empty.findViewById<View>(R.id.mascot).visibility)
        assertEquals(View.GONE, empty.findViewById<View>(R.id.empty_picture).visibility)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", LocalDate.now().plusDays(2).atTime(9, 0), null, false), "Friseur")
        val again = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(Mascot.FOX, again.findViewById<MascotView>(R.id.mascot).mascot)
        assertEquals(View.VISIBLE, again.findViewById<View>(R.id.mascot).visibility)
        // A tap: it cheers.
        again.findViewById<View>(R.id.mascot).performClick()

        speechAvailable()
        val record = Robolectric.buildActivity(RecordActivity::class.java).setup().get()
        assertEquals(View.VISIBLE, record.findViewById<View>(R.id.mascot).visibility)
        say("Morgen um 10 Yoga")
        idleMain()
    }

    /**
     * A chosen mascot sits on the widgets' "Speak" button, in its own colours and as big as the microphone;
     * switched off in the settings, or without a mascot, it is the microphone again, also in reused views.
     */
    @Test fun theMascotSitsOnTheSpeakButton() {
        val now = System.currentTimeMillis()
        fun speak() = SpeakWidget().views(app, ButtonWidget.Companion.Shape.TALL)
        fun all(w: Float, h: Float) = AllInOneWidget.views(app, Glance.nextUp(app), now, w, h)
        fun icon(v: View) = v.findViewById<ImageView>(R.id.widget_icon)
        fun mascotShown(v: View): Boolean {
            val icon = v.findViewById<View>(R.id.all_speak_icon)
            val mascot = v.findViewById<ImageView>(R.id.all_speak_mascot)
            assertEquals(icon.visibility == View.VISIBLE, mascot.visibility == View.GONE)
            return mascot.visibility == View.VISIBLE
        }

        val mic = speak().apply(app, null)
        assertNotNull(icon(mic).imageTintList)
        val micWidth = icon(mic).drawable.intrinsicWidth
        val tall = all(394f, 219f).apply(app, null)
        val row = all(394f, 107f).apply(app, null)
        assertFalse(mascotShown(tall))
        assertFalse(mascotShown(row))

        // The settings: the switch only with a mascot, on by default.
        val settings = settings(SettingsActivity.Page.LOOK)
        assertEquals(View.GONE, settings.findViewById<View>(R.id.row_mascot_widget).visibility)
        settings.findViewById<View>(R.id.row_mascot).performClick()
        val list = (ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).listView
        val seal = 1 + Mascot.SEAL.ordinal
        list.performItemClick(list.adapter.getView(seal, null, list), seal, list.adapter.getItemId(seal))
        assertEquals(Mascot.SEAL, Prefs.mascot(app))
        assertEquals(View.VISIBLE, settings.findViewById<View>(R.id.row_mascot_widget).visibility)
        assertTrue(settings.findViewById<CompoundButton>(R.id.mascot_widget).isChecked)

        // The same views again, as the home screen does: the seal, without the microphone's colour.
        speak().reapply(app, mic)
        assertNull(icon(mic).imageTintList)
        val picture = (icon(mic).drawable as android.graphics.drawable.BitmapDrawable).bitmap
        assertSame(Mascot.SEAL.picture(app, 104, 0.74f), picture)
        assertEquals(micWidth, icon(mic).drawable.intrinsicWidth)
        all(394f, 219f).reapply(app, tall)
        all(394f, 107f).reapply(app, row)
        assertTrue(mascotShown(tall))
        assertTrue(mascotShown(row))
        assertNotNull(tall.findViewById<ImageView>(R.id.all_speak_mascot).drawable)
        assertTrue(mascotShown(all(150f, 219f).apply(app, null)))
        // "Photo" keeps its camera.
        assertNotNull(icon(PhotoWidget().views(app, ButtonWidget.Companion.Shape.TALL).apply(app, null)).imageTintList)

        // Switched off: the microphone again, in its colour.
        settings.findViewById<View>(R.id.row_mascot_widget).performClick()
        assertFalse(Prefs.mascotInWidgets(app))
        speak().reapply(app, mic)
        assertNotNull(icon(mic).imageTintList)
        all(394f, 219f).reapply(app, tall)
        assertFalse(mascotShown(tall))
        // The mascot stays in the app.
        assertEquals(Mascot.SEAL, Prefs.mascot(app))
    }

    /** Mixed colours: each day its own colour on its blocks, and each button beside "Speak" another one. */
    @Test fun mixedColoursInTheList() {
        Prefs.setAskedPermissions(app)
        val today = LocalDate.now()
        Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", today.plusDays(1).atTime(9, 0), null, false), "Yoga")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Töpfern", today.plusDays(1).atTime(14, 0), null, false), "Töpfern")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", today.plusDays(2).atTime(9, 0), null, false), "Friseur")
        fun tiles(): List<Int> {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            return activity.entryRows().map { it.findViewById<EntryBlock>(R.id.card).cardBackgroundColor.defaultColor }
        }
        // What comes next has the colour in full, the others in light.
        assertEquals(listOf(R.color.m_primary, R.color.m_primary_container, R.color.m_primary_container).map { app.getColor(it) }, tiles())
        Prefs.setMixedAccents(app, listOf(Appearance.RED, Appearance.BLUE))
        Prefs.setAccent(app, Appearance.MIXED)
        assertEquals(listOf(Appearance.RED, Appearance.BLUE), Appearance.mix(app))
        val mixed = tiles()
        // The same day the same colour, the next day the other one.
        val red = listOf(R.color.red_primary, R.color.red_primary_container, R.color.blue_primary_container).map { app.getColor(it) }
        val blue = listOf(R.color.blue_primary, R.color.blue_primary_container, R.color.red_primary_container).map { app.getColor(it) }
        assertTrue(mixed == red || mixed == blue)
    }

    /** The mixed mode in the settings: all colours ticked at first; with one left, that one is the colour. */
    @Test fun mixedColoursAreChosenInTheSettings() {
        val settings = settings(SettingsActivity.Page.LOOK)
        settings.findViewById<View>(R.id.row_accent).performClick()
        val single = (ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).listView
        assertEquals(7, single.adapter.count)
        assertTrue(single.adapter.getItem(6).toString().endsWith("Bunt gemischt"))
        single.performItemClick(single.adapter.getView(6, null, single), 6, single.adapter.getItemId(6))
        val mix = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val list = mix.listView
        assertEquals(6, list.adapter.count)
        // Drawing the rows ticks them, as on the screen.
        for (i in 0 until 6) list.adapter.getView(i, null, list)
        assertEquals(6, (0 until 6).count { list.isItemChecked(it) })
        // Teal, pink and purple out: red, blue and green stay.
        for (i in listOf(0, 2, 3)) list.performItemClick(list.adapter.getView(i, null, list), i, list.adapter.getItemId(i))
        mix.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(Appearance.MIXED, Prefs.accent(app))
        assertEquals(listOf(Appearance.RED, Appearance.BLUE, Appearance.GREEN), Prefs.mixedAccents(app))
        assertEquals(Appearance.RED, Appearance.base(app))
    }

    /** In the mixed mode the widget buttons take one colour each. */
    @Test fun mixedColoursInTheWidgets() {
        Prefs.setMixedAccents(app, listOf(Appearance.RED, Appearance.BLUE, Appearance.GREEN))
        Prefs.setAccent(app, Appearance.MIXED)
        val all = AllInOneWidget.views(app, Glance.nextUp(app), System.currentTimeMillis(), 394f, 219f).apply(app, null)
        fun tint(id: Int) = all.findViewById<View>(id).backgroundTintList!!.defaultColor
        assertEquals(app.getColor(R.color.red_primary), tint(R.id.all_speak))
        assertEquals(app.getColor(R.color.blue_primary_container), tint(R.id.all_photo))
        assertEquals(app.getColor(R.color.green_primary_container), tint(R.id.all_file))
        val file = FileWidget().views(app, ButtonWidget.Companion.Shape.TALL).apply(app, null)
        assertEquals(app.getColor(R.color.green_primary_container), file.findViewById<View>(R.id.widget_icon).backgroundTintList!!.defaultColor)
    }

    /** Headings show where a part of the list begins, so an appointment further away is seen to be further away. */
    @Test fun mainListHasHeadings() {
        Prefs.setAskedPermissions(app)
        val today = LocalDate.now()
        Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", today.plusDays(1).atTime(13, 30), null, false), "Yoga")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Töpfern", today.plusDays(1).atTime(14, 0), null, false), "Töpfern")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", today.plusDays(40).atTime(9, 0), null, false), "Friseur")
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val rows = activity.entryRows()
        fun head(v: View) = v.findViewById<TextView>(R.id.section).let { if (it.visibility == View.VISIBLE) it.text.toString() else "" }
        // The note is in its own tab, not under a heading at the end.
        assertEquals(listOf("Yoga", "Töpfern", "Friseur"), rows.map { it.findViewById<TextView>(R.id.title).text.toString() })
        // What is further away stands under its month.
        val far = today.plusDays(40)
        val month = DateTimeFormatter.ofPattern(if (far.year == today.year) "LLLL" else "LLLL yyyy", Locale.GERMAN).format(far)
        assertEquals(listOf("", "Morgen", month), rows.map { head(it) })
        // The first is "Up next", with its own label instead of a heading.
        assertEquals(View.VISIBLE, rows[0].findViewById<View>(R.id.hero_head).visibility)
        assertTrue(rows.drop(1).all { it.findViewById<View>(R.id.hero_head).visibility == View.GONE })
    }

    /** One part only: no heading. */
    @Test fun mainListWithOnePartHasNoHeading() {
        Prefs.setAskedPermissions(app)
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.showNotes()
        val list = activity.findViewById<ListView>(R.id.list)
        assertEquals(View.GONE, list.adapter.getView(0, null, list).findViewById<View>(R.id.section).visibility)
    }

    /** The day stands in front of what is on it, once for all of it; what is ticked off is struck through; a note has none. */
    @Test fun mainListShowsTheDayInFront() {
        Prefs.setAskedPermissions(app)
        val day = LocalDate.now().plusDays(5)
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        for ((title, at) in listOf("Zahnarzt" to 10, "Friseur" to 14, "Yoga" to 18)) Store.save(app, Parsed(Kind.APPOINTMENT, title, day.atTime(at, 0), null, false), title)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Chor", day.plusDays(1).atTime(19, 0), null, false), "Chor")
        val done = Store.save(app, Parsed(Kind.REMINDER, "Rezept abholen", day.plusDays(1).atTime(9, 0), null, false), "Rezept")
        Db(app).setDone(done.id, true)

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun row(title: String): View = activity.entryRow(title)
        fun mark(title: String) = row(title).findViewById<View>(R.id.badge)
        fun struck(title: String) = row(title).findViewById<TextView>(R.id.title).paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG != 0

        val first = row("Zahnarzt")
        assertEquals(day.dayOfMonth.toString(), first.findViewById<TextView>(R.id.badge_day).text.toString())
        val weekday = java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.GERMANY).format(day).trimEnd('.')
        assertEquals(weekday, first.findViewById<TextView>(R.id.badge_weekday).text.toString())
        // What comes next stands on its own; of the others on that day the first one has it.
        assertEquals(listOf(View.VISIBLE, View.VISIBLE, View.INVISIBLE, View.VISIBLE), listOf("Zahnarzt", "Friseur", "Yoga", "Chor").map { mark(it).visibility })
        assertEquals(View.VISIBLE, mark("Rezept abholen").visibility)
        assertTrue(struck("Rezept abholen"))
        assertFalse(struck("Zahnarzt"))
        // A note has no day, in its own tab: its text gets the room.
        activity.showNotes()
        assertEquals(View.GONE, mark("Milch kaufen").visibility)
    }

    /** What began before today and goes on stands under today, not under a day that is over; what is ticked off by its day. */
    @Test fun whatGoesOnStandsUnderToday() {
        Prefs.setAskedPermissions(app)
        val today = LocalDate.now()
        Store.save(app, Parsed(Kind.APPOINTMENT, "Besuch", today.minusDays(1).atStartOfDay(), today.plusDays(3).atStartOfDay(), true), "Besuch")
        for ((title, days) in listOf("Später" to 3L, "Früher" to 2L)) {
            val e = Store.save(app, Parsed(Kind.REMINDER, title, today.plusDays(days).atTime(9, 0), null, false), title)
            Db(app).setDone(e.id, true)
        }
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(listOf("Besuch", "Früher", "Später"), main.entryTitles())
        val mark = main.entryRow("Besuch")
        assertEquals(today.dayOfMonth.toString(), mark.findViewById<TextView>(R.id.badge_day).text.toString())
        val until = mark.findViewById<TextView>(R.id.sub).text.toString()
        assertTrue(until, until.startsWith("Bis ") && " ${today.plusDays(3).dayOfMonth}. " in until)
    }

    @Test fun mainListShowsEntries() {
        Prefs.setAskedPermissions(app)
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val text = "Jeden Montag Mülltonne rausstellen"
        Store.save(app, RuleParser.parse(text, LocalDateTime.now()), text)

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(listOf("Mülltonne rausstellen"), activity.entryTitles())
        activity.showNotes()
        assertEquals(listOf("Milch kaufen"), activity.entryTitles())
    }

    // ---------- Changing by typing ----------

    private fun editScreen(e: Entry) = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup()

    /** A word the recognition got wrong is fixed by typing; date and calendar entry follow along. */
    @Test fun entryTextCanBeFixedByTyping() {
        val calendar = fakeCalendar()
        val start = LocalDate.now().plusDays(3).atTime(14, 30)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt bei Neubert", start, start.plusHours(2), false), "Zahnarzt bei Neubert")
        val screen = editScreen(e).get()
        val text = screen.findViewById<TextView>(R.id.edit_text)
        assertEquals("Zahnarzt bei Neubert", text.text.toString())
        assertEquals(Format.mediumDate(app, start.toLocalDate()), screen.findViewById<TextView>(R.id.date_value).text.toString())
        assertEquals("14:30", screen.findViewById<TextView>(R.id.time_value).text.toString())
        // Read out, they say what they are, and the whole of it.
        assertEquals("Tag: " + Format.fullDate(app, start.toLocalDate()), screen.findViewById<View>(R.id.date_value).contentDescription.toString())
        assertEquals("Uhrzeit: 14:30 Uhr", screen.findViewById<View>(R.id.time_value).contentDescription.toString())

        text.text = "Zahnarzt bei Neupert"
        screen.findViewById<View>(R.id.save).performClick()
        assertTrue(screen.isFinishing)

        val saved = Db(app).get(e.id)!!
        assertEquals("Zahnarzt bei Neupert", saved.title)
        assertEquals(millis(start), saved.start)
        assertEquals(millis(start.plusHours(2)), saved.end)
        assertEquals(e.created, saved.created)
        // The calendar shows the new text, in the same appointment.
        assertTrue(calendar.deleted.isEmpty())
        assertEquals("Zahnarzt bei Neupert", calendar.updated.single().second.getAsString(CalendarContract.Events.TITLE))
    }

    /** Day and time are picked instead of spoken; a time span keeps its length. */
    @Test fun entryDayAndTimeCanBeChangedByTyping() {
        fakeCalendar()
        val start = LocalDate.now().plusDays(3).atTime(14, 30)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Handwerker", start, start.plusHours(2), false), "Handwerker")
        val screen = editScreen(e).get()

        // The rows open the pickers.
        screen.findViewById<View>(R.id.date_value).performClick()
        idleMain()
        assertNotNull(screen.supportFragmentManager.findFragmentByTag("day"))
        screen.findViewById<View>(R.id.time_value).performClick()
        idleMain()
        assertNotNull(screen.supportFragmentManager.findFragmentByTag("time"))

        val day = LocalDate.now().plusDays(10)
        screen.setDay(day)
        screen.setTime(LocalTime.of(9, 15))
        assertEquals(Format.mediumDate(app, day), screen.findViewById<TextView>(R.id.date_value).text.toString())
        assertEquals("09:15", screen.findViewById<TextView>(R.id.time_value).text.toString())
        assertEquals("11:15", screen.findViewById<TextView>(R.id.end_value).text.toString())
        screen.findViewById<View>(R.id.save).performClick()

        val saved = Db(app).get(e.id)!!
        assertEquals("Handwerker", saved.title)
        assertEquals(millis(day.atTime(9, 15)), saved.start)
        assertEquals(millis(day.atTime(11, 15)), saved.end)
        assertFalse(saved.allDay)

        // The switch makes it a whole day.
        val again = editScreen(saved).get()
        val allDay = again.findViewById<android.widget.CompoundButton>(R.id.all_day)
        assertFalse(allDay.isChecked)
        again.findViewById<View>(R.id.row_all_day).performClick()
        assertTrue(allDay.isChecked)
        assertFalse(again.findViewById<View>(R.id.time_value).isShown)
        again.findViewById<View>(R.id.save).performClick()
        val wholeDay = Db(app).get(e.id)!!
        assertTrue(wholeDay.allDay)
        assertEquals(millis(day.atStartOfDay()), wholeDay.start)
        assertNull(wholeDay.end)
    }

    /** A note has no day; given one, it becomes an appointment. Without one it stays a note with a new text. */
    @Test fun noteGetsADayByTyping() {
        fakeCalendar()
        val note = Store.save(app, Parsed(Kind.NOTE, "Friseur", null, null, false), "Friseur")
        val screen = editScreen(note).get()
        assertEquals("Tag hinzufügen", screen.findViewById<TextView>(R.id.date_value).text.toString())
        assertFalse(screen.findViewById<View>(R.id.row_all_day).isShown)
        assertEquals("Mit einem Tag wird aus der Notiz ein Termin.", screen.findViewById<TextView>(R.id.edit_hint).text.toString())
        screen.findViewById<TextView>(R.id.edit_text).text = "Friseur Schmidt"
        screen.findViewById<View>(R.id.save).performClick()
        assertEquals(Kind.NOTE, Db(app).get(note.id)!!.kind)
        assertEquals("Friseur Schmidt", Db(app).get(note.id)!!.title)

        val day = LocalDate.now().plusDays(4)
        val again = editScreen(note).get()
        again.setDay(day)
        assertTrue(again.findViewById<View>(R.id.row_all_day).isShown)
        again.setTime(LocalTime.of(16, 0))
        again.findViewById<View>(R.id.save).performClick()
        val saved = Db(app).get(note.id)!!
        assertEquals(Kind.APPOINTMENT, saved.kind)
        assertEquals(millis(day.atTime(16, 0)), saved.start)
        assertNotNull(saved.calendarEventId)
    }

    /** A reminder always keeps a time, and a series its rhythm; an empty text is not saved. */
    @Test fun editingKeepsWhatMustStay() {
        val at = LocalDate.now().plusDays(2).atTime(8, 0)
        val reminder = Store.save(app, Parsed(Kind.REMINDER, "Tabletten", at, null, false, Repeat(RepeatUnit.DAY, 1)), "Tabletten")
        val screen = editScreen(reminder).get()
        assertEquals(View.GONE, screen.findViewById<View>(R.id.row_all_day).visibility)
        assertEquals("Täglich", screen.findViewById<TextView>(R.id.repeat_value).text.toString())
        // What another day does to a series is said once one was chosen.
        assertFalse(screen.findViewById<View>(R.id.edit_hint).isShown)
        screen.setDay(at.toLocalDate())
        assertTrue(screen.findViewById<View>(R.id.edit_hint).isShown)
        assertTrue(screen.findViewById<TextView>(R.id.edit_hint).text.toString().startsWith("Der gewählte Tag ist das nächste Mal"))
        screen.setTime(null)
        assertEquals("08:00", screen.findViewById<TextView>(R.id.time_value).text.toString())

        screen.findViewById<TextView>(R.id.edit_text).text = "   "
        screen.findViewById<View>(R.id.save).performClick()
        assertFalse(screen.isFinishing)
        assertEquals("Tabletten", Db(app).get(reminder.id)!!.title)

        screen.findViewById<TextView>(R.id.edit_text).text = "Tabletten nehmen"
        screen.setTime(LocalTime.of(7, 30))
        screen.findViewById<View>(R.id.save).performClick()
        val saved = Db(app).get(reminder.id)!!
        assertEquals("Tabletten nehmen", saved.title)
        assertEquals(Kind.REMINDER, saved.kind)
        assertEquals(Repeat(RepeatUnit.DAY, 1), saved.repeat)
        assertEquals(millis(at.toLocalDate().atTime(7, 30)), saved.start)
    }

    /** How often it comes back is picked in its own row: for a new entry, and to change a series. */
    @Test fun theRhythmIsPickedInItsOwnRow() {
        val day = LocalDate.now().plusDays(3)
        val yoga = writing()
        yoga.type("Yoga")
        // Without a day there is nothing to repeat.
        assertFalse(yoga.findViewById<View>(R.id.row_repeat).isShown)
        yoga.setDay(day)
        yoga.setTime(LocalTime.of(18, 0))
        assertTrue(yoga.findViewById<View>(R.id.row_repeat).isShown)
        assertEquals("Einmalig", yoga.findViewById<TextView>(R.id.repeat_value).text.toString())
        yoga.findViewById<View>(R.id.row_repeat).performClick()
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val names = (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() }
        assertEquals(listOf("Nie", "Täglich", "Werktags (Mo–Fr)", "Wöchentlich", "Alle 2 Wochen", "Monatlich"), names.take(6))
        assertEquals("Jährlich", names.last())
        // In between by its place in the month: "Jeden dritten Montag im Monat", and the last one when it is that.
        val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.GERMAN).format(day)
        val byWeekday = names.drop(6).dropLast(1)
        assertTrue(byWeekday.size in 1..2 && byWeekday.all { it.contains(weekday) })
        shadowOf(dialog.listView).performItemClick(3)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Wöchentlich", yoga.findViewById<TextView>(R.id.repeat_value).text.toString())
        yoga.findViewById<View>(R.id.save).performClick()
        val saved = Db(app).all().single { it.title == "Yoga" }
        assertEquals(Repeat(RepeatUnit.WEEK, 1), saved.repeat)
        assertEquals(millis(day.atTime(18, 0)), saved.start)

        // A series made single again: at the date shown, its next one, not its first.
        val first = LocalDate.now().minusDays(10).atTime(8, 0)
        val pills = Store.save(app, Parsed(Kind.REMINDER, "Tabletten", first, null, false, Repeat(RepeatUnit.DAY, 3)), "Tabletten")
        val screen = editScreen(pills).get()
        assertEquals("Alle 3 Tage", screen.findViewById<TextView>(R.id.repeat_value).text.toString())
        // A rhythm that is not one of the usual ones can still be chosen again.
        assertEquals(listOf(null, Repeat(RepeatUnit.DAY, 3)), screen.repeatChoices().take(2))
        screen.setRepeat(null)
        assertEquals("Einmalig", screen.findViewById<TextView>(R.id.repeat_value).text.toString())
        screen.findViewById<View>(R.id.save).performClick()
        val single = Db(app).get(pills.id)!!
        assertEquals(null, single.repeat)
        assertEquals(millis(first.plusDays(12)), single.start)
    }

    /** A rhythm picked by hand stays picked when the screen is rebuilt, e.g. when the phone is turned. */
    @Test fun aPickedRhythmSurvivesTurning() {
        val controller = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app)).setup()
        controller.get().type("Lesekreis")
        controller.get().setDay(LocalDate.now().plusDays(1))
        controller.get().setRepeat(Repeat(RepeatUnit.MONTH, 1))
        controller.recreate()
        assertEquals("Monatlich", controller.get().findViewById<TextView>(R.id.repeat_value).text.toString())
        assertEquals(Repeat(RepeatUnit.MONTH, 1), controller.get().shownRepeat)
    }

    /** The way in: tap the entry, then "Bearbeiten". */
    @Test fun entryDialogOpensTheEditScreen() {
        Prefs.setAskedPermissions(app)
        val note = Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.showNotes()
        val list = main.findViewById<ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        val button = dialog.findViewById<TextView>(R.id.edit_entry)!!
        assertEquals("Bearbeiten", button.text.toString())
        button.performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(EditActivity::class.java.name, opened.component!!.className)
        assertEquals(note.id, opened.getLongExtra("id", -1))
    }

    // ---------- Past entries ----------

    /** What is over leaves the app by itself, done or not; the calendar keeps the appointments. */
    @Test fun pastEntriesLeaveTheList() {
        Prefs.setAskedPermissions(app)
        val calendar = fakeCalendar()
        val now = LocalDateTime.now()
        val today = LocalDate.now()
        // Entered a week ago, and reminded of in time.
        fun save(kind: Kind, title: String, start: LocalDateTime?, end: LocalDateTime? = null, allDay: Boolean = false, repeat: Repeat? = null) =
            Store.save(app, Parsed(kind, title, start, end, allDay, repeat), title).let { fresh ->
                fresh.copy(created = ms(now.minusDays(30)), reminded = start?.let { ms(it) }).also { Db(app).replace(it) }
            }

        // Over: yesterday, two hours ago (an hour is what an appointment without end takes), a reminder that
        // rang two days ago without being ticked off, and something ticked off yesterday.
        save(Kind.APPOINTMENT, "Arzt gestern", today.minusDays(1).atTime(10, 0))
        save(Kind.APPOINTMENT, "Vorhin vorbei", now.minusHours(2))
        save(Kind.REMINDER, "Lange her", now.minusDays(2))
        Db(app).setDone(save(Kind.REMINDER, "Erledigt und vorbei", today.minusDays(1).atTime(9, 0)).id, true)
        // Still current: going on now, all day today, a holiday not over yet, a reminder that rang a moment
        // ago, a series, a note, and something ticked off that is still to come.
        save(Kind.APPOINTMENT, "Läuft gerade", now.minusMinutes(40))
        save(Kind.APPOINTMENT, "Lange Sitzung", now.minusHours(2), now.plusHours(1))
        save(Kind.APPOINTMENT, "Heute ganztags", today.atStartOfDay(), allDay = true)
        save(Kind.APPOINTMENT, "Urlaub", today.minusDays(2).atStartOfDay(), today.plusDays(2).atStartOfDay(), allDay = true)
        save(Kind.REMINDER, "Eben geklingelt", now.minusMinutes(20))
        save(Kind.APPOINTMENT, "Chor", today.minusDays(14).atTime(18, 0), repeat = Repeat(RepeatUnit.WEEK, 1))
        save(Kind.NOTE, "Geschenkidee", null)
        Db(app).setDone(save(Kind.REMINDER, "Schon erledigt", now.plusDays(1)).id, true)

        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val shown = main.entryTitles()
        assertEquals(
            setOf("Läuft gerade", "Lange Sitzung", "Heute ganztags", "Urlaub", "Eben geklingelt", "Chor"),
            shown.take(6).toSet(),
        )
        assertEquals(listOf("Schon erledigt"), shown.drop(6))
        // The note stays, in its own tab.
        main.showNotes()
        assertEquals(listOf("Geschenkidee"), main.entryTitles())
        // Gone from the app for good, but not from the calendar.
        assertEquals(shown.toSet() + "Geschenkidee", Db(app).all().map { it.title }.toSet())
        assertTrue(calendar.deleted.isEmpty())
    }

    /** A reminder that was tidied away: its buttons just take the notification away. */
    @Test fun buttonsOfATidiedReminderCloseItsNotification() {
        val e = Store.save(app, Parsed(Kind.REMINDER, "Lange her", LocalDateTime.now().minusHours(2), null, false), "x").let { fresh ->
            // Rang two days ago, and nobody touched it since.
            val then = System.currentTimeMillis() - 48 * 60 * 60 * 1000L
            fresh.copy(created = then - 1000, start = then, reminded = then).also { Db(app).replace(it) }
        }
        Scheduler.notify(app, e)
        assertEquals(1, notifications.allNotifications.size)
        assertEquals(1, Store.clearPast(app))
        assertNull(Db(app).get(e.id))
        ActionReceiver().onReceive(app, Intent().putExtra("id", e.id).putExtra("minutes", 15))
        assertTrue(notifications.allNotifications.isEmpty())
    }

    // ---------- Notes that go with an entry ----------

    /** Right after an appointment, say what goes with it; it is kept with it, also in the calendar. */
    @Test fun aNoteCanBeSpokenForAnAppointment() {
        speechAvailable()
        val calendar = fakeCalendar()
        val day = LocalDate.now().plusDays(1)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Arzt", day.atTime(10, 0), null, false), "Morgen um 10 Arzt")
        val activity = Robolectric.buildActivity(RecordActivity::class.java, RecordActivity.noteIntent(app, e.id)).setup().get()
        assertEquals(
            "Was gehört zu „Arzt“, z.\u00A0B. was du mitbringen musst?",
            activity.findViewById<TextView>(R.id.detail).text.toString(),
        )
        // Nothing in it is taken for a date: it is the note as said.
        say("versichertenkarte und überweisung für morgen")
        waitFor { activity.isFinishing }

        val after = Db(app).get(e.id)!!
        assertEquals("Versichertenkarte und überweisung für morgen", after.note)
        assertEquals("Arzt", after.title)
        assertEquals(e.start, after.start)
        assertEquals(1, Db(app).all().size)
        val (uri, values) = calendar.updated.single()
        assertEquals(e.calendarEventId, ContentUris.parseId(uri))
        assertEquals(
            "Versichertenkarte und überweisung für morgen\n\nMorgen um 10 Arzt",
            values.getAsString(CalendarContract.Events.DESCRIPTION),
        )

        // The confirmation says so; more can be added, and "Undo" takes it back.
        val n = notifications.allNotifications.single()
        assertEquals("Notiz hinzugefügt", n.title())
        assertEquals("Arzt: Versichertenkarte und überweisung für morgen", n.text())
        assertEquals(listOf("Rückgängig", "Ändern", "Notiz dazu"), n.actions.map { it.title.toString() })
        UndoReceiver().onReceive(app, shadowOf(n.actions[0].actionIntent).savedIntent)
        assertNull(Db(app).get(e.id)!!.note)
    }

    /** A second note goes below the first; a note on its own gets no "Add note". */
    @Test fun notesAddUpAndNotesHaveNone() {
        val day = LocalDate.now().plusDays(1)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Arzt", day.atTime(10, 0), null, false), "Arzt")
        Store.addNote(app, Store.addNote(app, e, "Versichertenkarte"), "  überweisung ")
        assertEquals("Versichertenkarte\nÜberweisung", Db(app).get(e.id)!!.note)

        val memo = Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        Scheduler.confirm(app, memo)
        val n = notifications.allNotifications.single()
        assertEquals(listOf("Rückgängig", "Ändern"), n.actions.map { it.title.toString() })
    }

    /** A note spoken on its own can go with an appointment afterwards; the list shows it below it. */
    @Test fun aNoteOnItsOwnCanJoinAnAppointment() {
        Prefs.setAskedPermissions(app)
        val day = LocalDate.now().plusDays(1)
        val appointment = Store.save(app, Parsed(Kind.APPOINTMENT, "Arzt", day.atTime(10, 0), null, false), "Arzt")
        Store.save(app, Parsed(Kind.NOTE, "Brot, Milch und Butter besorgen", null, null, false), "x")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun row(title: String): View = main.entryRow(title)
        fun open(title: String): com.google.android.material.bottomsheet.BottomSheetDialog {
            row(title).findViewById<View>(R.id.card).performClick()
            return ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        }

        // The appointment offers a note by voice.
        val add = open("Arzt")
        assertEquals("Notiz dazu sprechen", add.findViewById<TextView>(R.id.note_entry_text)!!.text.toString())
        add.findViewById<View>(R.id.note_entry)!!.performClick()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(RecordActivity::class.java.name, started.component!!.className)
        assertEquals(appointment.id, started.getLongExtra("note_id", -1))

        // The note on its own can join it.
        main.showNotes()
        val attach = open("Brot, Milch und Butter besorgen")
        assertEquals("Zu einem Termin legen", attach.findViewById<TextView>(R.id.note_entry_text)!!.text.toString())
        attach.findViewById<View>(R.id.note_entry)!!.performClick()
        val chooser = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val choices = chooser.listView
        assertEquals(1, choices.adapter.count)
        assertTrue(choices.adapter.getItem(0).toString().startsWith("Arzt · "))
        choices.performItemClick(choices.adapter.getView(0, null, choices), 0, choices.adapter.getItemId(0))

        val after = Db(app).all().single()
        assertEquals("Arzt", after.title)
        assertEquals("Brot, Milch und Butter besorgen", after.note)
        main.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs).getTabAt(0)!!.view.performClick()
        idleMain()
        val shown = row("Arzt").findViewById<TextView>(R.id.entry_note)
        assertEquals(View.VISIBLE, shown.visibility)
        assertEquals("Brot, Milch und Butter besorgen", shown.text.toString())
        // And the details say it too.
        assertEquals("Brot, Milch und Butter besorgen", open("Arzt").findViewById<TextView>(R.id.entry_note_text)!!.text.toString())
    }

    /** Typing works for notes too; a note on its own has no extra field. */
    @Test fun aNoteCanBeTyped() {
        val day = LocalDate.now().plusDays(1)
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Arzt", day.atTime(10, 0), null, false), "Arzt")
        val edit = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get()
        assertEquals(View.VISIBLE, edit.findViewById<View>(R.id.note_part).visibility)
        edit.findViewById<TextView>(R.id.edit_note_text).text = "Versichertenkarte"
        edit.findViewById<View>(R.id.save).performClick()
        assertEquals("Versichertenkarte", Db(app).get(e.id)!!.note)
        assertEquals(e.start, Db(app).get(e.id)!!.start)

        val memo = Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val memoEdit = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, memo.id)).setup().get()
        assertEquals(View.GONE, memoEdit.findViewById<View>(R.id.note_part).visibility)
    }

    /** When a reminder rings, its note is what shows first, e.g. what to bring. */
    @Test fun theReminderShowsItsNote() {
        val at = LocalDateTime.now().plusHours(2)
        val e = Store.addNote(app, Store.save(app, Parsed(Kind.REMINDER, "Einkaufen", at, null, false), "x"), "Brot, Milch")
        Scheduler.notify(app, e)
        val n = notifications.allNotifications.single { it.title() == "Einkaufen" }
        assertEquals("Brot, Milch", n.text())
        val big = n.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.startsWith("Brot, Milch\n"))
    }

    // ---------- Sharing ----------

    /** The text the share sheet was handed, or null if nothing was shared. */
    private fun sharedText(): String? {
        val chooser = shadowOf(app).nextStartedActivity ?: return null
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        return send.getStringExtra(Intent.EXTRA_TEXT)
    }

    /** One tap passes on everything that is coming up, soonest first; notes and done things stay out. */
    @Test fun upcomingEntriesCanBeShared() {
        Prefs.setAskedPermissions(app)
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        val onlyNotes = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(View.GONE, onlyNotes.findViewById<View>(R.id.share).visibility)

        val day = LocalDate.now().plusDays(5)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Oma zu Besuch", day.plusDays(2).atStartOfDay(), null, true), "Oma")
        val dentist = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", day.atTime(10, 0), day.atTime(11, 0), false), "Zahnarzt")
        Store.addNote(app, dentist, "Versichertenkarte\nÜberweisung")
        val done = Store.save(app, Parsed(Kind.REMINDER, "Rezept abholen", day.plusDays(1).atTime(9, 0), null, false), "Rezept")
        Db(app).setDone(done.id, true)

        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val share = main.findViewById<View>(R.id.share)
        assertEquals(View.VISIBLE, share.visibility)
        assertEquals("Termine teilen", share.contentDescription.toString())
        share.performClick()

        val short = java.time.format.DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMANY)
        val long = java.time.format.DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMANY)
        assertEquals(
            "Das steht an:\n\n" +
                "• ${short.format(day)}, 10:00–11:00 Uhr: Zahnarzt\n" +
                "   Versichertenkarte\n" +
                "   Überweisung\n" +
                "• ${long.format(day.plusDays(2))}: Oma zu Besuch",
            sharedText(),
        )
    }

    /** A single entry is passed on from its dialog; a note is just its text. */
    @Test fun singleEntryCanBeShared() {
        Prefs.setAskedPermissions(app)
        val day = LocalDate.now().plusDays(5)
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", day.atTime(10, 0), null, false), "Zahnarzt")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<ListView>(R.id.list)

        fun shareRow(position: Int): String? {
            list.adapter.getView(position, null, list).findViewById<View>(R.id.card).performClick()
            val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
            val button = dialog.findViewById<TextView>(R.id.share_entry)!!
            assertEquals("Teilen", button.text.toString())
            button.performClick()
            assertFalse(dialog.isShowing)
            return sharedText()
        }
        val date = java.time.format.DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMANY).format(day)
        assertEquals("$date, 10:00 Uhr: Zahnarzt", shareRow(0))
        main.showNotes()
        assertEquals("Milch kaufen", shareRow(0))
    }

    // ---------- Updates: on opening, and on request ----------

    @After fun realUpdateSource() { Updater.source = null }

    private fun checkForUpdates(answer: Updater.Info?): android.app.Activity {
        // As on a first start: no version found before.
        Prefs.setFoundUpdate(app, null)
        var asked = 0
        Updater.source = { asked++; answer }
        val settings = settings(SettingsActivity.Page.UPDATES)
        val state = settings.findViewById<TextView>(R.id.update_state)
        // Nothing is asked until the button is tapped.
        idleMain()
        assertEquals(0, asked)
        assertTrue(state.text.toString().startsWith("Installiert: Version "))
        val button = settings.findViewById<View>(R.id.check_updates)
        assertEquals("Jetzt nach Updates suchen", (button as TextView).text.toString())
        button.performClick()
        waitFor { button.isEnabled }
        assertEquals(1, asked)
        return settings
    }

    @After fun realDownload() {
        Updater.download = null
        Updater.cleanUp(app)
        // The simulation keeps this permission from one test to the next.
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        // FileProvider remembers its folders for good; here every test has a cache folder of its own.
        org.robolectric.util.ReflectionHelpers
            .getStaticField<MutableMap<String, Any>>(androidx.core.content.FileProvider::class.java, "sCache").clear()
    }

    private val newer = Updater.Info("v9.0.0", "https://github.com/Silvertax/merks/releases/tag/v9.0.0")
    private val apkAddress = "https://github.com/Silvertax/merks/releases/download/v9.0.0/merks.apk"
    private val updateFile get() = java.io.File(app.cacheDir, "update/merks-9.0.0.apk")

    /** Stands in for the download: writes a file that the phone takes for the given app. */
    private fun downloadGives(packageName: String = app.packageName, works: Boolean = true): MutableList<String> {
        val asked = mutableListOf<String>()
        val here = app.packageManager.getPackageInfo(app.packageName, 0)
        shadowOf(app.packageManager).setPackageArchiveInfo(
            updateFile.path,
            android.content.pm.PackageInfo().apply {
                this.packageName = packageName
                longVersionCode = here.longVersionCode + 1
            },
        )
        Updater.download = { address, file, progress ->
            asked += address
            if (works) {
                file.writeText("apk")
                progress(100)
            }
            works
        }
        return asked
    }

    private fun installerOpened(intent: Intent?) {
        assertNotNull(intent)
        assertEquals(Intent.ACTION_VIEW, intent!!.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("content://de.silvertax.merks.files/update/merks-9.0.0.apk", intent.dataString)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    /** "Update now" loads the new version in the app and opens the phone's installer; no web page to find a file on. */
    @Test fun updateButtonDownloadsAndOpensTheInstaller() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val asked = downloadGives()
        val settings = checkForUpdates(newer)
        assertEquals("Version 9.0.0 ist verfügbar.", settings.findViewById<TextView>(R.id.update_state).text.toString())
        val get = settings.findViewById<TextView>(R.id.update_get)
        assertEquals(View.VISIBLE, get.visibility)
        assertEquals("Jetzt aktualisieren", get.text.toString())
        get.performClick()
        assertFalse(get.isEnabled)
        waitFor { get.isEnabled }

        assertEquals(listOf(apkAddress), asked)
        installerOpened(shadowOf(app).nextStartedActivity)
        assertTrue(settings.findViewById<TextView>(R.id.update_state).text.toString().startsWith("Das Handy fragt jetzt"))

        // A second tap, e.g. after backing out of the installer, does not download again.
        get.performClick()
        waitFor { get.isEnabled }
        assertEquals(1, asked.size)
        installerOpened(shadowOf(app).nextStartedActivity)
    }

    /** The first time, the phone must allow it: said in plain words, then straight on once the switch is on. */
    @Test fun updateAsksOnceForThePermissionToInstall() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        downloadGives()
        Updater.source = { newer }
        val controller = Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app, SettingsActivity.Page.UPDATES)).setup()
        val settings = controller.get()
        settings.findViewById<View>(R.id.check_updates).performClick()
        val get = settings.findViewById<TextView>(R.id.update_get)
        waitFor { get.visibility == View.VISIBLE }
        get.performClick()
        waitFor { get.isEnabled }

        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertTrue(dialog.findViewById<TextView>(android.R.id.message)!!.text.toString().startsWith("Damit Merks das Update selbst installieren kann"))
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        val page = shadowOf(app).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, page.action)
        assertEquals("package:de.silvertax.merks", page.dataString)
        assertNull(shadowOf(app).nextStartedActivity)

        // Back with the switch on: the installer opens by itself.
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        controller.pause().resume()
        installerOpened(shadowOf(app).nextStartedActivity)
        assertNull(Prefs.pendingUpdate(app))

        // And not again on the next visit.
        controller.pause().resume()
        assertNull(shadowOf(app).nextStartedActivity)
    }

    /** Some phones restart the app when the permission is given; the installation carries on all the same. */
    @Test fun updateCarriesOnAfterTheAppWasRestarted() {
        downloadGives()
        updateFile.parentFile!!.mkdirs()
        updateFile.writeText("apk")
        Prefs.setPendingUpdate(app, "v9.0.0")
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app, SettingsActivity.Page.UPDATES)).setup()
        installerOpened(shadowOf(app).nextStartedActivity)
    }

    /** Back without the switch on: nothing opens, and the button is there for another try. */
    @Test fun updateWithoutThePermissionStaysPut() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        downloadGives()
        updateFile.parentFile!!.mkdirs()
        updateFile.writeText("apk")
        Prefs.setPendingUpdate(app, "v9.0.0")
        Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(app, SettingsActivity.Page.UPDATES)).setup()
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(Prefs.pendingUpdate(app))
    }

    /** No download, or a file that is not this app: the browser is the way left, straight to the file. */
    @Test fun updateFallsBackToTheBrowser() {
        for (wrongApp in listOf(false, true)) {
            val asked = if (wrongApp) downloadGives(packageName = "com.example.other") else downloadGives(works = false)
            shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
            val settings = checkForUpdates(newer)
            val get = settings.findViewById<TextView>(R.id.update_get)
            get.performClick()
            waitFor { get.isEnabled }
            assertEquals(1, asked.size)
            assertTrue(settings.findViewById<TextView>(R.id.update_state).text.toString().startsWith("Das Herunterladen hat nicht geklappt."))
            assertEquals("Mit dem Browser herunterladen", get.text.toString())
            assertNull(shadowOf(app).nextStartedActivity)
            assertFalse(updateFile.exists())
            get.performClick()
            val opened = shadowOf(app).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertEquals(apkAddress, opened.dataString)
        }
    }

    /** Once the new version runs, the downloaded file is thrown away. */
    @Test fun downloadedUpdateIsRemovedAfterUpdating() {
        updateFile.parentFile!!.mkdirs()
        updateFile.writeText("apk")
        BootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(updateFile.exists())
    }

    @Test fun updateButtonSaysWhenNothingIsNewer() {
        val settings = checkForUpdates(Updater.Info("v0.0.1", "https://github.com/Silvertax/merks/releases/tag/v0.0.1"))
        assertTrue(settings.findViewById<TextView>(R.id.update_state).text.toString().startsWith("Du hast die neueste Version ("))
        assertEquals(View.GONE, settings.findViewById<View>(R.id.update_get).visibility)
    }

    @Test fun updateButtonSaysWhenTheCheckFails() {
        val settings = checkForUpdates(null)
        assertEquals(
            "Die Suche hat nicht geklappt. Prüfe die Internetverbindung.",
            settings.findViewById<TextView>(R.id.update_state).text.toString(),
        )
        assertEquals(View.GONE, settings.findViewById<View>(R.id.update_get).visibility)
    }

    /**
     * Opening the app asks GitHub for a new version and says so in the list; nothing is downloaded
     * until "Update now" is tapped, which goes on in the settings.
     */
    @Test fun openingTheAppLooksForUpdates() {
        Prefs.setAskedPermissions(app)
        var asked = 0
        Updater.source = { asked++; newer }
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val banner = main.findViewById<View>(R.id.update_banner)
        waitFor { banner.visibility == View.VISIBLE }
        assertEquals(1, asked)
        assertEquals("Version 9.0.0 ist da.", main.findViewById<TextView>(R.id.update_banner_text).text.toString())
        assertFalse(updateFile.exists())

        // Back from another screen a moment later: not asked again.
        Robolectric.buildActivity(MainActivity::class.java).setup()
        idleMain()
        Thread.sleep(200)
        idleMain()
        assertEquals(1, asked)

        main.findViewById<View>(R.id.update_now).performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, opened.component?.className)
        // The settings offer it too, without asking again; their first page says so already.
        val about = settings().findViewById<View>(R.id.settings_root).findViewWithTag<View>(SettingsActivity.Page.UPDATES).findViewById<TextView>(R.id.page_about)
        assertEquals("Version 9.0.0 ist da.", about.text.toString())
        val settings = settings(SettingsActivity.Page.UPDATES)
        assertEquals("Version 9.0.0 ist verfügbar.", settings.findViewById<TextView>(R.id.update_state).text.toString())
        assertEquals(View.VISIBLE, settings.findViewById<View>(R.id.update_get).visibility)
        assertEquals(1, asked)

        // "Later": gone for now.
        main.findViewById<View>(R.id.update_later).performClick()
        assertEquals(View.GONE, banner.visibility)
        val again = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(View.GONE, again.findViewById<View>(R.id.update_banner).visibility)
    }

    /** "Update now" in the list: the settings download the new version at once and hand it to the installer. */
    @Test fun updateNowFromTheListDownloadsAtOnce() {
        Prefs.setFoundUpdate(app, newer.copy(apk = apkAddress))
        val asked = downloadGives()
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val settings = Robolectric.buildActivity(
            SettingsActivity::class.java,
            SettingsActivity.updateIntent(app, newer),
        ).setup().get()
        val state = settings.findViewById<TextView>(R.id.update_state)
        waitFor { state.text.toString().startsWith("Das Handy fragt jetzt") }
        assertEquals(listOf(apkAddress), asked)
        installerOpened(shadowOf(app).nextStartedActivity)
    }

    /** Switched off, opening the app asks nobody anything. */
    @Test fun openingTheAppCanLeaveUpdatesAlone() {
        Prefs.setAskedPermissions(app)
        Prefs.setAutoUpdates(app, false)
        var asked = 0
        Updater.source = { asked++; newer }
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idleMain()
        Thread.sleep(200)
        idleMain()
        assertEquals(0, asked)
        assertEquals(View.GONE, main.findViewById<View>(R.id.update_banner).visibility)
        // The switch in the settings.
        val settings = settings(SettingsActivity.Page.UPDATES)
        val switch = settings.findViewById<android.widget.CompoundButton>(R.id.auto_updates)
        assertFalse(switch.isChecked)
        settings.findViewById<View>(R.id.row_auto_updates).performClick()
        assertTrue(Prefs.autoUpdates(app))
    }

    // ---------- OLED mode ----------

    @After fun backToFollowingThePhone() {
        TestScreens.forgetLeftovers()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
    }

    /** The screen then rebuilds itself, which the simulation cannot follow, so this stops at the switch. */
    @Test fun oledSwitchInTheDarkSettings() {
        RuntimeEnvironment.setQualifiers("+night")
        val settings = settings(SettingsActivity.Page.LOOK)
        assertTrue(settings.findViewById<View>(R.id.row_oled).isEnabled)
        settings.findViewById<View>(R.id.row_oled).performClick()
        assertTrue(Prefs.oled(app))
        // Black no longer makes the app dark by itself; that is what the design choice is for.
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode())
    }

    @Test fun oledSwitchRestsInTheLightDesign() {
        val settings = settings(SettingsActivity.Page.LOOK)
        assertFalse(settings.findViewById<View>(R.id.row_oled).isEnabled)
        assertFalse(settings.findViewById<View>(R.id.oled).isEnabled)
    }

    /** The screen then redraws itself in the new design, which the simulation cannot follow. */
    @Test fun designCanBeChosenInTheSettings() {
        val settings = settings(SettingsActivity.Page.LOOK)
        assertEquals("Automatisch (wie das Handy)", settings.findViewById<TextView>(R.id.theme_value).text.toString())
        settings.findViewById<View>(R.id.row_theme).performClick()
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertEquals("Dunkel", dialog.listView.adapter.getItem(2).toString())
        dialog.listView.performItemClick(dialog.listView.getChildAt(2), 2, 2)
        assertEquals(Appearance.DARK, Prefs.theme(app))
        assertEquals("Dunkel", settings.findViewById<TextView>(R.id.theme_value).text.toString())
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode())
    }

    @Test fun designLightAndAutomatic() {
        Prefs.setTheme(app, Appearance.LIGHT)
        Appearance.applyNightMode(app)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.getDefaultNightMode())
        Prefs.setTheme(app, Appearance.AUTO)
        Appearance.applyNightMode(app)
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode())
    }

    /** Until 0.5.0 OLED made the app dark; whoever had it on keeps a dark app after the update. */
    @Test fun oledFromBeforeKeepsTheAppDark() {
        assertEquals(Appearance.AUTO, Prefs.theme(app))
        Prefs.setOled(app, true)
        assertEquals(Appearance.DARK, Prefs.theme(app))
        Appearance.applyNightMode(app)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode())
        // A choice made later wins.
        Prefs.setTheme(app, Appearance.AUTO)
        assertEquals(Appearance.AUTO, Prefs.theme(app))
    }

    @Test fun oledStaysOutOfTheLightDesign() {
        Prefs.setAskedPermissions(app)
        Prefs.setOled(app, true)
        Prefs.setTheme(app, Appearance.LIGHT)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = main.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        assertTrue((root.background as ColorDrawable).color != Color.BLACK)
    }

    @Test fun oledModeMakesTheAppDarkAndBlack() {
        Prefs.setAskedPermissions(app)
        Prefs.setOled(app, true)
        // Making the app dark is AppCompat's part (see designCanBeChosenInTheSettings); here the phone is dark already.
        RuntimeEnvironment.setQualifiers("+night")

        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = main.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        assertEquals(Color.BLACK, (root.background as ColorDrawable).color)
        val uiMode = main.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        assertEquals(Configuration.UI_MODE_NIGHT_YES, uiMode)
    }

    @Test fun withoutOledTheBackgroundIsNotBlack() {
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = main.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        assertTrue((root.background as ColorDrawable).color != Color.BLACK)
    }

    // ---------- Widget ----------

    @Test fun widgetCanBePlacedAndStartsTheRecording() {
        val manager = shadowOf(AppWidgetManager.getInstance(app))
        val id = manager.createWidget(SpeakWidget::class.java, R.layout.widget_speak)
        val view = manager.getViewFor(id)
        assertNotNull(view)
        view.findViewById<View>(android.R.id.background).performClick()
        idleMain()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(RecordActivity::class.java.name, started?.component?.className)
    }
}

/** A home screen that says yes to "add this widget" and then does nothing, as Xiaomi's does without its extra permission. */
@org.robolectric.annotation.Implements(android.appwidget.AppWidgetManager::class)
class SilentHomeScreen : org.robolectric.shadows.ShadowAppWidgetManager() {
    @org.robolectric.annotation.Implementation
    override fun requestPinAppWidget(provider: android.content.ComponentName, extras: android.os.Bundle?, callback: android.app.PendingIntent?): Boolean = true
}
