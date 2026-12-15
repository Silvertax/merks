package de.silvertax.merks.parse

import java.time.LocalDateTime

/**
 * Finds appointments in the text read from a picture of the phone's screen: a chat, a mail, a web
 * page. It is read as a photo is ([PhotoReader]), with what a screen brings along: the time beside a
 * chat message is when it was sent, not when to meet; a mail shows when it came; and in a chat a date
 * is often said as one speaks ("am Freitag um 15 Uhr"), which the rules for speaking understand.
 * Pure Kotlin, for tests on the JVM.
 */
object ScreenReader {
    private const val S = "[ \\t]"
    private const val WEEKDAYS = "montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag|" +
        "monday|tuesday|wednesday|thursday|friday|saturday|sunday"

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    /**
     * The time a chat message was sent, after its last words ("… gehen. 13:42"), also misread ("12.29",
     * "1245") and with the ticks after it read as letters.
     */
    private val sentAt = re("(?<=[\\p{L}\\p{P}\\p{So}])$S+(\\d{1,2})([:.]?)(\\d{2})(?:$S*[✓✔/\\\\|«»vVwWJ]{1,3})?$")

    /**
     * A word after which a time or a day is meant, not when a message was sent: "um 13:42", "am 12.12",
     * "Beginn: 19:30". A question or an exclamation ends the message: "Hast du Zeit? 13:42".
     */
    private val leadsOn = re(
        "(?<![\\p{L}\\d])(?:um|ab|bis|von|vom|gegen|ca\\.?|circa|zwischen|und|oder|am|den|zum|zur|beginn|start|einlass|" +
            "ende|uhrzeit|zeit|at|from|to|until|till|between|and|or|on|the|starts?|begins?|mo|di|mi|do|fr|sa|so|$WEEKDAYS)[\\s:,–-]*$",
    )

    /** "Heute" or "Gestern" over the messages of a day, or a weekday standing alone as such a heading. */
    private val heading = re("^\\W*(?:heute|gestern|today|yesterday|$WEEKDAYS)\\W*$")

    /** Lines of the chat itself: who is online, who is typing. */
    private val presence = re("^\\W*(?:zuletzt online|zuletzt gesehen|online|tippt|schreibt|last seen|typing)(?!\\p{L})")

    /** A weekday, a day or a time as one says it: what makes a message worth reading by the rules for speaking. */
    private val saysWhen = re(
        "(?<![\\p{L}\\d])(?:$WEEKDAYS|übermorgen|morgen|tomorrow|tonight)(?!\\p{L})|(?<![\\p{L}\\d])(?:um|ab|gegen|at)$S+\\d{1,2}(?!\\d)|" +
            "\\d$S*(?:uhr|h|am|pm)(?!\\p{L})|\\d:\\d\\d",
    )
    private val weekday = re("(?<!\\p{L})(?:$WEEKDAYS)(?!\\p{L})")

    /** When a mail came, after its sender in the same line: "12. Dez.", "Gestern", "vor 5 Min.". */
    private val received = re(
        "$S+(?:\\d{1,2}\\.$S?(?:\\d{1,2}\\.|\\p{L}{3,9}\\.?)(?:$S?\\d{2,4})?|\\d{1,2}:\\d{2}|gestern|yesterday|vor$S\\d+$S\\p{L}+\\.?)$",
    )

    private class Said(val date: PhotoDate, val title: String)

    /** The screen's text in parts, and the name at the head of the chat when it is one. */
    private class Split(val messages: List<List<String>>, val chatName: String?)

    /**
     * The screen's text in its messages: a chat message ends where the time it was sent stands, which
     * is left out; anything else ends at an empty line. Day headings stand on their own.
     */
    fun messages(text: String): List<List<String>> = split(text).messages

