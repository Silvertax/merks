package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Weekly plans read from the words on their picture and the places of the words. */
class PlanReaderTest {
    private val mondayMorning = LocalDateTime.of(2026, 11, 16, 7, 0)
    private val wednesdayNoon = LocalDateTime.of(2026, 11, 18, 12, 0)

    private fun List<PhotoDate>.described() = map { "${it.day} ${it.time}-${it.end} ${it.title} | ${it.detail}" }

    private val wholeWeek = listOf(
        "2026-11-16 07:45-null Frühsport | Turnhalle",
        "2026-11-16 09:00-10:30 Töpfern | Werkraum",
        "2026-11-16 14:00-15:00 Chor | Noten mitbringen",
        "2026-11-17 08:30-10:00 Offene Werkstatt | null",
        "2026-11-17 11:00-12:30 Kochgruppe | max. 8 P, Raum 2",
        "2026-11-18 07:45-null Frühsport | Turnhalle",
        "2026-11-18 10:00-11:30 Malkurs | Raum 12",
        "2026-11-18 16:45-17:30 Schwimmen | Hallenbad",
        "2026-11-19 08:30-10:00 Offene Werkstatt | null",
        "2026-11-19 10:15-11:00 Gedächtnistraining | Bücherei, 1. Stock",
        "2026-11-19 18:00-null Spieleabend | null",
        "2026-11-20 07:45-null Frühsport | Turnhalle",
        "2026-11-20 13:00-14:30 Offene Werkstatt | null",
        "2026-11-20 15:30-16:30 Lesecafé | Raum 5",
    )

    @Test fun aWeeklyPlanBecomesItsAppointmentsWithTitlesAndRooms() {
        val find = PlanReader.read(PlanSheet.courses().words, mondayMorning)!!
        // Titles above the time or on its line, rooms and remarks around it, an end on the next line;
        // the note under the plan ("every first Tuesday ... 18:00") is none of them.
        assertEquals(wholeWeek, find.dates.described())
        assertEquals("Kursplan Familienzentrum Lindenhof", find.title)
        assertTrue(find.dates.all { it.chosen })
        assertEquals("Töpfern 09:00 – 10:30 Uhr Werkraum", find.dates[1].source)
    }

    @Test fun aDayWhoseNameWasNotReadStillHasItsColumn() {
        val find = PlanReader.read(PlanSheet.courses(names = listOf(null, "Dienstag", "Mittwoch", "Donnerstag", "Freitag")).words, mondayMorning)!!
        assertEquals(wholeWeek, find.dates.described())
        // One in the middle, too.
        val middle = PlanReader.read(PlanSheet.courses(names = listOf("Montag", "Dienstag", null, "Donnerstag", "Freitag")).words, mondayMorning)!!
        assertEquals(wholeWeek, middle.dates.described())
    }

    /** Only the last two headings were read: the columns before them are still the days before them. */
    @Test fun twoHeadingsAreEnoughForTheWholeWeek() {
        val find = PlanReader.read(PlanSheet.courses(names = listOf(null, null, null, "Donnerstag", "Freitag")).words, mondayMorning)!!
        assertEquals(wholeWeek, find.dates.described())
    }

    /** A second reading knows headings the first one missed. */
    @Test fun headingsFromTheSecondReadingCount() {
        val first = PlanSheet.courses(names = listOf(null, null, null, null, "Freitag"))
        assertNull(PlanReader.read(first.words, mondayMorning))
        val second = PlanSheet.courses(names = listOf("Montag", null, "Mittwoch", null, null))
        assertEquals(wholeWeek, PlanReader.read(first.words, mondayMorning, more = second.words)!!.dates.described())
    }

