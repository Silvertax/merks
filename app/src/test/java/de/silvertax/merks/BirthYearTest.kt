package de.silvertax.merks

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.textfield.TextInputLayout
import de.silvertax.merks.parse.Ahead
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The year of birth on a birthday, added or changed later on, and the reminders birthdays have of their
 * own. All with made-up names.
 */
@RunWith(RobolectricTestRunner::class)
class BirthYearTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()

    /** A day some weeks ahead that every year has. */
    private val day: LocalDate = today.plusDays(40).let { if (it.monthValue == 2 && it.dayOfMonth == 29) it.plusDays(1) else it }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun ms(d: LocalDate, t: LocalTime = LocalTime.MIDNIGHT) = d.atTime(t).atZone(zone).toInstant().toEpochMilli()
    private fun dayOf(e: Entry) = Instant.ofEpochMilli(e.start!!).atZone(zone).toLocalDate()
    private fun said(d: LocalDate) = Format.dayAndMonth(app, d)
    private fun saved(id: Long) = Db(app).get(id)!!
    private fun age(e: Entry) = Format.turning(app, e)

    private fun birthday(name: String, on: LocalDate = day, year: Int? = null) = Store.saveBirthdays(app, "$name ${said(on)}" + year?.let { " $it" }.orEmpty()).single()

    private fun editing(e: Entry): EditActivity = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup().get().also { idle() }
    private fun EditActivity.shown(id: Int): String? = findViewById<TextView>(id).let { if (it.isShown) it.text.toString() else null }
    private fun EditActivity.save() {
        findViewById<View>(R.id.save).performClick()
        idle()
    }

    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun AlertDialog.type(year: String) = findViewById<EditText>(R.id.birth_year)!!.setText(year)
    private val AlertDialog.box get() = findViewById<TextInputLayout>(R.id.birth_year_box)!!
    private fun AlertDialog.press(which: Int) {
        getButton(which).performClick()
        idle()
    }

    // ---------- Added later ----------

    @Test fun theYearIsAddedLater() {
        val e = birthday("Ronny")
        assertNull(age(e))
        val a = editing(e)
        assertEquals("Geburtstag ändern", a.title.toString())
        assertEquals(said(day), a.shown(R.id.date_value))
        assertEquals("Geburtsjahr eintragen", a.shown(R.id.born_value))
        assertNull(a.shown(R.id.born_age))

        a.findViewById<View>(R.id.row_born).performClick()
        dialog().type((day.year - 40).toString())
        assertTrue(dialog().box.helperText.toString(), dialog().box.helperText!!.startsWith("Wird 40 am ${said(day)}"))
        dialog().press(DialogInterface.BUTTON_POSITIVE)
        assertEquals("Geburtsjahr ${day.year - 40}", a.shown(R.id.born_value))
        assertEquals("wird 40", a.shown(R.id.born_age))
        a.save()

        val after = saved(e.id)
        assertEquals("wird 40", age(after))
        // The series, and with it the phone's calendar, stays as it was.
        assertEquals(e.start, after.start)
        assertEquals(e.created, after.created)
        assertEquals("Geburtstag Ronny", after.title)
    }

    /** Only a real year is taken; two digits will do. */
    @Test fun whatIsNoYearOfBirthIsSaid() {
        val a = editing(birthday("Ronny"))
        a.findViewById<View>(R.id.row_born).performClick()
        val d = dialog()
        for ((typed, wrong) in listOf("" to "Bitte vier", "194" to "Bitte vier", "1812" to "Bitte vier", (today.year + 1).toString() to "Das liegt noch")) {
            d.type(typed)
            d.press(DialogInterface.BUTTON_POSITIVE)
            assertTrue("$typed: still open", d.isShowing)
            assertTrue("$typed: ${d.box.error}", d.box.error!!.startsWith(wrong))
        }
        d.type("56")
        assertNull(d.box.error)
        assertTrue(d.box.helperText.toString(), d.box.helperText!!.startsWith("1956: Wird ${day.year - 1956} am "))
        d.press(DialogInterface.BUTTON_POSITIVE)
        assertFalse(d.isShowing)
        assertEquals(1956, a.born)
        assertEquals(2015, BirthYear.read("15", LocalDate.of(2026, 12, 25)))
        assertEquals(1927, BirthYear.read("27", LocalDate.of(2026, 12, 25)))
    }

    @Test fun theYearCanBeLeftOutAgain() {
        val e = birthday("Ronny", year = 1985)
        assertEquals("wird ${day.year - 1985}", age(e))
        val a = editing(e)
        assertEquals("Geburtsjahr 1985", a.shown(R.id.born_value))
        a.findViewById<View>(R.id.row_born).performClick()
        dialog().press(DialogInterface.BUTTON_NEUTRAL)
        assertEquals("Geburtsjahr eintragen", a.shown(R.id.born_value))
        a.save()
        assertNull(age(saved(e.id)))
        assertEquals(day, Store.nextDate(dayOf(saved(e.id))))
    }

    @Test fun anotherDayKeepsTheYear() {
        val e = birthday("Ronny", year = 1985)
        val a = editing(e)
        a.setDay(day.plusDays(3))
        assertEquals("Geburtsjahr 1985", a.shown(R.id.born_value))
        a.save()
        val after = saved(e.id)
        assertEquals(day.plusDays(3).withYear(1985), dayOf(after))
        assertEquals("wird ${day.plusDays(3).year - 1985}", age(after))
        // Said, it stays too.
        val again = Store.changeBySpeech(app, after, "am " + said(day.plusDays(5)))!!.entry
        assertEquals("wird ${day.plusDays(5).year - 1985}", age(again))
        assertEquals(1985, Plan.birthYear(again, zone))
    }

    /** Whoever goes all the way back in the calendar means the day of birth. */
    @Test fun theDayOfBirthPickedInTheCalendarBringsItsYear() {
        val a = editing(birthday("Ronny"))
        a.setDay(LocalDate.of(1985, 2, 14))
        assertEquals("14. Februar", a.shown(R.id.date_value))
        assertEquals("Geburtsjahr 1985", a.shown(R.id.born_value))
        // A day of this year, or of the last months, is only a day.
        val b = editing(birthday("Mia"))
        b.setDay(today.minusDays(20))
        assertEquals("Geburtsjahr eintragen", b.shown(R.id.born_value))
        b.save()
        val mia = Db(app).all().single { it.title == "Geburtstag Mia" }
        assertNull(age(mia))
        assertEquals(Store.nextDate(today.minusDays(20)), dayOf(mia))
    }

    /** The form for birthdays has what they need; the one for everything else is a tap away. */
    @Test fun theFormFitsABirthday() {
        val e = birthday("Ronny")
        val a = editing(e)
        for (id in listOf(R.id.row_all_day, R.id.time_value, R.id.add_end, R.id.row_repeat, R.id.edit_hint, R.id.kinds)) assertFalse(a.findViewById<View>(id).isShown)
        for (id in listOf(R.id.date_value, R.id.row_born, R.id.add_remind, R.id.edit_note_text)) assertTrue(a.findViewById<View>(id).isShown)
        a.findViewById<View>(R.id.edit_as_appointment).performClick()
        for (id in listOf(R.id.row_all_day, R.id.date_value, R.id.add_end, R.id.row_repeat, R.id.add_remind)) assertTrue(a.findViewById<View>(id).isShown)
        assertFalse(a.findViewById<View>(R.id.row_born).isShown)
        assertEquals("Eintrag ändern", a.title.toString())
        assertEquals(Format.mediumDate(app, day), a.shown(R.id.date_value))
        a.setRepeat(null)
        a.save()
        assertNull(saved(e.id).repeat)

        // What is no birthday of a person has the usual form at once.
        val wedding = Store.save(app, Parsed(Kind.APPOINTMENT, "Hochzeitstag", day.atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
        assertTrue(editing(wedding).findViewById<View>(R.id.row_repeat).isShown)
    }

    /** The year entered counts on the other form too, and one said in the text with a day picked by hand. */
    @Test fun theYearIsNotLostOnTheWay() {
        val e = birthday("Ronny")
        val a = editing(e)
        a.setBorn(1985)
        a.likeAnAppointment()
        a.save()
        assertEquals("wird ${day.year - 1985}", age(saved(e.id)))
        assertEquals(e.start, saved(e.id).start)

        val new = Robolectric.buildActivity(EditActivity::class.java, EditActivity.newIntent(app, Taking.BIRTHDAY)).setup().get()
        new.findViewById<EditText>(R.id.edit_text).setText("Oma wird 80")
        new.setDay(day)
        assertEquals("Geburtsjahr ${day.year - 80}", new.shown(R.id.born_value))
        new.save()
        val oma = Db(app).all().single { it.title == "Geburtstag Oma" }
        assertEquals("wird 80", age(oma))
        assertEquals(day.withYear(day.year - 80), dayOf(oma))
    }

    /** Only the name left in the text: it stays among the birthdays. */
    @Test fun aNameAloneStaysABirthday() {
        val e = birthday("Ronny")
        val a = editing(e)
        a.findViewById<EditText>(R.id.edit_text).setText("Ronald")
        a.save()
        assertEquals("Geburtstag Ronald", saved(e.id).title)
        assertTrue(Plan.isBirthday(saved(e.id)))
    }

    @Test fun whatIsChosenSurvivesTurning() {
        val e = birthday("Ronny")
        val c = Robolectric.buildActivity(EditActivity::class.java, EditActivity.intent(app, e.id)).setup()
        c.get().setBorn(1985)
        c.recreate()
        assertEquals("Geburtsjahr 1985", c.get().shown(R.id.born_value))
        c.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertTrue("asked before it is lost", ShadowDialog.getLatestDialog().isShowing)
    }

    /** Right from the details of a birthday, without the form. */
    @Test fun theDetailsAskForTheYear() {
        val e = birthday("Ronny")
        val known = birthday("Mia", day.plusDays(1), 2015)
        Prefs.setAskedPermissions(app)
        // As from a reminder: the list with the details open.
        fun open(e: Entry): android.app.Dialog {
            Robolectric.buildActivity(MainActivity::class.java, MainActivity.entryIntent(app, e.id)).setup()
            idle()
            return ShadowDialog.getLatestDialog()
        }
        assertFalse(open(known).findViewById<View>(R.id.born_entry).isShown)
        val sheet = open(e)
        assertTrue(sheet.findViewById<View>(R.id.born_entry).isShown)
        sheet.findViewById<View>(R.id.born_entry).performClick()
        idle()
        dialog().type("1985")
        dialog().press(DialogInterface.BUTTON_POSITIVE)
        assertEquals("wird ${day.year - 1985}", age(saved(e.id)))
    }

    // ---------- By voice ----------

    @Test fun theYearIsSaidLater() {
        for ((words, year) in listOf(
            "Geburtsjahr 1985" to 1985, "Jahrgang 1985" to 1985, "Ronny ist 1985 geboren" to 1985, "1985" to 1985, "geboren im Jahr 1985" to 1985,
            "wird 40" to day.year - 40, "Ronny wird 40 Jahre alt" to day.year - 40, "Er wird dann 40." to day.year - 40,
        )) {
            val e = birthday("Ronny")
            assertNull(words, age(e))
            val after = Store.changeBySpeech(app, e, words)
            assertEquals(words, year, Plan.birthYear(after!!.entry, zone))
            assertEquals(words, "Geburtstag Ronny", saved(e.id).title)
            assertEquals(words, e.start, saved(e.id).start)
            // "Undo" brings back how it was.
            Store.restore(app, saved(e.id), Prefs.takeBefore(app, e.id)!!)
            assertNull(words, age(saved(e.id)))
            Store.remove(app, saved(e.id))
        }
        // On anything else these are words like any others.
        val party = Store.save(app, Parsed(Kind.APPOINTMENT, "Klassentreffen", day.atStartOfDay(), null, true), "x")
        assertNull(Store.birthSaid(party, "Jahrgang 1985"))
        // Not born yet, or not any more.
        assertNull(Store.birthSaid(birthday("Ronny"), (today.year + 2).toString()))
    }

    @Test fun aYearOrAnAgeIsUnderstoodWithTheDay() {
        fun year(text: String) = Store.saveBirthdays(app, text).single().also { Store.remove(app, it) }.let { it.title to Plan.birthYear(it, zone) }
        val d = said(day)
        assertEquals("Geburtstag Oma" to 1946, year("Oma $d 1946"))
        assertEquals("Geburtstag Oma" to day.year - 80, year("Oma wird am $d 80"))
        assertEquals("Geburtstag Oma" to day.year - 80, year("Oma wird am $d 80 Jahre alt"))
        assertEquals("Geburtstag Opa Karl" to 1944, year("Opa Karl $d Jahrgang 1944"))
        assertEquals("Geburtstag Tante Erika" to 1950, year("Tante Erika hat am $d Geburtstag und ist 1950 geboren"))
        assertEquals("Geburtstag Ronny" to null, year("Ronny $d"))
        // Among the appointments a class reunion stays one.
        val reunion = Store.readAllByRules(app, "Klassentreffen Jahrgang 1964 am $d").single()
        assertEquals("Klassentreffen Jahrgang 1964", reunion.title)
        assertNull(reunion.repeat)
    }

    /** Born this year: next time it is one. */
    @Test fun aBabyTurnsOne() {
        val born = today.minusDays(30)
        val e = Store.saveBirthdays(app, "Mia ${said(born)} ${born.year}").single()
        assertEquals("wird ${Store.nextDate(born).year - born.year}", age(e))
        assertEquals(born.year, Plan.birthYear(e, zone))
    }

    /** Said once more with the year, a birthday is there once, and has it. */
    @Test fun saidAgainWithTheYearItGainsIt() {
        val e = birthday("Oma")
        val other = birthday("Opa", day.plusDays(9))
        val again = Store.saveBirthdays(app, "Omas Geburtstag ${said(day)} 1946 und Mia ${said(day.plusDays(1))} 2015")
        assertEquals(3, Db(app).all().size)
        assertEquals(e.id, again.first().id)
        assertEquals(1946, Plan.birthYear(saved(e.id), zone))
        assertEquals("Geburtstag Oma", saved(e.id).title)
        // Taken back, only what was new goes.
        Store.takeBack(app, again, again.map { it.id }.filter { Prefs.hasBefore(app, it) })
        assertEquals(setOf(e.id, other.id), Db(app).all().map { it.id }.toSet())
        assertNull(age(saved(e.id)))
        // The same day, somebody else: another birthday.
        birthday("Mia")
        assertEquals(3, Db(app).all().size)
    }

    /** On a photo or a list a birthday that only lacks its year counts as new, so it is ticked. */
    @Test fun aListWithTheYearsFillsThemIn() {
        val e = birthday("Oma")
        fun read(line: String) = Store.asBirthday(app, de.silvertax.merks.parse.BirthdayReader.read(line, today).single().toParsed(""))!!
        val without = read("Oma ${day.dayOfMonth}.${day.monthValue}.")
        val with = read("Oma ${day.dayOfMonth}.${day.monthValue}.1946")
        assertTrue(Store.isKnown(without, Db(app).all()))
        assertFalse(Store.isKnown(with, Db(app).all()))
        Store.saveAll(app, listOf(Store.New(with, Store.PHOTO_MARK + "Oma")))
        assertEquals(e.id, Db(app).all().single().id)
        assertTrue(Store.isKnown(with, Db(app).all()))
        assertEquals("wird ${day.year - 1946}", age(saved(e.id)))
    }

    /** "Undo" of an older change must not delete the entry, once another one came after it. */
    @Test fun anOldUndoDeletesNothing() {
        val a = birthday("Ronny")
        val b = birthday("Mia", day.plusDays(1))
        Store.changeBySpeech(app, a, "Geburtsjahr 1985")
        Store.changeBySpeech(app, b, "Geburtsjahr 2015")
        fun undo(id: Long) = UndoReceiver().onReceive(app, Intent(app, UndoReceiver::class.java).putExtra("id", id).putExtra("changed", true))
        undo(a.id)
        assertEquals(1985, Plan.birthYear(saved(a.id), zone))
        undo(b.id)
        assertNull(Plan.birthYear(saved(b.id), zone))
    }

    // ---------- 29 February ----------

    @Test fun oneOnALeapDayComesEveryYear() {
        for (year in listOf(null, 2004)) {
            val e = Store.saveBirthdays(app, "Leo 29. Februar" + year?.let { " $it" }.orEmpty()).single()
            assertEquals(year, Plan.birthYear(e, zone))
            val next = Instant.ofEpochMilli(Plan.upcoming(e, System.currentTimeMillis(), zone)!!.start).atZone(zone).toLocalDate()
            assertTrue("$next", next.isBefore(today.plusDays(367)))
            // Shown, and saved unchanged, on its own day.
            val a = editing(e)
            assertEquals("29. Februar", a.shown(R.id.date_value))
            a.setBorn(2000)
            a.save()
            assertEquals(29, dayOf(saved(e.id)).dayOfMonth)
            assertEquals(2000, Plan.birthYear(saved(e.id), zone))
            Store.remove(app, e)
        }
        assertFalse(Store.canBeBorn(LocalDate.of(2024, 2, 29), 2023))
    }

    // ---------- What is kept ----------

    @Test fun backupsHaveTheYearAndTheTimes() {
        Store.setBorn(app, birthday("Ronny"), 1985)
        Prefs.setBirthdayLeads(app, listOf(Ahead.WEEK, 0))
        Prefs.setBirthdayTime(app, LocalTime.of(10, 30))
        val out = ByteArrayOutputStream()
        Backup.write(app, out)
        Store.remove(app, Db(app).all().single())
        Prefs.setBirthdayLeads(app, emptyList())
        Prefs.setBirthdayTime(app, LocalTime.of(7, 0))
        val content = Backup.read(ByteArrayInputStream(out.toByteArray()))!!
        Backup.restore(app, content)
        assertEquals(1985, Plan.birthYear(Db(app).all().single(), zone))
        assertEquals(listOf(Ahead.WEEK, 0), Prefs.birthdayLeads(app))
        assertEquals(LocalTime.of(10, 30), Prefs.birthdayTime(app))
        // Added to what is there, it is still the same birthday, also with its year taken out.
        Store.setBorn(app, Db(app).all().single(), null)
        assertEquals(0, Backup.add(app, content))
    }

    /** From before the year was kept: read from the day the series begins with. */
    @Test fun olderBirthdaysKeepTheirAge() {
        fun old(title: String, first: LocalDate, raw: String = "x") = Entry(
            0, Kind.APPOINTMENT, title, raw, ms(first), null, true, null, System.currentTimeMillis(), repeat = Repeat(RepeatUnit.YEAR, 1),
        ).let { it.copy(id = Db(app).insert(it)) }
        val e = old("Geburtstag Oma", day.withYear(1946))
        assertEquals("wird ${day.year - 1946}", age(saved(e.id)))
        assertEquals("Geburtsjahr 1946", editing(e).shown(R.id.born_value))
        // Taken over from a calendar the first year says nothing, but it can be entered.
        val copy = old("Mia Muster", day.withYear(1970), Store.CALENDAR_MARK + "Geburtstage")
        assertNull(age(copy))
        val a = editing(copy)
        assertEquals("Geburtsjahr eintragen", a.shown(R.id.born_value))
        a.setBorn(2015)
        a.save()
        assertEquals("wird ${day.year - 2015}", age(saved(copy.id)))
        assertEquals("Mia Muster", saved(copy.id).title)
    }

    // ---------- Where the age is said ----------

    @Test fun theAgeIsSaidWhereTheBirthdayIs() {
        val soon = today.plusDays(1)
        val e = birthday("Oma", soon, soon.year - 80)
        val now = System.currentTimeMillis()
        assertEquals("Morgen · wird 80", Format.whens(app, e, ms(soon), now, tile = true).first())
        assertEquals("Morgen", Format.whens(app, e, ms(soon), now, tile = true).last())
        assertEquals("Morgen · wird 80", Format.whens(app, e, ms(soon), now, tile = false).first())
        assertTrue(Share.line(app, e, ms(soon)).endsWith("Geburtstag Oma (wird 80)"))
        assertTrue(Answers.to(app, "Wann hat Oma Geburtstag?")!!.text.contains("Geburtstag Oma (wird 80)"))
        Prefs.setNextUpNotification(app, true)
        Glance.refresh(app)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last()
        assertEquals("Morgen · wird 80", shown.extras.getCharSequence("android.text").toString())
    }

    // ---------- Reminders of their own ----------

    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private fun next(e: Entry, now: Long = System.currentTimeMillis()) = Plan.nextTrigger(e, now, Prefs.reminding(app), zone)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }

    /** Until they are chosen, as it was; from then on whatever is set for appointments. */
    @Test fun birthdaysHaveTimesOfTheirOwn() {
        assertEquals(listOf(Ahead.EVE, 0), Prefs.birthdayLeads(app))
        val e = birthday("Ronny")
        assertEquals(day.minusDays(1).atTime(18, 0), next(e))
        assertEquals(day.atTime(8, 0), next(e, ms(day.minusDays(1), LocalTime.of(18, 0))))
        // Another choice for appointments leaves them alone.
        Prefs.setLeads(app, emptySet())
        assertEquals(day.minusDays(1).atTime(18, 0), next(e))
        val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Besuch", day.atStartOfDay(), null, true), "x")
        assertNull(next(visit))
        // And theirs leaves the appointments alone.
        Prefs.setLeads(app, setOf(Lead.DAY))
        Prefs.setBirthdayLeads(app, listOf(Ahead.WEEK, 0))
        Prefs.setBirthdayTime(app, LocalTime.of(10, 30))
        assertEquals(day.minusDays(7).atTime(10, 30), next(e))
        assertEquals(day.atTime(10, 30), next(e, ms(day.minusDays(7), LocalTime.of(10, 30))))
        assertEquals(day.minusDays(1).atTime(8, 0), next(visit))
        Prefs.setBirthdayLeads(app, emptyList())
        assertNull(next(e))
        // Times of its own go before both.
        assertEquals(day.minusDays(3).atTime(10, 30), next(e.copy(remind = listOf(3 * Ahead.DAY))))
    }

    /** "Erinnere mich an Omas Geburtstag": it rings on the day in any case, and ahead of it as all birthdays do. */
    @Test fun aReminderOfABirthdayRingsAheadToo() {
        val e = Store.save(app, Parsed(Kind.REMINDER, "Omas Geburtstag", day.atTime(9, 0), null, false, Repeat(RepeatUnit.YEAR, 1)), "x")
        assertEquals(day.minusDays(1).atTime(18, 0), next(e))
        assertEquals(day.atTime(9, 0), next(e, ms(day.minusDays(1), LocalTime.of(18, 0))))
        Prefs.setBirthdayLeads(app, emptyList())
        assertEquals(day.atTime(9, 0), next(e))
        val a = editing(e)
        assertEquals("09:00", a.shown(R.id.time_value))
        assertEquals(listOf("Zur Uhrzeit"), a.reminders())
    }

    @Test fun theSettingsHaveBothApart() {
        val e = birthday("Ronny")
        val s = settings(SettingsActivity.Page.REMINDERS)
        fun value(id: Int) = s.findViewById<TextView>(id).text.toString()
        assertEquals("Am Vorabend um 18 Uhr, 1 Stunde vorher", value(R.id.leads_value))
        assertEquals("Am Vorabend um 18 Uhr, am Tag selbst", value(R.id.birthday_leads_value))
        assertEquals("08:00 Uhr", value(R.id.birthday_time_value))

        s.findViewById<View>(R.id.row_birthday_leads).performClick()
        val list = dialog().listView
        assertEquals(
            listOf("2 Wochen vorher", "1 Woche vorher", "3 Tage vorher", "1 Tag vorher", "Am Vorabend um 18 Uhr", "Am Tag selbst"),
            (0 until list.adapter.count).map { list.adapter.getItem(it).toString() },
        )
        for (i in 0 until list.adapter.count) list.adapter.getView(i, null, list)
        for (i in listOf(1, 4)) list.performItemClick(list.adapter.getView(i, null, list), i, i.toLong())
        dialog().press(DialogInterface.BUTTON_POSITIVE)
        assertEquals("1 Woche vorher, am Tag selbst", value(R.id.birthday_leads_value))
        assertEquals("Am Vorabend um 18 Uhr, 1 Stunde vorher", value(R.id.leads_value))
        s.setBirthdayTime(LocalTime.of(10, 0))
        assertEquals("10:00 Uhr", value(R.id.birthday_time_value))
        assertTrue(s.findViewById<View>(R.id.row_birthday_time).isEnabled)
        // Existing birthdays follow.
        assertEquals(day.minusDays(7).atTime(10, 0), next(e))
        val until = System.currentTimeMillis() + 5000
        while (alarms.scheduledAlarms.none { it.triggerAtMs == ms(day.minusDays(7), LocalTime.of(10, 0)) } && System.currentTimeMillis() < until) Thread.sleep(20)
        val near = day.minusDays(7).isBefore(today.plusDays(30))
        if (near) assertTrue(alarms.scheduledAlarms.any { it.triggerAtMs == ms(day.minusDays(7), LocalTime.of(10, 0)) })

        // Only the evening before has its hour; then there is no time to choose.
        s.setBirthdayLeads(listOf(Ahead.EVE))
        assertFalse(s.findViewById<View>(R.id.row_birthday_time).isEnabled)
    }

    /** On the form it says so, and a birthday can have its own. */
    @Test fun oneBirthdayCanRemindDifferently() {
        val e = birthday("Ronny")
        val a = editing(e)
        assertEquals(listOf("Am Vorabend um 18 Uhr", "Am Tag selbst um 08:00 Uhr"), a.reminders())
        a.setRemind(listOf(Ahead.WEEK))
        assertEquals(listOf("1 Woche vorher um 08:00 Uhr"), a.reminders())
        a.save()
        assertEquals(listOf(Ahead.WEEK), saved(e.id).remind)
        assertEquals(day.minusDays(7).atTime(8, 0), next(saved(e.id)))
        // A whole day of any other kind has no hours to count back from either.
        val visit = Store.save(app, Parsed(Kind.APPOINTMENT, "Besuch", day.atStartOfDay(), null, true), "x")
        assertEquals(listOf("Am Vorabend um 18 Uhr", "Am Tag selbst um 08:00 Uhr"), editing(visit).reminders())
        // What is on the birthdays tab reminds as birthdays do, and the form says so: a wedding day, too.
        Prefs.setBirthdayLeads(app, listOf(Ahead.WEEK))
        Prefs.setBirthdayTime(app, LocalTime.of(10, 0))
        val wedding = Store.save(app, Parsed(Kind.APPOINTMENT, "Hochzeitstag", day.atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1)), "x")
        assertEquals(listOf("1 Woche vorher um 10:00 Uhr"), editing(wedding).reminders())
        assertEquals(day.minusDays(7).atTime(10, 0), next(wedding))
        assertEquals(listOf("Am Vorabend um 18 Uhr", "Am Tag selbst um 08:00 Uhr"), editing(visit).reminders())
    }

    /** The reminder says when, and how old someone turns. */
    @Test fun theReminderSaysHowOldSomeoneTurns() {
        val soon = today.plusDays(1)
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun text(e: Entry): String {
            Scheduler.notify(app, e, System.currentTimeMillis())
            return nm.getNotification(e.id.toInt()).extras.getCharSequence("android.text").toString()
        }
        assertEquals("Morgen · wird 80", text(birthday("Oma", soon, soon.year - 80)))
        val ringing = Store.save(app, Parsed(Kind.REMINDER, "Opas Geburtstag", soon.withYear(soon.year - 75).atTime(9, 0), null, false, Repeat(RepeatUnit.YEAR, 1)), "x")
        assertEquals("Morgen · wird 75", text(ringing))
    }
}
