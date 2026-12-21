package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Test

/** A photo kept as a note: what of its text is kept, and its title. Made-up receipt. */
class PhotoNoteTest {
    // As text recognition reads a thin receipt: scraps of the logo and of what shows through.
    private val receipt = """
        #7.
        Einlieferungsbeleg et
        Bitte Beleg gut aufbewahren

        -esden
        Deutsche Post AG 01067 Dresden
        12345678 1234 03.03.26 10:15

        Sendungsnummer : RT 1234 5678 9DE
        Einschreiben Einwurf i
        pan
        N
        Vielen Dank für Ihren Besuch
        Vielen Dank für Ihren Besuch
        ® x
    """.trimIndent()

    @Test fun theScrapsStayOut() = assertEquals(
        """
        Einlieferungsbeleg et
        Bitte Beleg gut aufbewahren
        esden
        Deutsche Post AG 01067 Dresden
        12345678 1234 03.03.26 10:15
        Sendungsnummer : RT 1234 5678 9DE
        Einschreiben Einwurf
        Vielen Dank für Ihren Besuch
        """.trimIndent(),
        PhotoNote.clean(receipt),
    )

    @Test fun theTitleIsTheFirstLineOfWords() {
        assertEquals("Einlieferungsbeleg et", PhotoNote.title(receipt))
        // Numbers first: the first line that is mostly words.
        assertEquals("Paket abholen", PhotoNote.title("0351 123456\nPaket abholen\nFiliale"))
        assertEquals("", PhotoNote.title("® x\n#7."))
        // Long: cut at a word.
        assertEquals(
            "Ihre Sendung liegt zur Abholung in der Filiale bereit und …",
            PhotoNote.title("Ihre Sendung liegt zur Abholung in der Filiale bereit und wird dort sieben Werktage aufbewahrt"),
        )
    }

    @Test fun aLongTextIsCutAtALine() {
        val lines = (1..200).joinToString("\n") { "Zeile Nummer $it mit Text" }
        val kept = PhotoNote.clean(lines, max = 100)
        assertEquals(4, kept.lines().size)
        assertEquals("Zeile Nummer 4 mit Text", kept.lines().last())
    }
}