    @Test fun aHeadingBesideAScrapOfATableLineIsStillAHeading() {
        val sheet = PlanSheet.courses(names = listOf(null, "Dienstag", null, "Donnerstag", null))
        val heading = sheet.words.first { it.text == "Dienstag" }
        sheet.words += OcrWord("Bn", heading.right + 8, heading.top, heading.right + 30, heading.bottom, 40f)
        assertEquals(wholeWeek, PlanReader.read(sheet.words, mondayMorning)!!.dates.described())
    }

    /** The sentence under the plan, read in two pieces with a gap: neither piece is an appointment. */
    @Test fun aNoteUnderThePlanIsNoAppointmentEvenInPieces() {
        val sheet = PlanSheet.courses(names = listOf(null, null, null, "Donnerstag", "Freitag"), note = false)
        sheet.line("Jeden ersten Dienstag im Monat findet um", 1000, 800)
        sheet.line("18:00 Uhr der Elternabend statt", 1500, 800)
        assertEquals(wholeWeek, PlanReader.read(sheet.words, mondayMorning)!!.dates.described())
    }

    // ---------- Times the recognition lost ----------

    private fun small(vararg monday: String) = PlanSheet().above("KW 47", 1700)
        .column(0, "Montag", *monday)
        .column(1, "Dienstag", "Chor", "14:00 – 15:00")
        .column(2, "Mittwoch", "Malkurs", "10:00 – 11:30")

    @Test fun anEndWithoutItsStartIsLeftOutUnlessTheSecondReadingHasIt() {
        val lost = small("Töpfern", "– 10:30", "Werkraum")
        assertEquals(listOf("Chor", "Malkurs"), PlanReader.read(lost.words, mondayMorning)!!.dates.map { it.title })
        // No dash was read either, but the time stands right of the middle, where an end stands.
        val shifted = small("Töpfern")
        shifted.line("10:30", shifted.centre(0) + 60, 332)
        assertEquals(listOf("Chor", "Malkurs"), PlanReader.read(shifted.words, mondayMorning)!!.dates.map { it.title })
        // A time alone under its title is a start.
        assertEquals("2026-11-16 10:30-null Töpfern | null", PlanReader.read(small("Töpfern", "10:30").words, mondayMorning)!!.dates.described()[0])

        val whole = small("Töpfern", "09:00 – 10:30", "Werkraum")
        val find = PlanReader.read(lost.words, mondayMorning, more = whole.words)!!
        assertEquals("2026-11-16 09:00-10:30 Töpfern | Werkraum", find.dates.described()[0])
    }

    @Test fun aSingleHourInTheNightAmongManyByDayIsAMisreading() {
        val sheet = PlanSheet.courses()
        sheet.line("Yoga", sheet.centre(1), 520)
        sheet.line("03:30", sheet.centre(1), 552)
        assertEquals(wholeWeek, PlanReader.read(sheet.words, mondayMorning)!!.dates.described())
    }

    @Test fun aBracketThatWasNotClosedStillHoldsARemark() {
        val find = PlanReader.read(small("Kochgruppe (max. 8", "11:00 – 12:30", "Raum 2").words, mondayMorning)!!
        assertEquals("2026-11-16 11:00-12:30 Kochgruppe | max. 8, Raum 2", find.dates.described()[0])
    }

    @Test fun theWeekMayStandOnlyInTheTextReadAsAPage() {
        val sheet = PlanSheet.courses(week = null)
        val find = PlanReader.read(sheet.words, wednesdayNoon, seen = "Kursplan KW 48\nMontag Dienstag")!!
        assertEquals("2026-11-23", find.dates.first().day.toString())
    }

    @Test fun shortDayNamesWorkToo() {
        val sheet = PlanSheet().above("KW 47", 1700)
            .column(0, "Mo", "Töpfern", "09:00 – 10:30")
            .column(1, "Di", "Chor", "14:00 – 15:00")
            .column(2, "Mi", "Malkurs", "10:00 – 11:30")
            .column(3, "Do", "Yoga", "18:00 Uhr")
        val find = PlanReader.read(sheet.words, mondayMorning)!!
        assertEquals(
            listOf(
                "2026-11-16 09:00-10:30 Töpfern | null",
                "2026-11-17 14:00-15:00 Chor | null",
                "2026-11-18 10:00-11:30 Malkurs | null",
                "2026-11-19 18:00-null Yoga | null",
            ),
            find.dates.described(),
        )
    }

