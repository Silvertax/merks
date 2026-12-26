package de.silvertax.merks.parse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AiParserTest {
    @Test fun plainTextBlock() {
        val r = JSONObject("""{"content":[{"type":"text","text":"{\"type\":\"note\"}"}]}""")
        assertEquals("""{"type":"note"}""", AiParser.replyText(r))
    }

    /** Models that think first put a block without "text" in front; this used to fail with "No value for text". */
    @Test fun thinkingBlockFirst() {
        val r = JSONObject(
            """{"content":[{"type":"thinking","thinking":"","signature":"abc"},{"type":"text","text":" {\"a\":1} "}]}""",
        )
        assertEquals("""{"a":1}""", AiParser.replyText(r))
    }

    @Test fun onlyThinkingGivesEmptyText() {
        val r = JSONObject("""{"content":[{"type":"thinking","thinking":"","signature":"abc"}],"stop_reason":"max_tokens"}""")
        assertEquals("", AiParser.replyText(r))
    }

    @Test fun missingContent() = assertEquals("", AiParser.replyText(JSONObject("{}")))

    @Test fun spellingsBecomeModelIds() {
        assertEquals("claude-sonnet-5-5", AiParser.normalizeModel("Sonnet 5.5"))
        assertEquals("claude-sonnet-5-5", AiParser.normalizeModel("Claude Sonnet 5.5"))
        assertEquals("claude-sonnet-5-5", AiParser.normalizeModel("claude_sonnet_5.5"))
        assertEquals("claude-opus-5-5", AiParser.normalizeModel("  claude-opus-5-5 "))
        assertEquals("claude-3-5-haiku-20241022", AiParser.normalizeModel("claude-3-5-haiku-20241022"))
        assertEquals(AiParser.DEFAULT_MODEL, AiParser.normalizeModel("   "))
    }

    @Test fun plausibleNames() {
        assertTrue(AiParser.isPlausibleModelName("claude-haiku-5-5"))
        assertTrue(AiParser.isPlausibleModelName("claude-3-5-haiku-20241022"))
        assertFalse(AiParser.isPlausibleModelName("claude"))
        assertFalse(AiParser.isPlausibleModelName("gpt-5"))
        assertFalse(AiParser.isPlausibleModelName("claude-sonnet ä"))
    }

    /** A name that cannot exist is reported as unknown without any network request. */
    @Test fun implausibleNameIsUnknownOffline() {
        val r = AiParser.parse("key", "claude", "Morgen um 10", LocalDateTime.of(2026, 11, 12, 8, 0), ZoneId.of("Europe/Berlin"))
        assertTrue(r.modelUnknown)
    }

    /** A day chosen in the calendar is told along, for what names none. */
    @Test fun theDayChosenIsToldToo() {
        val saturday = LocalDateTime.of(2026, 12, 26, 9, 0)
        val zone = ZoneId.of("Europe/Berlin")
        val plain = AiParser.memoRules(saturday, zone)
        assertTrue(plain, "2026-12-26T09:00 (Saturday), time zone Europe/Berlin" in plain && "chosen" !in plain)
        val chosen = AiParser.memoRules(saturday, zone, java.time.LocalDate.of(2027, 1, 8))
        assertTrue(chosen, chosen.startsWith(plain) && "Friday, 2027-01-08" in chosen)
    }

    @Test fun errorsAreSorted() {
        val notFound = """{"type":"error","error":{"type":"not_found_error","message":"model: claude-sonet-5-5"}}"""
        assertEquals(AiProblem.MODEL_NOT_FOUND, AiParser.classify(404, notFound).problem)
        assertEquals(AiProblem.KEY, AiParser.classify(401, "{}").problem)
        val credit = """{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low to access the Anthropic API."}}"""
        assertEquals(AiError(AiProblem.NO_CREDIT, 400, "Your credit balance is too low to access the Anthropic API."), AiParser.classify(400, credit))
        assertEquals(AiProblem.OVERLOADED, AiParser.classify(529, "{}").problem)
        assertEquals(AiProblem.HTTP, AiParser.classify(400, """{"error":{"type":"x","message":"odd"}}""").problem)
    }

    // ---------- Photos read by the AI ----------

    private val photoNow = LocalDateTime.of(2026, 11, 15, 1, 30)

    @Test fun photoReplyBecomesDates() {
        val reply = """Here it is:
            {"title":"Physiotherapie Lößnitz","note":"Handtuch mitbringen","appointments":[
            {"start":"2026-11-24T08:15","end":null,"all_day":false,"source":"Di 24.11. 08:15 Uhr"},
            {"start":"2026-11-10T08:15","end":null,"all_day":false,"source":"over"},
            {"start":"2026-12-20T00:00","end":"2026-12-23T00:00","all_day":true,"source":"20.-23.12."},
            {"start":"2026-11-26T14:00","end":"2026-11-26T15:30","all_day":false,"source":"Do 26.11. 14-15:30"}]}"""
        val f = AiParser.photoFromJson(reply, photoNow)!!
        assertEquals("Physiotherapie Lößnitz", f.title)
        assertEquals("Handtuch mitbringen", f.note)
        assertTrue(f.byAi)
        assertEquals("", f.text)
        // What is over stays out; the rest comes in time order.
        assertEquals(listOf(LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 26), LocalDate.of(2026, 12, 20)), f.dates.map { it.day })
        assertEquals(LocalTime.of(8, 15), f.dates[0].time)
        assertEquals("Di 24.11. 08:15 Uhr", f.dates[0].source)
        assertEquals(LocalTime.of(15, 30), f.dates[1].end)
        assertNull(f.dates[2].time)
        assertEquals(LocalDate.of(2026, 12, 23), f.dates[2].lastDay)
        assertTrue(f.dates.all { it.chosen })
    }

    /**
     * A weekly plan of courses: every entry has its own title and room, the reader marked some of
     * them, and there are more than a photo of a letter would ever hold.
     */
    @Test fun aWeeklyPlanKeepsEveryEntryWithItsOwnTitle() {
        val entries = (0 until 20).joinToString(",\n") { i ->
            val day = 16 + i / 4
            val hour = 8 + 2 * (i % 4)
            val marked = i % 3 == 0
            """{"title":"Kurs ${i + 1}","start":"2026-11-${day}T${"%02d".format(hour)}:00","end":"2026-11-${day}T${"%02d".format(hour)}:45","all_day":false,"detail":"Raum ${100 + i}","marked":$marked,"source":"Kurs ${i + 1} $hour:00"}"""
        }
        val reply = """{"title":"Kursplan Familienzentrum","note":"Hallenschuhe mitbringen","appointments":[
            {"title":"Kursplan Familienzentrum","start":"2026-11-15T09:00","end":null,"all_day":false,"detail":null,"marked":true,"source":"Sonntag 9:00"},
            $entries]}"""
        val f = AiParser.photoFromJson(reply, photoNow)!!
        assertEquals("Kursplan Familienzentrum", f.title)
        // All of them, not just the first twelve.
        assertEquals(21, f.dates.size)
        // An entry named like the plan takes the plan's title.
        assertNull(f.dates[0].title)
        assertEquals("Kurs 1", f.dates[1].title)
        assertEquals("Raum 100", f.dates[1].detail)
        assertEquals(LocalTime.of(8, 45), f.dates[1].end)
        // Only the marked entries are ticked; the others are there to tick by hand.
        assertTrue(f.dates[1].chosen)
        assertFalse(f.dates[2].chosen)
        assertEquals(1 + 7, f.dates.count { it.chosen })
        assertEquals("Kurs 1", f.dates[1].toParsed(f.title).title)
        assertEquals(f.title, f.dates[0].toParsed(f.title).title)
    }

    /** Without an appointment, a summary of what is worth keeping, for a note (a made-up receipt). */
    @Test fun aPhotoWithoutAppointmentsHasASummary() {
        val reply = """{"title":"Einschreiben Einwurf","note":null,"summary":"Sendungsnummer RT 1234 5678 9DE\nEingeliefert am 03.03.26 um 10:15, Deutsche Post 01067 Dresden","appointments":[]}"""
        val f = AiParser.photoFromJson(reply, photoNow)!!
        assertTrue(f.dates.isEmpty())
        assertEquals("Einschreiben Einwurf", f.title)
        assertEquals("Sendungsnummer RT 1234 5678 9DE\nEingeliefert am 03.03.26 um 10:15, Deutsche Post 01067 Dresden", f.summary)
        assertNull(AiParser.photoFromJson("""{"title":"Zahnarzt","summary":null,"appointments":[]}""", photoNow)!!.summary)
        assertNull(AiParser.photoFromJson("""{"title":"Zahnarzt","appointments":[]}""", photoNow)!!.summary)
    }

    /** A long list that ran into the answer's length limit: what is complete is kept. */
    @Test fun aReplyCutOffInTheMiddleKeepsItsCompleteAppointments() {
        val reply = """{"title":"Kursplan","note":null,"appointments":[{"title":"A","start":"2026-11-16T08:00","detail":"Raum 1"},{"title":"B","start":"2026-11-17T08:00","end":"2026-11-17T09:00","marked":false},{"title":"C","start":"2026-11-1"""
        val f = AiParser.photoFromJson(reply, photoNow)!!
        assertEquals(listOf("A", "B"), f.dates.map { it.title })
        // Fields left out are as if null or false; "marked" left out is marked.
        assertEquals("Raum 1", f.dates[0].detail)
        assertNull(f.dates[0].end)
        assertTrue(f.dates[0].chosen)
        assertFalse(f.dates[1].chosen)
        assertEquals("", f.dates[0].source)
    }

    /** A plan where the reader marked nothing: everything is ticked. */
    @Test fun nothingMarkedMeansAll() {
        val reply = """{"title":"Plan","note":null,"appointments":[
            {"title":"A","start":"2026-11-16T08:00","end":null,"all_day":false,"detail":null,"marked":false,"source":"A"},
            {"title":"B","start":"2026-11-17T08:00","end":null,"all_day":false,"detail":null,"marked":false,"source":"B"}]}"""
        assertTrue(AiParser.photoFromJson(reply, photoNow)!!.dates.all { it.chosen })
    }

    @Test fun photoReplyWithoutAppointments() {
        val f = AiParser.photoFromJson("""{"title":"","note":null,"appointments":[]}""", photoNow)!!
        assertTrue(f.dates.isEmpty())
        assertNull(f.note)
        assertNull(AiParser.photoFromJson("Sorry, I cannot read this photo.", photoNow))
        assertNull(AiParser.photoFromJson("""{"appointments": [{"start": }""", photoNow))
    }

    @Test fun photoDateBecomesAnAppointment() {
        val timed = PhotoDate(LocalDate.of(2026, 11, 26), LocalTime.of(14, 0), LocalTime.of(15, 30)).toParsed("Friseur")
        assertEquals(Kind.APPOINTMENT, timed.kind)
        assertEquals(LocalDateTime.of(2026, 11, 26, 14, 0), timed.start)
        assertEquals(LocalDateTime.of(2026, 11, 26, 15, 30), timed.end)
        assertFalse(timed.allDay)
        val days = PhotoDate(LocalDate.of(2026, 12, 20), lastDay = LocalDate.of(2026, 12, 23)).toParsed("Weihnachtsmarkt")
        assertTrue(days.allDay)
        assertEquals(LocalDateTime.of(2026, 12, 23, 0, 0), days.end)
    }

    // ---- A change said by voice ----

    private val cleaning = Parsed(Kind.APPOINTMENT, "Putzen", LocalDateTime.parse("2026-12-20T00:00"), null, true)

    @Test fun theEntryGoesToTheAiAsItIs() {
        val course = cleaning.copy(repeat = Repeat(RepeatUnit.WEEK, 1, java.time.LocalDate.parse("2027-01-19")))
        val json = AiParser.entryJson(course, "Eimer mitnehmen")
        assertEquals("appointment", json.getString("type"))
        assertEquals("2026-12-20T00:00", json.getString("start"))
        assertTrue(json.isNull("end"))
        assertTrue(json.getBoolean("all_day"))
        assertEquals("week", json.getJSONObject("repeat").getString("unit"))
        assertEquals("2027-01-19", json.getJSONObject("repeat").getString("until"))
        assertEquals("Eimer mitnehmen", json.getString("note"))
    }

    @Test fun aChangeReplyBecomesTheEntryAfterIt() {
        val r = AiParser.changeFromJson(
            """{"type":"appointment","title":"Fenster putzen","start":"2026-12-21T10:00","end":null,"all_day":false,"repeat":null,"note_add":"Eimer mitnehmen","note_clear":false}""",
            cleaning,
        )!!
        assertEquals(Parsed(Kind.APPOINTMENT, "Fenster putzen", LocalDateTime.parse("2026-12-21T10:00"), null, false), r.entry)
        assertEquals("Eimer mitnehmen", r.addNote)
        // Times set by a calendar file are kept when the answer brings them back, and nothing else of the kind.
        val file = Parsed(Kind.APPOINTMENT, "Wichteln", LocalDateTime.parse("2027-12-24T00:00"), null, true, remind = listOf(Ahead.on(23, 9 * 60)))
        fun after(remind: String) = AiParser.changeFromJson("""{"type":"appointment","title":"Wichteln bei Oma","start":"2027-12-24T00:00","all_day":true,"remind":$remind}""", file)!!.entry.remind
        assertEquals(file.remind, after("[${Ahead.on(23, 9 * 60)}]"))
        assertEquals(listOf(60), after("[60,-5000]"))
        // A reminder rings at 9 when the answer gives none.
        val reminder = AiParser.changeFromJson("""{"type":"reminder","title":"Putzen","start":"2026-12-20T00:00","all_day":true}""", cleaning)!!
        assertEquals(LocalDateTime.parse("2026-12-20T09:00"), reminder.entry.start)
        assertFalse(reminder.entry.allDay)
        // A series that keeps its rhythm keeps its last day.
        val course = cleaning.copy(repeat = Repeat(RepeatUnit.WEEK, 1, java.time.LocalDate.parse("2027-01-19")))
        val moved = AiParser.changeFromJson(
            """{"type":"appointment","title":"Putzen","start":"2026-12-21T00:00","all_day":true,"repeat":{"unit":"week","every":1}}""",
            course,
        )!!
        assertEquals(course.repeat, moved.entry.repeat)
    }

    /** One memo, several appointments; each with its own reminders and rhythm where they were said. */
    @Test fun severalEntriesInOneReply() {
        val found = AiParser.entriesFromJson(
            """{"entries":[
              {"type":"appointment","title":"Zahnarzt","start":"2027-01-14T10:00","end":"2027-01-14T10:45","all_day":false,"repeat":null,"remind":[120,-1]},
              {"type":"appointment","title":"Stammtisch","start":"2027-01-05T19:00","end":null,"all_day":false,"repeat":{"unit":"nth_weekday","every":1,"until":"2027-12-31"}},
              {"type":"reminder","title":"Tabletten nehmen","start":"2027-01-10T00:00","all_day":true,"repeat":{"unit":"day","every":1,"until":null}},
              {"type":"note","title":"Milch kaufen","start":null},
              {"type":"appointment","title":"","start":"2027-01-14T10:00"}
            ]}""",
        )
        assertEquals(listOf("Zahnarzt", "Stammtisch", "Tabletten nehmen", "Milch kaufen"), found.map { it.title })
        assertEquals(LocalDateTime.of(2027, 1, 14, 10, 45), found[0].end)
        assertEquals(setOf(120, Ahead.EVE), found[0].remind!!.toSet())
        assertEquals(Repeat(RepeatUnit.NTH_WEEKDAY, 1, java.time.LocalDate.of(2027, 12, 31)), found[1].repeat)
        assertNull(found[1].remind)
        // Without a time a reminder rings at nine, not at midnight.
        assertEquals(LocalDateTime.of(2027, 1, 10, 9, 0), found[2].start)
        assertFalse(found[2].allDay)
        assertEquals(Kind.NOTE, found[3].kind)
        // The plain form, for one entry, still counts.
        assertEquals("Friseur", AiParser.entriesFromJson("""{"type":"appointment","title":"Friseur","start":"2027-01-14T10:00"}""").single().title)
        assertTrue(AiParser.entriesFromJson("no idea").isEmpty())
    }

    @Test fun noReminderIsNotTheSameAsNothingSaid() {
        fun remind(value: String) = AiParser.entriesFromJson("""{"type":"appointment","title":"x","start":"2027-01-14T10:00","remind":$value}""").single().remind
        assertEquals(emptyList<Int>(), remind("[]"))
        assertNull(remind("null"))
        assertNull(remind("[\"bald\"]"))
    }

    @Test fun aChangeReplyCanDelete() {
        val now = Parsed(Kind.APPOINTMENT, "Yoga", LocalDateTime.of(2027, 1, 14, 18, 0), null, false, Repeat(RepeatUnit.WEEK, 1))
        val all = AiParser.changeFromJson("""{"delete":true}""", now)!!
        assertTrue(all.remove && !all.oneDate)
        val one = AiParser.changeFromJson("""{"delete_next":true}""", now)!!
        assertTrue(one.remove && one.oneDate)
    }

    /** What is not mentioned stays: own reminder times too. */
    @Test fun aChangeKeepsTheReminders() {
        val now = Parsed(Kind.APPOINTMENT, "Yoga", LocalDateTime.of(2027, 1, 14, 18, 0), null, false, remind = listOf(30))
        val moved = AiParser.changeFromJson("""{"type":"appointment","title":"Yoga","start":"2027-01-15T18:00","all_day":false}""", now)!!.entry
        assertEquals(listOf(30), moved.remind)
        val other = AiParser.changeFromJson("""{"type":"appointment","title":"Yoga","start":"2027-01-14T18:00","all_day":false,"remind":[60]}""", now)!!.entry
        assertEquals(listOf(60), other.remind)
    }

    /** A party on a poster that ends after midnight keeps its end. */
    @Test fun aNightOnAPosterKeepsItsEnd() {
        val find = AiParser.photoFromJson(
            """{"title":"Tanzabend","appointments":[{"start":"2027-01-16T20:00","end":"2027-01-17T01:00"}]}""", LocalDateTime.of(2027, 1, 1, 12, 0),
        )!!
        val date = find.dates.single()
        assertEquals(java.time.LocalTime.of(1, 0), date.end)
        assertEquals(LocalDateTime.of(2027, 1, 17, 1, 0), date.toParsed("x").end)
    }

    @Test fun noChangeIsNoAnswer() {
        assertNull(AiParser.changeFromJson("""{"unclear":true}""", cleaning))
        assertNull(AiParser.changeFromJson("""{"type":"appointment","title":"Putzen","start":"2026-12-20T00:00","end":null,"all_day":true,"repeat":null}""", cleaning))
        assertNull(AiParser.changeFromJson("Das verstehe ich nicht.", cleaning))
        assertEquals(true, AiParser.changeFromJson("""{"type":"appointment","title":"Putzen","start":"2026-12-20T00:00","all_day":true,"note_clear":true}""", cleaning)?.clearNote)
    }
}
