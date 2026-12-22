package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** "Per Sprache ändern": one sentence changes what it says and keeps the rest. Made-up entries. */
class SpokenChangeTest {
    // A Saturday at noon.
    private val now = LocalDateTime.parse("2026-12-19T12:00")
    private fun at(s: String) = LocalDateTime.parse(s)

    private val cleaning = Parsed(Kind.APPOINTMENT, "Putzen", at("2026-12-20T00:00"), null, true)
    private val dentist = Parsed(Kind.APPOINTMENT, "Zahnarzt", at("2026-12-21T10:00"), at("2026-12-21T11:00"), false)
    private val bread = Parsed(Kind.NOTE, "Brot kaufen", null, null, false)

    private fun de(text: String, current: Parsed) = SpokenChange.read(text, current, now, english = false)
    private fun en(text: String, current: Parsed) = SpokenChange.read(text, current, now, english = true, monthFirst = true)

    // ---- Day and time ----

    @Test fun anotherDayKeepsTheTimeAndTheLength() {
        assertEquals(cleaning.copy(start = at("2026-12-21T00:00")), de("Auf Montag", cleaning)!!.entry)
        assertEquals(dentist.copy(start = at("2026-12-23T10:00"), end = at("2026-12-23T11:00")), de("Auf Mittwoch", dentist)!!.entry)
        assertEquals(dentist.copy(start = at("2026-12-22T10:00"), end = at("2026-12-22T11:00")), de("Ähm, doch lieber am Dienstag", dentist)!!.entry)
    }

    @Test fun anotherTimeKeepsTheDay() {
        assertEquals(dentist.copy(start = at("2026-12-21T15:00"), end = at("2026-12-21T16:00")), de("Um 15 Uhr", dentist)!!.entry)
        // On another day than today, "um 8" is the morning, though 8 is over today.
        assertEquals(dentist.copy(start = at("2026-12-21T08:00"), end = at("2026-12-21T09:00")), de("Um 8", dentist)!!.entry)
        // A whole day gets a time.
        assertEquals(Parsed(Kind.APPOINTMENT, "Putzen", at("2026-12-20T14:00"), null, false), de("Um 14 Uhr", cleaning)!!.entry)
    }

    @Test fun dayAndTimeTogether() {
        assertEquals(dentist.copy(start = at("2026-12-25T09:00"), end = at("2026-12-25T10:00")), de("Freitag um 9 Uhr", dentist)!!.entry)
        assertEquals(dentist.copy(start = at("2026-12-28T16:00"), end = at("2026-12-28T17:45")), de("Am 28. Dezember von 16 bis 17:45 Uhr", dentist)!!.entry)
    }

    @Test fun laterAndEarlier() {
        assertEquals(dentist.copy(start = at("2026-12-21T11:00"), end = at("2026-12-21T12:00")), de("Eine Stunde später", dentist)!!.entry)
        assertEquals(dentist.copy(start = at("2026-12-21T09:30"), end = at("2026-12-21T10:30")), de("Eine halbe Stunde früher", dentist)!!.entry)
        assertEquals(dentist.copy(start = at("2026-12-21T11:30"), end = at("2026-12-21T12:30")), de("Anderthalb Stunden später", dentist)!!.entry)
        assertEquals(dentist.copy(start = at("2026-12-23T10:00"), end = at("2026-12-23T11:00")), de("Zwei Tage später", dentist)!!.entry)
        assertEquals(cleaning.copy(start = at("2026-12-27T00:00")), de("Eine Woche später", cleaning)!!.entry)
    }

    @Test fun wholeDayOrNoDate() {
        assertEquals(Parsed(Kind.APPOINTMENT, "Zahnarzt", at("2026-12-21T00:00"), null, true), de("Ganztägig", dentist)!!.entry)
        assertEquals(Parsed(Kind.NOTE, "Putzen", null, null, false), de("Als Notiz", cleaning)!!.entry)
    }

    // ---- Name ----