    @Test fun anEnglishPlan() {
        val sheet = PlanSheet().above("Week 47", 1700)
            .column(0, "Monday", "Yoga", "2:30 pm – 3:15 pm", "Room 4")
            .column(1, "Tuesday", "Pottery", "10:00 am", "Hall B")
            .column(2, "Wednesday", "Choir", "6 pm")
        val find = PlanReader.read(sheet.words, mondayMorning)!!
        assertEquals(
            listOf(
                "2026-11-16 14:30-15:15 Yoga | Room 4",
                "2026-11-17 10:00-null Pottery | Hall B",
                "2026-11-18 18:00-null Choir | null",
            ),
            find.dates.described(),
        )
    }

    @Test fun whatIsOverIsLeftOut() {
        val find = PlanReader.read(PlanSheet.courses().words, wednesdayNoon)!!
        assertEquals(wholeWeek.filter { it >= "2026-11-18 12:00" }, find.dates.described())
    }

    @Test fun withoutAWeekEachDayIsTheNextOneToCome() {
        val find = PlanReader.read(PlanSheet.courses(week = null).words, wednesdayNoon)!!
        val days = find.dates.map { "${it.day} ${it.time} ${it.title}" }
        assertEquals(14, days.size)
        assertEquals("2026-11-18 16:45 Schwimmen", days.first())
        assertTrue("2026-11-23 07:45 Frühsport" in days)
        // This morning's is over: next week's.
        assertTrue("2026-11-25 10:00 Malkurs" in days)
        assertTrue("2026-11-20 15:30 Lesecafé" in days)
    }

    @Test fun aDateOverAColumnSetsTheWeek() {
        val sheet = PlanSheet()
            .column(0, "Montag 23.11.", "Töpfern", "09:00 – 10:30")
            .column(1, "Dienstag 24.11.", "Chor", "14:00 – 15:00")
            .column(2, "Mittwoch 25.11.", "Malkurs", "10:00 – 11:30")
        val find = PlanReader.read(sheet.words, wednesdayNoon)!!
        assertEquals(listOf("2026-11-23", "2026-11-24", "2026-11-25"), find.dates.map { it.day.toString() })
    }

    @Test fun misreadTitlesTakeTheSpellingThePlanHasMoreOften() {
        val sheet = PlanSheet().above("KW 47", 1700)
            .column(0, "Montag", "Offene Werkstatt", "08:30 – 10:00", "Raum 1")
            .column(1, "Dienstag", "0ffene Werkstatt", "08:30 – 10:00", "Raum 1")
            .column(2, "Mittwoch", "Offene Werkstatt", "08:30 – 10:00", "Raum 1")
            .column(3, "Donnerstag", "Offene Werkstatl", "08:30 – 10:00", "Raum 7")
            .column(4, "Freitag", "Offene Werkstatt", "08:30 – 10:00", "Raum 1")
        val find = PlanReader.read(sheet.words, mondayMorning)!!
        assertEquals(List(5) { "Offene Werkstatt" }, find.dates.map { it.title })
        // Another number is another room, however much more often "Raum 1" is written.
        assertEquals(listOf("Raum 1", "Raum 1", "Raum 1", "Raum 7", "Raum 1"), find.dates.map { it.detail })
    }

