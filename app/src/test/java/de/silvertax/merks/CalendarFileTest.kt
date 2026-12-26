package de.silvertax.merks

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.PatternMatcher
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.checkbox.MaterialCheckBox
import de.silvertax.merks.parse.Ahead
import de.silvertax.merks.parse.AiPhotoResult
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.OcrWord
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.RepeatUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Calendar files on every way they come: passed on ("Share"), opened ("Open with") and picked, under all
 * the names other apps have for them, and as odd as some are written. All of it made up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de-rDE-w411dp-h891dp")
class CalendarFileTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val original = PhotoScan.parts
    private val zone = ZoneId.systemDefault()

    /** A calendar file needs neither the recognition nor the AI. */
    private object NoPictures : PhotoScan.Parts {
        override fun load(file: File, maxSide: Int, minSide: Int): Bitmap? = null
        override fun text(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): String = throw AssertionError("read as a picture")
        override fun words(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): List<OcrWord> = throw AssertionError("read as a picture")
        override fun ai(key: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime, zone: ZoneId, screen: Boolean): AiPhotoResult = throw AssertionError("the AI was asked")
        override fun aiText(key: String, model: String, text: String, now: LocalDateTime, zone: ZoneId): AiPhotoResult = throw AssertionError("the AI was asked")
        override fun pages(file: File, dir: File, maxSide: Int, max: Int): List<File> = emptyList()
    }

    @Before fun noPictures() {
        PhotoScan.parts = NoPictures
    }

    @After fun realParts() {
        PhotoScan.parts = original
    }

    private val day = LocalDate.now().plusDays(5)
    private val date = DateTimeFormatter.BASIC_ISO_DATE
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    private fun calendar(vararg events: String) = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + events.joinToString("") + "END:VCALENDAR\r\n"
    private fun event(vararg lines: String) = "BEGIN:VEVENT\r\n" + lines.joinToString("") { "$it\r\n" } + "END:VEVENT\r\n"
    private val dentist get() = event("SUMMARY:Zahnarzt", "DTSTART:${day.atTime(10, 30).format(stamp)}", "DTEND:${day.atTime(11, 0).format(stamp)}")

    private fun offer(name: String, bytes: ByteArray): Uri {
        val uri = Uri.parse("content://com.example.mail.files/$name")
        shadowOf(app.contentResolver).registerInputStream(uri, java.io.ByteArrayInputStream(bytes))
        return uri
    }

    private fun model(a: PhotoActivity) = ViewModelProvider(a)[PhotoModel::class.java]

    private fun wait(a: PhotoActivity): PhotoActivity {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!model(a).busy && model(a).stage != PhotoModel.Stage.READING && model(a).stage != PhotoModel.Stage.SAVING) return a
            Thread.sleep(25)
        }
        throw AssertionError("timed out")
    }

    private fun open(intent: Intent): PhotoActivity = wait(Robolectric.buildActivity(PhotoActivity::class.java, intent.setClass(app, PhotoActivity::class.java)).setup().get())
    private fun share(type: String, vararg uris: Uri): Intent =
        if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.toList()))

    private fun view(type: String?, uri: Uri): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
    private fun words(a: Activity, id: Int) = a.findViewById<TextView>(id).text.toString()
    private fun visible(a: Activity, id: Int) = a.findViewById<View>(id).isShown
    private fun titles(a: PhotoActivity) = model(a).dates.map { it.title ?: model(a).find!!.title }

    /** Whether Android offers Merks for [intent], as in the lists behind "Share" and "Open with". */
    private fun offered(intent: Intent): Boolean {
        return app.packageManager.queryIntentActivities(intent, 0).any { it.activityInfo.name == PhotoActivity::class.java.name }
    }

    // ---------- Being there to be chosen ----------

    private val names = listOf(
        "text/calendar", "text/x-vcalendar", "text/x-vCalendar", "text/vcalendar", "text/ical", "text/ics",
        "application/ics", "application/x-ics", "application/ical", "application/calendar", "application/icalendar",
    )

    @Test fun merksIsOfferedForCalendarFilesUnderAllTheirNames() {
        val file = Uri.parse("content://com.example.mail.files/7")
        // An app that does not know what it has passes it on as "some data".
        for (type in names + "application/octet-stream") {
            assertTrue("share $type", offered(share(type, file)))
            assertTrue("share several $type", offered(share(type, file, Uri.parse("content://com.example.mail.files/8"))))
        }
        for (type in names) assertTrue("open $type", offered(view(type, file)))
        // Several files of different kinds at once.
        assertTrue(offered(share("*/*", file, Uri.parse("content://com.example.mail.files/8"))))
        // As before.
        assertTrue(offered(share("image/jpeg", file)))
        assertTrue(offered(share("application/pdf", file)))
        assertTrue(offered(share("text/plain", file)))
    }

    /** Where the type says nothing, or something else, the name of the file does. */
    @Test fun merksIsOfferedByTheNameOfTheFile() {
        fun at(path: String) = Uri.parse("content://com.android.externalstorage.documents/document/" + Uri.encode(path))
        val called = listOf(
            "primary:Download/termin.ics", "primary:Download/Termin am 24.12.2026.ics", "primary:Download/ABFALL.ICS", "primary:Download/kalender.ical", "primary:Download/termin.vcs",
            "raw:/storage/emulated/0/Android/media/com.example.chat/Chat Documents/Einladung.ics",
        )
        for (path in called) for (type in listOf("application/octet-stream", "text/plain", "application/x-unknown")) {
            assertTrue("$path as $type", offered(view(type, at(path))))
        }
        assertTrue(offered(view(null, at("primary:Download/termin.ics"))))
        // Nothing to do with Merks: other files stay with the apps for them.
        for (path in listOf("primary:Download/film.bin", "primary:Download/musik.mp3", "primary:Download/notizen.txt", "primary:ics/brief.docx", "primary:Download/termin.ics.zip")) {
            assertFalse(path, offered(view("application/octet-stream", at(path))))
            assertFalse(path, offered(view("text/plain", at(path))))
        }
        assertFalse(offered(view("image/jpeg", at("primary:DCIM/bild.jpg"))))
    }

    /** Before Android 12 the endings are not understood, but the patterns are: they have to do for names with dots. */
    @Test fun onOlderPhonesTheNameIsRecognisedByPatterns() {
        val filters = shadowOf(app.packageManager).getIntentFiltersForActivity(ComponentName(app, PhotoActivity::class.java))
        val patterns = filters.flatMap { f -> (0 until f.countDataPaths()).map { f.getDataPath(it) } }.filter { it.type == PatternMatcher.PATTERN_SIMPLE_GLOB }
        fun fits(path: String) = patterns.any { it.match(path) }
        assertTrue(fits("/document/primary:Download/termin.ics"))
        assertTrue(fits("/document/primary:Download/Termin am 24.12.2026.ics"))
        assertTrue(fits("/document/raw:/storage/emulated/0/Android/media/com.example.chat/v1.2/Einladung.ics"))
        assertFalse(fits("/document/primary:Download/brief.pdf"))
    }

    @Test fun thePickerShowsCalendarFilesUnderAllTheirNames() {
        val activity = Robolectric.buildActivity(PhotoActivity::class.java, PhotoActivity.pickIntent(app)).setup().get()
        val asked = shadowOf(activity).peekNextStartedActivityForResult().intent
        val shown = asked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.toList()
        // As Android's picker compares them; a type can carry more than its name.
        fun shows(type: String) = shown.any { it == type || it.endsWith("/*") && type.startsWith(it.dropLast(1)) }
        for (type in names + listOf("application/octet-stream", "text/calendar; charset=utf-8", "application/zip", "text/plain", "image/png", "application/pdf")) assertTrue(type, shows(type))
        // The phone's songs and films stay out of the list.
        assertFalse(shows("video/mp4"))
        assertFalse(shows("audio/mpeg"))
    }

    // ---------- Read, whatever it is called ----------

    @Test fun aFileThatIsOnlySomeDataIsReadAsWhatItIs() {
        for (intent in listOf(share("application/octet-stream", offer("1", calendar(dentist).toByteArray())), view("text/x-vCalendar", offer("2", calendar(dentist).toByteArray())))) {
            val a = open(intent)
            assertEquals(PhotoModel.Stage.REVIEW, model(a).stage)
            assertEquals("Zahnarzt", a.findViewById<EditText>(R.id.photo_title).text.toString())
            assertEquals("10:30–11:00 Uhr", a.findViewById<LinearLayout>(R.id.dates).getChildAt(0).findViewById<TextView>(R.id.date_time).text.toString())
        }
    }

    /** Some leave out the outermost lines, or begin with others: it was searched for dates like a letter, and none was found. */
    @Test fun aFileWithoutTheUsualBeginningIsACalendarToo() {
        assertEquals(listOf("Zahnarzt"), titles(open(view("text/calendar", offer("a.ics", dentist.toByteArray())))))
        assertEquals(listOf("Zahnarzt"), titles(open(view("text/calendar", offer("b.ics", ("Content-Type: text/calendar\r\n\r\n" + calendar(dentist)).toByteArray())))))
        // Passed on as a text rather than a file.
        assertEquals(listOf("Zahnarzt"), titles(open(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, calendar(dentist)))))
    }

    /** Written by older programs, or by Windows; and cut after 75 bytes in the middle of a letter. */
    @Test fun theLettersComeOutRight() {
        val text = calendar(event("SUMMARY:Müll: Gelbe Säcke", "LOCATION:Großenhainer Straße", "DTSTART;VALUE=DATE:${date.format(day)}"))
        val folded = text.toByteArray().let { b ->
            // The "ü" is two bytes in UTF-8.
            val cut = text.substringBefore("ü").toByteArray().size + 1
            b.copyOfRange(0, cut) + "\r\n ".toByteArray() + b.copyOfRange(cut, b.size)
        }
        val ways = mapOf(
            "utf-8" to text.toByteArray(), "windows" to text.toByteArray(charset("windows-1252")), "utf-16" to text.toByteArray(Charsets.UTF_16),
            "utf-16 without its mark" to text.toByteArray(Charsets.UTF_16LE), "folded" to folded, "old mac" to text.replace("\r\n", "\r").toByteArray(),
        )
        for ((way, bytes) in ways) {
            val a = open(share("application/octet-stream", offer(way.replace(' ', '_'), bytes)))
            assertEquals(way, PhotoModel.Stage.REVIEW, model(a).stage)
            assertEquals(way, "Müll: Gelbe Säcke", model(a).find!!.title)
            assertEquals(way, "Großenhainer Straße", model(a).find!!.note)
        }
        // A plain text as Windows wrote it.
        val note = open(share("application/octet-stream", offer("brief.txt", "Terminbestätigung\nIhr Termin für die Prüfung: ${day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))} um 9:15 Uhr".toByteArray(charset("windows-1252")))))
        assertEquals(LocalTime.of(9, 15), model(note).dates.single().time)
        assertTrue(model(note).find!!.text, model(note).find!!.text.contains("für die Prüfung"))
    }

    /** Google hands out one's calendars packed into an archive, one file for each. */
    @Test fun anArchiveWithCalendarsInIt() {
        val packed = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                fun put(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
                put("Privat.ics", calendar(dentist))
                put("lies mich.txt", "Am ${day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))} ist nichts.")
                put("Verein_group.calendar.google.com.ics", calendar(event("SUMMARY:Chorprobe", "DTSTART:${day.atTime(19, 0).format(stamp)}")))
            }
        }.toByteArray()
        val a = open(share("application/octet-stream", offer("kalender.zip", packed)))
        assertEquals(listOf("Zahnarzt", "Chorprobe"), titles(a))
        assertEquals(emptyList<String>(), File(app.cacheDir, PhotoActivity.IMPORT_DIR).list().orEmpty().toList())
    }

    @Test fun severalInvitationsAtOnce() {
        val uris = (0 until 8).map { i -> offer("$i.ics", calendar(event("SUMMARY:Kurs ${i + 1}", "DTSTART:${day.plusDays(i.toLong()).atTime(18, 0).format(stamp)}")).toByteArray()) }
        val a = open(share("text/calendar", *uris.toTypedArray()))
        assertEquals((1..8).map { "Kurs $it" }, titles(a))
        a.findViewById<View>(R.id.save).performClick()
        wait(a)
        assertEquals(8, Db(app).all().size)
    }

    // ---------- When it reminds ----------

    private fun alarm(trigger: String) = arrayOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:Erinnerung", "TRIGGER:$trigger", "END:VALARM")
    private fun remindRow(a: Activity) = if (a.findViewById<View>(R.id.review_remind).isShown) words(a, R.id.review_remind_text) else null
    private val nineOnTheDay = Ahead.on(0, 9 * 60)

    /** The lot drawn for the presents, as an app sends it: on its day at nine, not when Merks usually would. */
    @Test fun theReminderComesAlong() {
        val gift = calendar(event("SUMMARY:Geschenk für Anna besorgen", "DTSTART;VALUE=DATE:${date.format(day)}", *alarm("PT9H")))
        val a = open(share("text/calendar", offer("los.ics", gift.toByteArray())).putExtra(Intent.EXTRA_TEXT, "Hallo, hier ist dein Los als Termin."))
        assertEquals("Am Tag selbst um 09:00 Uhr", remindRow(a))
        assertTrue(a.findViewById<CompoundButton>(R.id.review_remind_on).isChecked)
        a.findViewById<View>(R.id.save).performClick()
        wait(a)
        val e = Db(app).all().single()
        assertEquals(listOf(nineOnTheDay), e.remind)
        assertEquals(day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), Plan.nextTrigger(e, System.currentTimeMillis(), Prefs.reminding(app), zone))
        assertEquals("Erinnert am Tag selbst um 09:00 Uhr", Format.leads(app, e.remind, e.allDay))
        // The form shows it as it is, can add others to it, and keeps it when something else is changed.
        val form = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get()
        assertEquals(listOf("Am Tag selbst um 09:00 Uhr"), form.reminders())
        form.findViewById<View>(R.id.add_remind).performClick()
        val choices = (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).listView
        val names = (0 until choices.adapter.count).map { choices.adapter.getItem(it).toString().replace('\u00A0', ' ') }
        assertEquals(listOf("1 Tag vorher", "Am Vorabend um 18 Uhr", "Am Tag selbst um 08:00 Uhr", "Am Tag selbst um 09:00 Uhr"), names.takeLast(4))
        // And a backup.
        val file = ByteArrayOutputStream().also { Backup.write(app, it) }.toByteArray()
        assertEquals(listOf(nineOnTheDay), Backup.read(file.inputStream())!!.entries.single().remind)
    }

    /** Switched off, Merks reminds as the settings say. */
    @Test fun theReminderCanBeLeftOut() {
        val a = open(view("text/calendar", offer("a.ics", calendar(event("SUMMARY:Zahnarzt", "DTSTART:${day.atTime(10, 30).format(stamp)}", *alarm("-PT45M"), *alarm("-P1D"))).toByteArray())))
        assertEquals("1 Tag vorher, 45 Minuten vorher", remindRow(a))
        a.findViewById<View>(R.id.review_remind).performClick()
        assertEquals("Aus. Merks erinnert wie in den Einstellungen.", remindRow(a))
        // Also after Android ended the app meanwhile.
        val state = android.os.Bundle().also { model(a).save(it) }
        val b = Robolectric.buildActivity(PhotoActivity::class.java).setup(state).get()
        assertFalse(b.findViewById<CompoundButton>(R.id.review_remind_on).isChecked)
        assertEquals(listOf(Ahead.DAY, 45), model(b).dates.single().remind)
        // Android itself brings the text back.
        b.findViewById<EditText>(R.id.photo_title).setText("Zahnarzt")
        b.findViewById<View>(R.id.save).performClick()
        wait(b)
        assertNull(Db(app).all().single().remind)
    }

    @Test fun severalWithRemindersOfTheirOwn() {
        fun event(i: Int, vararg more: String) = event("UID:$i", "SUMMARY:Termin $i", "DTSTART:${day.plusDays(i.toLong()).atTime(10, 0).format(stamp)}", *more)
        fun shown(vararg events: String) = remindRow(open(view("text/calendar", offer("m${events.size}${events.sumOf { it.length }}.ics", calendar(*events).toByteArray()))))
        assertEquals("30 Minuten vorher", shown(event(1, *alarm("-PT30M")), event(2, *alarm("-PT30M"))))
        assertEquals("Bei 2 Terminen: 30 Minuten vorher", shown(event(1, *alarm("-PT30M")), event(2, *alarm("-PT30M")), event(3)))
        assertEquals("Bei 1 Termin: 30 Minuten vorher", shown(event(1, *alarm("-PT30M")), event(2)))
        assertEquals("Bei 2 Terminen, jeweils wie in der Datei", shown(event(1, *alarm("-PT30M")), event(2, *alarm("-PT10M")), event(3)))
        // Nothing said, nothing to switch.
        assertNull(shown(event(1), event(2)))
        // Many under one name have one line, which says the time they all have, however they remind.
        val many = (1..30).map { i -> event("UID:$i", "SUMMARY:${if (i % 2 == 0) "Chor" else "Turnen"}", "DTSTART:${day.plusDays(i.toLong()).atTime(10, 0).format(stamp)}", *alarm("-PT${i}M")) }
        val g = open(view("text/calendar", offer("viele.ics", calendar(*many.toTypedArray()).toByteArray())))
        val line = g.findViewById<LinearLayout>(R.id.dates).getChildAt(0)
        assertEquals("15 Termine", line.findViewById<TextView>(R.id.date_day).text.toString())
        assertTrue(line.findViewById<TextView>(R.id.date_time).text.endsWith(" · 10:00 Uhr"))
        assertEquals("Bei 30 Terminen, jeweils wie in der Datei", remindRow(g))
        // Kept as a note, there is nothing to remind of.
        val a = open(view("text/calendar", offer("n.ics", calendar(event(1, *alarm("-PT30M"))).toByteArray())))
        a.findViewById<View>(R.id.review_as_note).performClick()
        assertNull(remindRow(a))
        a.findViewById<View>(R.id.review_as_note).performClick()
        assertEquals("30 Minuten vorher", remindRow(a))
    }

    // ---------- Nothing to take from it ----------

    @Test fun aCalendarWithNothingToComeSaysSo() {
        val gone = calendar(*(1..3).map { event("SUMMARY:Kurs", "DTSTART:${LocalDate.now().minusDays(20L * it).atTime(18, 0).format(stamp)}") }.toTypedArray())
        val a = open(view("text/calendar", offer("alt.ics", gone.toByteArray())))
        assertEquals(PhotoModel.Stage.NOTHING, model(a).stage)
        assertEquals("Nichts, was noch kommt", words(a, R.id.status))
        assertEquals("Alle 3 Termine in dieser Kalenderdatei sind schon vorbei oder abgesagt.", words(a, R.id.detail))
        // And for one: over since an hour, or called off.
        val off = open(view("text/calendar", offer("ab.ics", calendar(event("SUMMARY:Kurs", "STATUS:CANCELLED", "DTSTART:${day.atTime(18, 0).format(stamp)}")).toByteArray())))
        assertEquals("Der Termin in dieser Kalenderdatei ist schon vorbei oder abgesagt.", words(off, R.id.detail))
        val none = open(view("text/calendar", offer("leer.ics", calendar().toByteArray())))
        assertEquals("In der Kalenderdatei steht kein Termin.", words(none, R.id.status))
        assertEquals("", words(none, R.id.detail))
        // It is still said after Android ended the app meanwhile.
        val state = android.os.Bundle().also { model(a).save(it) }
        assertEquals(3, PhotoModel().apply { restore(state) }.find!!.over)
    }

    /** "Some data" can be anything: what is no picture is not called one. */
    @Test fun anotherKindOfFileIsNamedAsSuch() {
        val song = byteArrayOf(0x49, 0x44, 0x33, 3, 0, 0, 0, 0, 0x1F, 0x76) + ByteArray(300) { (it * 7).toByte() }
        val letter = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("word/document.xml")); it.write("<w/>".toByteArray()) } }.toByteArray()
        for ((name, bytes) in mapOf("lied.mp3" to song, "brief.docx" to letter)) {
            val a = open(share("application/octet-stream", offer(name, bytes)))
            assertEquals(name, PhotoModel.Stage.FAILED, model(a).stage)
            assertEquals("Diese Art von Datei kann Merks nicht lesen.", words(a, R.id.status))
            assertEquals("Merks liest Bilder, PDFs, Texte und Kalenderdateien (.ics).", words(a, R.id.detail))
            assertEquals("Andere Datei wählen", a.findViewById<Button>(R.id.retake).text.toString())
        }
        // A picture that is damaged is still one.
        val picture = open(share("image/jpeg", offer("bild.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 1))))
        assertEquals("Das Foto ließ sich nicht öffnen.", words(picture, R.id.status))
        // One that Merks may not read at all.
        val locked = open(view("text/calendar", Uri.parse("content://com.example.mail.files/gesperrt.ics")))
        assertEquals("Die Datei ließ sich nicht öffnen.", words(locked, R.id.status))
        assertEquals("Speichere sie auf dem Handy und wähle sie dann hier aus.", words(locked, R.id.detail))
    }

    // ---------- Where it is opened from ----------

    /** Another file while the last one is still on the screen. */
    @Test fun aSecondFileTakesThePlaceOfTheFirst() {
        val controller = Robolectric.buildActivity(PhotoActivity::class.java, view("text/calendar", offer("1.ics", calendar().toByteArray()))).setup()
        val a = wait(controller.get())
        assertEquals("In der Kalenderdatei steht kein Termin.", words(a, R.id.status))
        controller.newIntent(view("text/calendar", offer("2.ics", calendar(dentist).toByteArray())))
        wait(a)
        assertEquals(PhotoModel.Stage.REVIEW, model(a).stage)
        assertEquals("Zahnarzt", a.findViewById<EditText>(R.id.photo_title).text.toString())
        assertTrue(visible(a, R.id.review))
        // Not mixed with what the first one still brings: two right after each other.
        controller.newIntent(view("text/calendar", offer("3.ics", calendar(event("SUMMARY:Friseur", "DTSTART:${day.atTime(9, 0).format(stamp)}")).toByteArray())))
        controller.newIntent(view("text/calendar", offer("4.ics", calendar(event("SUMMARY:Optiker", "DTSTART:${day.atTime(9, 0).format(stamp)}")).toByteArray())))
        wait(a)
        assertEquals(listOf("Optiker"), titles(a))
        assertEquals("Optiker", a.findViewById<EditText>(R.id.photo_title).text.toString())
    }

    private fun picked(taking: Taking, ics: String): PhotoActivity {
        val a = Robolectric.buildActivity(PhotoActivity::class.java, PhotoActivity.pickIntent(app).putExtra(Taking.EXTRA, taking.name)).setup().get()
        val asked = shadowOf(a).peekNextStartedActivityForResult()
        shadowOf(a).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(offer("datei.ics", ics.toByteArray())))
        return wait(a)
    }

    /** From the notes tab a calendar file became a note without any day in it. */
    @Test fun fromTheNotesTabItIsStillAboutDates() {
        val a = picked(Taking.NOTE, calendar(dentist))
        assertEquals(PhotoModel.Stage.REVIEW, model(a).stage)
        assertEquals(LocalTime.of(10, 30), model(a).dates.single().time)
        // As a note, if that is what was meant.
        assertTrue(visible(a, R.id.review_as_note))
    }

    @Test fun fromTheBirthdaysTabAlsoASingleOne() {
        val a = picked(Taking.BIRTHDAY, calendar(event("SUMMARY:Anna Beispiel", "DTSTART;VALUE=DATE:${date.format(day)}", "RRULE:FREQ=YEARLY", *alarm("PT9H"))))
        val d = model(a).dates.single()
        assertEquals("Geburtstag Anna Beispiel", d.title)
        // Birthdays remind at the times they have in the settings.
        assertNull(d.remind)
        assertEquals(day, d.day)
        assertEquals(RepeatUnit.YEAR, d.repeat!!.unit)
        val two = picked(Taking.BIRTHDAY, calendar(event("SUMMARY:Anna hat Geburtstag", "DTSTART;VALUE=DATE:${date.format(day)}"), event("SUMMARY:Ben", "DTSTART;VALUE=DATE:${date.format(day.plusDays(3))}")))
        assertEquals(2, model(two).dates.size)
    }

    /** For those who look for it in the settings. */
    @Test fun theSettingsOpenOneToo() {
        val a = settings(SettingsActivity.Page.CALENDAR)
        assertEquals("Kalenderdatei öffnen", a.row(R.id.row_calendar_file).title.toString())
        a.findViewById<View>(R.id.row_calendar_file).performClick()
        val next = shadowOf(a).nextStartedActivity
        assertEquals(PhotoActivity::class.java.name, next.component!!.className)
        assertEquals(PhotoActivity.pickIntent(app).action, next.action)
    }

    /** A whole calendar of one's own: all of it, or only a few. The list is there at once and grows in lots. */
    @Test fun aWholeCalendarToChooseFrom() {
        Store.save(app, Parsed(Kind.APPOINTMENT, "Treffen 3", day.plusDays(3).atTime(9, 0), null, false), "x")
        val many = calendar(*(0 until 90).map { event("UID:$it", "SUMMARY:Treffen $it", "DTSTART:${day.plusDays(it.toLong()).atTime(9, 0).format(stamp)}") }.toTypedArray())
        val a = open(view("text/calendar", offer("alles.ics", many.toByteArray())))
        val rows = a.findViewById<LinearLayout>(R.id.dates)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(90, rows.childCount)
        val all = a.findViewById<MaterialCheckBox>(R.id.pick_all)
        assertTrue(all.isShown)
        assertEquals("Alle auswählen", all.text.toString())
        // One is in Merks already: all others are ticked, and that counts as all.
        assertEquals(89, model(a).dates.count { it.chosen })
        assertEquals(MaterialCheckBox.STATE_CHECKED, all.checkedState)
        // None, and then the two that are wanted.
        all.performClick()
        assertEquals(0, model(a).dates.count { it.chosen })
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(90, rows.childCount)
        for (i in listOf(0, 80)) rows.getChildAt(i).findViewById<View>(R.id.date_row).performClick()
        assertEquals(listOf("Treffen 0", "Treffen 80"), model(a).dates.filter { it.chosen }.map { it.title })
        assertEquals(MaterialCheckBox.STATE_INDETERMINATE, all.checkedState)
        a.findViewById<View>(R.id.save).performClick()
        wait(a)
        assertEquals(setOf("Treffen 0", "Treffen 3", "Treffen 80"), Db(app).all().map { it.title }.toSet())
        // Turned round, all of it is there at once, so that the page can go back to where it was.
        val c = open(view("text/calendar", offer("alles3.ics", many.toByteArray())))
        val state = android.os.Bundle().also { model(c).save(it) }
        assertEquals(90, Robolectric.buildActivity(PhotoActivity::class.java).setup(state).get().findViewById<LinearLayout>(R.id.dates).childCount)
        // From "some" to all again; and a short list needs no such thing.
        val b = open(view("text/calendar", offer("alles2.ics", many.toByteArray())))
        b.findViewById<LinearLayout>(R.id.dates).getChildAt(5).findViewById<View>(R.id.date_row).performClick()
        b.findViewById<View>(R.id.pick_all).performClick()
        assertEquals(87, model(b).dates.count { it.chosen })
        assertFalse(open(view("text/calendar", offer("zwei.ics", calendar(dentist, event("SUMMARY:Friseur", "DTSTART:${day.atTime(9, 0).format(stamp)}")).toByteArray()))).findViewById<View>(R.id.pick_all).isShown)
        // Nor do two kinds with many dates each, also when one of them is opened.
        val bins = calendar(*(0 until 40).map { event("SUMMARY:${if (it % 2 == 0) "Restabfall" else "Papier"}", "DTSTART;VALUE=DATE:${date.format(day.plusDays(it * 7L))}") }.toTypedArray())
        val d = open(view("text/calendar", offer("abfall.ics", bins.toByteArray())))
        d.findViewById<LinearLayout>(R.id.dates).getChildAt(0).findViewById<View>(R.id.date_change).performClick()
        assertEquals(22, d.findViewById<LinearLayout>(R.id.dates).childCount)
        assertFalse(visible(d, R.id.pick_all))
    }

    /** Left alone while something else is on the screen: a whole year must fit in what Android keeps of an app. */
    @Test fun aWholeCalendarDoesNotBurstWhatAndroidKeeps() {
        val long = "Bitte an die Unterlagen denken und zehn Minuten eher da sein, der Eingang ist im Hof hinter dem Haus, dort klingeln und warten. ".repeat(3)
        val many = calendar(*(0 until 400).map { i ->
            event("UID:$i", "SUMMARY:Termin Nummer $i mit einem längeren Namen, wie ihn Kalender haben", "LOCATION:Hauptstraße $i\\, 12345 Musterstadt", "DESCRIPTION:$long", "DTSTART:${day.plusDays(i.toLong()).atTime(9, 0).format(stamp)}")
        }.toTypedArray())
        val a = open(view("text/calendar", offer("alles.ics", many.toByteArray())))
        assertEquals(300, model(a).dates.size)
        val kept = android.os.Bundle().also { model(a).save(it) }
        val parcel = android.os.Parcel.obtain()
        parcel.writeBundle(kept)
        assertTrue("" + parcel.dataSize(), parcel.dataSize() < 100_000)
        parcel.recycle()
        assertEquals(model(a).dates, PhotoModel().apply { restore(kept) }.dates)
    }
}