    @Test fun aNewName() {
        assertEquals(cleaning.copy(title = "Fenster putzen"), de("Heißt Fenster putzen", cleaning)!!.entry)
        assertEquals(cleaning.copy(title = "Fenster putzen"), de("Soll Fenster putzen heißen", cleaning)!!.entry)
        assertEquals(dentist.copy(title = "Hautarzt"), de("Nicht Zahnarzt, sondern Hautarzt", dentist)!!.entry)
        // Words that say nothing else are the name.
        assertEquals(cleaning.copy(title = "Fenster putzen"), de("Fenster putzen", cleaning)!!.entry)
    }

    @Test fun aNewNameWithADay() {
        assertEquals(
            Parsed(Kind.APPOINTMENT, "Fenster putzen", at("2026-12-21T10:00"), null, false),
            de("Heißt Fenster putzen am Montag um 10 Uhr", cleaning)!!.entry,
        )
    }

    // ---- Note ----

    @Test fun somethingForTheNote() {
        assertEquals(SpokenChange.Result(dentist, addNote = "Versichertenkarte mitnehmen"), de("Notiz: Versichertenkarte mitnehmen", dentist))
        assertEquals(SpokenChange.Result(dentist, addNote = "Versichertenkarte mitnehmen"), de("Versichertenkarte mitnehmen", dentist))
        assertEquals(SpokenChange.Result(dentist, clearNote = true), de("Notiz löschen", dentist))
    }

    // ---- How often, and what kind ----

    @Test fun howOftenItComesBack() {
        val weekly = cleaning.copy(repeat = Repeat(RepeatUnit.WEEK, 1))
        assertEquals(weekly, de("Jede Woche", cleaning)!!.entry)
        assertEquals(cleaning, de("Nur einmal", weekly)!!.entry)
        // "Every Monday": the day and the rhythm.
        assertEquals(cleaning.copy(start = at("2026-12-21T00:00"), repeat = Repeat(RepeatUnit.WEEK, 1)), de("Jeden Montag", cleaning)!!.entry)
        val birthday = Parsed(Kind.APPOINTMENT, "Omas Geburtstag", at("2027-03-03T00:00"), null, true, Repeat(RepeatUnit.YEAR, 1))
        assertEquals(birthday.copy(start = at("2027-03-04T00:00")), de("Auf den 4. März", birthday)!!.entry)
    }

    @Test fun anotherKind() {
        assertEquals(Parsed(Kind.REMINDER, "Zahnarzt", at("2026-12-21T10:00"), null, false), de("Als Erinnerung", dentist)!!.entry)
        assertEquals(Parsed(Kind.REMINDER, "Putzen", at("2026-12-20T08:00"), null, false), de("Erinnere mich um 8", cleaning)!!.entry)
        // A note gets a date.
        assertEquals(Parsed(Kind.APPOINTMENT, "Brot kaufen", at("2026-12-20T10:00"), null, false), de("Morgen um 10", bread)!!.entry)
        assertEquals(Parsed(Kind.REMINDER, "Brot kaufen", at("2026-12-20T09:00"), null, false), de("Erinnere mich morgen", bread)!!.entry)
    }

    @Test fun nothingToChange() {
        assertNull(de("", cleaning))
        assertNull(de("Ähm", cleaning))
        assertNull(de("Putzen", cleaning))
        // A note has nothing to remind of without a day.
        assertNull(de("Als Termin", bread))
    }

    // ---- English ----

    @Test fun inEnglish() {
        val dentistEn = dentist.copy(title = "Dentist")
        assertEquals(dentistEn.copy(start = at("2026-12-22T10:00"), end = at("2026-12-22T11:00")), en("Move it to Tuesday", dentistEn)!!.entry)
        assertEquals(dentistEn.copy(start = at("2026-12-21T15:00"), end = at("2026-12-21T16:00")), en("At 3 pm", dentistEn)!!.entry)
        assertEquals(dentistEn.copy(start = at("2026-12-21T11:00"), end = at("2026-12-21T12:00")), en("An hour later", dentistEn)!!.entry)
        assertEquals(dentistEn.copy(title = "Dermatologist"), en("Call it dermatologist", dentistEn)!!.entry)
        assertEquals(SpokenChange.Result(dentistEn, addNote = "Bring the insurance card"), en("Note: bring the insurance card", dentistEn))
        assertEquals(dentistEn.copy(repeat = Repeat(RepeatUnit.YEAR, 1)), en("Every year", dentistEn)!!.entry)
        assertEquals(Parsed(Kind.REMINDER, "Dentist", at("2026-12-21T10:00"), null, false), en("As a reminder", dentistEn)!!.entry)
        assertTrue(en("Just once", dentistEn.copy(repeat = Repeat(RepeatUnit.WEEK, 1)))!!.entry.repeat == null)
    }