    @Test fun splitTimesAreJoinedAndALineReadTwiceIsOneAppointment() {
        val sheet = PlanSheet().above("KW 47", 1700)
            .column(0, "Montag", "Töpfern", "10:15 -1 ~1:30")
            .column(1, "Dienstag", "Offene Werkstatt", "0 ~8:30 – 10:00")
            .column(2, "Mittwoch", "Chor", "14:00 – 15:00")
            // A time without anything to go with it is no appointment.
            .column(3, "Donnerstag", "12:00")
        // The recognition read the time on Tuesday once more, a little lower.
        sheet.line("88:30-10:00", sheet.centre(1), 344)
        val find = PlanReader.read(sheet.words, mondayMorning)!!
        assertEquals(
            listOf(
                "2026-11-16 10:15-11:30 Töpfern | null",
                "2026-11-17 08:30-10:00 Offene Werkstatt | null",
                "2026-11-18 14:00-15:00 Chor | null",
            ),
            find.dates.described(),
        )
    }

    // ---------- Marked with a highlighter ----------

    private val cream = 0xFFE8DCC0.toInt()
    private val teal = 0xFF78BEAA.toInt()
    private val yellow = 0xFFEBEB78.toInt()
    private val ink = 0xFF303030.toInt()

    /** The plan's paper, a third of its size, with ink in each word and [marks] behind some. */
    private fun paper(sheet: PlanSheet, marks: List<Pair<List<OcrWord>, Int>>): Pixels {
        val w = 800
        val h = 300
        val argb = IntArray(w * h) { cream }
        for ((words, colour) in marks) {
            for (y in (words.minOf { it.top } - 3) / 3..(words.maxOf { it.bottom } + 3) / 3) {
                for (x in (words.minOf { it.left } - 4) / 3..(words.maxOf { it.right } + 4) / 3) argb[y * w + x] = colour
            }
        }
        for (word in sheet.words) {
            val y = (word.top + word.bottom) / 6
            for (x in word.left / 3 until word.right / 3 step 2) argb[y * w + x] = ink
        }
        return Pixels(w, h, argb, 3f)
    }

    @Test fun whatIsMarkedIsTicked() {
        val sheet = PlanSheet.courses()
        val pixels = paper(sheet, listOf(sheet.at(0, "Töpfern") to teal, sheet.at(2, "Malkurs") to teal, sheet.at(2, "07:45 Frühsport") to yellow))
        val find = PlanReader.read(sheet.words, mondayMorning, pixels)!!
        assertEquals(
            listOf("2026-11-16 Töpfern", "2026-11-18 Frühsport", "2026-11-18 Malkurs"),
            find.dates.filter { it.chosen }.map { "${it.day} ${it.title}" },
        )
    }

    @Test fun nothingMarkedTicksAll() {
        val sheet = PlanSheet.courses()
        val find = PlanReader.read(sheet.words, mondayMorning, paper(sheet, emptyList()))!!
        assertTrue(find.dates.all { it.chosen })
    }

    @Test fun whenOnlyWhatIsOverIsMarkedAllIsTicked() {
        val sheet = PlanSheet.courses()
        val pixels = paper(sheet, listOf(sheet.at(0, "Töpfern") to teal))
        val find = PlanReader.read(sheet.words, wednesdayNoon, pixels)!!
        assertTrue(find.dates.all { it.chosen })
    }

