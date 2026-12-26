package de.silvertax.merks

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.tabs.TabLayout
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The month that unfolds below the header, and the list below it with what is on the day chosen there. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de-rDE-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonthTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val today: LocalDate get() = LocalDate.now()

    /** A day in the middle of the next month, with room before and after it in the same month. */
    private val then: LocalDate get() = today.plusMonths(1).withDayOfMonth(12)
    private fun idle(ms: Long = 1000) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Before fun setUp() {
        TestScreens.forgetLeftovers()
        Prefs.setAskedPermissions(app)
    }

    private fun save(title: String, start: LocalDateTime?, end: LocalDateTime? = null, allDay: Boolean = false, repeat: Repeat? = null, kind: Kind = Kind.APPOINTMENT) =
        Store.save(app, Parsed(kind, title, start, end, allDay, repeat), title)

    private fun start(intent: Intent? = null): ActivityController<MainActivity> = Robolectric.buildActivity(MainActivity::class.java, intent).setup().also { idle() }

    private fun MainActivity.shows(id: Int) = findViewById<View>(id).run { visibility == View.VISIBLE && isShown }
    private fun MainActivity.month() = findViewById<MonthPanel>(R.id.month)
    private fun MainActivity.tap(id: Int) {
        findViewById<View>(id).performClick()
        idle()
    }

    private fun MainActivity.unfolded(): MainActivity = apply { tap(R.id.month_toggle) }
    private fun MainActivity.choose(day: LocalDate) {
        // Turned to its month first, as with a finger.
        while (month().month < YearMonth.from(day)) tap(R.id.month_next)
        month().cell(day)!!.performClick()
        idle()
    }

    private fun MainActivity.header() = findViewById<TextView>(R.id.today_date).text.toString()
    private fun MainActivity.heads() = entryRows().map { it.findViewById<TextView>(R.id.section) }.filter { it.visibility == View.VISIBLE }.map { it.text.toString() }
    private fun name(day: LocalDate) = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMANY).format(day)
    private fun monthName(day: LocalDate) = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.GERMANY).format(day)

    @Test fun aTapOnTheDayUnfoldsTheMonth() {
        save("Zahnarzt", today.plusDays(1).atTime(10, 0))
        val main = start().get()
        val before = main.header()
        assertFalse(main.shows(R.id.month))
        assertTrue(main.shows(R.id.tabs) && main.shows(R.id.settings) && main.shows(R.id.share))

        main.unfolded()
        assertTrue(main.shows(R.id.month))
        assertEquals(monthName(today), main.header())
        // In place of the tabs; and the ways to other months instead of what else is in the header.
        assertFalse(main.shows(R.id.tabs) || main.shows(R.id.settings) || main.shows(R.id.share))
        assertTrue(main.shows(R.id.month_before) && main.shows(R.id.month_next))
        // Today is chosen, so there is no way back to it, nor to a month that is over.
        assertFalse(main.shows(R.id.month_today) || main.findViewById<View>(R.id.month_before).isEnabled)
        assertTrue(main.month().cell(today)!!.isSelected)
        assertEquals(listOf("Nichts geplant", "Zahnarzt"), main.entryTitles())

        // "Back" folds it, and only then leaves.
        main.onBackPressedDispatcher.onBackPressed()
        idle()
        assertFalse(main.isFinishing)
        assertFalse(main.shows(R.id.month))
        assertTrue(main.shows(R.id.tabs) && main.shows(R.id.settings))
        assertEquals(before, main.header())
        assertEquals(listOf("Zahnarzt"), main.entryTitles())
        main.unfolded().tap(R.id.month_toggle)
        assertFalse(main.shows(R.id.month))
        main.onBackPressedDispatcher.onBackPressed()
        assertTrue(main.isFinishing)
    }

    /** Below the month: what is on the day chosen, then what comes after it. */
    @Test fun theListHasTheDayChosen() {
        save("Friseur", then.atTime(14, 0))
        save("Zahnarzt", then.atTime(10, 0))
        save("Chor", then.minusDays(7).atTime(19, 0), repeat = Repeat(RepeatUnit.WEEK, 1))
        save("Tabletten", today.atTime(23, 59), repeat = Repeat(RepeatUnit.DAY, 1), kind = Kind.REMINDER)
        val main = start().get().unfolded()
        main.choose(then)
        assertEquals(monthName(then), main.header())
        val titles = main.entryTitles()
        assertEquals(listOf("Zahnarzt", "Friseur", "Chor", "Tabletten"), titles.take(4))
        // After it each date of the choir, but not the tablets of every day.
        assertEquals("Chor", titles[4])
        assertFalse("Tabletten" in titles.drop(4))
        assertEquals(listOf(name(then), "Danach"), main.heads().take(2))
        val next = DateTimeFormatter.ofPattern("LLLL", Locale.GERMANY).format(then.plusMonths(1))
        assertTrue(main.heads().toString(), main.heads()[2].startsWith(next))
        // The day stands in front of the first of its blocks, and that is all of them read out with their date.
        val rows = main.entryRows()
        assertEquals(then.dayOfMonth.toString(), rows[0].findViewById<TextView>(R.id.badge_day).text.toString())
        assertEquals(View.INVISIBLE, rows[1].findViewById<View>(R.id.badge).visibility)
        assertTrue(main.shows(R.id.month_today))
        main.tap(R.id.month_today)
        assertEquals(monthName(today), main.header())
        assertTrue(main.month().cell(today)!!.isSelected)
        assertTrue(main.heads().first().startsWith("Heute · "))
    }

    @Test fun theDaysSayWhatIsOnThem() {
        save("Zahnarzt", then.atTime(10, 0))
        save("Müll", then.atTime(8, 0), kind = Kind.REMINDER)
        save("Tabletten", then.atTime(7, 0), repeat = Repeat(RepeatUnit.DAY, 1), kind = Kind.REMINDER)
        save("Geburtstag Oma", then.plusDays(2).atStartOfDay(), allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1))
        for (i in 0L..4L) save("Termin $i", then.plusDays(3).atTime(9 + i.toInt(), 0))
        val main = start().get().unfolded()
        main.choose(then)
        fun cell(day: LocalDate) = main.month().cell(day)!!
        fun colour(attr: Int) = com.google.android.material.color.MaterialColors.getColor(main.month(), attr)
        val app = com.google.android.material.R.attr.colorPrimary
        assertEquals(listOf(R.attr.merksReminderMark, app).map { colour(it) }, cell(then).marks)
        // What is there every day marks none, and three are enough.
        assertEquals(emptyList<Int>(), cell(then.plusDays(1)).marks)
        assertEquals(listOf(colour(R.attr.merksBirthdayMark)), cell(then.plusDays(2)).marks)
        assertEquals(3, cell(then.plusDays(3)).marks.size)
        // Read out: the day, and how much is on it, the tablets too.
        val said = DateTimeFormatter.ofPattern(if (then.year == today.year) "EEEE, d. MMMM" else "EEEE, d. MMMM yyyy", Locale.GERMANY)
        assertEquals("${said.format(then)}, 3 Einträge", cell(then).contentDescription)
        assertEquals("${said.format(then.plusDays(1))}, 1 Eintrag", cell(then.plusDays(1)).contentDescription)
        assertEquals("${said.format(then.minusDays(1))}, Nichts geplant", cell(then.minusDays(1)).contentDescription)
        assertEquals("android.widget.Button", cell(then).accessibilityClassName)
    }

    /** What is over cannot be chosen, nor turned back to. */
    @Test fun theMonthsBeginWithThisOne() {
        val main = start().get().unfolded()
        if (today.dayOfMonth > 1) {
            val yesterday = main.month().cell(today.minusDays(1))!!
            assertFalse(yesterday.isEnabled || yesterday.isClickable)
        }
        main.tap(R.id.month_before)
        assertEquals(YearMonth.from(today), main.month().month)
        main.tap(R.id.month_next)
        // Another month begins with its first day.
        val first = today.plusMonths(1).withDayOfMonth(1)
        assertEquals(YearMonth.from(first), main.month().month)
        assertEquals(name(first), main.heads().first())
        assertTrue(main.month().cell(first)!!.isSelected)
        assertTrue(main.findViewById<View>(R.id.month_before).isEnabled)
        main.tap(R.id.month_before)
        assertTrue(main.month().cell(today)!!.isSelected)
    }

    /** As high as its weeks need, and the days below their weekday. */
    @Test fun theWeeksAreInTheirPlace() {
        val main = start().get().unfolded()
        repeat(14) {
            val month = main.month().month
            val grid = main.month().cell(month.atDay(1))!!.parent as MonthGrid
            val monday = month.atDay(1).with(java.time.DayOfWeek.MONDAY)
            val weeks = java.time.temporal.ChronoUnit.WEEKS.between(monday, month.atEndOfMonth()).toInt() + 1
            assertEquals("$month", weeks * main.month().week, grid.height)
            for (d in 1..month.lengthOfMonth()) {
                val day = month.atDay(d)
                val cell = main.month().cell(day)!!
                assertEquals("$day", day.dayOfWeek.value - 1, (cell.left + cell.width / 2) * 7 / grid.width)
                assertTrue("$day", cell.bottom <= grid.height && cell.height == main.month().week)
            }
            main.tap(R.id.month_next)
        }
    }

    @Config(qualifiers = "en-rUS-w411dp-h891dp")
    @Test fun inAmericaTheWeekBeginsOnSunday() {
        Prefs.setLang(app, "en")
        val main = start().get().unfolded()
        val sunday = then.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
        main.choose(sunday)
        assertTrue(main.month().cell(sunday)!!.left < main.month().cell(sunday.plusDays(1))!!.left)
        assertEquals(main.month().cell(sunday.plusDays(1))!!.top, main.month().cell(sunday)!!.top)
        assertEquals("Nothing planned", main.entryTitles().first())
        Prefs.setLang(app, "de")
    }

    // ---------- Adding on the day chosen ----------

    @Test fun anEmptyDayAsksForSomething() {
        val main = start().get().unfolded()
        main.choose(then)
        assertEquals(listOf("Nichts geplant"), main.entryTitles())
        val card = main.entryRows().single().findViewById<View>(R.id.card)
        assertEquals("Nichts geplant, Eintragen", card.contentDescription)
        card.performClick()
        val form = Robolectric.buildActivity(EditActivity::class.java, shadowOf(main).nextStartedActivity).setup().get()
        idle()
        assertEquals(then, form.day)
        // What is only typed is on that day; the words are not marked, as none of them was read as one.
        form.findViewById<EditText>(R.id.edit_text).setText("Zahnarzt")
        assertEquals(then, form.day)
        assertNull(form.time)
        assertEquals(View.GONE, form.findViewById<View>(R.id.edit_as_text).visibility)
        form.findViewById<EditText>(R.id.edit_text).setText("Zahnarzt um 10")
        assertEquals(then to java.time.LocalTime.of(10, 0), form.day to form.time)
        assertEquals(View.VISIBLE, form.findViewById<View>(R.id.edit_as_text).visibility)
        // Another day in the text comes first, and without it the chosen one is back.
        form.findViewById<EditText>(R.id.edit_text).setText("Morgen um 10 Zahnarzt")
        assertEquals(today.plusDays(1), form.day)
        form.findViewById<EditText>(R.id.edit_text).setText("")
        assertEquals(then, form.day)
        // A note has no day; back from it, it is there again.
        form.switchTo(Taking.NOTE)
        assertNull(form.day)
        form.switchTo(Taking.BIRTHDAY)
        assertEquals(then, form.day)
        form.switchTo(Taking.ANYTHING)
        form.findViewById<EditText>(R.id.edit_text).setText("Friseur um 14 Uhr")
        form.findViewById<View>(R.id.save).performClick()
        val saved = Db(app).all().single()
        assertEquals("Friseur", saved.title)
        assertEquals(then.atTime(14, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), saved.start)
    }

    private fun speechAvailable() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    private fun heard(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }

    /** "Speak" with a day chosen: that is what it is for, unless another is named; and on today nothing is different. */
    @Test fun whatIsSaidIsOnTheDayChosen() {
        speechAvailable()
        Prefs.setCompact(app, false)
        val c = start()
        val main = c.get().unfolded()
        main.tap(R.id.speak)
        assertFalse(shadowOf(main).nextStartedActivity.hasExtra("day"))
        main.choose(then)
        main.tap(R.id.speak)
        val intent = shadowOf(main).nextStartedActivity
        c.pause()
        val record = Robolectric.buildActivity(RecordActivity::class.java, intent).setup().get()
        val year = if (then.year == today.year) "" else " ${then.year}"
        assertEquals("Für ${name(then)}$year", record.findViewById<TextView>(R.id.detail).text.toString())
        val speech = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        speech.triggerOnPartialResults(heard("um 10 Zahnarzt"))
        idle(100)
        val item = record.findViewById<BlockList>(R.id.found).items.single()
        assertEquals(then to "10:00 Uhr", item.day to item.block.time)
        speech.triggerOnResults(heard("um 10 Zahnarzt"))
        idle(RecordActivity.PAUSE_MS + 2000)
        val until = System.currentTimeMillis() + 30_000
        while (Db(app).all().isEmpty() && System.currentTimeMillis() < until) {
            idle(20)
            Thread.sleep(20)
        }
        val e = Db(app).all().single()
        assertEquals("Zahnarzt" to then.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), e.title to e.start)
        // Back in the month it stands on its day.
        c.resume()
        idle()
        assertEquals("Zahnarzt", main.entryTitles().first())
        assertEquals(1, main.month().cell(then)!!.marks.size)
    }

    /** What was added on another day is shown there; a note has no day, so the notes are shown. */
    @Test fun whatIsAddedIsShownWhereItWent() {
        val c = start()
        val main = c.get().unfolded()
        c.pause()
        idle(5)
        Thread.sleep(5)
        save("Zahnarzt", then.atTime(10, 0))
        c.resume()
        idle()
        assertEquals(YearMonth.from(then), main.month().month)
        assertTrue(main.month().cell(then)!!.isSelected)
        assertEquals("Zahnarzt", main.entryTitles().first())
        c.pause()
        Thread.sleep(5)
        save("Milch", null, kind = Kind.NOTE)
        c.resume()
        idle()
        assertFalse(main.shows(R.id.month))
        assertEquals(1, main.findViewById<TabLayout>(R.id.tabs).selectedTabPosition)
        assertEquals(listOf("Milch"), main.entryTitles())
    }

    // ---------- An entry of the month ----------

    private fun MainActivity.open(row: Int): BottomSheetDialog {
        entryRows()[row].findViewById<View>(R.id.card).performClick()
        idle(100)
        return ShadowDialog.getLatestDialog() as BottomSheetDialog
    }

    /** One date of a series, weeks ahead: its details are about that date, and only that one can be left out. */
    @Test fun aDateOfASeriesFarAhead() {
        save("Chor", today.plusDays(1).atTime(19, 0), repeat = Repeat(RepeatUnit.WEEK, 1))
        val later = today.plusDays(1 + 5 * 7L)
        val main = start().get().unfolded()
        main.choose(later)
        assertEquals("Chor", main.entryTitles().first())
        val sheet = main.open(0)
        val short = DateTimeFormatter.ofPattern("d. MMM", Locale.GERMANY).format(later)
        val said = sheet.findViewById<TextView>(R.id.entry_when)!!.text.toString()
        assertTrue("$said, $short", short in said)
        sheet.findViewById<View>(R.id.delete_entry)!!.performClick()
        idle(100)
        val ask = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val list = ask.listView
        assertTrue(list.adapter.getItem(0).toString(), name(later).substringBefore(",") in list.adapter.getItem(0).toString())
        list.performItemClick(list.getChildAt(0), 0, 0)
        idle()
        assertEquals(listOf(later.toEpochDay()), Db(app).all().single().without)
        assertEquals("Nichts geplant", main.entryTitles().first())
        assertEquals(emptyList<Int>(), main.month().cell(later)!!.marks)
        assertEquals(1, main.month().cell(later.minusDays(7))?.marks?.size ?: 1)
    }

    /** Turned, the phone still shows the same day, and the details that were open. */
    @Test fun turningThePhoneKeepsTheDay() {
        save("Zahnarzt", then.atTime(10, 0))
        val c = start()
        c.get().unfolded().choose(then)
        c.get().open(0)
        c.recreate()
        idle()
        val main = c.get()
        assertTrue(main.shows(R.id.month))
        assertEquals(YearMonth.from(then), main.month().month)
        assertEquals("Zahnarzt", main.entryTitles().first())
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
    }

    /** From a widget or a reminder: straight to what was tapped there, with the month folded. */
    @Test fun fromAWidgetTheMonthIsFolded() {
        val e = save("Zahnarzt", then.atTime(10, 0))
        save("Milch", null, kind = Kind.NOTE)
        val c = start()
        val main = c.get().unfolded()
        c.newIntent(MainActivity.notesIntent(app))
        idle()
        assertFalse(main.shows(R.id.month))
        assertEquals(listOf("Milch"), main.entryTitles())
        main.unfolded()
        c.newIntent(MainActivity.entryIntent(app, e.id))
        idle()
        assertFalse(main.shows(R.id.month))
        assertEquals("Zahnarzt", ShadowDialog.getLatestDialog().findViewById<TextView>(R.id.entry_title).text.toString())
    }

    // ---------- Swipes ----------

    private fun MainActivity.swipe(over: View, dx: Float, dy: Float) {
        val at = IntArray(2).also { over.getLocationInWindow(it) }
        val x = at[0] + over.width / 2f - dx / 2
        val y = at[1] + over.height / 2f - dy / 2
        val t = android.os.SystemClock.uptimeMillis()
        for (i in 0..6) {
            val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; 6 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
            val e = MotionEvent.obtain(t, t + i * 15L, action, x + dx * i / 6, y + dy * i / 6, 0)
            dispatchTouchEvent(e)
            e.recycle()
        }
        idle()
    }

    @Test fun swipesGoToTheNextDayAndFoldTheMonth() {
        save("Zahnarzt", then.atTime(10, 0))
        val main = start().get()
        val d = main.resources.displayMetrics.density
        main.swipe(main.findViewById(R.id.header), 0f, 50 * d)
        assertTrue(main.shows(R.id.month))
        val list = main.findViewById<ListView>(R.id.list)
        main.swipe(list, -200 * d, 0f)
        assertTrue(main.heads().first().startsWith("Morgen · "))
        main.swipe(list, 200 * d, 0f)
        assertTrue(main.heads().first().startsWith("Heute · "))
        // Nothing before today.
        main.swipe(list, 200 * d, 0f)
        assertTrue(main.heads().first().startsWith("Heute · "))
        // From the last of a month into the next one.
        val last = today.plusMonths(1).let { it.withDayOfMonth(it.lengthOfMonth()) }
        main.choose(last)
        main.swipe(list, -200 * d, 0f)
        assertEquals(YearMonth.from(last).plusMonths(1), main.month().month)
        assertTrue(main.month().cell(last.plusDays(1))!!.isSelected)
        main.swipe(main.month(), 0f, -120 * d)
        assertFalse(main.shows(R.id.month))
        assertTrue(main.shows(R.id.tabs))
    }

    // ---------- Room ----------

    /** Held sideways the month stands above the buttons, beside the list. */
    @Config(qualifiers = "de-rDE-w891dp-h411dp-land")
    @Test fun sidewaysItStandsBesideTheList() {
        save("Zahnarzt", then.atTime(10, 0))
        val main = start().get().unfolded()
        main.choose(then)
        assertEquals("Zahnarzt", main.entryTitles().first())
        fun left(id: Int) = IntArray(2).also { main.findViewById<View>(id).getLocationInWindow(it) }[0]
        assertTrue(left(R.id.month) >= left(R.id.list) + main.findViewById<View>(R.id.list).width)
        assertFalse(main.shows(R.id.tabs))
    }

    /** On a small phone in large print something of the day is seen below the month: the small buttons wait until it is folded. */
    @Config(qualifiers = "de-rDE-w320dp-h568dp")
    @Test fun aSmallPhoneShowsSomethingOfTheDay() {
        RuntimeEnvironment.setFontScale(1.3f)
        save("Zahnarzt", then.atTime(10, 0))
        val main = start().get()
        assertTrue(main.shows(R.id.tiles))
        main.unfolded().choose(then)
        assertFalse(main.shows(R.id.tiles))
        assertTrue(main.shows(R.id.speak))
        val list = main.findViewById<ListView>(R.id.list)
        assertTrue("${list.height}", list.height / main.resources.displayMetrics.density > 90)
        main.tap(R.id.month_toggle)
        assertTrue(main.shows(R.id.tiles))
    }
}
