package de.silvertax.merks

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.CalendarContract
import android.provider.MediaStore
import android.view.View
import android.widget.CheckBox
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import de.silvertax.merks.parse.AiError
import de.silvertax.merks.parse.AiPhotoResult
import de.silvertax.merks.parse.AiProblem
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.OcrWord
import de.silvertax.merks.parse.PhotoDate
import de.silvertax.merks.parse.PhotoFind
import de.silvertax.merks.parse.PlanSheet
import org.junit.After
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
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields

/**
 * The way from the photo button to the calendar, in a simulated Android. The camera, the text
 * recognition and the AI are stand-ins: the camera writes a few bytes, the recognition "reads" a
 * given text, the AI answers what the test says.
 */
@RunWith(RobolectricTestRunner::class)
class PhotoFlowTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val original = PhotoScan.parts
    private val zone = ZoneId.systemDefault()

    private fun waitFor(condition: () -> Boolean) {
        // By the clock: a busy build server can take seconds for what takes milliseconds here.
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(25)
        }
        throw AssertionError("timed out")
    }

    @After fun realParts() {
        PhotoScan.parts = original
        freshFolders()
    }

    /** FileProvider remembers its folders for good; here every test has a cache folder of its own. */
    @org.junit.Before fun freshFolders() {
        org.robolectric.util.ReflectionHelpers
            .getStaticField<MutableMap<String, Any>>(androidx.core.content.FileProvider::class.java, "sCache").clear()
    }

    /** Stand-ins for the picture, the text recognition, the AI and the pages of a PDF. */
    private class Parts(
        var first: String = "",
        var second: String = "",
        var ai: AiPhotoResult? = null,
        var opens: Boolean = true,
        var reads: Boolean = true,
        /** What each page of a PDF "says"; the recognition reads a page's own words. */
        var pdfPages: List<String> = emptyList(),
        /** The words with their places, as read word by word. */
        var words: List<OcrWord> = emptyList(),
        /** What the photo says once it is turned upright, when it was saved lying on its side. */
        var sideways: String? = null,
        /** The bars of the screen, for a picture as large as the screen. */
        var bars: Pair<Float, Float>? = null,
        /** The colour of the whole picture. */
        var colour: Int? = null,
    ) : PhotoScan.Parts {
        val passes = mutableListOf<Int>()
        var wordReads = 0
        var asked = 0

        /** How many pictures the AI got, whether it was told they show the screen, and the text it was asked about. */
        var pictures = 0
        var askedScreen = false
        var askedText: String? = null

        /** The size and the first pixel of each picture read. */
        val read = mutableListOf<Triple<Int, Int, Int>>()
        private val opened = java.util.IdentityHashMap<Bitmap, File>()

        override fun load(file: File, maxSide: Int, minSide: Int): Bitmap? =
            if (opens) Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).also { b -> colour?.let { b.eraseColor(it) }; opened[b] = file } else null

        override fun text(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): String {
            if (!reads) throw UnsatisfiedLinkError("no tesseract here")
            passes += pass
            read += Triple(picture.width, picture.height, picture.getPixel(0, 0))
            val page = opened[picture]?.name?.let { Regex("page(\\d+)\\.png").matchEntire(it) }?.groupValues?.get(1)?.toInt()
            if (page != null) return pdfPages[page - 1]
            if (sideways != null && picture.width < picture.height) return sideways!!
            return if (pass == 1) first else second
        }

        override fun words(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): List<OcrWord> {
            if (!reads) throw UnsatisfiedLinkError("no tesseract here")
            wordReads++
            return if (pass == 1) words else emptyList()
        }

        override fun ai(key: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime, zone: ZoneId, screen: Boolean): AiPhotoResult {
            asked++
            pictures = jpegs.size
            askedScreen = screen
            return ai ?: AiPhotoResult(null, AiError(AiProblem.NO_CONNECTION, detail = "offline"))
        }

        override fun aiText(key: String, model: String, text: String, now: LocalDateTime, zone: ZoneId): AiPhotoResult {
            asked++
            askedText = text
            return ai ?: AiPhotoResult(null, AiError(AiProblem.NO_CONNECTION, detail = "offline"))
        }

        override fun pages(file: File, dir: File, maxSide: Int, max: Int): List<File> =
            pdfPages.take(max).indices.map { i -> File(dir, "page${i + 1}.png").apply { writeBytes(byteArrayOf(1, 2, 3)) } }

        override fun screenBars(ctx: Context, file: File): Pair<Float, Float>? = bars
    }

    private val day = LocalDate.now().plusDays(5)
    private val dotted = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    private val card get() =
        """
        Zahnarztpraxis Dr. med. dent. Anna Neupert
        Meißner Str. 12 - 01445 Radebeul . Tel. 0351 830 12 34
        \hr nächster Termin:
        Mo, ${day.format(dotted)} um 10:30 Uhr
        Bitte bringen Sie Ihre Versichertenkarte mit.
        Bei Verhinderung bitte 24 Stunden vorher absagen.
        """.trimIndent()

    private val shot get() = File(app.cacheDir, "photo/shot.jpg")
    private fun model(a: PhotoActivity) = ViewModelProvider(a)[PhotoModel::class.java]
    private fun status(a: Activity) = a.findViewById<TextView>(R.id.status).text.toString()
    private fun visible(a: Activity, id: Int) = a.findViewById<View>(id).visibility == View.VISIBLE

    private fun fakeCalendar(): AppSmokeTest.FakeCalendar {
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        return Robolectric.setupContentProvider(AppSmokeTest.FakeCalendar::class.java, CalendarContract.AUTHORITY)
    }

    /** Opens the photo screen, lets the camera take a photo and waits until it has been read. */
    private fun photograph(parts: Parts, intent: android.content.Intent? = null): PhotoActivity {
        PhotoScan.parts = parts
        val activity = Robolectric.buildActivity(PhotoActivity::class.java, intent).setup().get()
        val asked = shadowOf(activity).peekNextStartedActivityForResult()
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, asked.intent.action)
        // Said outright: from Android 18 on the system no longer allows it by itself.
        val may = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        assertEquals(may, asked.intent.flags and may)
        @Suppress("DEPRECATION")
        val out = asked.intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
        assertEquals("content://de.silvertax.merks.files/photo/shot.jpg", out.toString())
        shot.writeBytes(byteArrayOf(1, 2, 3))
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, null)
        waitFor { !model(activity).busy && model(activity).stage != PhotoModel.Stage.READING }
        return activity
    }

    private fun rows(a: Activity) = a.findViewById<LinearLayout>(R.id.dates)
    private fun row(a: Activity, i: Int) = rows(a).getChildAt(i)

    @Test fun aPhotoOfACardBecomesAnAppointment() {
        val calendar = fakeCalendar()
        val parts = Parts(first = card)
        val activity = photograph(parts)

        // The photo is gone as soon as it was read.
        assertFalse(shot.exists())
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertTrue(visible(activity, R.id.review))
        assertEquals(listOf(1), parts.passes)
        assertEquals(0, parts.asked)
        assertEquals("Das habe ich gefunden. Bitte kurz prüfen:", activity.findViewById<TextView>(R.id.review_label).text.toString())
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals("Bitte bringen Sie Ihre Versichertenkarte mit.", activity.findViewById<EditText>(R.id.photo_note).text.toString())
        assertEquals(1, rows(activity).childCount)
        assertEquals(Format.dayText(activity, day), row(activity, 0).findViewById<TextView>(R.id.date_day).text.toString())
        assertEquals("10:30 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        // One date: nothing to tick.
        assertEquals(View.GONE, row(activity, 0).findViewById<View>(R.id.date_pick).visibility)
        assertFalse(visible(activity, R.id.source_hint))

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }

        val e = Db(app).all().single()
        assertEquals(Kind.APPOINTMENT, e.kind)
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", e.title)
        assertEquals(day.atTime(10, 30).atZone(zone).toInstant().toEpochMilli(), e.start)
        assertFalse(e.allDay)
        assertEquals("Bitte bringen Sie Ihre Versichertenkarte mit.", e.note)
        // Only the line with the date stays, marked as read from a photo; not the whole card.
        assertEquals("📷 Mo, ${day.format(dotted)} um 10:30 Uhr", e.raw)
        val event = calendar.inserted.single()
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", event.getAsString(CalendarContract.Events.TITLE))
        assertEquals(
            "Bitte bringen Sie Ihre Versichertenkarte mit.\n\n📷 Mo, ${day.format(dotted)} um 10:30 Uhr",
            event.getAsString(CalendarContract.Events.DESCRIPTION),
        )

        assertEquals("Termin im Kalender eingetragen", status(activity))
        assertTrue(visible(activity, R.id.done))
        assertTrue(visible(activity, R.id.undo))
        activity.findViewById<View>(R.id.done).performClick()
        assertTrue(activity.isFinishing)
    }

    @Test fun titleAndNoteCanBeChangedBeforeSaving() {
        fakeCalendar()
        val activity = photograph(Parts(first = card))
        activity.findViewById<EditText>(R.id.photo_title).setText("Zahnarzt")
        activity.findViewById<EditText>(R.id.photo_note).setText("")
        // Another day and time, as with the pickers.
        activity.picked(0, day.plusDays(1), LocalTime.of(8, 0))
        assertEquals("08:00 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals("Zahnarzt", e.title)
        assertNull(e.note)
        assertEquals(day.plusDays(1).atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), e.start)
    }

    @Test fun anEmptyTitleIsNotSaved() {
        val activity = photograph(Parts(first = card))
        activity.findViewById<EditText>(R.id.photo_title).setText(" ")
        activity.findViewById<View>(R.id.save).performClick()
        assertTrue(visible(activity, R.id.photo_title_missing))
        assertEquals("Bitte einen Text eingeben.", activity.findViewById<TextView>(R.id.photo_title_missing).text.toString())
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertTrue(Db(app).all().isEmpty())
    }

    @Test fun severalDatesAreTickedOneByOne() {
        fakeCalendar()
        val (a, b, c) = listOf(3L, 5L, 8L).map { LocalDate.now().plusDays(it) }
        val treatments = "Physiotherapie Lößnitz\nIhre Termine\n" +
            listOf(a, b, c).joinToString("\n") { it.format(dotted) + " 08:15 Uhr" }
        val activity = photograph(Parts(first = treatments))
        assertEquals("3 Termine gefunden. Was angehakt ist, wird eingetragen:", activity.findViewById<TextView>(R.id.review_label).text.toString())
        assertEquals(3, rows(activity).childCount)
        val second = row(activity, 1).findViewById<CheckBox>(R.id.date_pick)
        assertEquals(View.VISIBLE, second.visibility)
        assertTrue(second.isChecked)
        second.performClick()
        assertFalse(model(activity).dates[1].chosen)

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val saved = Db(app).all().sortedBy { it.start }
        assertEquals(listOf(a, c), saved.map { java.time.Instant.ofEpochMilli(it.start!!).atZone(zone).toLocalDate() })
        assertTrue(saved.all { it.title == "Physiotherapie Lößnitz" })
        assertEquals("2 Termine eingetragen", status(activity))

        // "Undo" takes both out again, from the app and from the calendar.
        activity.findViewById<View>(R.id.undo).performClick()
        assertTrue(Db(app).all().isEmpty())
        assertTrue(activity.isFinishing)
    }

    @Test fun nothingTickedIsNotSaved() {
        val (a, b) = listOf(3L, 5L).map { LocalDate.now().plusDays(it) }
        val activity = photograph(Parts(first = "Termine:\n${a.format(dotted)} 9:00 Uhr\n${b.format(dotted)} 9:00 Uhr"))
        row(activity, 0).findViewById<CheckBox>(R.id.date_pick).performClick()
        row(activity, 1).findViewById<CheckBox>(R.id.date_pick).performClick()
        activity.findViewById<View>(R.id.save).performClick()
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertTrue(Db(app).all().isEmpty())
    }

    /** Taken flat over the table, the photo was saved lying on its side: only scraps upright, so it is turned. */
    @Test fun aPhotoLyingOnItsSideIsTurnedAndRead() {
        fakeCalendar()
        val scraps = "| ; ~ ii ,. 1 -\n=: E 3 n) Se\n© F 5 ; za"
        val parts = Parts(first = scraps, second = scraps, sideways = card)
        val activity = photograph(parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals(day, model(activity).dates.single().day)
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        // Upright as a page and in columns, then turned a quarter: there it is.
        assertEquals(listOf(1, 2, 1), parts.passes)
        // Words without a date upright are not turned: the photo stands right, there is just no date.
        val plain = Parts(first = "Friseur Haarscharf\nWaschen, Schneiden, Föhnen\nPreise ab sofort gültig", sideways = card)
        photograph(plain)
        assertEquals(listOf(1, 2), plain.passes)
    }

    @Test fun withoutADateTheDateCanBeChosenByHand() {
        fakeCalendar()
        val parts = Parts(first = "Friseur Haarscharf\nWaschen, Schneiden", second = "Friseur Haarscharf")
        val activity = photograph(parts)
        // Read twice, the second time looking for columns, before giving up.
        assertEquals(listOf(1, 2), parts.passes)
        assertEquals(PhotoModel.Stage.NOTHING, model(activity).stage)
        assertEquals("Kein Datum gefunden", status(activity))
        assertTrue(activity.findViewById<TextView>(R.id.detail).text.toString().contains("Handschrift kann das Handy ohne KI kaum lesen."))
        assertTrue(visible(activity, R.id.retake))
        assertTrue(visible(activity, R.id.by_hand))
        assertTrue(visible(activity, R.id.show_text))

        activity.findViewById<View>(R.id.show_text).performClick()
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertEquals("Friseur Haarscharf\nWaschen, Schneiden", dialog.findViewById<TextView>(android.R.id.message)!!.text.toString())
        dialog.dismiss()

        activity.picked(-1, day, LocalTime.of(14, 0))
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Friseur Haarscharf", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals(day.atTime(14, 0).atZone(zone).toInstant().toEpochMilli(), e.start)
        assertEquals("📷 Friseur Haarscharf", e.raw)
    }

    @Test fun noTextAtAll() {
        val activity = photograph(Parts(first = "", second = " "))
        assertEquals("Kein Text zu erkennen", status(activity))
        assertFalse(visible(activity, R.id.show_text))
    }

    @Test fun theAiReadsThePhotoWhenAKeyIsSet() {
        fakeCalendar()
        Prefs.setApiKey(app, "sk-ant-test")
        val parts = Parts(
            first = card,
            ai = AiPhotoResult(
                PhotoFind("Zahnarzt Dr. Neupert", "Versichertenkarte mitbringen", listOf(PhotoDate(day, LocalTime.of(10, 30), source = "23.11. 10:30")), byAi = true),
                null,
            ),
        )
        val activity = photograph(parts)
        assertEquals(1, parts.asked)
        // No need for the phone to read as well.
        assertTrue(parts.passes.isEmpty())
        assertTrue(Prefs.aiOk(app))
        assertEquals("Zahnarzt Dr. Neupert", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals("Von der KI gelesen.", activity.findViewById<TextView>(R.id.source_hint).text.toString())
        assertFalse(visible(activity, R.id.review_show_text))
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        assertEquals("📷 23.11. 10:30", Db(app).all().single().raw)
    }

    @Test fun withoutConnectionThePhoneReadsItself() {
        Prefs.setApiKey(app, "sk-ant-test")
        val parts = Parts(first = card)
        val activity = photograph(parts)
        assertEquals(1, parts.asked)
        assertEquals(listOf(1), parts.passes)
        assertFalse(Prefs.aiOk(app))
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Die KI war nicht erreichbar, das Handy hat selbst gelesen.", activity.findViewById<TextView>(R.id.source_hint).text.toString())
    }

    @Test fun whenTheAiSeesNoDateThePhoneHasALook() {
        Prefs.setApiKey(app, "sk-ant-test")
        val parts = Parts(first = card, ai = AiPhotoResult(PhotoFind("Zahnarzt", null, emptyList(), byAi = true), null))
        val activity = photograph(parts)
        assertEquals(listOf(1), parts.passes)
        assertEquals(1, model(activity).dates.size)
        assertFalse(visible(activity, R.id.source_hint))
    }

    @Test fun cameraClosedWithoutAPhoto() {
        PhotoScan.parts = Parts(first = card)
        val activity = Robolectric.buildActivity(PhotoActivity::class.java).setup().get()
        val asked = shadowOf(activity).peekNextStartedActivityForResult()
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        assertTrue(activity.isFinishing)
        assertTrue(Db(app).all().isEmpty())
    }

    @Test fun aPhotoThatCannotBeOpenedIsDeletedAnyway() {
        val activity = photograph(Parts(opens = false))
        assertFalse(shot.exists())
        assertEquals(PhotoModel.Stage.FAILED, model(activity).stage)
        assertEquals("Das Foto ließ sich nicht öffnen.", status(activity))
        assertTrue(visible(activity, R.id.retake))
    }

    @Test fun aPhoneWithoutTextRecognitionSaysSo() {
        val activity = photograph(Parts(first = card, reads = false))
        assertFalse(shot.exists())
        assertEquals("Das Lesen von Text klappt auf diesem Handy leider nicht.", status(activity))
    }

    @Test fun noCameraApp() {
        shadowOf(app).checkActivities(true)
        PhotoScan.parts = Parts(first = card)
        val activity = Robolectric.buildActivity(PhotoActivity::class.java).setup().get()
        assertEquals("Keine Kamera-App gefunden.", status(activity))
        assertTrue(visible(activity, R.id.done))
        assertFalse(visible(activity, R.id.retake))
    }

    /** Low on memory, Android ends the app while the camera is open; the photo still arrives. */
    @Test fun aRestartWhileTheCameraIsOpenLosesNothing() {
        fakeCalendar()
        PhotoScan.parts = Parts(first = card)
        val first = Robolectric.buildActivity(PhotoActivity::class.java).setup()
        val asked = shadowOf(first.get()).nextStartedActivityForResult
        val state = Bundle()
        first.pause().stop().saveInstanceState(state).destroy()
        shot.writeBytes(byteArrayOf(1, 2, 3))

        val second = Robolectric.buildActivity(PhotoActivity::class.java).setup(state)
        val activity = second.get()
        // The camera is not opened a second time: its photo is on the way.
        assertNull(shadowOf(activity).peekNextStartedActivityForResult())
        shadowOf(activity).callOnActivityResult(asked.requestCode, Activity.RESULT_OK, null)
        waitFor { model(activity).stage == PhotoModel.Stage.REVIEW }
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertFalse(shot.exists())
    }

    /** What was typed and ticked survives a restart while checking, e.g. after a look at the calendar. */
    @Test fun aRestartWhileCheckingKeepsTheChanges() {
        val (a, b) = listOf(3L, 5L).map { LocalDate.now().plusDays(it) }
        val first = Robolectric.buildActivity(PhotoActivity::class.java)
        PhotoScan.parts = Parts(first = "Physiotherapie\n${a.format(dotted)} 9:00 Uhr\n${b.format(dotted)} 9:00 Uhr")
        first.setup()
        val asked = shadowOf(first.get()).nextStartedActivityForResult
        shot.writeBytes(byteArrayOf(1))
        shadowOf(first.get()).receiveResult(asked.intent, Activity.RESULT_OK, null)
        waitFor { model(first.get()).stage == PhotoModel.Stage.REVIEW }
        first.get().findViewById<EditText>(R.id.photo_title).setText("Krankengymnastik")
        row(first.get(), 1).findViewById<CheckBox>(R.id.date_pick).performClick()
        val state = Bundle()
        first.pause().stop().saveInstanceState(state).destroy()

        val again = Robolectric.buildActivity(PhotoActivity::class.java).setup(state).get()
        assertEquals(PhotoModel.Stage.REVIEW, model(again).stage)
        assertNull(shadowOf(again).peekNextStartedActivityForResult())
        assertEquals("Krankengymnastik", again.findViewById<EditText>(R.id.photo_title).text.toString())
        assertTrue(row(again, 0).findViewById<CheckBox>(R.id.date_pick).isChecked)
        assertFalse(row(again, 1).findViewById<CheckBox>(R.id.date_pick).isChecked)
    }

    @Test fun mainScreenHasThePhotoButton() {
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val button = main.findViewById<TextView>(R.id.photo)
        assertEquals("Foto", button.text.toString())
        assertEquals("Termin fotografieren", button.contentDescription.toString())
        button.performClick()
        assertEquals(PhotoActivity::class.java.name, shadowOf(main).nextStartedActivity.component?.className)
    }

    @Test fun theListSaysWhereAnEntryCameFrom() {
        Prefs.setAskedPermissions(app)
        val photo = Store.save(app, PhotoDate(day, LocalTime.of(9, 0)).toParsed("Zahnarzt"), Store.PHOTO_MARK + "Di 24.11. 09:00 Uhr")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        val text = dialog.findViewById<TextView>(R.id.entry_about)!!.text.toString() + "\n\n" + dialog.findViewById<TextView>(R.id.entry_source)!!.text.toString()
        assertTrue(text, text.endsWith("Vom Foto gelesen: „Di 24.11. 09:00 Uhr“"))
        assertEquals("Zahnarzt", photo.title)
    }

    @Test fun thePhotoWidgetOpensTheCamera() {
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        val id = widgets.createWidget(PhotoWidget::class.java, R.layout.widget_photo)
        val view = widgets.getViewFor(id)
        // The simulation draws the smallest shape, the camera without a label; the description names it.
        assertEquals("Foto", view.findViewById<View>(android.R.id.background).contentDescription?.toString())
        val icon = view.findViewById<android.widget.ImageView>(R.id.widget_icon)
        assertEquals(R.drawable.w_photo_glyph, shadowOf(icon.drawable).createdFromResId)
        view.findViewById<View>(android.R.id.background).performClick()
        assertEquals(PhotoActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
    }

    /** A weekly plan read by the AI: each entry with its own title and room, the marked ones ticked. */
    @Test fun aWeeklyPlanBecomesAppointmentsWithTheirOwnTitles() {
        fakeCalendar()
        Prefs.setApiKey(app, "sk-ant-test")
        val plan = PhotoFind(
            "Kursplan Familienzentrum",
            null,
            listOf(
                PhotoDate(day, LocalTime.of(7, 30), title = "Frühsport", detail = "Saal 1"),
                PhotoDate(day, LocalTime.of(9, 0), LocalTime.of(10, 0), title = "Töpfern", detail = "Raum 12", chosen = false),
                PhotoDate(day.plusDays(1), LocalTime.of(13, 30), title = "Chor"),
            ),
            byAi = true,
        )
        val activity = photograph(Parts(first = card, ai = AiPhotoResult(plan, null)))
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        // Every entry has its own title, so there is no common one to fill in.
        assertEquals(View.GONE, activity.findViewById<View>(R.id.photo_title).visibility)
        assertEquals("Frühsport", row(activity, 0).findViewById<TextView>(R.id.date_title).text.toString())
        assertEquals("07:30 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        assertEquals("Saal 1", row(activity, 0).findViewById<TextView>(R.id.date_detail).text.toString())
        // Only what is marked on the plan is listed; a button brings the rest.
        assertEquals(2, rows(activity).childCount)
        assertEquals("Chor", row(activity, 1).findViewById<TextView>(R.id.date_title).text.toString())
        assertEquals("2 markierte Termine auf dem Plan gefunden. Was angehakt ist, wird eingetragen:", activity.findViewById<TextView>(R.id.review_label).text.toString())
        val more = activity.findViewById<TextView>(R.id.more_dates)
        assertEquals(View.VISIBLE, more.visibility)
        assertEquals("1 weiteren Termin zeigen", more.text.toString())
        more.performClick()
        assertEquals(View.GONE, more.visibility)
        // The marked ones stay on top; the other one follows under a heading of its own, without a tick.
        assertEquals(4, rows(activity).childCount)
        assertEquals(listOf("Frühsport", "Chor"), (0..1).map { row(activity, it).findViewById<TextView>(R.id.date_title).text.toString() })
        assertEquals("Sonstiges, nicht markiert", (row(activity, 2) as TextView).text.toString())
        assertEquals("Töpfern", row(activity, 3).findViewById<TextView>(R.id.date_title).text.toString())
        assertFalse(row(activity, 3).findViewById<CheckBox>(R.id.date_pick).isChecked)
        assertEquals(View.GONE, row(activity, 1).findViewById<View>(R.id.date_detail).visibility)
        // Ticked after all, it stays where it is.
        row(activity, 3).findViewById<CheckBox>(R.id.date_pick).isChecked = true
        assertTrue(model(activity).dates[1].chosen)
        row(activity, 3).findViewById<CheckBox>(R.id.date_pick).isChecked = false
        // Why one is not ticked: it was not marked on the plan.
        assertEquals(
            "3 Termine gefunden. Angehakt ist, was auf dem Plan markiert ist. Eingetragen wird, was angehakt ist:",
            activity.findViewById<TextView>(R.id.review_label).text.toString(),
        )

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val saved = Db(app).all().sortedBy { it.start }
        assertEquals(listOf("Frühsport", "Chor"), saved.map { it.title })
        // The room goes into the entry's note.
        assertEquals("Saal 1", saved[0].note)
        assertNull(saved[1].note)
    }

    /** A long plan the AI read with everything ticked: the phone looks for the highlighter itself. */
    @Test fun aPlanTheAiTickedCompletelyIsCheckedForMarksByThePhone() {
        Prefs.setApiKey(app, "sk-ant-test")
        val dates = (0 until 8).map { PhotoDate(day.plusDays(it.toLong()), LocalTime.of(9, 0), title = "Kurs $it") }
        val parts = Parts(first = card, ai = AiPhotoResult(PhotoFind("Kursplan", null, dates, byAi = true), null), words = PlanSheet.courses().words)
        val activity = photograph(parts)
        assertEquals(2, parts.wordReads)
        assertEquals(8, model(activity).dates.size)
        // A short list, or one with ticks of the AI's own, is left alone.
        val few = Parts(first = card, ai = AiPhotoResult(PhotoFind("Kursplan", null, dates.take(3), byAi = true), null))
        photograph(few)
        assertEquals(0, few.wordReads)
        val own = Parts(first = card, ai = AiPhotoResult(PhotoFind("Kursplan", null, dates.mapIndexed { i, d -> d.copy(chosen = i % 2 == 0) }, byAi = true), null))
        photograph(own)
        assertEquals(0, own.wordReads)
    }

    @Test fun aWeeklyPlanIsReadColumnByColumnWithoutAi() {
        fakeCalendar()
        val next = LocalDate.now().plusWeeks(1)
        val week = next.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val sheet = PlanSheet.courses(week = "KW $week")
        // Read as one text, the columns run into each other; the days show it is a plan.
        val parts = Parts(first = "Kursplan Familienzentrum Lindenhof KW $week\nMontag Dienstag Mittwoch Donnerstag Freitag\n07:45 Frühsport 08:30 Offene Werkstatt 07:45 Frühsport", words = sheet.words)
        val activity = photograph(parts)
        // Read as a page once, then word by word twice.
        assertEquals(2, parts.wordReads)
        assertEquals(listOf(1), parts.passes)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        val dates = model(activity).dates
        assertEquals(14, dates.size)
        val monday = next.with(DayOfWeek.MONDAY)
        assertEquals(PhotoDate(monday, LocalTime.of(7, 45), source = "07:45 Frühsport Turnhalle", title = "Frühsport", detail = "Turnhalle"), dates[0])
        assertEquals(View.GONE, activity.findViewById<View>(R.id.photo_title).visibility)
        // Nothing is marked, so nothing is folded away.
        assertEquals(View.GONE, activity.findViewById<View>(R.id.more_dates).visibility)
        assertEquals("Töpfern", row(activity, 1).findViewById<TextView>(R.id.date_title).text.toString())
        assertEquals("Werkraum", row(activity, 1).findViewById<TextView>(R.id.date_detail).text.toString())
        assertEquals("14 Termine gefunden. Was angehakt ist, wird eingetragen:", activity.findViewById<TextView>(R.id.review_label).text.toString())

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val saved = Db(app).all().sortedBy { it.start }
        assertEquals(14, saved.size)
        assertEquals("Frühsport", saved[0].title)
        assertEquals("Turnhalle", saved[0].note)
    }

    @Test fun whatLooksLikeAPlanAndIsNoneIsReadAsUsual() {
        val parts = Parts(first = "Montag Dienstag Mittwoch geschlossen\n$card")
        val activity = photograph(parts)
        assertEquals(2, parts.wordReads)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals(listOf(day), model(activity).dates.map { it.day })
    }

    // ---------- From elsewhere: passed on from another app, or picked ----------

    /** A file another app hands over, as WhatsApp's "Share" does, served by its content provider. */
    private fun offer(name: String, bytes: ByteArray): Uri {
        val uri = Uri.parse("content://com.example.chat.files/$name")
        shadowOf(app.contentResolver).registerInputStream(uri, java.io.ByteArrayInputStream(bytes))
        return uri
    }

    private val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 0x4A, 0x46)

    /** Opens the photo screen as another app's "Share" or "Open with" does, and waits until it has read. */
    private fun passOn(intent: Intent, parts: Parts): PhotoActivity {
        PhotoScan.parts = parts
        val activity = Robolectric.buildActivity(PhotoActivity::class.java, intent).setup().get()
        waitFor { !model(activity).busy && model(activity).stage != PhotoModel.Stage.READING }
        return activity
    }

    /** The name of the screen, read out when it opens; on top it stands where there is room for it beside "Save". */
    private fun name(a: Activity) = a.title.toString()
    private fun toolbar(a: Activity) = a.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
    private fun imports() = File(app.cacheDir, PhotoActivity.IMPORT_DIR).list().orEmpty().toList()

    @Test fun aPictureSharedFromAnotherAppIsReadLikeAPhoto() {
        fakeCalendar()
        val parts = Parts(first = card)
        val uri = offer("IMG-20261116-WA0006.jpg", jpegBytes)
        val activity = passOn(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri), parts)
        // No camera: what was passed on is read, and the copy of it is gone afterwards.
        assertNull(shadowOf(activity).peekNextStartedActivityForResult())
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals(emptyList<String>(), imports())
        assertEquals("Termin aus Datei", name(activity))
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals("10:30 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        // Trying again picks another file rather than opening the camera.
        assertEquals("Andere Datei wählen", activity.findViewById<TextView>(R.id.review_retake_text).text.toString())

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals(day.atTime(10, 30).atZone(zone).toInstant().toEpochMilli(), e.start)
        assertEquals("📄 Mo, ${day.format(dotted)} um 10:30 Uhr", e.raw)
    }

    /** A letter as a PDF: its pages are read together, the title on the first, the dates on the second. */
    @Test fun thePagesOfAPdfAreReadTogether() {
        val later = day.plusDays(7)
        val parts = Parts(pdfPages = listOf("Praxis für Physiotherapie Lößnitz\nIhre Behandlungstermine", "${day.format(dotted)} 9:00 Uhr\n${later.format(dotted)} 9:00 Uhr"))
        val pdf = offer("Termine.pdf", "%PDF-1.7\n1 0 obj".toByteArray())
        val activity = passOn(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, pdf), parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals(listOf(day, later), model(activity).dates.map { it.day })
        assertEquals(emptyList<String>(), imports())

        // With the AI, both pages go in one request.
        Prefs.setApiKey(app, "sk-ant-test")
        val ai = Parts(pdfPages = parts.pdfPages, ai = AiPhotoResult(PhotoFind("Physiotherapie", null, listOf(PhotoDate(day, LocalTime.of(9, 0))), byAi = true), null))
        passOn(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, offer("Termine2.pdf", "%PDF-1.7\n".toByteArray())), ai)
        assertEquals(1, ai.asked)
        assertEquals(2, ai.pictures)
    }

    /** A booking confirmation's calendar file: taken over exactly, nothing is guessed. */
    @Test fun aCalendarFileIsTakenOverExactly() {
        fakeCalendar()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nSUMMARY:Zahnarzt Dr. Neupert\r\n" +
            "DTSTART:${day.atTime(10, 30).format(stamp)}\r\nDTEND:${day.atTime(11, 0).format(stamp)}\r\nLOCATION:Meißner Str. 12\\, Radebeul\r\n" +
            "END:VEVENT\r\nEND:VCALENDAR\r\n"
        val parts = Parts()
        val activity = passOn(Intent(Intent.ACTION_VIEW).setDataAndType(offer("termin.ics", ics.toByteArray()), "text/calendar"), parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertTrue(parts.passes.isEmpty())
        assertEquals(0, parts.asked)
        assertEquals("Zahnarzt Dr. Neupert", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals("Meißner Str. 12, Radebeul", activity.findViewById<EditText>(R.id.photo_note).text.toString())
        assertEquals("10:30–11:00 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals(day.atTime(10, 30).atZone(zone).toInstant().toEpochMilli(), e.start)
        assertEquals(day.atTime(11, 0).atZone(zone).toInstant().toEpochMilli(), e.end)
        assertEquals("📄 Zahnarzt Dr. Neupert, Meißner Str. 12, Radebeul", e.raw)
    }

    /**
     * A year of refuse collections (made up), as the town's web site hands it out: a hundred dates, each an
     * event of its own. One row for each kind, to be left out as a whole or by single dates.
     */
    @Test fun aYearOfRefuseCollections() {
        val calendar = PhoneCalendar.onPhone()
        val from = LocalDate.now().plusDays(3)
        val names = listOf("Restabfall", "Gelbe Tonne", "Blaue Tonne", "Bioabfall")
        val ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + (0 until 104).joinToString("") { i ->
            "BEGIN:VEVENT\r\nUID:$i@example.org\r\nSUMMARY:${names[i % 4]}\r\nDTSTART;VALUE=DATE:${from.plusDays(i * 3L).format(DateTimeFormatter.BASIC_ISO_DATE)}\r\nLOCATION:Musterstadt\r\nEND:VEVENT\r\n"
        } + "END:VCALENDAR\r\n"
        fun open() = passOn(Intent(Intent.ACTION_VIEW).setDataAndType(offer("abfall.ics", ics.toByteArray()), "text/calendar"), Parts())
        val activity = open()
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals(104, model(activity).dates.size)
        assertTrue(activity.findViewById<TextView>(R.id.review_label).text.startsWith("104 Termine gefunden"))
        // Four rows, not a hundred.
        assertEquals(4, rows(activity).childCount)
        fun line(i: Int, id: Int) = row(activity, i).findViewById<TextView>(id).text.toString()
        assertEquals(names, (0..3).map { line(it, R.id.date_title) })
        assertEquals("26 Termine", line(0, R.id.date_day))
        assertEquals(Format.span(activity, from, from.plusDays(300)), line(0, R.id.date_time))
        // No blue bin here: out with one tap.
        row(activity, 2).findViewById<View>(R.id.date_row).performClick()
        assertEquals(78, model(activity).dates.count { it.chosen })
        // Opened, each date of it can be left out by itself; the kind then shows that some are missing.
        row(activity, 0).findViewById<View>(R.id.date_change).performClick()
        assertEquals(4 + 26, rows(activity).childCount)
        assertEquals("Einzelne Termine ausblenden", row(activity, 0).findViewById<View>(R.id.date_change).contentDescription)
        row(activity, 1).findViewById<CheckBox>(R.id.date_pick).performClick()
        val whole = row(activity, 0).findViewById<com.google.android.material.checkbox.MaterialCheckBox>(R.id.date_pick)
        assertEquals(com.google.android.material.checkbox.MaterialCheckBox.STATE_INDETERMINATE, whole.checkedState)
        assertEquals(77, model(activity).dates.count { it.chosen })
        // Turned round meanwhile, it looks the same.
        val state = Bundle()
        model(activity).save(state)
        val again = PhotoModel().apply { restore(state) }
        assertEquals(setOf("Restabfall"), again.open)
        assertEquals(4, again.byName()!!.size)

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        assertEquals("77 Termine eingetragen", status(activity))
        assertEquals("Gelbe Tonne · 26 Termine\nBioabfall · 26 Termine\nRestabfall · 25 Termine", activity.findViewById<TextView>(R.id.detail).text.toString())
        val saved = Db(app).all()
        assertEquals(77, saved.size)
        assertTrue(saved.all { it.allDay && it.note == "Musterstadt" && it.calendarEventId != null && it.calendarState != null })
        assertEquals(77, calendar.events().size)
        // The file opened once more: what is in is known, and only the rest is offered.
        val second = open()
        assertEquals(77, model(second).dates.count { it.known })
        assertEquals("26 davon stehen schon in Merks.", row(second, 1).findViewById<TextView>(R.id.date_hint).text.toString())
        assertFalse(row(second, 1).findViewById<CheckBox>(R.id.date_pick).isChecked)
        assertTrue(row(second, 2).findViewById<CheckBox>(R.id.date_pick).isChecked)

        // Undone, all of it is gone again, in the phone's calendar too.
        activity.findViewById<View>(R.id.undo).performClick()
        waitFor { activity.isFinishing }
        assertEquals(0, Db(app).all().size)
        assertEquals(0, calendar.events().size)
    }

    /** A lesson every week with holidays in between: a series without those days, here and in the phone's calendar. */
    @Test fun aSeriesWithoutTheHolidays() {
        val calendar = PhoneCalendar.onPhone()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val at = day.atTime(17, 0)
        val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:1\r\nSUMMARY:Gitarre\r\nDTSTART:${at.format(stamp)}\r\nDTEND:${at.plusMinutes(45).format(stamp)}\r\nRRULE:FREQ=WEEKLY\r\n" +
            "EXDATE:${at.plusWeeks(2).format(stamp)},${at.plusWeeks(3).format(stamp)}\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val activity = passOn(Intent(Intent.ACTION_VIEW).setDataAndType(offer("kurs.ics", ics.toByteArray()), "text/calendar"), Parts())
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals(listOf(day.plusWeeks(2), day.plusWeeks(3)).map { it.toEpochDay() }, e.without)
        val cancelled = calendar.events().filter { it.getAsInteger(android.provider.CalendarContract.Events.STATUS) == android.provider.CalendarContract.Events.STATUS_CANCELED }
        assertEquals(2, cancelled.size)
        // The calendar and Merks agree: nothing to take over.
        assertFalse(CalendarSync.run(app))
        assertEquals(e, Db(app).all().single())
    }

    @Test fun aMessagePassedOnAsTextIsRead() {
        val text = "Hallo Frau Muster, Ihr nächster Termin ist am ${day.format(dotted)} um 10:30 Uhr. Praxis Dr. Neupert"
        val activity = passOn(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), Parts())
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Termin aus Text", name(activity))
        assertEquals(listOf(day), model(activity).dates.map { it.day })
        assertEquals("10:30 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        // From a text there is no other file to choose.
        assertEquals(View.GONE, activity.findViewById<View>(R.id.review_retake).visibility)
    }

    /** A short message reads like something said, and is understood the same way. */
    @Test fun aShortMessageIsUnderstoodLikeSpeaking() {
        val activity = passOn(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Morgen um 10 Zahnarzt"), Parts())
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Zahnarzt", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals(Format.dayText(activity, LocalDate.now().plusDays(1)), row(activity, 0).findViewById<TextView>(R.id.date_day).text.toString())
        assertEquals("10:00 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
    }

    @Test fun aPictureOrFileCanBePickedFromTheMainScreen() {
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val button = main.findViewById<TextView>(R.id.from_file)
        assertEquals("Datei", button.text.toString())
        assertEquals("Aus Bild oder Datei", button.contentDescription.toString())
        button.performClick()
        val started = shadowOf(main).nextStartedActivity
        assertEquals(PhotoActivity::class.java.name, started.component?.className)

        PhotoScan.parts = Parts(first = card)
        val activity = Robolectric.buildActivity(PhotoActivity::class.java, started).setup().get()
        val asked = shadowOf(activity).peekNextStartedActivityForResult()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.intent.action)
        // Calendar files too as web sites hand them out, as "some data".
        val offered = asked.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.toList()
        assertTrue(offered.toString(), offered.containsAll(listOf("image/*", "application/pdf", "text/calendar", "text/plain", "application/octet-stream")))
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(offer("Brief.jpg", jpegBytes)))
        waitFor { !model(activity).busy && model(activity).stage != PhotoModel.Stage.READING }
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("10:30 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
    }

    @Test fun pickingNothingCloses() {
        PhotoScan.parts = Parts(first = card)
        val activity = Robolectric.buildActivity(PhotoActivity::class.java, Intent(app, PhotoActivity::class.java).putExtra(PhotoActivity.EXTRA_PICK, true)).setup().get()
        val asked = shadowOf(activity).peekNextStartedActivityForResult()
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        assertTrue(activity.isFinishing)
    }

    /** Another app cannot make Merks read its own files, nor plain paths on the phone. */
    @Test fun theAppsOwnFilesAreNotRead() {
        for (uri in listOf(Uri.parse("content://de.silvertax.merks.files/photo/shot.jpg"), Uri.parse("file:///sdcard/Download/brief.jpg"))) {
            val activity = passOn(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri), Parts(first = card))
            assertEquals(PhotoModel.Stage.FAILED, model(activity).stage)
            assertEquals("Die Datei ließ sich nicht öffnen.", status(activity))
        }
    }

    @Test fun theListSaysWhenAnEntryCameFromAFile() {
        Prefs.setAskedPermissions(app)
        Store.save(app, PhotoDate(day, LocalTime.of(9, 0)).toParsed("Zahnarzt"), Store.FILE_MARK + "Zahnarzt Dr. Neupert")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        val text = dialog.findViewById<TextView>(R.id.entry_about)!!.text.toString() + "\n\n" + dialog.findViewById<TextView>(R.id.entry_source)!!.text.toString()
        assertTrue(text, text.endsWith("Aus Datei oder Nachricht übernommen: „Zahnarzt Dr. Neupert“"))
    }

    /** What a chat on the screen says, with the times the messages were sent. */
    private val chat get() =
        """
        Anna
        Heute
        Sehen wir uns am ${day.format(dotted)} um 18:30 im Café? 13:46
        Gern! 13:50
        Nachricht
        """.trimIndent()

    private fun longPress(picture: Bitmap?): Intent =
        Intent(PhotoActivity.ACTION_SCREEN_SEARCH).setClass(app, PhotoActivity::class.java)
            .apply { if (picture != null) putExtra(PhotoActivity.EXTRA_SCREENSHOT, picture) }

    /** The phone hands the long press on the bar to Merks when it is set up so: the photo screen takes it. */
    @Test fun theLongPressOnTheBarCanReachMerks() {
        val found = app.packageManager.queryIntentActivities(
            Intent(PhotoActivity.ACTION_SCREEN_SEARCH).setPackage(app.packageName),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )
        assertEquals(listOf(PhotoActivity::class.java.name), found.map { it.activityInfo.name })
    }

    @Test fun theScreenOfALongPressBecomesAnAppointment() {
        fakeCalendar()
        // Dark mode: turned light before it is read.
        val parts = Parts(first = chat, colour = 0xff0b141a.toInt())
        val activity = passOn(longPress(Bitmap.createBitmap(108, 240, Bitmap.Config.ARGB_8888)), parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Termin vom Bildschirm", name(activity))
        assertEquals(listOf(1), parts.passes)
        assertEquals(0xfff4ebe5.toInt(), parts.read.single().third)
        // Whose chat it is; the time the message was sent is no time to meet.
        assertEquals("Anna", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals(1, rows(activity).childCount)
        assertEquals("18:30 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        // A screen cannot be taken again; the picture is gone once read.
        assertFalse(visible(activity, R.id.review_retake))
        assertEquals(emptyList<String>(), File(app.cacheDir, PhotoActivity.PHOTO_DIR).list().orEmpty().toList())

        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals("Anna", e.title)
        assertEquals(day.atTime(18, 30).atZone(zone).toInstant().toEpochMilli(), e.start)
        assertEquals("📱 Sehen wir uns am ${day.format(dotted)} um 18:30 im Café?", e.raw)

        // The list says where it came from.
        Prefs.setAskedPermissions(app)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = main.findViewById<android.widget.ListView>(R.id.list)
        list.adapter.getView(0, null, list).findViewById<View>(R.id.card).performClick()
        val dialog = ShadowDialog.getLatestDialog() as com.google.android.material.bottomsheet.BottomSheetDialog
        val source = dialog.findViewById<TextView>(R.id.entry_source)!!.text.toString()
        assertEquals("Vom Bildschirm gelesen: „Sehen wir uns am ${day.format(dotted)} um 18:30 im Café?“", source)
    }

    /** A banking app keeps its screen out of pictures: the phone passes on none, and Merks says so. */
    @Test fun aScreenWithoutAPictureSaysWhy() {
        val parts = Parts(first = chat)
        val activity = passOn(longPress(null), parts)
        assertEquals(PhotoModel.Stage.FAILED, model(activity).stage)
        assertTrue(status(activity), status(activity).startsWith("Der Bildschirm ließ sich nicht lesen."))
        assertEquals(emptyList<Int>(), parts.passes)
        // Nothing to take again: only closing.
        assertTrue(visible(activity, R.id.done))
        assertFalse(visible(activity, R.id.retake))
    }

    /** With an AI key the AI is told it sees a screen, not paper. */
    @Test fun theAiKnowsItSeesTheScreen() {
        Prefs.setApiKey(app, "sk-ant-test")
        val parts = Parts(first = chat, ai = AiPhotoResult(PhotoFind("Café mit Anna", null, listOf(PhotoDate(day, LocalTime.of(18, 30)))), null))
        val activity = passOn(longPress(Bitmap.createBitmap(108, 240, Bitmap.Config.ARGB_8888)), parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals(1, parts.asked)
        assertTrue(parts.askedScreen)
        assertEquals("Café mit Anna", activity.findViewById<EditText>(R.id.photo_title).text.toString())
    }

    /** A screenshot shared from the gallery is read as the screen: without its bars, and by the rules for chats. */
    @Test fun aScreenshotSharedIsReadAsTheScreen() {
        val weekday = day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.GERMAN)
        // Said as one speaks: the rules for photos alone find no date in it.
        val parts = Parts(first = "Tom\nHast du am $weekday um 15 Uhr Zeit? 13:46\nKlar 13:47", bars = 0.1f to 0.05f)
        val uri = offer("Screenshot_20261215-135800.png", jpegBytes)
        val activity = passOn(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri), parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        // 30 pixels high: 3 of the status bar and 1 of the navigation bar are cut off.
        assertEquals(40 to 26, parts.read.first().let { it.first to it.second })
        assertEquals("Tom", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        assertEquals("15:00 Uhr", row(activity, 0).findViewById<TextView>(R.id.date_time).text.toString())
        assertEquals(Format.dayText(activity, day), row(activity, 0).findViewById<TextView>(R.id.date_day).text.toString())
        // A photo as large as the screen: read as a photo.
        val photo = passOn(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, offer("IMG-1.png", jpegBytes)), Parts(first = parts.first))
        assertEquals(PhotoModel.Stage.NOTHING, model(photo).stage)
    }

    @Test fun aPictureOfTheScreenLosesItsBarsAndTurnsLight() {
        val dark = Bitmap.createBitmap(20, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff101418.toInt()) }
        for (y in 0 until 10) for (x in 0 until 20) dark.setPixel(x, y, 0xff000000.toInt())
        dark.setPixel(5, 50, 0xffffffff.toInt())
        val ready = PhotoScan.screenReady(dark, 0.1f to 0.05f)
        assertEquals(20 to 85, ready.width to ready.height)
        assertEquals(0xffefebe7.toInt(), ready.getPixel(0, 0))
        assertEquals(0xff000000.toInt(), ready.getPixel(5, 40))
        // Light stays light, and without bars nothing is cut.
        val light = Bitmap.createBitmap(20, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xfff0f0f0.toInt()) }
        val same = PhotoScan.screenReady(light, null)
        assertTrue(same === light)
        assertEquals(0xfff0f0f0.toInt(), same.getPixel(3, 3))
    }

    private fun screenPicture() = Bitmap.createBitmap(108, 240, Bitmap.Config.ARGB_8888)

    /** Merks as the assistant: the picture the system gives it goes to the photo screen and is read. */
    @Test fun theAssistantsPictureIsRead() {
        val parts = Parts(first = chat)
        PhotoScan.parts = parts
        val session = ScreenAssistantSession(app)
        session.onHandleScreenshot(screenPicture())
        val started = shadowOf(app).nextStartedActivity
        assertEquals(PhotoActivity.ACTION_READ_SCREEN, started.action)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val activity = passOn(started, parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Termin vom Bildschirm", name(activity))
        assertEquals("Anna", activity.findViewById<EditText>(R.id.photo_title).text.toString())
        // Handed over once: a second time there is nothing.
        assertEquals(PhotoModel.Stage.FAILED, model(passOn(started, Parts(first = chat))).stage)
    }

    /** Without a picture ("Use screenshot" off, or nothing came in time) the assistant says what to switch on. */
    @Test fun withoutAPictureTheAssistantSaysWhatToSwitchOn() {
        val session = ScreenAssistantSession(app)
        session.onPrepareShow(null, 0)
        session.onShow(null, 0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        val activity = passOn(shadowOf(app).nextStartedActivity, Parts(first = chat))
        assertEquals(PhotoModel.Stage.FAILED, model(activity).stage)
        assertTrue(status(activity), status(activity).contains("„Screenshot verwenden“"))
        // Once only, also when the picture still comes.
        session.onHandleScreenshot(screenPicture())
        assertNull(shadowOf(app).nextStartedActivity)
    }

    /** The accessibility shortcut opens the photo screen with its picture, or says there is none. */
    @Test fun theShortcutsPictureIsRead() {
        val parts = Parts(first = chat)
        ScreenAccess.open(app, screenPicture())
        val activity = passOn(shadowOf(app).nextStartedActivity, parts)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        ScreenAccess.open(app, null)
        val none = passOn(shadowOf(app).nextStartedActivity, parts)
        assertEquals(PhotoModel.Stage.FAILED, model(none).stage)
        assertTrue(status(none), status(none).startsWith("Der Bildschirm ließ sich nicht lesen."))
        assertFalse(status(none).contains("Screenshot verwenden"))
    }

    /** Another app cannot make Merks show a picture meant for the photo screen: it needs the key. */
    @Test fun aPictureIsHandedOverOnlyWithItsKey() {
        val picture = screenPicture()
        val key = ScreenSearch.handOver(picture)
        assertNull(ScreenSearch.take(0L))
        assertNull(ScreenSearch.take(key + 1))
        assertTrue(ScreenSearch.take(key) === picture)
        assertNull(ScreenSearch.take(key))
        val stray = passOn(Intent(PhotoActivity.ACTION_READ_SCREEN).setClass(app, PhotoActivity::class.java).putExtra("screen_key", 42L), Parts(first = chat))
        assertEquals(PhotoModel.Stage.FAILED, model(stray).stage)
    }

    /** Merks offers itself as the assistant, with a session to read the screen and a recognition nobody uses. */
    @Test fun merksCanBeTheAssistant() {
        val pm = app.packageManager
        val service = pm.queryIntentServices(
            Intent(android.service.voice.VoiceInteractionService.SERVICE_INTERFACE).setPackage(app.packageName),
            android.content.pm.PackageManager.GET_META_DATA,
        ).single().serviceInfo
        assertEquals(ScreenAssistant::class.java.name, service.name)
        assertEquals(android.Manifest.permission.BIND_VOICE_INTERACTION, service.permission)
        val xml = app.resources.getXml(service.metaData.getInt("android.voice_interaction"))
        val attrs = mutableMapOf<String, String>()
        while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "voice-interaction-service") {
                for (i in 0 until xml.attributeCount) attrs[xml.getAttributeName(i)] = xml.getAttributeValue(i)
            }
        }
        assertEquals("true", attrs["supportsAssist"])
        // The classes it names are there, and both services only the system may bind.
        for (name in listOf("sessionService", "recognitionService")) {
            val cls = Class.forName(attrs.getValue(name))
            val info = pm.getServiceInfo(android.content.ComponentName(app, cls), 0)
            assertFalse(name, info.exported)
        }
        assertEquals(
            android.Manifest.permission.BIND_VOICE_INTERACTION,
            pm.getServiceInfo(android.content.ComponentName(app, ScreenAssistantSessions::class.java), 0).permission,
        )
        // The recognition answers nothing and no app finds it: the phone's own stays in use.
        assertEquals(
            emptyList<Any>(),
            pm.queryIntentServices(Intent(android.speech.RecognitionService.SERVICE_INTERFACE).setPackage(app.packageName), 0),
        )
    }

    // A photo kept as a note: a receipt, a slip, with no date to put in a calendar. Made-up receipt.

    private val yesterday get() = LocalDate.now().minusDays(1).format(DateTimeFormatter.ofPattern("dd.MM.yy"))
    private val receipt get() =
        """
        Einlieferungsbeleg
        Bitte Beleg gut aufbewahren!
        Deutsche Post AG 01067 Dresden
        12345678 1234 $yesterday 10:15
        Sendungsnummer: RT 1234 5678 9DE
        Einschreiben Einwurf
        ® x
        """.trimIndent()

    private fun noteField(a: Activity) = a.findViewById<EditText>(R.id.photo_note).text.toString()
    private fun titleField(a: Activity) = a.findViewById<EditText>(R.id.photo_title).text.toString()

    @Test fun aReceiptWithoutADateIsKeptAsANote() {
        val activity = photograph(Parts(first = receipt, second = receipt))
        assertEquals(PhotoModel.Stage.NOTHING, model(activity).stage)
        assertEquals("Kein Datum gefunden", status(activity))
        assertTrue(visible(activity, R.id.as_note))
        assertTrue(visible(activity, R.id.retake))
        assertTrue(visible(activity, R.id.show_text))

        activity.findViewById<View>(R.id.as_note).performClick()
        assertEquals(PhotoModel.Stage.NOTE, model(activity).stage)
        assertTrue(visible(activity, R.id.review))
        // No dates to tick: a title and the text worth keeping.
        assertFalse(visible(activity, R.id.dates))
        assertFalse(visible(activity, R.id.dates))
        assertEquals("Einlieferungsbeleg", titleField(activity))
        assertEquals(
            "Einlieferungsbeleg\nBitte Beleg gut aufbewahren!\nDeutsche Post AG 01067 Dresden\n12345678 1234 $yesterday 10:15\n" +
                "Sendungsnummer: RT 1234 5678 9DE\nEinschreiben Einwurf",
            noteField(activity),
        )
        assertEquals("Notiz vom Foto", name(activity))

        activity.findViewById<EditText>(R.id.photo_title).setText("Einschreiben ans Amt")
        activity.findViewById<EditText>(R.id.photo_note).setText("Sendungsnummer: RT 1234 5678 9DE")
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        assertEquals("Notiz gemerkt", status(activity))
        val e = Db(app).all().single()
        assertEquals(Kind.NOTE, e.kind)
        assertEquals("Einschreiben ans Amt", e.title)
        assertEquals("Sendungsnummer: RT 1234 5678 9DE", e.note)
        assertNull(e.start)
        // The whole text read stays with it, as where it came from.
        assertEquals(Store.PHOTO_MARK + receipt, e.raw)
    }

    @Test fun fromTheNotesTabAPhotoIsANoteEvenWithADate() {
        val intent = android.content.Intent(app, PhotoActivity::class.java).putExtra(Taking.EXTRA, Taking.NOTE.name)
        val activity = photograph(Parts(first = card), intent)
        // Straight to the note: the date stays in its text.
        assertEquals(PhotoModel.Stage.NOTE, model(activity).stage)
        assertTrue(noteField(activity).contains("um 10:30 Uhr"))
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val e = Db(app).all().single()
        assertEquals(Kind.NOTE, e.kind)
        assertNull(e.start)
    }

    @Test fun withDatesFoundItCanStillBeANote() {
        val activity = photograph(Parts(first = card))
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertTrue(visible(activity, R.id.review_as_note))
        activity.findViewById<View>(R.id.review_as_note).performClick()
        assertEquals(PhotoModel.Stage.NOTE, model(activity).stage)
        assertEquals("Notiz vom Foto", name(activity))
        // Back again, should it have been a slip of the finger; what was typed stays on its side.
        activity.findViewById<EditText>(R.id.photo_title).setText("Karte vom Zahnarzt")
        val back = activity.findViewById<View>(R.id.review_as_note)
        assertTrue(back.isShown)
        assertEquals("Zurück zu den gefundenen Terminen", activity.findViewById<TextView>(R.id.review_as_note_text).text.toString())
        back.performClick()
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("Zahnarztpraxis Dr. Anna Neupert", titleField(activity))
        assertEquals(1, rows(activity).childCount)
        back.performClick()
        assertEquals("Karte vom Zahnarzt", titleField(activity))
        // The phone's own way back leads there too.
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertFalse(activity.isFinishing)
    }

    /** Found but not saved: it looks as if it were in already, so it is asked about. */
    @Test fun leavingWithoutSavingIsAskedAbout() {
        fakeCalendar()
        val activity = photograph(Parts(first = card))
        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(activity.isFinishing)
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        assertEquals(1, Db(app).all().size)

        val other = photograph(Parts(first = card.replace("10:30", "11:30")))
        toolbar(other).run { (0 until childCount).map { getChildAt(it) }.first { it is android.widget.ImageButton } }.performClick()
        val leave = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertEquals("Verwerfen", leave.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).text.toString())
        // A tap beside it, or back, and it is as if nothing had been asked.
        assertFalse(leave.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).isShown)
        leave.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(other.isFinishing)
        toolbar(other).run { (0 until childCount).map { getChildAt(it) }.first { it is android.widget.ImageButton } }.performClick()
        (ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(other.isFinishing)
        assertEquals(1, Db(app).all().size)
    }

    /** While checking, "Save" is always in sight on top, with the name of the screen beside it where there is room for both. */
    @Test fun saveStaysInSight() {
        fakeCalendar()
        for ((qualifiers, named) in listOf("de-rDE-w411dp-h891dp" to true, "de-rDE-w320dp-h568dp" to false)) {
            org.robolectric.RuntimeEnvironment.setQualifiers(qualifiers)
            val activity = photograph(Parts(first = card))
            val save = activity.findViewById<Button>(R.id.save)
            assertTrue(qualifiers, save.isShown)
            assertEquals("Speichern", save.text.toString())
            assertEquals(qualifiers, toolbar(activity), save.parent)
            assertEquals(qualifiers, if (named) "Termin vom Foto" else "", toolbar(activity).title.toString())
            // Nothing to save where nothing was found, and the name is back.
            val nothing = photograph(Parts(first = "Danke für Ihren Einkauf"))
            assertFalse(nothing.findViewById<View>(R.id.save).isShown)
            assertEquals("Termin vom Foto", toolbar(nothing).title.toString())
        }
    }

    /** The day stands once in front of all that is on it, and what is not ticked has no colour. */
    @Test fun theDatesStandAsBlocksUnderTheirDay() {
        fakeCalendar()
        val dates = "Physiotherapie Muster\nTermine:\n${day.format(dotted)} 9:00 Uhr\n${day.format(dotted)} 14:00 Uhr\n${day.plusDays(7).format(dotted)} 9:00 Uhr"
        val activity = photograph(Parts(first = dates))
        assertEquals(listOf(View.VISIBLE, View.INVISIBLE, View.VISIBLE), (0..2).map { row(activity, it).findViewById<View>(R.id.date_mark).visibility })
        fun ground(i: Int) = row(activity, i).findViewById<com.google.android.material.card.MaterialCardView>(R.id.date_card).run { cardBackgroundColor.defaultColor to strokeWidth }
        val (chosen, plain) = ground(0)
        assertEquals(0, plain)
        row(activity, 0).findViewById<CheckBox>(R.id.date_pick).performClick()
        val (left, outline) = ground(0)
        assertTrue(left != chosen)
        assertTrue(outline > 0)
    }

    /** The same card photographed twice, or typed in before: said, and not ticked again. */
    @Test fun whatIsInMerksAlreadyIsNotTicked() {
        fakeCalendar()
        val dates = "Physiotherapie Muster\nTermine:\n${day.format(dotted)} 9:00 Uhr\n${day.plusDays(7).format(dotted)} 9:00 Uhr\n${day.plusDays(14).format(dotted)} 9:00 Uhr"
        val first = photograph(Parts(first = dates))
        val title = titleField(first)
        Store.save(app, de.silvertax.merks.parse.Parsed(Kind.APPOINTMENT, title, day.plusDays(7).atTime(9, 0), null, false), "x")
        val again = photograph(Parts(first = dates))
        assertEquals(listOf(false, true, false), model(again).dates.map { it.known })
        assertEquals(listOf(true, false, true), model(again).dates.map { it.chosen })
        val hint = row(again, 1).findViewById<TextView>(R.id.date_hint)
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals("Steht schon in Merks", hint.text.toString())
        assertEquals(View.GONE, row(again, 0).findViewById<View>(R.id.date_hint).visibility)
        assertTrue(again.findViewById<TextView>(R.id.review_label).text.endsWith("1 davon steht schon in Merks."))
        again.findViewById<View>(R.id.save).performClick()
        waitFor { model(again).stage == PhotoModel.Stage.SAVED }
        assertEquals(3, Db(app).all().size)
    }

    /** Another appointment at that time is seen before saving. */
    @Test fun aDoubleBookingIsSeenBeforeSaving() {
        fakeCalendar()
        Store.save(app, de.silvertax.merks.parse.Parsed(Kind.APPOINTMENT, "Friseur", day.atTime(10, 0), day.atTime(11, 0), false), "x")
        val activity = photograph(Parts(first = card))
        assertEquals("Gleichzeitig: „Friseur“ um 10:00\u00A0Uhr", row(activity, 0).findViewById<TextView>(R.id.date_hint).text.toString())
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        assertTrue(activity.findViewById<TextView>(R.id.detail).text.contains("Gleichzeitig: „Friseur“"))
    }

    /** A message that names two: each is found, with its own name. */
    @Test fun twoAppointmentsInOneMessage() {
        fakeCalendar()
        val text = "Morgen um 10 Zahnarzt und um 14 Uhr Friseur"
        val activity = passOn(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), Parts())
        assertEquals(listOf("Zahnarzt", "Friseur"), model(activity).dates.map { it.title })
        assertEquals(listOf(LocalTime.of(10, 0), LocalTime.of(14, 0)), model(activity).dates.map { it.time })
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        assertEquals(setOf("Zahnarzt", "Friseur"), Db(app).all().map { it.title }.toSet())
    }

    /** From the birthdays tab a photo of a list becomes birthdays, with the year of birth where it stands there. */
    @Test fun aListOfBirthdaysFromTheBirthdaysTab() {
        fakeCalendar()
        val list = "Geburtstage\nAnna 12.04.1985\nBen 3. Mai\nTante Erika 24.12.1950\nMilch kaufen"
        val intent = android.content.Intent(app, PhotoActivity::class.java).putExtra(Taking.EXTRA, Taking.BIRTHDAY.name)
        val activity = photograph(Parts(first = list, second = list), intent)
        assertEquals(PhotoModel.Stage.REVIEW, model(activity).stage)
        assertEquals("3 Geburtstage gefunden. Bitte kurz prüfen:", activity.findViewById<TextView>(R.id.review_label).text.toString())
        assertEquals("Geburtstag Anna", row(activity, 0).findViewById<TextView>(R.id.date_title).text.toString())
        assertEquals("12. April 1985", row(activity, 0).findViewById<TextView>(R.id.date_day).text.toString())
        // In front the day it comes back on, as in the list: the weekday of a birth says nothing.
        val next = java.time.LocalDate.now().let { today -> java.time.LocalDate.of(today.year, 4, 12).let { if (it.isBefore(today)) it.plusYears(1) else it } }
        assertEquals(DateTimeFormatter.ofPattern("EEE", java.util.Locale.GERMANY).format(next).trimEnd('.'), row(activity, 0).findViewById<TextView>(R.id.badge_weekday).text.toString())
        assertEquals("3. Mai", row(activity, 1).findViewById<TextView>(R.id.date_day).text.toString())
        assertFalse(visible(activity, R.id.photo_note_box))
        // A name misread is put right.
        activity.named(1, "Benno")
        assertEquals("Geburtstag Benno", row(activity, 1).findViewById<TextView>(R.id.date_title).text.toString())
        activity.findViewById<View>(R.id.save).performClick()
        waitFor { model(activity).stage == PhotoModel.Stage.SAVED }
        val saved = Db(app).all()
        assertEquals(setOf("Geburtstag Anna", "Geburtstag Benno", "Geburtstag Tante Erika"), saved.map { it.title }.toSet())
        assertTrue(saved.all { Plan.isBirthday(it) && it.allDay })
        val anna = saved.first { it.title == "Geburtstag Anna" }
        assertEquals(java.time.LocalDate.of(1985, 4, 12).atStartOfDay(zone).toInstant().toEpochMilli(), anna.start)

        // The same list once more: all in already.
        val again = photograph(Parts(first = list, second = list), intent)
        assertEquals(listOf(true, false, true), model(again).dates.map { it.known })
    }

    /** The day in front of a birthday on a photo is the one it comes back on, as the list counts it. */
    @Test fun aBirthdayComesBack() {
        fun next(day: String, today: String) = PhotoActivity.comingBack(java.time.LocalDate.parse(day), java.time.LocalDate.parse(today)).toString()
        assertEquals("2026-04-12", next("1985-04-12", "2026-04-12"))
        assertEquals("2027-04-12", next("1985-04-12", "2026-04-13"))
        // Without a year of birth the day is one still to come.
        assertEquals("2027-02-14", next("2027-02-14", "2026-12-26"))
        // Born on 29 February: the day before in most years, and the day itself in a leap year.
        assertEquals("2027-02-28", next("1952-02-29", "2027-01-10"))
        assertEquals("2028-02-29", next("1952-02-29", "2027-03-01"))
    }

    @Test fun noBirthdayOnThePhotoSaysSo() {
        val intent = android.content.Intent(app, PhotoActivity::class.java).putExtra(Taking.EXTRA, Taking.BIRTHDAY.name)
        val activity = photograph(Parts(first = "Rezept für Apfelkuchen\nMehl und Zucker verrühren", second = ""), intent)
        assertEquals("Kein Geburtstag gefunden", status(activity))
        val byHand = activity.findViewById<Button>(R.id.by_hand)
        assertEquals("Geburtstag selbst schreiben", byHand.text.toString())
        byHand.performClick()
        val next = shadowOf(app).nextStartedActivity
        assertEquals(EditActivity::class.java.name, next.component!!.className)
        assertEquals(Taking.BIRTHDAY.name, next.getStringExtra(Taking.EXTRA))
    }

    /** The state of the screen comes through a restart whole. */
    @Test fun theDatesKeepTheirMarksOverARestart() {
        val date = de.silvertax.merks.parse.PhotoDate(
            day, title = "Yoga", known = true, chosen = false,
            repeat = de.silvertax.merks.parse.Repeat(de.silvertax.merks.parse.RepeatUnit.WEEK, 2, day.plusDays(90)), without = listOf(day.plusDays(14)),
        )
        val state = android.os.Bundle()
        PhotoModel().apply { stage = PhotoModel.Stage.REVIEW; dates += date }.save(state)
        assertEquals(date, PhotoModel().apply { restore(state) }.dates.single())
        // Unticked because it is in Merks already is not "not marked on the page".
        val both = android.os.Bundle()
        PhotoModel().apply {
            stage = PhotoModel.Stage.REVIEW
            find = PhotoFind("", null, listOf(date.copy(chosen = true, known = false)), "x")
            dates += date
        }.save(both)
        val again = PhotoModel().apply { restore(both) }
        assertFalse(again.dates.single().chosen)
        assertTrue(again.find!!.dates.single().chosen)
    }

    @Test fun theAiSummaryIsTheNote() {
        Prefs.setApiKey(app, "sk-ant-test")
        val summary = "Sendungsnummer RT 1234 5678 9DE\nEingeliefert am $yesterday um 10:15"
        val ai = AiPhotoResult(PhotoFind("Einschreiben Einwurf", null, emptyList(), byAi = true, summary = summary), null)
        val activity = photograph(Parts(first = receipt, second = receipt, ai = ai))
        assertEquals(PhotoModel.Stage.NOTHING, model(activity).stage)
        // The phone's own reading is there to see as well.
        assertTrue(visible(activity, R.id.show_text))
        activity.findViewById<View>(R.id.as_note).performClick()
        assertEquals("Einschreiben Einwurf", titleField(activity))
        assertEquals(summary, noteField(activity))
    }

    @Test fun aNoteBeingSavedSurvivesARestart() {
        val activity = photograph(Parts(first = receipt, second = receipt))
        activity.findViewById<View>(R.id.as_note).performClick()
        val state = android.os.Bundle()
        model(activity).save(state)
        val again = PhotoModel().apply { restore(state) }
        assertEquals(PhotoModel.Stage.NOTE, again.stage)
        assertEquals(receipt, again.find!!.text)
    }
}
