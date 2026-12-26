package de.silvertax.merks.parse

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** What went wrong with an AI request; the app turns it into a text in its language. */
enum class AiProblem {
    BAD_MODEL_NAME, KEY, FORBIDDEN, MODEL_NOT_FOUND, NO_CREDIT, RATE_LIMIT, OVERLOADED, SERVER, HTTP,
    NO_CONNECTION, ONLY_THINKING, NO_TEXT, UNREADABLE,
}

data class AiError(val problem: AiProblem, val code: Int = 0, val detail: String = "")

/** What the app needs to know of any AI request. [modelUnknown]: the API does not know the model name. */
interface AiOutcome {
    val error: AiError?
    val modelUnknown: Boolean
    val ok: Boolean
}

/** Outcome of an AI request: what the memo says ([all]; one memo can name several appointments), or an [error] to show in the settings. */
data class AiResult(val all: List<Parsed>, override val error: AiError?, override val modelUnknown: Boolean = false) : AiOutcome {
    constructor(parsed: Parsed?, error: AiError?, modelUnknown: Boolean = false) : this(listOfNotNull(parsed), error, modelUnknown)

    val parsed: Parsed? get() = all.firstOrNull()
    override val ok get() = all.isNotEmpty()
}

/**
 * Outcome of asking the AI how a spoken change alters an entry: the entry after it, or null when the
 * words were no change (that is no error), or an [error].
 */
data class AiChange(val changed: SpokenChange.Result?, override val error: AiError?, override val modelUnknown: Boolean = false) : AiOutcome {
    override val ok get() = error == null
}

/** Outcome of reading a photo with the AI: what it found, or an [error]. */
data class AiPhotoResult(val find: PhotoFind?, override val error: AiError?, override val modelUnknown: Boolean = false) : AiOutcome {
    override val ok get() = find != null
}

enum class ModelCheck { VALID, INVALID, KEY_INVALID, UNKNOWN }

/** Sorts a dictated memo with the Anthropic API. Never throws, so the caller can fall back to the rules. */
object AiParser {
    /** The settings texts name this model as "Haiku 5.5". */
    const val DEFAULT_MODEL = "claude-haiku-5-5"
    private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
    private const val MODELS_ENDPOINT = "https://api.anthropic.com/v1/models"

    // Room for models that think before they answer; the JSON itself is tiny.
    private const val MAX_TOKENS = 4000

    /** A weekly plan with a few dozen appointments is a long answer; cut off, it would be lost. */
    private const val MAX_TOKENS_LIST = 8000
    private val MODEL_NAME = Regex("claude-[a-z0-9][a-z0-9._:@-]{0,90}")