    /** The AI ticked everything; the phone saw what is marked and sets the ticks. */
    @Test fun theAisListTakesTheMarksThePhoneSaw() {
        val sheet = PlanSheet.courses()
        val pixels = paper(sheet, listOf(sheet.at(0, "Töpfern") to teal, sheet.at(2, "Malkurs") to teal, sheet.at(4, "Lesecafé") to yellow))
        val seen = PlanReader.read(sheet.words, mondayMorning, pixels)!!.dates
        fun ai(day: Int, hour: Int, minute: Int, title: String) = PhotoDate(LocalDate.of(2026, 11, 16 + day), LocalTime.of(hour, minute), title = title)
        val listed = listOf(
            ai(0, 7, 45, "Frühsport"), ai(0, 9, 0, "Töpfern"), ai(0, 14, 0, "Chor"),
            // The phone misread nothing here, but the AI wrote one title another way and one time the phone has not.
            ai(2, 10, 0, "Mal-Kurs"), ai(4, 15, 0, "Lesecafé"), ai(4, 7, 45, "Frühsport"),
            // Not in the phone's reading at all: it keeps its tick.
            PhotoDate(LocalDate.of(2026, 11, 19), title = "Sommerfest"),
        )
        val ticked = PlanReader.withMarks(listed, seen).filter { it.chosen }.map { it.title }
        assertEquals(listOf("Töpfern", "Mal-Kurs", "Lesecafé", "Sommerfest"), ticked)
        // Nothing marked on the paper: the list stays as it is.
        val plain = PlanReader.read(sheet.words, mondayMorning, paper(sheet, emptyList()))!!.dates
        assertTrue(PlanReader.withMarks(listed, plain).all { it.chosen })
    }

    /**
     * Paper the colour of a cream sheet under a warm lamp, darker and warmer to the right, with the grain
     * of a phone photo. [faint] is a yellow highlighter that hardly shows on it, [strong] a green one;
     * each colour is given as it looks over the paper at that place.
     */
    private fun lamplight(sheet: PlanSheet, faint: List<List<OcrWord>>, strong: List<List<OcrWord>>): Pixels {
        val w = 800
        val h = 300
        fun paper(x: Int): Triple<Int, Int, Int> {
            val f = x.toFloat() / w
            return Triple((189 - 22 * f).toInt(), (171 - 25 * f).toInt(), (91 - 24 * f).toInt())
        }
        fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        val argb = IntArray(w * h) { i -> paper(i % w).let { (r, g, b) -> rgb(r, g, b) } }
        fun mark(words: List<OcrWord>, colour: (Int) -> Int) {
            for (y in (words.minOf { it.top } - 3) / 3..(words.maxOf { it.bottom } + 3) / 3) {
                for (x in (words.minOf { it.left } - 4) / 3..(words.maxOf { it.right } + 4) / 3) argb[y * w + x] = colour(x)
            }
        }
        faint.forEach { words -> mark(words) { x -> paper(x).let { (r, g, b) -> rgb(r - 14, g - 5, b - 18) } } }
        strong.forEach { words -> mark(words) { rgb(93, 129, 81) } }
        for (word in sheet.words) {
            val y = (word.top + word.bottom) / 6
            for (x in word.left / 3 until word.right / 3 step 2) argb[y * w + x] = ink
        }
        // The grain: each channel a little off, the same way on every run.
        val grain = java.util.Random(51)
        for (i in argb.indices) {
            val p = argb[i]
            fun off(c: Int) = (c + grain.nextInt(25) - 12).coerceIn(0, 255)
            argb[i] = rgb(off(p shr 16 and 0xff), off(p shr 8 and 0xff), off(p and 0xff))
        }
        return Pixels(w, h, argb, 3f)
    }

    /** A yellow highlighter on yellowish paper hardly shows, and the light changes over the sheet: still told apart. */
    @Test fun aFaintHighlighterOnTintedPaperUnderALampIsSeen() {
        val sheet = PlanSheet.courses()
        val pixels = lamplight(
            sheet,
            faint = listOf(sheet.at(0, "Töpfern"), sheet.at(4, "Lesecafé")),
            strong = listOf(sheet.at(2, "Malkurs"), sheet.at(3, "Offene Werkstatt")),
        )
        val find = PlanReader.read(sheet.words, mondayMorning, pixels)!!
        assertEquals(
            listOf("2026-11-16 Töpfern", "2026-11-18 Malkurs", "2026-11-19 Offene Werkstatt", "2026-11-20 Lesecafé"),
            find.dates.filter { it.chosen }.map { "${it.day} ${it.title}" },
        )
    }

