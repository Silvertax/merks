package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The texts in src/test/resources/screens are what the text recognition read from made-up screens:
 * a chat in light mode, the same in dark mode (turned light first, as the app does) and a mail. With
 * the mistakes that come with it: "13:20" for "13:42", "1245" for "13:45", "12.29" for "13:42".
 */
class ScreenReaderTest {
    private val now = LocalDateTime.of(2026, 12, 15, 13, 58) // a Tuesday

    private fun screen(name: String): String = javaClass.getResource("/screens/$name.txt")!!.readText()

    private fun read(text: String, german: Boolean = true) = ScreenReader.read(text, now, german)

    private fun at(m: Int, d: Int, y: Int = 2026) = LocalDate.of(y, m, d)
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)

    @Test
    fun aChatGivesWhatItsMessagesSay() {
        for (name in listOf("de_chat", "de_chat_dark")) {
            val f = read(screen(name))
            assertEquals(name, listOf(at(12, 16) to t(10), at(12, 18) to t(15), at(12, 22) to t(18, 30)), f.dates.map { it.day to it.time })
            // Whose chat it is, from the head of the screen.
            assertEquals(name, "Anna", f.title)
            // Each date with the whole message it is in, without the time it was sent.
            assertEquals(
                name,
                listOf(
                    "Morgen um 10 Uhr rufe ich dich wegen der Karten an",
                    "Hast du am Freitag um 15 Uhr Zeit? Wir könnten zusammen zum Weihnachtsmarkt gehen.",
                    "Super! Und nicht vergessen: am 22.12. um 18:30 ist das Konzert in der Kirche.",
                ),
                f.dates.map { it.source },
            )
            assertTrue(f.dates.all { it.chosen && it.title == null })
        }
    }

    @Test
    fun aChatsNameStandsAtItsHead() {
        // Under it a heading, "online", or straight the first message.
        assertEquals("Tom", read("Tom\nHast du am Freitag um 15 Uhr Zeit? 13:46\nKlar 13:47").title)
        assertEquals("Familie", read("← Familie ⋮\nonline\nAm Freitag um 15 Uhr Kaffee? 13:46").title)
        assertEquals("Mama", read("Mama\nzuletzt online heute um 12:02\nHeute\nKommst du Freitag um 15 Uhr? 13:46").title)
        // The start of a message is no name.
        assertTrue(read("Hallo!\nHast du am Freitag um 15 Uhr Zeit? 13:46").title != "Hallo")
    }

    @Test
    fun aMailGivesItsAppointmentUnderItsSender() {
        val f = read(screen("de_mail"))
        assertEquals(listOf(at(1, 8, 2027) to t(10, 30)), f.dates.map { it.day to it.time })
        // Not the weekday, and not when the mail came.
        assertEquals("Praxis am Markt", f.title)
        assertEquals("Bitte bringen Sie Ihre Versichertenkarte", f.note)
    }

    @Test
    fun theTimeAMessageWasSentIsNoTimeToMeet() {
        val f = read("Tom\nHeute\nTreffen wir uns am 22.12? 13:46 ✓✓\nKlar! 13:50")
        assertEquals(1, f.dates.size)
        assertEquals(at(12, 22), f.dates[0].day)
        assertNull(f.dates[0].time)
        assertEquals("Treffen wir uns am 22.12?", f.dates[0].source)
    }

    @Test
    fun aTimeOrDayInTheMessageStays() {
        assertEquals(listOf(listOf("Konzert am 20.12. Beginn: 19:30")), ScreenReader.messages("Konzert am 20.12. Beginn: 19:30"))
        assertEquals(listOf(listOf("Treffen 19.12")), ScreenReader.messages("Treffen 19.12"))
        assertEquals(listOf(listOf("Silvester 2026")), ScreenReader.messages("Silvester 2026"))
        assertEquals(listOf(listOf("Gehen wir?")), ScreenReader.messages("Gehen wir? 12.29"))
        assertEquals(listOf(listOf("Passt mir gut"), listOf("Bis dann")), ScreenReader.messages("Passt mir gut 1245\nBis dann 13:47 W"))
        val f = read("Konzert am 20.12. Beginn: 19:30")
        assertEquals(listOf(at(12, 20) to t(19, 30)), f.dates.map { it.day to it.time })
    }

    @Test
    fun whatTheChatShowsOfItselfIsNoAppointment() {
        val f = read("Anna\nzuletzt online heute um 13:40\nHeute\nHallo, wie geht's? 13:41\nHeute ist schönes Wetter 13:42\nGestern\nMorgen hab ich frei 13:44")
        assertEquals(emptyList<PhotoDate>(), f.dates)
    }

    @Test
    fun aMessageSaidAsOneSpeaksIsReadByTheRulesForSpeaking() {
        val f = read("Lena\nKannst du nächsten Dienstag um 9 den Termin beim Friseur übernehmen? 13:52\nOk 13:53")
        assertEquals(listOf(at(12, 22) to t(9)), f.dates.map { it.day to it.time })
        assertEquals("Lena", f.title)
        // Without a head the message says what it is about.
        val g = read("Das Elterngespräch ist am Donnerstag um 16:30 in der Schule")
        assertEquals(listOf(at(12, 17) to t(16, 30)), g.dates.map { it.day to it.time })
        assertEquals("Das Elterngespräch ist in der Schule", g.title)
        // A day named without a time is the whole day.
        val h = read("Treffen wir uns Samstag zum Frühstück? 13:55")
        assertEquals(listOf(at(12, 19) to null), h.dates.map { it.day to it.time })
    }

    @Test
    fun anEnglishScreenIsReadInGermanToo() {
        val f = read("Your appointment is on Friday at 3 pm\nSee you then!")
        assertEquals(listOf(at(12, 18) to t(15)), f.dates.map { it.day to it.time })
    }

    @Test
    fun whatIsOverStaysOut() {
        val f = read("Wir sehen uns heute um 12 Uhr 11:02\nAm 12.12. war schön 11:05")
        assertEquals(emptyList<PhotoDate>(), f.dates)
    }
}