    // ---- Gone, off, its end, its reminder ----

    @Test fun deletedByVoice() {
        for (words in listOf("Löschen", "Lösch den Termin", "Lösche es bitte", "Den Termin löschen", "Bitte entfernen", "Hat sich erledigt", "Weg damit")) {
            val r = de(words, dentist)
            assertTrue(words, r != null && r.remove && !r.oneDate)
        }
        for (words in listOf("Delete it", "Remove the appointment", "Cancel it")) assertTrue(words, en(words, dentist)!!.remove)
        // A note called so stays a note; "abbrechen" changes nothing.
        assertEquals("Fotos löschen", de("Heißt Fotos löschen", bread)!!.entry.title)
        assertNull(de("Abbrechen", dentist))
        assertNull(en("Cancel", dentist))
    }

    /** "Fällt aus": of a series one date, the next or the one said. */
    @Test fun oneDateFallsAway() {
        val choir = Parsed(Kind.APPOINTMENT, "Chor", at("2026-12-21T18:00"), null, false, Repeat(RepeatUnit.WEEK, 1))
        for (words in listOf("Fällt aus", "Fällt diese Woche aus", "Ist abgesagt", "Diese Woche nicht")) {
            val r = de(words, choir)
            assertTrue(words, r != null && r.remove && r.oneDate)
        }
        assertEquals(java.time.LocalDate.parse("2027-01-04"), de("Fällt am 4. Januar aus", choir)!!.day)
        assertTrue(en("Skip this week", choir)!!.oneDate)
        assertTrue(en("It is cancelled", choir)!!.oneDate)
        assertTrue(en("It's off this week", choir)!!.oneDate)
    }

    @Test fun whenItEnds() {
        assertEquals(dentist.copy(end = at("2026-12-21T12:00")), de("Bis 12 Uhr", dentist)!!.entry)
        assertEquals(dentist.copy(end = at("2026-12-21T12:30")), de("Geht bis halb eins", dentist)!!.entry)
        assertEquals(dentist.copy(end = at("2026-12-21T12:00")), de("Dauert zwei Stunden", dentist)!!.entry)
        assertEquals(dentist.copy(end = at("2026-12-21T11:30")), en("It lasts 90 minutes", dentist)!!.entry)
        assertEquals(dentist.copy(end = at("2026-12-21T13:00")), en("Until 1 pm", dentist)!!.entry)
        // Several days.
        assertEquals(cleaning.copy(end = at("2026-12-23T00:00")), de("Bis Mittwoch", cleaning)!!.entry)
    }

    @Test fun whenItReminds() {
        assertEquals(dentist.copy(remind = listOf(120)), de("Erinnere mich zwei Stunden vorher", dentist)!!.entry)
        assertEquals(dentist.copy(remind = listOf(Ahead.EVE)), de("Bitte am Vorabend erinnern", dentist)!!.entry)
        assertEquals(dentist.copy(remind = emptyList()), de("Ohne Erinnerung", dentist)!!.entry)
        assertEquals(dentist.copy(remind = listOf(30)), en("Remind me half an hour before", dentist)!!.entry)
        // Together with another time.
        assertEquals(
            dentist.copy(start = at("2026-12-21T15:00"), end = at("2026-12-21T16:00"), remind = listOf(60)),
            de("Um 15 Uhr und erinnere mich eine Stunde vorher", dentist)!!.entry,
        )
        // A time of its own stays when something else changes.
        assertEquals(listOf(120), de("Auf Mittwoch", dentist.copy(remind = listOf(120)))!!.entry.remind)
    }
}
