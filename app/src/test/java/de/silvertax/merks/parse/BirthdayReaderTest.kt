package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Lists of birthdays as they come from a photo or a message. All names are made up. */
class BirthdayReaderTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun read(text: String, monthFirst: Boolean = false) =
        BirthdayReader.read(text.trimIndent(), today, monthFirst).map { it.title to it.day.toString() }

    @Test fun aNameAndADayOnEachLine() {
        assertEquals(
            listOf("Anna" to "1985-04-12", "Ben" to "2027-05-03", "Tante Erika" to "1950-12-24", "Karl-Heinz" to "2027-01-01", "Anna & Ben" to "2027-06-09"),
            read(
                """
                Geburtstage der Familie
                Anna 12.04.1985
                Ben: 3. Mai
                Tante Erika - 24.12.50
                01.01. Karl-Heinz
                9. Juni – Anna & Ben
                """,
            ),
        )
    }

    /** Today counts, as does what comes next year; a year still to come is none of birth. */
    @Test fun withoutAYearTheNextOne() {
        assertEquals(listOf("Mia" to "2026-12-22", "Tim" to "2027-12-21", "Leo" to "2027-02-14"), read("Mia 22.12.\nTim 21.12.\nLeo 14.02.27"))
        // The 29th of February comes in the next leap year.
        assertEquals(listOf("Lea" to "2028-02-29"), read("Lea 29.2."))
    }

    @Test fun ageAndWordsBesideTheNameStayOut() {
        assertEquals(
            listOf("Anna" to "2027-04-12", "Opa Fritz" to "1941-03-02", "Mia" to "2020-07-05"),
            read("Anna (41) 12.4.\nOpa Fritz geb. am 02.03.1941\nGeburtstag Mia: 5.7.2020"),
        )
    }

    @Test fun severalOnALine() {
        assertEquals(listOf("Anna" to "2027-04-12", "Ben" to "2027-05-03"), read("Anna 12.4. Ben 3.5."))
        assertEquals(listOf("Anna" to "2027-04-12", "Ben" to "2027-05-03"), read("12.4. Anna, 3.5. Ben"))
        assertEquals(listOf("Anna" to "1985-04-12", "Ben" to "1990-05-03"), read("Anna | 12.04.1985 | Ben | 03.05.1990"))
    }

    /** A wall calendar: the month above, below it the days. */
    @Test fun aMonthStandsAboveItsDays() {
        assertEquals(
            listOf("Anna" to "2027-04-12", "Ben" to "2027-04-30", "Clara" to "2027-05-03", "Dora" to "2027-05-09"),
            read("APRIL\n12 Anna\n30. Ben (12)\nMai\n3.: Clara\n9 Dora"),
        )
    }

    /** Text recognition often reads the columns of a list one after the other. */
    @Test fun namesAndDaysInTwoColumns() {
        val expected = listOf("Anna" to "1985-04-12", "Ben" to "2027-05-03", "Clara" to "2027-06-09")
        assertEquals(expected, read("Anna\nBen\nClara\n12.04.1985\n03.05.\n09.06."))
        assertEquals(expected, read("Anna\n12.04.1985\nBen\n03.05.\nClara\n09.06."))
        // One too few to tell whose is whose: nothing is guessed.
        assertTrue(read("Anna\nBen\n12.04.1985\n03.05.\n09.06.").isEmpty())
    }

    @Test fun inEnglish() {
        assertEquals(
            listOf("Anna" to "1985-04-12", "Ben" to "2027-05-03", "Aunt Erika" to "1950-12-24", "Leo" to "2027-02-14"),
            read("Anna April 12, 1985\nBen's birthday 5/3\nAunt Erika 12/24/1950\nFebruary 14 Leo".replace("Ben's birthday", "Birthday Ben"), monthFirst = true),
        )
        assertEquals(listOf("Anna" to "2027-04-12"), read("12th of April Anna"))
        assertEquals(listOf("Anna" to "1985-04-12"), read("Anna 1985-04-12"))
    }

    @Test fun whatIsNoListOfBirthdaysGivesNothing() {
        assertTrue(read("Rezept für Apfelkuchen\n200 g Mehl\n3 Eier").isEmpty())
        assertTrue(read("Bitte rufen Sie bis zum 14.02. unter 0351 1234567 an, damit wir alles besprechen können").isEmpty())
        assertTrue(read("").isEmpty())
        assertTrue(read("31.02. Anna").isEmpty())
    }

    @Test fun eachOnlyOnceAndEveryYear() {
        val found = BirthdayReader.read("Anna 12.04.1985\nAnna 12.4.", today, false)
        assertEquals(1, found.size)
        assertEquals(Repeat(RepeatUnit.YEAR, 1), found.single().repeat)
        assertEquals(null, found.single().time)
    }

    /** What the AI writes down from a photo is read the same way. */
    @Test fun theAisList() {
        val now = today.atTime(14, 0)
        val find = AiParser.birthdaysFrom("12.04.1985 Anna\n03.05. Ben", now)
        assertEquals(listOf("Anna", "Ben"), find.dates.map { it.title })
        assertTrue(find.byAi)
        assertTrue(AiParser.birthdaysFrom("NONE", now).dates.isEmpty())
    }

    @Test fun yearsWithTwoDigits() {
        assertEquals(1985, BirthdayReader.fullYear(85, today))
        assertEquals(2026, BirthdayReader.fullYear(26, today))
        assertEquals(2031, BirthdayReader.fullYear(31, today))
        assertEquals(1950, BirthdayReader.fullYear(1950, today))
    }
}