    /** Tidies common spellings: "Sonnet 5.5" and "claude_sonnet_5.5" both become "claude-sonnet-5-5". */
    fun normalizeModel(input: String): String {
        val m = input.trim().lowercase(Locale.ROOT)
            .replace(Regex("[\\s._]+"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
        return when {
            m.isEmpty() -> DEFAULT_MODEL
            m.startsWith("claude") -> m
            else -> "claude-$m"
        }
    }

    /** Rules out names that cannot be a model at all, without asking the network. */
    fun isPlausibleModelName(model: String): Boolean = MODEL_NAME.matches(model)

    /** The reply to [body]: its text, or what went wrong. Never throws. */
    private class Reply(val text: String?, val error: AiError?, val modelUnknown: Boolean = false)

    private fun ask(apiKey: String, body: JSONObject, readTimeout: Int): Reply = try {
        val conn = post(apiKey, body, readTimeout)
        val code = conn.responseCode
        if (code != 200) {
            val detail = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            Reply(null, classify(code, detail), modelUnknown = code == 404 && isNotFound(detail))
        } else {
            val response = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val reply = replyText(response)
            when {
                reply.isEmpty() && response.optString("stop_reason") == "max_tokens" -> Reply(null, AiError(AiProblem.ONLY_THINKING))
                reply.isEmpty() -> Reply(null, AiError(AiProblem.NO_TEXT))
                else -> Reply(reply, null)
            }
        }
    } catch (e: Exception) {
        Reply(null, AiError(AiProblem.NO_CONNECTION, detail = e.message ?: e.javaClass.simpleName))
    }

    /**
     * Reads photos of an appointment card, a letter or a poster, handwriting included, or the pages
     * of a letter, and finds the appointments on them. [jpegs] are the pictures; they go to the API
     * and nowhere else.
     */
    fun readPhoto(apiKey: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime, zone: ZoneId, screen: Boolean = false): AiPhotoResult {
        if (!isPlausibleModelName(model)) return AiPhotoResult(null, AiError(AiProblem.BAD_MODEL_NAME), modelUnknown = true)
        val content = JSONArray()
        for (jpeg in jpegs) content.put(picture(jpeg))
        val question = when {
            screen -> "Which appointments are on this screenshot?"
            jpegs.size > 1 -> "Which appointments are on these pictures? They belong together, e.g. the pages of one letter."
            else -> "Which appointments are on this photo?"
        }
        content.put(JSONObject().put("type", "text").put("text", question))
        val system = if (screen) {
            system("a screenshot of a phone's screen: a chat, an e-mail, a web page or an app", "screenshot", now, zone, SCREEN_RULES)
        } else {
            system("a photo of an appointment card, a letter, a weekly plan, a poster or a handwritten note", "photo", now, zone)
        }
        return findAppointments(apiKey, model, system, content, now)
    }

    /** Finds the appointments in a text: a message, an e-mail, a letter. It goes to the API and nowhere else. */
    fun readText(apiKey: String, model: String, text: String, now: LocalDateTime, zone: ZoneId): AiPhotoResult {
        if (!isPlausibleModelName(model)) return AiPhotoResult(null, AiError(AiProblem.BAD_MODEL_NAME), modelUnknown = true)
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", "Which appointments are in this text?\n\n$text"))
        return findAppointments(apiKey, model, system("a text (a message, an e-mail or a letter)", "text", now, zone), content, now)
    }

    /**
     * Reads pictures of a list of birthdays, handwriting included. The AI only writes the list down, one
     * birthday a line; who and when is then read from it like from print (see [BirthdayReader]).
     */
    fun readBirthdays(apiKey: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime): AiPhotoResult {
        if (!isPlausibleModelName(model)) return AiPhotoResult(null, AiError(AiProblem.BAD_MODEL_NAME), modelUnknown = true)
        val content = JSONArray()
        for (jpeg in jpegs) content.put(picture(jpeg))
        content.put(JSONObject().put("type", "text").put("text", "Whose birthdays are on this list, and when?"))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", MAX_TOKENS_LIST)
            .put("system", BIRTHDAY_RULES)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val reply = ask(apiKey, body, readTimeout = 120000)
        val text = reply.text ?: return AiPhotoResult(null, reply.error, reply.modelUnknown)
        return AiPhotoResult(birthdaysFrom(text, now), null)
    }

    /** The birthdays in the AI's list. */
    internal fun birthdaysFrom(reply: String, now: LocalDateTime): PhotoFind =
        PhotoFind("", null, BirthdayReader.read(reply, now.toLocalDate(), monthFirst = false), reply.trim(), byAi = true)

    private const val BIRTHDAY_RULES =
        "You read a photo of a list of birthdays: a wall calendar, a handwritten list, a page of an address book. " +
            "Reply with one line for each birthday and nothing else: the day as DD.MM. or, when the year of birth is written there, as DD.MM.YYYY, " +
            "then a space, then the name as written, e.g. \"12.04.1985 Anna\". " +
            "On a wall calendar the month stands above its days. Leave out dates that are no birthday or have no name. " +
            "Reply with NONE if there is no birthday on it."

    /** A picture as the API takes it. */
    private fun picture(jpeg: ByteArray): JSONObject = JSONObject().put("type", "image").put(
        "source",
        JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", java.util.Base64.getEncoder().encodeToString(jpeg)),
    )

    /** What to know about a screenshot that a photo does not show. */
    private const val SCREEN_RULES =
        "- On a screenshot, the time beside a chat message is when it was sent and the date beside a mail is when it came: " +
            "neither is an appointment. In a chat, take what is agreed or proposed; its title says what and with whom, e.g. \"Kino mit Anna\"."

    private fun system(what: String, it: String, now: LocalDateTime, zone: ZoneId, extra: String = ""): String {
        val weekday = now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        return """
            You read $what and find the appointments in it, for a calendar.
            Current local time: ${now.withSecond(0).withNano(0)} ($weekday), time zone ${zone.id}.
            Reply with one JSON object and nothing else, compact on one line, without indentation:
            {"title":string,"note":string|null,"summary":string|null,"appointments":[{"title":string,"start":string,"end":string,"all_day":boolean,"detail":string,"marked":boolean,"source":string}]}
            In an appointment "start" and "marked" are required: leave out every other field that is null or false.
            - appointments: each date the reader is to attend (a visit, a treatment, a group, a course, an event), in time order. List every one, also in a table, a timetable or a weekly plan with dozens of entries; never move an appointment into the note. Several treatment dates on one card are several appointments. Leave out the letter's own date, the date and time a receipt, a ticket or a bill was made or paid, birth dates, validity or expiry dates, opening hours and dates that are over. A deadline ("register by ...") is no appointment: put it into the note.
            - A weekly plan names weekdays: take the dates from the calendar week written on it (e.g. "KW 12" is ISO week 12), otherwise from the current or coming week. What is over today is left out, what is still to come today is kept.
            - start/end: local time as YYYY-MM-DDTHH:MM. A date without a year is the next such date from now; words like "tomorrow" or "next Tuesday" count from now. end only if an end time is written. all_day: true when no time is given (start then uses T00:00); over several days, end is the last day at T00:00.
            - title (top level): short and clear, in the language of the $it: what, and with whom or where, e.g. "Zahnarzt Dr. Neupert" or "Physiotherapie"; for a plan its heading. No date or time.
            - title (of an appointment): when the appointments differ, as in a plan of several groups or treatments, each one's own short title as written, e.g. "Yoga" or "Töpfern"; null when it is the same as the top-level title.
            - detail: the room or place written with this appointment and a short remark, e.g. "Raum 12" or "Turnschuhe mitbringen", in at most 60 characters; null if there is none.
            - marked: look at each entry on its own. true if the reader marked it by hand: a coloured highlighter stroke over or behind its words (often yellow, green, blue or pink), a circle around it, a tick or an underline. false if it is plain print on plain paper. On a plan people mark the entries that are theirs, usually only some of them, so check every entry; if nothing at all is marked, true for all.
            - note: what to bring or to know for all of them, e.g. to come fasting, in the language of the $it, at most two short lines; null if there is nothing.
            - source: the words in the $it the date was read from, as written, at most 60 characters. Leave it out for an appointment with its own title.
            - summary: only when there is no appointment in it, what is worth keeping from it as a note: what it is, and its numbers, names, amounts and dates as written (e.g. a tracking number on a postal receipt), in the language of the $it, at most four short lines; null otherwise.
            - If nothing is readable or there is no appointment in it, reply with an empty list.
        """.trimIndent() + if (extra.isEmpty()) "" else "\n$extra"
    }

    private fun findAppointments(apiKey: String, model: String, system: String, content: JSONArray, now: LocalDateTime): AiPhotoResult {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", MAX_TOKENS_LIST)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val reply = ask(apiKey, body, readTimeout = 120000)
        val text = reply.text ?: return AiPhotoResult(null, reply.error, reply.modelUnknown)
        return photoFromJson(text, now)?.let { AiPhotoResult(it, null) } ?: AiPhotoResult(null, AiError(AiProblem.UNREADABLE))
    }

    /** The photo's appointments from the reply; what is over or unreadable is left out. */
    internal fun photoFromJson(reply: String, now: LocalDateTime): PhotoFind? = try {
        val from = reply.indexOf('{')
        val to = reply.lastIndexOf('}')
        if (from < 0 || to <= from) {
            null
        } else {
            val o = try {
                JSONObject(reply.substring(from, to + 1))
            } catch (e: Exception) {
                // A long list cut off in the middle: the appointments that are complete still count.
                JSONObject(reply.substring(from, to + 1) + "]}")
            }
            val list = o.optJSONArray("appointments") ?: JSONArray()
            val top = o.optString("title").trim().take(80)
            val dates = (0 until list.length()).mapNotNull { i ->
                val a = list.optJSONObject(i) ?: return@mapNotNull null
                val start = dateTime(a, "start") ?: return@mapNotNull null
                val end = dateTime(a, "end")
                val allDay = a.optBoolean("all_day")
                val date = if (allDay) {
                    PhotoDate(start.toLocalDate(), lastDay = end?.toLocalDate()?.takeIf { it.isAfter(start.toLocalDate()) })
                } else {
                    PhotoDate(start.toLocalDate(), start.toLocalTime(), end?.takeIf { it.isAfter(start) && it.isBefore(start.plusHours(18)) }?.toLocalTime())
                }
                val over = if (allDay) date.day.isBefore(now.toLocalDate()) else start.isBefore(now)
                if (over) return@mapNotNull null
                date.copy(
                    source = a.optString("source").trim().take(100),
                    title = text(a, "title")?.take(80)?.takeIf { it != top },
                    detail = text(a, "detail")?.take(100),
                    // Unmarked entries next to marked ones are shown, but not ticked.
                    chosen = a.optBoolean("marked", true),
                )
            }.distinct().sortedWith(compareBy({ it.day }, { it.time })).take(PhotoReader.MAX_LISTED)
                // Nothing marked as the reader's: then all of them are.
                .let { found -> if (found.none { it.chosen }) found.map { it.copy(chosen = true) } else found }
            PhotoFind(
                title = top,
                note = if (o.isNull("note")) null else o.optString("note").trim().ifEmpty { null },
                dates = dates,
                byAi = true,
                summary = if (o.isNull("summary")) null else o.optString("summary").trim().take(600).ifEmpty { null },
            )
        }
    } catch (e: Exception) {
        null
    }

    /** What a dictated memo is to be made into. [on]: a day chosen in the calendar, for what names none. */
    internal fun memoRules(now: LocalDateTime, zone: ZoneId, on: LocalDate? = null): String {
        fun weekday(day: LocalDate) = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        val rules = """
            You sort a dictated voice memo for a calendar app: into a calendar appointment, a reminder or a plain note.
            Current local time: ${now.withSecond(0).withNano(0)} (${weekday(now.toLocalDate())}), time zone ${zone.id}.
            The memo comes from speech recognition, so expect filler words and small errors.
            Reply with one JSON object and nothing else:
            {"type":"appointment"|"reminder"|"note","title":string,"start":string|null,"end":string|null,"all_day":boolean,"repeat":null|$REPEAT_FORM,"remind":null|[number]}
            When the memo names several separate things, or the same thing at several times or on several weekdays, reply with {"entries":[...]}: one such object for each, complete in itself. What belongs to one thing (what to bring, who comes along) stays in one entry.
            - appointment: an event at a date or time. reminder: the speaker wants to be reminded of something at a time, or it is something to do at that very moment (take pills, take out the rubbish, get up). note: everything else, or no usable date.
            - title: short and clear, in the memo's language, without the date, time or repetition.
            - start/end: local time as YYYY-MM-DDTHH:MM, resolved from relative phrases. end only if stated, also as a length ("for two hours").
            - all_day: true when a date is given without a time (start then uses T00:00). Over several days ("from the 20th to the 23rd"), end is the last day at T00:00.
            $REPEAT_RULES
            - remind: when to remind before an appointment, only when the memo says so: minutes before the start ("two hours before" -> [120], "a day before" -> [1440]), -1 for the evening before, [] for not at all; otherwise null. It stays an appointment.
            - A birthday, wedding anniversary or name day itself, given with a date but no time, recurs yearly (unit year, every 1) even when not said; a party, present or visit for it does not.
            - Never pick a start in the past; move it to the next matching day. Only a birthday said with the year of birth ("Anna, 12 April 1985") starts on the day of birth itself, in that year.
        """.trimIndent()
        if (on == null) return rules
        return rules + "\n- The speaker has chosen ${weekday(on)}, $on in the calendar. What the memo names no day for is on that day, all day when it names no " +
            "time either; it is then no note, unless the memo calls it one. A day the memo names comes first."
    }

    fun parse(apiKey: String, model: String, text: String, now: LocalDateTime, zone: ZoneId, on: LocalDate? = null): AiResult {
        if (!isPlausibleModelName(model)) return AiResult(null, AiError(AiProblem.BAD_MODEL_NAME), modelUnknown = true)
        return try {
            val answer = call(apiKey, model, memoRules(now, zone, on), text)
            when {
                answer.error != null -> AiResult(null, answer.error, answer.modelUnknown)
                else -> entriesFromJson(answer.reply).takeIf { it.isNotEmpty() }?.let { AiResult(it, null) } ?: AiResult(null, AiError(AiProblem.UNREADABLE))
            }
        } catch (e: Exception) {
            AiResult(null, AiError(AiProblem.NO_CONNECTION, detail = e.message ?: e.javaClass.simpleName))
        }
    }

    private const val REPEAT_FORM = """{"unit":"day"|"week"|"month"|"year"|"workday"|"nth_weekday"|"last_weekday","every":number,"until":string|null}"""

    private const val REPEAT_RULES =
        "- repeat: only when the memo says it recurs (\"every Monday\" -> unit week, every 1; \"every two weeks\" -> unit week, every 2; " +
            "\"every weekday\" or \"Monday to Friday\" -> unit workday, every 1; \"every first Monday of the month\" -> unit nth_weekday, every 1; " +
            "\"every last Friday of the month\" -> unit last_weekday, every 1). start is then the first occurrence. until: the last day " +
            "(YYYY-MM-DD) when one is said (\"until the end of March\"), else null."

    /** The text of the answer to [user] with [system], or what went wrong. */
    private class Answer(val reply: String, val error: AiError?, val modelUnknown: Boolean = false)

    private fun call(apiKey: String, model: String, system: String, user: String): Answer {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", MAX_TOKENS)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
        val conn = post(apiKey, body, readTimeout = 30000)
        val code = conn.responseCode
        if (code != 200) {
            val detail = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Answer("", classify(code, detail), modelUnknown = code == 404 && isNotFound(detail))
        }
        val response = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val reply = replyText(response)
        return when {
            reply.isEmpty() && response.optString("stop_reason") == "max_tokens" -> Answer("", AiError(AiProblem.ONLY_THINKING))
            reply.isEmpty() -> Answer("", AiError(AiProblem.NO_TEXT))
            else -> Answer(reply, null)
        }
    }

    /**
     * How [said] changes [current] (at the date it is at now, for a series its next one), whose note is
     * [note]: everything not said stays. Never throws, so the caller can fall back to the rules.
     */
    fun change(apiKey: String, model: String, current: Parsed, note: String?, said: String, now: LocalDateTime, zone: ZoneId): AiChange {
        if (!isPlausibleModelName(model)) return AiChange(null, AiError(AiProblem.BAD_MODEL_NAME), modelUnknown = true)
        return try {
            val weekday = now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            val system = """
                You change an entry of a calendar app the way its user says. The words come from speech recognition, so expect filler words and small errors.
                Current local time: ${now.withSecond(0).withNano(0)} ($weekday), time zone ${zone.id}.
                The entry now: ${entryJson(current, note)}
                Reply with one JSON object and nothing else: the entry after the change, in the same form, with two more fields:
                {"type":"appointment"|"reminder"|"note","title":string,"start":string|null,"end":string|null,"all_day":boolean,"repeat":null|$REPEAT_FORM,"remind":null|[number],"note_add":string|null,"note_clear":boolean}
                - Keep everything the user does not change. A new time alone keeps the day; a new day alone keeps the time and the length; "an hour later" moves start and end.
                - title: change it only when the user gives the entry another name or says what it is now; in the user's language.
                - note_add: words to add to the note, such as what to bring, without a leading "note"; else null. note_clear: true only when the user wants the note removed.
                - start/end: local time as YYYY-MM-DDTHH:MM. all_day: true when there is no time (start then uses T00:00). A reminder needs a time; a note has no start.
                - repeat: how often it comes back, null when only once; until is the last day (YYYY-MM-DD) or null. nth_weekday is the weekday of start counted in its month ("every first Monday"), last_weekday the last one.
                - remind: minutes before the start at which to remind ("two hours before" -> [120]), -1 for the evening before, [] for not at all, null for the app's usual times. Numbers below -1 are set times of the app's own: keep them unless the user changes when to remind.
                - If the user wants the entry gone ("delete it", "that is cancelled"), reply {"delete":true}; if only the next date of a repeating entry falls away ("cancelled this week"), reply {"delete_next":true}.
                - If the words are no change of this entry, reply {"unclear":true}.
            """.trimIndent()
            val answer = call(apiKey, model, system, said)
            when {
                answer.error != null -> AiChange(null, answer.error, answer.modelUnknown)
                else -> AiChange(changeFromJson(answer.reply, current), null)
            }
        } catch (e: Exception) {
            AiChange(null, AiError(AiProblem.NO_CONNECTION, detail = e.message ?: e.javaClass.simpleName))
        }
    }

    /** [p] and its [note] in the form the AI answers in. */
    internal fun entryJson(p: Parsed, note: String?): JSONObject = JSONObject()
        .put("type", when (p.kind) { Kind.APPOINTMENT -> "appointment"; Kind.REMINDER -> "reminder"; Kind.NOTE -> "note" })
        .put("title", p.title)
        .put("start", p.start?.toString() ?: JSONObject.NULL)
        .put("end", p.end?.toString() ?: JSONObject.NULL)
        .put("all_day", p.allDay)
        .put(
            "repeat",
            p.repeat?.let { r ->
                JSONObject()
                    .put("unit", r.unit.name.lowercase())
                    .put("every", r.every)
                    .put("until", r.until?.toString() ?: JSONObject.NULL)
            } ?: JSONObject.NULL,
        )
        .put("remind", p.remind?.let { JSONArray(it) } ?: JSONObject.NULL)
        .put("note", note ?: JSONObject.NULL)

    /**
     * The AI's answer to a change as the entry after it, or null for "unclear" or an answer that cannot
     * be read. A series that keeps its rhythm keeps its last day, also when the answer leaves it out.
     */
    internal fun changeFromJson(reply: String, current: Parsed): SpokenChange.Result? = try {
        val from = reply.indexOf('{')
        val to = reply.lastIndexOf('}')
        if (from < 0 || to <= from) {
            null
        } else {
            val o = JSONObject(reply.substring(from, to + 1))
            if (o.optBoolean("unclear")) {
                null
            } else if (o.optBoolean("delete") || o.optBoolean("delete_next")) {
                SpokenChange.Result(current, remove = true, oneDate = o.optBoolean("delete_next"))
            } else {
                val title = o.optString("title").trim().ifEmpty { current.title }
                val kind = when (o.optString("type")) {
                    "appointment" -> Kind.APPOINTMENT
                    "reminder" -> Kind.REMINDER
                    "note" -> Kind.NOTE
                    else -> current.kind
                }
                val start = dateTime(o, "start")
                val entry = if (kind == Kind.NOTE || start == null) {
                    Parsed(Kind.NOTE, title, null, null, false)
                } else {
                    val whole = o.optBoolean("all_day")
                    // A reminder rings at a time: 9 in the morning when there is none.
                    val at = if (kind == Kind.REMINDER && whole) start.toLocalDate().atTime(9, 0) else start
                    val kept = current.repeat
                    val repeat = repeat(o)?.let { r ->
                        if (r.until == null && kept != null && kept.unit == r.unit && kept.every == r.every) r.copy(until = kept.until) else r
                    }
                    val end = dateTime(o, "end")?.takeIf { kind == Kind.APPOINTMENT && it.isAfter(at) }
                    Parsed(kind, title, at, end, kind == Kind.APPOINTMENT && whole, repeat, if (o.has("remind")) remind(o, current.remind.orEmpty()) else current.remind)
                }
                val added = text(o, "note_add")
                val clear = o.optBoolean("note_clear")
                if (entry == current && added == null && !clear) null else SpokenChange.Result(entry, added, clear)
            }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The answer text. Newer models put a "thinking" block first, so the text is not always block 0:
     * every block of type "text" is collected.
     */
    fun replyText(response: JSONObject): String {
        val content = response.optJSONArray("content") ?: return ""
        val out = StringBuilder()
        for (i in 0 until content.length()) {
            val block = content.optJSONObject(i) ?: continue
            if (block.optString("type") == "text") out.append(block.optString("text"))
        }
        return out.toString().trim()
    }

    /**
     * Whether key and model work. The model list answers for free; anything but a clear yes there is
     * decided by a tiny message on the same route the app really uses, so a valid model is never
     * reported as invalid by mistake.
     */
    fun checkModel(apiKey: String, model: String): ModelCheck {
        if (!isPlausibleModelName(model)) return ModelCheck.INVALID
        return try {
            val get = URL("$MODELS_ENDPOINT/$model").openConnection() as HttpURLConnection
            get.connectTimeout = 6000
            get.readTimeout = 10000
            get.setRequestProperty("x-api-key", apiKey)
            get.setRequestProperty("anthropic-version", "2023-06-01")
            if (get.responseCode == 200) ModelCheck.VALID else confirmWithMessage(apiKey, model)
        } catch (e: Exception) {
            ModelCheck.UNKNOWN
        }
    }

    private fun confirmWithMessage(apiKey: String, model: String): ModelCheck {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 16)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ok")))
        val conn = post(apiKey, body, readTimeout = 20000)
        val code = conn.responseCode
        val detail = if (code == 200) "" else conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        return when {
            code == 200 -> ModelCheck.VALID
            code == 404 && isNotFound(detail) -> ModelCheck.INVALID
            code == 401 || code == 403 -> ModelCheck.KEY_INVALID
            else -> ModelCheck.UNKNOWN
        }
    }

    private fun post(apiKey: String, body: JSONObject, readTimeout: Int): HttpURLConnection {
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 6000
        conn.readTimeout = readTimeout
        conn.doOutput = true
        conn.setRequestProperty("content-type", "application/json")
        conn.setRequestProperty("x-api-key", apiKey)
        conn.setRequestProperty("anthropic-version", "2023-06-01")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        return conn
    }

    private fun isNotFound(body: String): Boolean = try {
        JSONObject(body).getJSONObject("error").getString("type") == "not_found_error"
    } catch (e: Exception) {
        false
    }

    /** Sorts an API error into the cases the app explains in plain words. */
    internal fun classify(code: Int, body: String): AiError {
        val message = apiMessage(body)
        val problem = when {
            code == 401 -> AiProblem.KEY
            code == 403 -> AiProblem.FORBIDDEN
            code == 404 && isNotFound(body) -> AiProblem.MODEL_NOT_FOUND
            message.contains("credit balance", ignoreCase = true) -> AiProblem.NO_CREDIT
            code == 429 -> AiProblem.RATE_LIMIT
            code == 529 -> AiProblem.OVERLOADED
            code >= 500 -> AiProblem.SERVER
            else -> AiProblem.HTTP
        }
        return AiError(problem, code, message)
    }

    /** The human-readable part of an API error body. */
    private fun apiMessage(body: String): String = try {
        JSONObject(body).getJSONObject("error").getString("message")
    } catch (e: Exception) {
        body.take(200)
    }

    /** What the memo says: one entry, or several in "entries"; what cannot be read is left out. */
    internal fun entriesFromJson(reply: String): List<Parsed> = try {
        val from = reply.indexOf('{')
        val to = reply.lastIndexOf('}')
        val o = JSONObject(reply.substring(from, to + 1))
        val list = o.optJSONArray("entries")
        if (list == null) listOfNotNull(entry(o))
        else (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let { e -> entry(e) } }.take(Several.MOST)
    } catch (e: Exception) {
        emptyList()
    }

    private fun entry(o: JSONObject): Parsed? {
        val start = dateTime(o, "start")
        val kind = when (o.optString("type")) {
            "appointment" -> Kind.APPOINTMENT
            "reminder" -> Kind.REMINDER
            else -> Kind.NOTE
        }
        val title = o.optString("title").trim()
        if (title.isEmpty()) return null
        if (kind == Kind.NOTE || start == null) return Parsed(Kind.NOTE, title, null, null, false)
        val whole = o.optBoolean("all_day")
        // A reminder rings at a time: 9 in the morning when there is none.
        if (kind == Kind.REMINDER) return Parsed(kind, title, if (whole) start.toLocalDate().atTime(9, 0) else start, null, false, repeat(o), remind(o))
        val end = dateTime(o, "end")?.takeIf { it.isAfter(start) }
        return Parsed(kind, title, start, end, whole, repeat(o), remind(o))
    }

    private fun repeat(o: JSONObject): Repeat? {
        val r = o.optJSONObject("repeat") ?: return null
        val unit = when (r.optString("unit")) {
            "day" -> RepeatUnit.DAY
            "week" -> RepeatUnit.WEEK
            "month" -> RepeatUnit.MONTH
            "year" -> RepeatUnit.YEAR
            "workday", "weekday" -> RepeatUnit.WORKDAY
            "nth_weekday" -> RepeatUnit.NTH_WEEKDAY
            "last_weekday" -> RepeatUnit.LAST_WEEKDAY
            else -> return null
        }
        val every = if (unit == RepeatUnit.WORKDAY) 1 else r.optInt("every", 1)
        val until = text(r, "until")?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() }
        return if (every in 1..1000) Repeat(unit, every, until) else null
    }

    /** When to remind, where the answer says so: numbers of minutes, or null. Those it [has] already may be of any kind. */
    private fun remind(o: JSONObject, has: List<Int> = emptyList()): List<Int>? {
        val list = o.optJSONArray("remind") ?: return null
        val times = (0 until list.length()).mapNotNull { list.optInt(it, Int.MIN_VALUE).takeIf { n -> n in Ahead.EVE..Ahead.MOST || n in has } }
        // All of it unreadable is not "no reminder".
        return if (times.isEmpty() && list.length() > 0) null else Ahead.sorted(times)
    }

    /** A text value, or null when it is missing, empty or JSON null. */
    private fun text(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.optString(key).trim().ifEmpty { null }

    private fun dateTime(o: JSONObject, key: String): LocalDateTime? {
        if (o.isNull(key)) return null
        return try {
            LocalDateTime.parse(o.getString(key))
        } catch (e: Exception) {
            null
        }
    }
}
