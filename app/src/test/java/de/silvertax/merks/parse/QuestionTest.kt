package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** What is a question about the plans, and what is a new entry after all. */
class QuestionTest {
    // Tuesday, 14:05
    private val now = LocalDateTime.of(2026, 12, 22, 14, 5)
    private val today = now.toLocalDate()

    private fun de(text: String) = Question.read(text, now, english = false)
    private fun en(text: String) = Question.read(text, now, english = true)
    private fun day(q: Question?) = q!!.let { assertEquals(it.from, it.to); it.from }

    @Test fun whenIsSomething() {
        assertEquals(listOf("zahnarzt"), de("Wann muss ich zum Zahnarzt")!!.words)
        assertEquals(listOf("zahnarzt"), de("Wann ist nochmal mein Termin beim Zahnarzt?")!!.words)
        assertEquals(listOf("oma", "geburtstag"), de("Wann hat Oma Geburtstag")!!.words)
        assertEquals(listOf("elternabend"), de("Um wie viel Uhr beginnt der Elternabend")!!.words)
        assertEquals(listOf("yoga"), de("Sag mir bitte, wann Yoga ist")!!.words)
        assertEquals(listOf("dentist"), en("When is my dentist appointment")!!.words)
        assertEquals(listOf("grandma", "birthday"), en("When is grandma's birthday?")!!.words)
        assertEquals(listOf("choir"), en("What time does choir start")!!.words)
    }

    @Test fun whatIsNext() {
        for (text in listOf("Wann ist mein nächster Termin", "Was ist als Nächstes geplant", "Was ist mein nächster Termin?")) assertTrue(text, de(text)!!.next)
        assertTrue(en("When is my next appointment")!!.next)
        val dentist = de("Wann ist mein nächster Termin beim Zahnarzt")!!
        assertTrue(dentist.next)
        assertEquals(listOf("zahnarzt"), dentist.words)
    }

    @Test fun whatIsOnADay() {
        assertEquals(today.plusDays(1), day(de("Was steht morgen an")))
        assertEquals(today.plusDays(2), day(de("Was liegt übermorgen an?")))
        assertEquals(LocalDate.of(2026, 12, 25), day(de("Habe ich am Freitag schon was vor")))
        assertEquals(LocalDate.of(2026, 12, 25), day(de("Hab ich Freitag einen Termin")))
        assertEquals(today, day(de("Was ist heute los")))
        assertEquals(LocalDate.of(2027, 1, 14), day(de("Was habe ich am 14. Januar vor")))
        assertEquals(today.plusDays(1), day(en("What do I have tomorrow")))
        assertEquals(LocalDate.of(2026, 12, 25), day(en("Do I have anything on Friday")))
        assertEquals(today, day(en("What's on today?")))
    }

    @Test fun whatIsOnInAWeekOrAMonth() {
        fun span(q: Question?) = q!!.from to q.to
        assertEquals(LocalDate.of(2026, 12, 28) to LocalDate.of(2027, 1, 3), span(de("Welche Termine habe ich nächste Woche")))
        assertEquals(today to LocalDate.of(2026, 12, 27), span(de("Was steht diese Woche an")))
        assertEquals(LocalDate.of(2026, 12, 26) to LocalDate.of(2026, 12, 27), span(de("Was ist am Wochenende los")))
        assertEquals(LocalDate.of(2027, 1, 1) to LocalDate.of(2027, 1, 31), span(de("Welche Termine habe ich im Januar")))
        assertEquals(today to LocalDate.of(2026, 12, 31), span(de("Welche Geburtstage sind im Dezember")))
        assertEquals(LocalDate.of(2026, 12, 28) to LocalDate.of(2027, 1, 3), span(en("What's on next week")))
        assertEquals(LocalDate.of(2027, 3, 1) to LocalDate.of(2027, 3, 31), span(en("Which appointments do I have in March")))
        // Everything there is.
        assertEquals(today to null, span(de("Welche Termine habe ich")))
    }

    /** Memos that only begin like a question, or hold such words. */
    @Test fun whatIsNoQuestion() {
        for (text in listOf(
            "Was ich morgen mitbringen muss: Handtuch und Schuhe",
            "Morgen um 10 Zahnarzt",
            "Habe ich dir schon erzählt dass die Katze Junge bekommen hat und alle gesund sind und es ihnen gut geht",
            "Steuer machen",
            "Notiz was Oma sich wünscht",
            "Freitag hab ich um 15 Uhr Friseur",
            "Was für ein schöner Tag",
            "Was Süßes kaufen",
            "Welche Farbe für das Wohnzimmer",
        )) assertNull(text, de(text))
        for (text in listOf("Whenever I am in town buy bread", "What a nice day", "Dentist tomorrow at 10", "Buy milk", "Is it time for new tyres")) assertNull(text, en(text))
    }

    @Test fun namesMatchWithTheirEndings() {
        val q = Question(listOf("zahnarzttermin", "oma"))
        assertEquals(1, q.matches("Zahnarzt bei Muster"))
        assertEquals(1, q.matches("Geburtstag Oma"))
        assertEquals(0, q.matches("Friseur"))
        // Short words only as they are.
        assertEquals(0, Question(listOf("tim")).matches("Zeitimpfung"))
        assertEquals(1, Question(listOf("tim")).matches("Geburtstag Tim"))
    }
}