    /** A marked cell without a time is for its whole day; an unmarked one is left out. */
    @Test fun aMarkedCellWithoutATimeIsForTheWholeDay() {
        val sheet = PlanSheet().above("KW 47", 1700)
            .column(0, "Montag", "Töpfern", "09:00 – 10:30", "Werkraum")
            .column(1, "Dienstag", "Chor", "14:00 – 15:00")
            .column(2, "Mittwoch", "Malkurs", "10:00 – 11:30", "", "BITTE ANMELDUNG", "BIS FREITAG")
            .column(3, "Donnerstag", "Hausversammlung", "(Bitte Ausweis mitbringen", "", "Spieleabend", "18:00 Uhr")
            .column(4, "Freitag", "Bücherflohmarkt", "", "Lesecafé", "15.30 bis 16.30 Uhr")
        val pixels = paper(
            sheet,
            listOf(
                sheet.at(0, "Töpfern") to teal,
                sheet.at(2, "BITTE ANMELDUNG") + sheet.at(2, "BIS FREITAG") to yellow,
                sheet.at(3, "Hausversammlung") + sheet.at(3, "(Bitte Ausweis mitbringen") to teal,
            ),
        )
        val find = PlanReader.read(sheet.words, mondayMorning, pixels)!!
        assertEquals(
            listOf(
                "x 2026-11-16 09:00-10:30 Töpfern | Werkraum",
                "- 2026-11-17 14:00-15:00 Chor | null",
                "x 2026-11-18 null-null BITTE ANMELDUNG BIS FREITAG | null",
                "- 2026-11-18 10:00-11:30 Malkurs | null",
                "x 2026-11-19 null-null Hausversammlung | Bitte Ausweis mitbringen",
                "- 2026-11-19 18:00-null Spieleabend | null",
                "- 2026-11-20 15:30-16:30 Lesecafé | null",
            ),
            find.dates.map { (if (it.chosen) "x " else "- ") + "${it.day} ${it.time}-${it.end} ${it.title} | ${it.detail}" },
        )
        // Without anything marked there is nothing to tell such a cell from a heading or a remark: left out.
        assertTrue(PlanReader.read(sheet.words, mondayMorning, paper(sheet, emptyList()))!!.dates.all { it.time != null })
    }

    // ---------- Misreadings mended ----------

    @Test fun theWeekReadWithALetterTooOrAsLettersStillCounts() {
        assertEquals("2026-11-23", PlanReader.read(PlanSheet.courses(week = "KWS48").words, wednesdayNoon)!!.dates.first().day.toString())
        // Only in the reading as a page, the digits read as letters: week 50.
        val find = PlanReader.read(PlanSheet.courses(week = null).words, wednesdayNoon, seen = "Kursplan Kw5O\nMontag Dienstag")!!
        assertEquals("2026-12-07", find.dates.first().day.toString())
    }

    /** "09:15-10:30" read unsurely as "09:15-16:30": the reading as a page has it right. */
    @Test fun anEndReadUnsurelyTakesWhatThePageReadingHas() {
        fun sheet(end: String, confidence: Float) = small("Töpfern").apply { line("09:15-$end", centre(0), 332, confidence = confidence) }
        val page = "Kursplan KW 47\nTöpfern Chor Malkurs\n09:15-10:30 14:00 - 15:00 10:00 - 11:30"
        fun end(s: PlanSheet) = PlanReader.read(s.words, mondayMorning, seen = page)!!.dates.first().end.toString()
        assertEquals("10:30", end(sheet("16:30", 30f)))
        // Read surely and of a usual length: it stays, whatever another reading says.
        assertEquals("10:45", end(sheet("10:45", 92f)))
        // Read surely, but far longer than the plan's appointments last: a digit was misread all the same.
        assertEquals("10:30", end(sheet("16:30", 92f)))
        // Without the page reading to go by, the end stays as read.
        assertEquals("16:30", PlanReader.read(sheet("16:30", 30f).words, mondayMorning)!!.dates.first().end.toString())
    }

