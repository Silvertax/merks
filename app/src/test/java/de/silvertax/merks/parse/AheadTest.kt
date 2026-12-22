package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Erinnere mich zwei Stunden vorher": the times said, and the text without the words for them. */
class AheadTest {
    private fun de(text: String) = Ahead.take(text, english = false)?.let { it.times to it.rest }
    private fun en(text: String) = Ahead.take(text, english = true)?.let { it.times to it.rest }

    @Test fun amounts() {
        for ((words, minutes) in listOf(
            "zwei Stunden" to 120, "eine Stunde" to 60, "30 Minuten" to 30, "eine halbe Stunde" to 30, "eine Viertelstunde" to 15,
            "anderthalb Stunden" to 90, "einen Tag" to Ahead.DAY, "zwei Tage" to 2 * Ahead.DAY, "eine Woche" to Ahead.WEEK, "2h" to 120, "eine Dreiviertelstunde" to 45,
        )) assertEquals(words, listOf(minutes) to "Zahnarzt", de("Zahnarzt, erinnere mich $words vorher"))
        for ((words, minutes) in listOf(
            "two hours" to 120, "an hour" to 60, "half an hour" to 30, "a quarter of an hour" to 15, "an hour and a half" to 90, "a day" to Ahead.DAY, "10 minutes" to 10, "a week" to Ahead.WEEK,
        )) assertEquals(words, listOf(minutes) to "Dentist", en("Dentist, remind me $words before"))
    }

    @Test fun severalAndNamedOnes() {
        assertEquals(listOf(Ahead.DAY, 60) to "Arzt", de("Arzt, erinnere mich einen Tag und eine Stunde vorher"))
        assertEquals(listOf(Ahead.EVE) to "Arzt", de("Arzt mit Erinnerung am Vorabend"))
        assertEquals(listOf(Ahead.EVE) to "Arzt", de("Arzt, erinnere mich am Abend vorher"))
        assertEquals(listOf(Ahead.DAY) to "Arzt", de("Arzt, erinnere mich am Tag vorher"))
        assertEquals(listOf(Ahead.EVE) to "Doctor", en("Doctor, remind me the night before"))
        assertEquals(emptyList<Int>() to "Arzt", de("Arzt ohne Erinnerung"))
    }

    /** Without a word for reminding, or without an amount, it is about something else. */
    @Test fun nothingOfTheKind() {
        assertNull(de("Zwei Stunden vorher nichts essen"))
        assertNull(de("Erinnere mich morgen um 10 an den Zahnarzt"))
        assertNull(en("Come 10 minutes before"))
        assertNull(en("Remind me tomorrow at 10 about the dentist"))
    }
}