    private fun split(text: String): Split {
        val out = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var sentTimes = 0
        var online = false
        // The first part, when "online" or a day's heading follows it: the head of a chat.
        var head: List<String>? = null
        fun close(isHead: Boolean = false) {
            if (current.isNotEmpty()) {
                if (isHead && out.isEmpty()) head = current
                out += current
            }
            current = mutableListOf()
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> close()
                presence.containsMatchIn(line) -> {
                    online = true
                    close(isHead = true)
                }
                heading.matches(line) -> {
                    close(isHead = true)
                    out += listOf(line)
                }
                else -> {
                    val sent = sentAt.find(line)?.takeIf { isSentTime(line, it) }
                    if (sent == null) {
                        current += line
                    } else {
                        sentTimes++
                        line.substring(0, sent.range.first).trim().takeIf { it.isNotEmpty() }?.let { current += it }
                        close()
                    }
                }
            }
        }
        close()
        // A chat shows when its messages were sent, or who is online. Its name stands at the top, on its
        // own when a heading or "online" follows, or else as the first line before the first message.
        val name = when {
            sentTimes == 0 && !online -> null
            head != null -> head?.firstOrNull()?.let { nameOf(it, sure = true) }
            else -> out.firstOrNull()?.takeIf { it.size >= 2 }?.first()?.let { nameOf(it, sure = false) }
        }
        return Split(out, name)
    }

    /** What a message may start with that is no name. */
    private val filler = re("^(?:hallo|hi|hey|moin|servus|ok|okay|ja|nein|klar|super|gern|gerne|danke|cool|gut|toll|prima|na|und|aber|also|yes|no|sure|thanks|great|fine)$")

    /**
     * A chat's name as the head shows it, without the arrow and the buttons beside it; null if it is
     * none. When it is not [sure] the line is the head, it must not read like the start of a message.
     */
    private fun nameOf(line: String, sure: Boolean): String? {
        if (!sure && line.trimEnd().lastOrNull()?.let { it in "!?.,:;" } == true) return null
        val name = line.trim { !it.isLetterOrDigit() }
        if (name.length !in 2..40 || name.count(Char::isLetter) < 2 || !name[0].isLetter()) return null
        if (saysWhen.containsMatchIn(name) || name.count(Char::isDigit) > 2 || heading.matches(name)) return null
        if (!sure && (filler.matches(name) || name.split(' ').size > 4)) return null
        return name
    }

    private fun isSentTime(line: String, m: MatchResult): Boolean {
        val (hour, mark, minute) = m.destructured
        val h = hour.toInt()
        val min = minute.toInt()
        if (h > 23 || min > 59 || leadsOn.containsMatchIn(line.substring(0, m.range.first))) return false
        return when (mark) {
            ":" -> true
            // With a dot it may be a day: "12.12" stays, "12.29" (a misread 12:29) goes.
            "." -> !(h in 1..31 && min in 1..12)
            // Without the colon only four digits that are no year: "1245" goes, "2026" stays.
            else -> hour.length == 2 && h !in 19..20
        }
    }

    /** The text without the times the messages were sent, as a plan is looked for in it. */
    fun withoutSentTimes(text: String): String = messages(text).joinToString("\n\n") { it.joinToString("\n") }

    /** The appointments on the screen whose text is [text], as found at [now]. */
    fun read(text: String, now: LocalDateTime, german: Boolean = true): PhotoFind {
        val split = split(text)
        val messages = split.messages
        val found = PhotoReader.read(messages.joinToString("\n\n") { it.joinToString("\n") }, now)
        val said = messages.filterNot { it.size == 1 && heading.matches(it[0]) }.mapNotNull { said(it.joinToString(" "), now, german) }
        // A date the photo rules found carries the whole message it is in, not only its line.
        val dated = found.dates.map { d -> d.copy(source = messageOf(messages, d.source) ?: d.source) } +
            said.map { it.date }.filter { s -> found.dates.none { it.day == s.day && it.time == s.time } }
        // The title from the head of the screen: whose chat it is, who sent the mail (without when it came).
        val head = split.chatName
            ?: PhotoReader.read(messages.joinToString("\n\n") { m -> m.joinToString("\n") { received.replace(it, "") } }, now).title
        val title = head.ifEmpty { said.firstOrNull()?.title?.let(::short).orEmpty() }
        return PhotoFind(title, found.note, dated.sortedWith(compareBy({ it.day }, { it.time })).take(PhotoReader.MAX_DATES), text.trim())
    }

    /** A message said as one speaks, read by the rules for speaking: "Hast du am Freitag um 15 Uhr Zeit?". */
    private fun said(text: String, now: LocalDateTime, german: Boolean): Said? {
        if (!saysWhen.containsMatchIn(text)) return null
        // What the photo rules find in it, they have found already.
        if (PhotoReader.read(text, now).dates.isNotEmpty()) return null
        val p = listOf(german, !german).asSequence()
            .map { de -> if (de) RuleParser.parse(text, now) else RuleParserEn.parse(text, now) }
            .firstOrNull { it.kind != Kind.NOTE && it.start != null } ?: return null
        val start = p.start ?: return null
        // A day without a time only when it is named: "Heute ist schönes Wetter" is no appointment.
        if (p.allDay && !weekday.containsMatchIn(text)) return null
        if (if (p.allDay) start.toLocalDate().isBefore(now.toLocalDate()) else !start.isAfter(now)) return null
        if (p.title.count(Char::isLetter) < 3) return null
        val end = p.end
        val date = PhotoDate(
            start.toLocalDate(),
            start.toLocalTime().takeUnless { p.allDay },
            end?.takeIf { !p.allDay && it.toLocalDate() == start.toLocalDate() }?.toLocalTime(),
            end?.toLocalDate()?.takeIf { p.allDay && it.isAfter(start.toLocalDate()) },
            source = short(text, 100),
            repeat = p.repeat,
        )
        return Said(date, p.title)
    }

    /** The message that holds the line [source] was read from, when it is clearly one. */
    private fun messageOf(messages: List<List<String>>, source: String): String? {
        fun letters(s: String) = s.lowercase().filter(Char::isLetter)
        val key = letters(source)
        if (key.length < 5) return null
        val m = messages.filter { letters(it.joinToString(" ")).contains(key) }.singleOrNull() ?: return null
        return short(m.joinToString(" "), 100)
    }

    private fun short(s: String, max: Int = 60): String {
        val t = s.trim()
        return if (t.length <= max) t else t.take(max).substringBeforeLast(' ') + " …"
    }
}
