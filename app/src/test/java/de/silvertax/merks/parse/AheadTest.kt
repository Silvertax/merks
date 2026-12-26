package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** A day and a time of day in one number, beside the minutes before the start. */
    @Test fun aDayAndATime() {
        for ((days, minute) in listOf(0 to 540, 0 to 0, 0 to 1439, 1 to 1140, 23 to 540, 365 to 1)) {
            val n = Ahead.on(days, minute)
            assertTrue("$n", n < Ahead.EVE)
            assertEquals(days to minute, Ahead.dayAndMinute(n))
        }
        // The usual ones stay what they are.
        assertEquals(Ahead.EVE, Ahead.on(1, 18 * 60))
        assertEquals(3 * Ahead.DAY, Ahead.on(3, 8 * 60))
        assertEquals(0, Ahead.on(0, 8 * 60))
        // What begins at an hour is counted back from that: eight in the morning is a time like any other.
        assertEquals(1 to 480, Ahead.dayAndMinute(Ahead.on(1, 8 * 60, wholeDay = false)))
        assertEquals(Ahead.EVE, Ahead.on(1, 18 * 60, wholeDay = false))
        for (usual in listOf(Ahead.EVE, 0, 15, Ahead.DAY)) assertNull(Ahead.dayAndMinute(usual))
        // By the day, and on one day by the clock.
        assertEquals(
            listOf(Ahead.WEEK, Ahead.DAY, Ahead.on(1, 9 * 60), Ahead.EVE, Ahead.on(1, 20 * 60), 120, 0, Ahead.on(0, 9 * 60)),
            Ahead.sorted(listOf(Ahead.on(0, 9 * 60), Ahead.on(1, 20 * 60), 0, Ahead.EVE, 120, Ahead.on(1, 9 * 60), Ahead.WEEK, Ahead.DAY)),
        )
    }
}
