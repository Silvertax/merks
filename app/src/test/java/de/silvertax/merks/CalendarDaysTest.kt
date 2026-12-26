package de.silvertax.merks

import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** What is on which day of the calendar, as the month and the list below it show it. */
class CalendarDaysTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun day(s: String): LocalDate = LocalDate.parse(s)

    /** A Saturday, at three in the afternoon. */
    private val now = at("2026-12-26T15:00")
    private var id = 0L

    private fun entry(
        title: String, start: String?, end: String? = null, allDay: Boolean = false, repeat: Repeat? = null, kind: Kind = Kind.APPOINTMENT,
        done: Boolean = false, snooze: String? = null, without: List<String> = emptyList(),
    ) = Entry(
        ++id, kind, title, "x", start?.let { at(it) }, end?.let { at(it) }, allDay, null, at("2026-01-01T00:00"), done, snooze?.let { at(it) }, repeat,
        without = without.map { day(it).toEpochDay() },
    )

    private fun agenda(vararg entries: Entry, now: Long = this.now) = Agenda(entries.toList(), now, zone)
    private fun Agenda.titles(day: String) = on(day(day)).map { it.entry.title }

    /** The days from [from] to [to] with something on them, each with its number in the month. */
    private fun Agenda.days(from: String, to: String): List<Int> =
        generateSequence(day(from)) { it.plusDays(1) }.takeWhile { !it.isAfter(day(to)) }.filter { on(it).isNotEmpty() }.map { it.dayOfMonth }.toList()

    @Test fun aSeriesIsOnEachOfItsDays() {
        val weekly = agenda(entry("Chor", "2026-11-04T19:00", "2026-11-04T20:30", repeat = Repeat(RepeatUnit.WEEK, 1), without = listOf("2027-01-13")))
        assertEquals(listOf(30, 6, 20, 27), weekly.days("2026-12-01", "2027-01-31"))
        // By the clock on the wall, also after the change to summer time.
        assertEquals(at("2027-03-24T19:00"), weekly.on(day("2027-03-24")).single().start)
        assertEquals(at("2027-03-31T19:00"), weekly.on(day("2027-03-31")).single().start)
        val fortnightly = agenda(entry("Fußpflege", "2026-12-01T09:00", repeat = Repeat(RepeatUnit.WEEK, 2)))
        assertEquals(listOf(29, 12, 26), fortnightly.days("2026-12-01", "2027-01-31"))
        val ends = agenda(entry("Kurs", "2026-12-28T09:00", repeat = Repeat(RepeatUnit.DAY, 3, day("2027-01-05"))))
        assertEquals(listOf(28, 31, 3), ends.days("2026-12-01", "2027-01-31"))
        val monthly = agenda(entry("Miete", "2026-10-31T00:00", allDay = true, repeat = Repeat(RepeatUnit.MONTH, 1)))
        assertEquals(listOf(31, 31, 28, 31), monthly.days("2026-12-01", "2027-03-31"))
    }

    @Test fun severalDaysAreOnEachOfThem() {
        val a = agenda(
            entry("Urlaub", "2027-01-30T00:00", "2027-02-02T00:00", allDay = true),
            entry("Kongress", "2027-01-08T18:00", "2027-01-10T12:00"),
            entry("Feier", "2027-01-15T22:00", "2027-01-16T01:00"),
            entry("Schicht", "2027-01-20T00:00", "2027-01-21T00:00"),
        )
        // Across the end of the month, and to the last day even if it ends at noon; a night out is on one day only.
        assertEquals(listOf(8, 9, 10, 15, 20, 30, 31), a.days("2027-01-01", "2027-01-31"))
        assertEquals(listOf(1, 2), a.days("2027-02-01", "2027-02-28"))
        assertEquals(at("2027-01-30T00:00"), a.on(day("2027-02-02")).single().start)
    }

    /** Merks keeps nothing of the past: days that are over are empty, and of today there is what the list has. */
    @Test fun todayIsWhatIsLeftOfIt() {
        val a = agenda(
            entry("Yoga", "2026-12-05T09:00", repeat = Repeat(RepeatUnit.WEEK, 1)),
            entry("Chor", "2026-12-05T19:00", repeat = Repeat(RepeatUnit.WEEK, 1)),
            entry("Besuch", "2026-12-24T00:00", "2026-12-27T00:00", allDay = true),
            entry("Herd aus", "2026-12-26T14:00", kind = Kind.REMINDER),
            entry("Paket", "2026-12-26T18:00", done = true),
            entry("Milch", null, kind = Kind.NOTE),
        )
        assertEquals(listOf(26, 27), a.days("2026-12-01", "2026-12-31"))
        // The hour of this morning is over, the reminder that rang is still to be ticked off; what is done comes last.
        assertEquals(listOf("Besuch", "Herd aus", "Chor", "Paket"), a.titles("2026-12-26"))
        // After midnight: what began yesterday evening and goes on.
        val night = agenda(entry("Feier", "2026-12-26T22:00", "2026-12-27T02:00"), now = at("2026-12-27T00:30"))
        assertEquals(listOf("Feier"), night.titles("2026-12-27"))
        assertEquals(emptyList<String>(), night.titles("2026-12-28"))
    }

    @Test fun firstTheWholeDayThenByTheClock() {
        val a = agenda(
            entry("Friseur", "2027-01-08T14:00"), entry("Zahnarzt", "2027-01-08T10:00"), entry("Geburtstag Oma", "1948-01-08T00:00", allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1)),
            entry("Kongress", "2027-01-07T18:00", "2027-01-09T12:00"),
        )
        assertEquals(listOf("Kongress", "Geburtstag Oma", "Zahnarzt", "Friseur"), a.titles("2027-01-08"))
    }

    @Test fun birthdaysHoweverFarOff() {
        val a = agenda(
            entry("Geburtstag Oma", "1948-02-29T00:00", allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1)),
            entry("Geburtstag Paul", "2017-12-26T00:00", allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1)),
        )
        assertEquals(listOf("Geburtstag Oma"), a.titles("2027-02-28"))
        assertEquals(listOf("Geburtstag Oma"), a.titles("2028-02-29"))
        assertEquals(emptyList<String>(), a.titles("2028-02-28"))
        assertEquals(listOf("Geburtstag Paul"), a.titles("2026-12-26"))
        assertEquals(listOf("Geburtstag Paul"), a.titles("2031-12-26"))
    }

    /** A reminder put off is where it rings next, and not where it was. */
    @Test fun aReminderPutOffIsAtItsNewTime() {
        val a = agenda(entry("Müll", "2026-12-26T14:00", kind = Kind.REMINDER, snooze = "2026-12-27T08:00"))
        assertEquals(listOf(27), a.days("2026-12-01", "2026-12-31"))
        assertEquals(at("2026-12-27T08:00"), a.on(day("2026-12-27")).single().start)
        val series = agenda(entry("Tabletten", "2026-12-20T14:00", kind = Kind.REMINDER, snooze = "2026-12-26T16:00", repeat = Repeat(RepeatUnit.DAY, 1)))
        assertEquals(listOf(at("2026-12-26T16:00")), series.on(day("2026-12-26")).map { it.start })
        assertEquals(listOf(at("2026-12-27T14:00")), series.on(day("2026-12-27")).map { it.start })
    }

    /** What is there every day is on its days, but it marks none, and what comes next is not lost among it. */
    @Test fun whatIsThereEveryDayMarksNone() {
        val a = agenda(
            entry("Tabletten", "2015-03-01T08:00", kind = Kind.REMINDER, repeat = Repeat(RepeatUnit.DAY, 1)),
            entry("Arbeit", "2020-06-01T07:00", "2020-06-01T15:00", repeat = Repeat(RepeatUnit.WORKDAY, 1)),
            entry("Zahnarzt", "2027-01-08T10:00"),
            entry("Friseur", "2027-01-11T10:00", done = true),
            entry("Urlaub", "2027-01-07T00:00", "2027-01-09T00:00", allDay = true),
        )
        assertEquals(listOf("Urlaub", "Arbeit", "Tabletten", "Zahnarzt"), a.titles("2027-01-08"))
        assertEquals(listOf("Tabletten"), a.titles("2027-01-10"))
        assertEquals(listOf("Urlaub", "Zahnarzt"), a.special(day("2027-01-08")).map { it.entry.title })
        assertTrue(a.special(day("2027-01-10")).isEmpty() && a.special(day("2027-01-11")).isEmpty())
        // What goes on since before is on the day itself, not after it.
        assertEquals(listOf("Zahnarzt"), a.after(day("2027-01-07")).map { it.entry.title })
        assertEquals(listOf("Urlaub", "Zahnarzt"), a.after(day("2027-01-01")).map { it.entry.title })
    }

    @Test fun whatComesAfterIsSoonestFirstAndNoEndlessList() {
        val a = agenda(
            entry("Chor", "2026-12-30T19:00", repeat = Repeat(RepeatUnit.WEEK, 1)), entry("Zahnarzt", "2027-01-08T10:00"),
            entry("Umzug", "2028-05-01T10:00"),
        )
        assertEquals(listOf("Chor", "Chor", "Zahnarzt", "Chor"), a.after(day("2026-12-26"), 4).map { it.entry.title })
        assertEquals(listOf("2026-12-30", "2027-01-06", "2027-01-08").map { day(it) }, a.after(day("2026-12-26"), 3).map { a.dayOf(it) })
        assertTrue(a.after(day("2026-12-26"), 1000).none { it.entry.title == "Umzug" })
        assertEquals(listOf("Umzug"), a.after(day("2028-04-30"), 1000).map { it.entry.title }.distinct() - "Chor")
    }

    /** Years of a daily series are not counted through one by one. */
    @Test fun oldSeriesAreQuick() {
        val old = (0..199).map { entry("Tabletten $it", "1990-01-01T08:00", kind = Kind.REMINDER, repeat = Repeat(RepeatUnit.DAY, 1 + it % 3)) }
        val begun = System.nanoTime()
        val a = Agenda(old, now, zone)
        assertEquals(true, a.on(day("2027-06-15")).size >= 67)
        assertTrue("${(System.nanoTime() - begun) / 1_000_000} ms", System.nanoTime() - begun < 2_000_000_000)
    }
}