    @Test fun lostSpacesAndLettersAreMended() {
        val find = PlanReader.read(
            small("Töpfern", "09:00 – 10:30", "2i.: 7").column(3, "Donnerstag", "Yoga", "18:00 Uhr", "HalleB3").words,
            mondayMorning,
        )!!
        assertEquals(listOf("Zi.: 7", null, null, "Halle B3"), find.dates.map { it.detail })
        // A 0 read as 6 in the hour of an early time.
        val early = PlanReader.read(small("67:30 Frühsport").words, mondayMorning)!!
        assertEquals("07:30 Frühsport", early.dates.first().let { "${it.time} ${it.title}" })
    }

    // ---------- No plan ----------

    @Test fun aLetterIsNoPlan() {
        val sheet = PlanSheet()
        listOf(
            "Sehr geehrte Frau Muster,",
            "Ihr nächster Termin ist am Montag, 23.11.2026 um 10:30 Uhr.",
            "Bitte sagen Sie bis Freitag ab, wenn Sie verhindert sind.",
            "Mit freundlichen Grüßen",
            "Ihre Praxis am Markt",
        ).forEachIndexed { i, l -> sheet.line(l, 900, 200 + 40 * i) }
        assertNull(PlanReader.read(sheet.words, mondayMorning))
    }

    @Test fun openingHoursInALetterAreNoPlan() {
        val sheet = PlanSheet()
        listOf(
            "Praxis am Markt",
            "Sprechzeiten: Montag bis Freitag 8:00 - 12:00 Uhr",
            "Dienstag und Donnerstag auch 14:00 - 18:00 Uhr",
            "Ihr Termin: 23.11.2026 um 10:30 Uhr",
        ).forEachIndexed { i, l -> sheet.line(l, 900, 200 + 40 * i) }
        assertNull(PlanReader.read(sheet.words, mondayMorning))
    }

    @Test fun whatLooksLikeAPlan() {
        assertTrue(PlanReader.looksLikePlan("Kursplan\nMontag Dienstag Mittwoch\n07:45 Frühsport"))
        assertTrue(PlanReader.looksLikePlan("Stundenplan\nMo Di Mi Do Fr\n08:00 Mathe"))
        assertTrue(PlanReader.looksLikePlan("KW 47\nMontag Donnerstag"))
        // Misread a little: still the days.
        assertTrue(PlanReader.looksLikePlan("Mortag Dienstag Mittwcch Donnerstag"))
        // Two headings read and many times: worth a closer look.
        assertTrue(PlanReader.looksLikePlan("Dienstag Freitag\n07:45 08:30 09:00 10:30 11:00 12:30 13:00 14:30 15:30"))
        // Read as a page, a table on a photo often loses its headings: one weekday and very many times.
        val times = (7..18).joinToString(" ") { "%02d:30".format(it) }
        assertTrue(PlanReader.looksLikePlan("Kursplan\n; Montag\n$times"))
        // The week with its digits read as letters counts as a week.
        assertTrue(PlanReader.looksLikePlan("Kursplan Kw5O\nMontag\n07:45 08:30 09:00 10:30 11:00 12:30 13:00 14:30"))
        assertFalse(PlanReader.looksLikePlan("Kursplan\nMontag\n07:45 08:30 09:00 10:30 11:00 12:30 13:00 14:30"))
        assertFalse(PlanReader.looksLikePlan("Ihr Termin am Montag, 23.11. um 10:30 Uhr. Bitte bis Freitag absagen."))
        assertFalse(PlanReader.looksLikePlan("Sprechzeiten: Montag bis Freitag 8:00 - 12:00 Uhr und 14:00 - 18:00 Uhr"))
        assertFalse(PlanReader.looksLikePlan("So sind wir am Do und Fr erreichbar."))
    }
}
