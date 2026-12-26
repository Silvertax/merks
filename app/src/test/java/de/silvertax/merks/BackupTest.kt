package de.silvertax.merks

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.View
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun backup(): ByteArray = ByteArrayOutputStream().also { Backup.write(app, it) }.toByteArray()

    /** Everything goes into the file and comes back: entries with all they carry, and the settings. */
    @Test fun entriesAndSettingsComeBack() {
        val day = LocalDate.now().plusDays(3)
        val yoga = Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", day.atTime(10, 0), day.atTime(11, 0), false), "Yoga morgen")
        Store.addNote(app, yoga, "Matte mitbringen")
        val bin = Store.save(app, Parsed(Kind.APPOINTMENT, "Mülltonne", day.atStartOfDay(), null, true, Repeat(RepeatUnit.WEEK, 2)), "Mülltonne")
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "Milch kaufen")
        // Taken over from a calendar, a series with an end: where it came from and its last day come back too.
        Store.takeOver(
            app,
            listOf(
                Taken(
                    7, "cal:12", Parsed(Kind.APPOINTMENT, "Kurs", day.atTime(18, 0), null, false, Repeat(RepeatUnit.WEEK, 1, day.plusWeeks(5))),
                    "Raum 1",
                ) to "Kalender",
            ),
        )
        Db(app).setDone(bin.id, true)
        Prefs.setAccent(app, Appearance.RED)
        Prefs.setTheme(app, Appearance.DARK)
        Prefs.setSpeechPause(app, 0L)
        Prefs.setApiKey(app, "sk-geheim")
        val before = Db(app).all()

        val file = backup()
        // The AI key stays out of the file.
        assertFalse(String(file).contains("sk-geheim"))

        // A fresh start: other entries, other settings.
        for (e in Db(app).all()) Db(app).delete(e.id)
        Store.save(app, Parsed(Kind.NOTE, "Etwas anderes", null, null, false), "Etwas anderes")
        Prefs.setAccent(app, Appearance.TEAL)
        Prefs.setTheme(app, Appearance.LIGHT)
        Prefs.setApiKey(app, "sk-neu")

        val content = Backup.read(ByteArrayInputStream(file))!!
        assertEquals(4, content.entries.size)
        Backup.restore(app, content)
        val after = Db(app).all()
        fun strip(list: List<Entry>) = list.map { it.copy(id = 0, calendarEventId = null) }.sortedBy { it.title }
        assertEquals(strip(before), strip(after))
        assertEquals("Matte mitbringen", after.single { it.title == "Yoga" }.note)
        assertTrue(after.single { it.title == "Mülltonne" }.done)
        val course = after.single { it.title == "Kurs" }
        assertEquals("cal:12", course.source)
        assertEquals(day.plusWeeks(5), course.repeat?.until)
        assertEquals(Appearance.RED, Prefs.accent(app))
        assertEquals(Appearance.DARK, Prefs.theme(app))
        assertTrue(Prefs.waitsForTap(app))
        // The key on this phone stays as it is.
        assertEquals("sk-neu", Prefs.apiKey(app))
    }

    /** A link to an event in the phone's calendar only comes back when that event is there: never to a stranger's. */
    @Test fun calendarLinksFromElsewhereAreDropped() {
        val e = Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", LocalDate.now().plusDays(1).atTime(9, 0), null, false), "Yoga")
        Db(app).replace(e.copy(calendarEventId = 4711))
        val content = Backup.read(ByteArrayInputStream(backup()))!!
        assertEquals(4711L, content.entries.single().calendarEventId)
        // The calendar is not allowed yet: nothing to compare with, and nothing that could be changed there.
        Backup.restore(app, content)
        assertFalse(Links.sure(app))
        // Allowed now: number 4711 is no appointment here, or someone else's.
        PhoneCalendar.onPhone()
        CalendarSync.run(app)
        assertTrue(Links.sure(app))
        assertNull(Db(app).all().single().calendarEventId)
        assertNull(Db(app).all().single().calendarState)
    }

    /** On this phone the links stay; one whose number belongs to something else now is dropped or found again. */
    @Test fun calendarLinksStayOnlyWhereTheyFit() {
        val phone = PhoneCalendar.onPhone()
        val day = LocalDate.now().plusDays(5)
        val yoga = Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", day.atTime(9, 0), null, false), "Yoga gesagt")
        val chor = Store.save(app, Parsed(Kind.APPOINTMENT, "Chor", day.atTime(19, 0), null, false), "Chor gesagt")
        val file = Backup.read(ByteArrayInputStream(backup()))!!
        Backup.restore(app, file)
        fun linkOf(title: String) = Db(app).all().single { it.title == title }.calendarEventId
        assertEquals(yoga.calendarEventId, linkOf("Yoga"))

        // A new phone: the same number is a stranger's appointment there, and Merks's own has another one.
        phone.change(yoga.calendarEventId!!) { put(android.provider.CalendarContract.Events.TITLE, "Omas Termin") }
        val synced = phone.add("Yoga", yoga.start!!) { put(android.provider.CalendarContract.Events.DESCRIPTION, "Yoga gesagt") }
        phone.drop(chor.calendarEventId!!)
        Backup.restore(app, file)
        assertEquals(synced, linkOf("Yoga"))
        assertNull(linkOf("Chor"))
        assertTrue(Prefs.searchLinks(app) > System.currentTimeMillis())
        // The stranger's stays as it was.
        assertTrue("Omas Termin" in phone.titles())
    }

    /** Written at home, read on holiday: the birthday stays on its day, the alarm at its hour, the visit at its moment. */
    @Test fun anotherTimeZoneMovesNoDay() {
        val home = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Berlin"))
            val day = LocalDate.now().plusDays(20)
            Store.save(app, Parsed(Kind.APPOINTMENT, "Geburtstag Mia", day.atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
            Store.save(app, Parsed(Kind.REMINDER, "Tabletten", day.atTime(8, 0), null, false), "x")
            val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", day.atTime(10, 0), null, false), "x")
            val file = Backup.read(ByteArrayInputStream(backup()))!!
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Atlantic/Canary"))
            Backup.restore(app, file)
            val all = Db(app).all().associateBy { it.title }
            fun local(ms: Long?) = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms!!), java.time.ZoneId.systemDefault())
            assertEquals(day.atStartOfDay(), local(all["Geburtstag Mia"]!!.start))
            assertEquals(day.atTime(8, 0), local(all["Tabletten"]!!.start))
            assertEquals(visit.start, all["Zahnarzt"]!!.start)
        } finally {
            java.util.TimeZone.setDefault(home)
        }
    }

    /** Only added: what is here stays, with its settings, and nothing comes twice. */
    @Test fun aBackupCanJustBeAdded() {
        val day = LocalDate.now().plusDays(3)
        Store.save(app, Parsed(Kind.APPOINTMENT, "Yoga", day.atTime(10, 0), null, false), "x")
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "x")
        Prefs.setAccent(app, Appearance.RED)
        val file = Backup.read(ByteArrayInputStream(backup()))!!
        Db(app).all().first { it.kind == Kind.NOTE }.let { Db(app).delete(it.id) }
        Store.save(app, Parsed(Kind.APPOINTMENT, "Friseur", day.atTime(12, 0), null, false), "x")
        Prefs.setAccent(app, Appearance.TEAL)
        assertEquals(1, Backup.add(app, file))
        assertEquals(listOf("Friseur", "Milch kaufen", "Yoga"), Db(app).all().map { it.title }.sorted())
        assertEquals(Appearance.TEAL, Prefs.accent(app))
        assertEquals(0, Backup.add(app, file))
        // It reminds as well.
        val alarms = shadowOf(app.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager)
        assertEquals(2, alarms.scheduledAlarms.size)
    }

    /** "Für andere Apps sichtbar" comes along only where its calendar can be made. */
    @Test fun theOwnCalendarIsMadeAgainOrOff() {
        Prefs.setOwnCalendar(app, true)
        Prefs.setShowToOthers(app, true)
        val file = Backup.read(ByteArrayInputStream(backup()))!!
        assertEquals(true, file.settings["show_to_others"])
        Prefs.setShowToOthers(app, false)
        // No permission for the calendar on this phone yet.
        Backup.restore(app, file)
        assertTrue(Prefs.ownCalendar(app))
        assertFalse(Prefs.showToOthers(app))
        PhoneCalendar.onPhone()
        Backup.restore(app, file)
        assertTrue(Prefs.showToOthers(app))
        assertNotNull(MerksCalendar.find(app))
    }

    /** Something goes wrong half way: everything is as it was. */
    @Test fun allOrNothing() {
        Store.save(app, Parsed(Kind.NOTE, "Milch kaufen", null, null, false), "x")
        val before = Db(app).all()
        val broken = runCatching {
            Db(app).batch {
                for (e in Db(app).all()) Db(app).delete(e.id)
                error("no room left")
            }
        }
        assertTrue(broken.isFailure)
        assertEquals(before, Db(app).all())
    }

    /** A backup written by 0.26.1, without anything newer: all of it comes back, and what rang then does not ring again. */
    @Test fun aBackupFromBeforeComesBack() {
        val now = System.currentTimeMillis()
        val hour = 60 * 60 * 1000L
        val day = LocalDate.now().plusDays(4).atTime(10, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val file = """
            {"app":"merks","format":1,"version":"0.26.1","saved":${now - hour},
             "entries":[
              {"kind":"APPOINTMENT","title":"Zahnarzt","raw":"Zahnarzt","start":$day,"allDay":false,"created":${now - 90 * hour},"done":false,"calendarEventId":12},
              {"kind":"REMINDER","title":"Tabletten","raw":"Tabletten","start":${now - 51 * hour},"allDay":false,"created":${now - 80 * hour},"done":false,"repeatUnit":"DAY","repeatEvery":1},
              {"kind":"NOTE","title":"Milch","raw":"Milch","allDay":false,"created":${now - 70 * hour},"done":false}],
             "settings":{"accent":"red","own_calendar":true,"pause":"long"}}
        """.trimIndent()
        val content = Backup.read(ByteArrayInputStream(file.toByteArray()))!!
        assertEquals(3, content.entries.size)
        Prefs.remindersSince(app, now - 1000 * hour)
        Backup.restore(app, content)
        assertEquals(setOf("Zahnarzt", "Tabletten", "Milch"), Db(app).all().map { it.title }.toSet())
        assertEquals(Appearance.RED, Prefs.accent(app))
        assertTrue(Prefs.ownCalendar(app))
        assertEquals(6000L, Prefs.speechPause(app))
        // Three hours ago the pills rang on the phone that wrote the backup.
        assertEquals(0, Scheduler.catchUp(app))
        assertNotNull(Plan.nextTrigger(Db(app).all().single { it.title == "Tabletten" }, now, Prefs.leads(app), java.time.ZoneId.systemDefault()))
    }

    @Test fun otherFilesAreNoBackup() {
        assertNull(Backup.read(ByteArrayInputStream("{\"app\":\"other\"}".toByteArray())))
        assertNull(Backup.read(ByteArrayInputStream("not json".toByteArray())))
        assertNull(Backup.read(ByteArrayInputStream(ByteArray(0))))
    }

    /** The buttons in the settings ask the phone where to save, and which file to read. */
    @Test fun settingsOfferBackupAndRestore() {
        val settings = settings(SettingsActivity.Page.BACKUP)
        settings.findViewById<View>(R.id.backup_save).performClick()
        val save = shadowOf(settings).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, save.action)
        assertEquals("Merks-Sicherung-${LocalDate.now()}.json", save.getStringExtra(Intent.EXTRA_TITLE))
        settings.findViewById<View>(R.id.backup_restore).performClick()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, shadowOf(settings).nextStartedActivityForResult.intent.action)
        assertNotNull(Uri.EMPTY)
    }

    /** With something in Merks already it asks which of the two it is to be, and says what each does; else it is a plain question. */
    @Test fun restoringAsksWhatIsToBecomeOfTheRest() {
        Store.save(app, Parsed(Kind.NOTE, "Milch", null, null, false), "Milch")
        val file = java.io.File(app.cacheDir, "sicherung.json").also { f -> f.outputStream().use { Backup.write(app, it) } }
        Db(app).all().forEach { Db(app).delete(it.id) }
        val settings = settings(SettingsActivity.Page.BACKUP)
        val askRestore = SettingsActivity::class.java.getDeclaredMethod("askRestore", Uri::class.java).apply { isAccessible = true }
        fun ask(): androidx.appcompat.app.AlertDialog {
            askRestore.invoke(settings, Uri.fromFile(file))
            return org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        }
        fun rows(d: android.app.Dialog): List<SettingRow> {
            fun below(v: View): List<View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { below(g.getChildAt(it)) } } ?: emptyList())
            return below(d.window!!.decorView).filterIsInstance<SettingRow>()
        }
        fun titles() = Db(app).all().map { it.title }.sorted()
        fun waitFor(titles: List<String>) {
            val until = System.currentTimeMillis() + 5000
            while (titles() != titles && System.currentTimeMillis() < until) Thread.sleep(20)
            assertEquals(titles, titles())
        }

        val plain = ask()
        assertTrue(rows(plain).isEmpty())
        assertEquals("Wiederherstellen", plain.getButton(android.content.DialogInterface.BUTTON_POSITIVE).text.toString())
        plain.dismiss()

        Store.save(app, Parsed(Kind.NOTE, "Brot", null, null, false), "Brot")
        val choice = ask()
        assertEquals(listOf("Nur dazunehmen", "Alles ersetzen"), rows(choice).map { it.title.toString() })
        assertEquals(View.GONE, choice.getButton(android.content.DialogInterface.BUTTON_POSITIVE).visibility)
        rows(choice)[0].performClick()
        assertFalse(choice.isShowing)
        waitFor(listOf("Brot", "Milch"))
        rows(ask())[1].performClick()
        waitFor(listOf("Milch"))
    }
}
