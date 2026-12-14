package de.silvertax.merks.parse

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A word read on a picture: its box in pixels, and how sure the reading was, from 0 to 100. */
data class OcrWord(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float = 90f,
) {
    val height: Int get() = bottom - top
    val xMid: Float get() = (left + right) / 2f
    val yMid: Float get() = (top + bottom) / 2f
}

/** A picture's pixels as ARGB, [scale] times smaller than the picture the words were read on. */
class Pixels(val width: Int, val height: Int, val argb: IntArray, val scale: Float)

/**
 * Reads a weekly plan: a table with a column for each weekday and, in its cells, what is on when -
 * courses, shifts, lessons. Read as one text, such a table mixes its columns, so here the words come
 * with their places on the picture and are put back into columns and lines. Under each weekday, a
 * line with a time is an appointment; its title is the line above it (or the rest of its own line),
 * and a room or a remark around it ("Raum 12", "(bring shoes)") goes with it. Recognition mistakes
 * are evened out where the plan helps: a course read as "Werkstatl" once and "Werkstatt" four times
 * is "Werkstatt". What is marked with a highlighter is ticked; when nothing is, all is. A marked cell
 * without a time ("Hausversammlung, bitte Ausweis mitbringen") is listed for its whole day.
 * Pure Kotlin, for tests on the JVM.
 */
object PlanReader {
    /**
     * How far a highlighter moves the colour behind a title from the colour of the paper around it.
     * Unmarked titles stay within a hundredth or two of it, even on tinted paper in yellowish light;
     * a faint yellow highlighter on yellowish paper moves it some 0.08, a strong one 0.3 and more.
     */
    private const val MARKED = 0.04f

    /** Paper whose own colour is at least this strong: a highlighter makes it more so, or turns it. */
    private const val TINTED = 0.15f

    private val fullDays = listOf(
        listOf("montag", "monday"),
        listOf("dienstag", "tuesday"),
        listOf("mittwoch", "wednesday"),
        listOf("donnerstag", "thursday"),
        listOf("freitag", "friday"),
        listOf("samstag", "sonnabend", "saturday"),
        listOf("sonntag", "sunday"),
    )
    private val shortDays = listOf(
        listOf("mo", "mon"),
        listOf("di", "tue", "tues"),
        listOf("mi", "wed"),
        listOf("do", "thu", "thur", "thurs"),
        listOf("fr", "fri"),
        listOf("sa", "sat"),
        listOf("so", "sun"),
    )

    // "Kw5O" is week 50 with its 0 read as a letter, not week 5: a letter right after the number is no end of it.
    private val WEEK = Regex("(?<!\\p{L})(?:KW|Kw|Kalenderwoche|Woche|[Ww]eek|[Ww]k)\\.?\\s*(\\d{1,2})(?![\\d\\p{L}])")

    /** "KWS48", "Kw5O": the week's number with a letter read too, or read as letters. */
    private val WEEK_MISREAD = Regex("(?<!\\p{L})(?:KW|Kw|kw)[.:]?\\s*([0-9OoSsIilı|BZz]{1,3})(?![\\p{L}\\d])")
    private val SHORT = Regex("(?<!\\p{L})(Mo|Di|Mi|Do|Fr|Sa|So|Mon|Tue|Wed|Thu|Fri|Sat|Sun)\\.?(?!\\p{L})")
    private val DATE = Regex("(?<![\\d.])(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4}|\\d{2})?(?![\\d])")

    private val CLOCK = Regex("(?<!\\d)\\d{1,2}[:.]\\d{2}(?!\\d)")

    /**
     * Whether the text read on a picture looks like a weekly plan: three weekdays or more, four short
     * ones ("Mo Di Mi Do"), or two with a calendar week or with many times. Read as a page, a table on
     * a photo often loses its row of headings: then a weekday or a week with very many times will do,
     * and so do very many times alone. This asks for little; [read] then looks properly, word by word.
     */
    fun looksLikePlan(text: String): Boolean {
        val full = text.split(Regex("[^\\p{L}]+")).filter { it.length >= 5 }.mapNotNull { dayOf(it, short = false) }.toSet()
        val short = SHORT.findAll(text).mapNotNull { dayOf(it.value, short = true) }.toSet()
        val week = WEEK.containsMatchIn(text) || text.lines().any { misreadWeek(it) != null }
        val times = CLOCK.findAll(text).count()
        val days = full.size + short.size
        return full.size >= 3 || short.size >= 4 || ((week || times >= 8) && (full.size >= 2 || short.size >= 2)) ||
            (week && times >= 8 && days >= 1) || (times >= 12 && (days >= 1 || week)) || times >= 16
    }

    /** The weekday a word names, 0 for Monday. A letter misread is all right in a full name. */
    private fun dayOf(word: String, short: Boolean): Int? {
        val n = word.lowercase().filter { it.isLetter() }
        if (n.length >= 5) {
            fullDays.forEachIndexed { i, names -> if (names.any { distance(n, it) <= max(1, it.length / 5) }) return i }
        }
        if (short && word.trimEnd('.', ',', ':').length <= 5) shortDays.forEachIndexed { i, names -> if (n in names) return i }
        return null
    }

    private class Head(val day: Int, val word: OcrWord, val date: String)

    /** One line of words in a column, and what is in it: times, a title, a room. */
    private class Row(val words: List<OcrWord>, h: Float) {
        val y: Float = median(words.map { it.yMid })

        /** The middle of the line, and of the times in it. */
        val mid: Float = (words.minOf { it.left } + words.maxOf { it.right }) / 2f
        val timeMid: Float = words.filter { w -> w.text.any { it.isDigit() } }.let { ws -> if (ws.isEmpty()) mid else (ws.minOf { it.left } + ws.maxOf { it.right }) / 2f }
        val raw: String = buildString {
            words.forEachIndexed { i, w ->
                // "0 8:30" and "-1 1:30": recognition split one time in two, tightly.
                val tight = i > 0 && words[i - 1].text.last().isDigit() && SPLIT.containsMatchIn(w.text) && w.left - words[i - 1].right <= 0.2f * h
                if (i > 0 && !tight) append(' ')
                append(w.text)
            }
        }
        val clocks: List<Clock> = clocksIn(raw)
        val before: String = clocks.firstOrNull()?.let { raw.substring(0, it.start) } ?: ""
        private val after: String = clocks.lastOrNull()?.let { raw.substring(it.end) } ?: ""
        val rest: String = clean(
            if (clocks.isEmpty()) {
                raw
            } else {
                (listOf(before) + clocks.zipWithNext { a, b -> raw.substring(a.end, b.start) } + after)
                    .filterNot { RANGE.matches(it.replace(UHR, " ")) }
                    .joinToString(" ")
                    .replace(UHR, " ")
                    .replace(LONE_DASH, " ")
            },
        )
        val outside: String
        val inside: String
        init {
            val (o, i) = parens(rest)
            outside = o
            inside = i
        }

        /** Only a room, a code or a remark in brackets: it goes with an appointment, it is none. */
        val place: Boolean = (outside.isEmpty() && inside.isNotEmpty()) || (outside.isNotEmpty() && isPlace(outside))

        /** Words that can be a title. */
        val titled: Boolean = outside.count { it.isLetter() } >= 3 && !place

        /** A time whose start was lost ("– 11:40"), or one in the small hours, where a digit was likely lost. */
        val broken: Boolean = clocks.isNotEmpty() &&
            ((clocks.size == 1 && RANGE_END.containsMatchIn(before)) || clocks[0].time.hour < 6 || (clocks.size > 1 && !clocks[1].time.isAfter(clocks[0].time)))

        /** "Sport, 12:45 -": the end follows on the next line. */
        val open: Boolean = clocks.size == 1 && after.replace(UHR, " ").isNotBlank() && RANGE.matches(after.replace(UHR, " "))
    }

    /** What can be marked with a highlighter: the words of its title, in its column. */
    private interface Markable {
        val column: Int
        val titleWords: List<OcrWord>
        var mark: Float
    }

    private class Entry(override val column: Int, val start: LocalTime, var end: LocalTime?, var title: String, override val titleWords: List<OcrWord>, var open: Boolean) : Markable {
        val detail = mutableListOf<String>()
        val rows = mutableListOf<Row>()

        /** Rooms and remarks on the lines after its time; more may follow. */
        var trailing = 0
        var sureness = 0f

        /** How sure the reading of its time was. */
        var timeSureness = 100f
        override var mark = 0f
    }

    /** Lines in a cell without a time: kept only when marked, as something for the whole day. */
    private class Untimed(override val column: Int, val rows: List<Row>) : Markable {
        override val titleWords: List<OcrWord> = rows.flatMap { it.words }
        override var mark = 0f

        /** How surely its first line was read: a scrap the recognition made of a stroke is read unsurely. */
        val sureness: Float = rows[0].words.map { it.confidence }.average().toFloat()

        /** One word on the first line is a name, what follows says more ("Hausversammlung" / "Ausweis mitbringen"). */
        private val named = rows.size > 1 && rows[0].outside.isNotEmpty() && ' ' !in rows[0].outside
        private fun said(r: Row) = clean(r.outside + " " + unbracketed(r.inside))
        val title: String = if (named) rows[0].outside else clean(rows.joinToString(" ") { said(it) })
        val detail: String? = if (named) clean(rows.drop(1).joinToString(" ") { said(it) }).ifEmpty { null } else null
    }

    private class Clock(val time: LocalTime, val start: Int, val end: Int)

    private const val UNIT = "(?:\\s?(uhr|h|a\\.m\\.|p\\.m\\.|pm|am(?![ \\t]*\\p{L})))?"
    private val COLON = Regex("(?<![\\d.,:\\p{L}])(\\d{1,3})\\s?:\\s?(\\d{1,2})(?!\\d)$UNIT(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val DOTTED = Regex("(?<![\\d.,:\\p{L}])(\\d{1,2})\\.(\\d{2})(?![\\d.])$UNIT(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val HOUR = Regex("(?<![\\d.,:\\p{L}])(\\d{1,2})\\s?(uhr|h|a\\.m\\.|p\\.m\\.|pm|am(?![ \\t]*\\p{L}))(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val SPLIT = Regex("^\\d[:.]\\d")
    private val RANGE = Regex("\\s*(?:-|–|—|=|bis|to|until)?\\s*", RegexOption.IGNORE_CASE)
    private val RANGE_END = Regex("(?:-|–|—|=|(?<!\\p{L})bis|(?<!\\p{L})to)\\s*$", RegexOption.IGNORE_CASE)
    private val UHR = Regex("(?i)(?<!\\p{L})uhr(?!\\p{L})")
    private val LONE_DASH = Regex("(?<=^|\\s)[-–—=_]+(?=\\s|$)")
    private val PARENS = Regex("\\([^()]*\\)")

    private fun clocksIn(s: String): List<Clock> {
        val found = (COLON.findAll(s) + DOTTED.findAll(s))
            .mapNotNull { m -> clock(m.groupValues[1], m.groupValues[2], m.groupValues[3])?.let { Clock(it, m.range.first, m.range.last + 1) } }
            .sortedBy { it.start }
            .fold(mutableListOf<Clock>()) { kept, c -> kept.apply { if (none { it.end > c.start }) add(c) } }
        if (found.isNotEmpty()) return found
        return HOUR.findAll(s).mapNotNull { m -> clock(m.groupValues[1], "00", m.groupValues[2])?.let { Clock(it, m.range.first, m.range.last + 1) } }.toList()
    }

    private fun clock(hour: String, minute: String, unit: String): LocalTime? {
        var h = hour.toInt()
        // A digit too many where a split time was joined, and an 0 read as 8, 6 or 9: "88:30", "67:30".
        if (hour.length == 3) h = hour.takeLast(2).toInt()
        if (h in 24..99 && hour.length == 2 && hour[0] in "869") h = hour[1].digitToInt()
        val m = when {
            minute.length == 2 -> minute.toInt()
            // "9:0": the last 0 was lost.
            minute == "0" -> 0
            else -> return null
        }
        when (unit.lowercase().filter { it.isLetter() }) {
            "pm" -> if (h in 1..11) h += 12
            "am" -> if (h == 12) h = 0
        }
        if (h !in 0..23 || m !in 0..59) return null
        return LocalTime.of(h, m)
    }

    private val ROOM = Regex("(raum|zimmer|saal|halle|aula|küche|etage|stock|keller|gebäude|room|floor|hall|building|kitchen)$")
    private val ROOM_WORDS = setOf("zi", "og", "eg", "ug", "rm", "station")
    private val SMALL_WORDS = setOf("auf", "im", "in", "bei", "an", "am", "on", "at")

    /** A room or a remark: "Raum 12", "Werkraum, 1. Stock", "Halle B", "EG-12", "max. 8 Personen". */
    private fun isPlace(s: String): Boolean {
        if (Regex("(?i)(?<!\\p{L})max\\.").containsMatchIn(s)) return true
        val tokens = s.split(Regex("[\\s,;:]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val parts = tokens.flatMap { it.split('-', ':', '/') }.map { p -> p.filter { it.isLetter() }.lowercase() }.filter { it.isNotEmpty() }
        if (parts.any { ROOM.containsMatchIn(it) || it in ROOM_WORDS }) return true
        return tokens.all { t -> t.any { it.isDigit() } || t.lowercase() in SMALL_WORDS } && tokens.any { t -> t.any { it.isDigit() } }
    }

    /** What is outside brackets and what is inside; a lone bracket is a misread edge of a highlighter. */
    private fun parens(s: String): Pair<String, String> {
        var inside = PARENS.findAll(s).joinToString(" ") { it.value }
        var outside = PARENS.replace(s, " ")
        // "Kochen (max. 8": the closing bracket was not read. At the very start a bracket is the edge of a highlighter.
        val open = outside.indexOf('(')
        if (open > 0 && outside.substring(0, open).any { it.isLetterOrDigit() }) {
            inside = (inside + " " + outside.substring(open + 1)).trim()
            outside = outside.substring(0, open)
        }
        return clean(outside.replace('(', ' ').replace(')', ' ')) to clean(inside.replace(Regex("^\\(?(.*?)\\)?$"), "$1").let { if (it.isEmpty()) it else "($it)" })
    }

    private fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim()
        .replace(Regex("^[^\\p{L}\\d(]+"), "")
        .replace(Regex("[^\\p{L}\\d!)]+$"), "")

    private fun unbracketed(s: String): String = s.trim().let { if (it.startsWith("(") && it.endsWith(")")) it.substring(1, it.length - 1).trim() else it }

    private fun garbage(w: OcrWord, h: Float): Boolean {
        val t = w.text.trim()
        if (t.all { it in "-–—=" }) return false
        if (t.none { it.isLetterOrDigit() } && t != "(" && t != ")") return true
        if (w.height < 0.35f * h) return true
        // Small and unsure, or far too big and unsure: a table line, a stroke of the pen.
        if (w.height < 0.6f * h && w.confidence < 50) return true
        if (w.height > 2.2f * h && w.confidence < 50) return true
        return t.length == 1 && !t[0].isDigit() && w.confidence < 50
    }

    /** Without the words that mostly lie on a word read more surely: one place read twice. */
    private fun sure(words: List<OcrWord>): List<OcrWord> = words.filter { w ->
        val area = (w.right - w.left) * w.height
        words.none { o ->
            o !== w && o.confidence > w.confidence && overlap(w, o) > 0.5f * min(area, (o.right - o.left) * o.height)
        }
    }

    private fun overlap(a: OcrWord, b: OcrWord): Int =
        max(0, min(a.right, b.right) - max(a.left, b.left)) * max(0, min(a.bottom, b.bottom) - max(a.top, b.top))

    /** Words into lines, from left to right: a word goes on the line whose last word ends just before it. */
    private fun chain(words: List<OcrWord>, h: Float, may: (OcrWord, OcrWord, Float) -> Boolean = { _, _, _ -> true }): List<List<OcrWord>> {
        val lines = mutableListOf<MutableList<OcrWord>>()
        for (w in words.sortedBy { it.left }) {
            var best: MutableList<OcrWord>? = null
            for (line in lines) {
                val last = line.last()
                val gap = (w.left - last.right).toFloat()
                val size = max(h, min(w.height, last.height).toFloat())
                if (gap < -0.3f * h || gap > 1.6f * h || abs(w.yMid - last.yMid) > 0.55f * size) continue
                if (!may(last, w, gap)) continue
                if (best == null || abs(w.yMid - last.yMid) < abs(w.yMid - best.last().yMid)) best = line
            }
            if (best == null) lines += mutableListOf(w) else best += w
        }
        return lines
    }

    private fun text(line: List<OcrWord>) = line.joinToString(" ") { it.text }

    private val HEAD_DATE = Regex("^,?\\s*\\d{1,2}\\.\\s?\\d{1,2}\\.?(\\d{2,4})?$")

    /**
     * Words that may name a column: a weekday alone on its line, perhaps with a date ("Mo 16.11.") or
     * beside a scrap the recognition made of a table line. In a sentence a weekday is no heading.
     */
    private fun headCandidates(lines: List<List<OcrWord>>): List<Head> {
        val out = mutableListOf<Head>()
        for (line in lines) {
            val tokens = line.filter { w -> w.text.any { it.isLetterOrDigit() } }
            for ((i, token) in tokens.withIndex()) {
                val others = tokens.filterIndexed { j, _ -> j != i }
                val rest = others.joinToString(" ") { it.text }.trim()
                val dated = others.isNotEmpty() && HEAD_DATE.matches(rest)
                if (!dated && others.sumOf { o -> o.text.count { it.isLetterOrDigit() } } > 4) continue
                val word = token.text.trim()
                val day = dayOf(word, short = word.first().isUpperCase() && (others.isEmpty() || dated)) ?: continue
                out += Head(day, token, if (dated) rest else "")
            }
        }
        return out
    }

    /**
     * The row of headings: the most weekdays side by side, from left to right in the order of the week.
     * A photo is seldom straight, so the row may climb or fall a little.
     */
    private fun headRow(candidates: List<Head>, h: Float): Map<Int, Head> {
        var best = emptyList<Head>()
        for (seed in candidates) {
            val row = candidates
                .filter { abs(it.word.yMid - seed.word.yMid) <= 2.5f * h + 0.1f * abs(it.word.xMid - seed.word.xMid) }
                .groupBy { it.day }
                .map { (_, same) -> same.minBy { abs(it.word.yMid - seed.word.yMid) } }
                .sortedBy { it.day }
            // The longest run whose places grow with the days.
            val runs = Array(row.size) { listOf(row[it]) }
            for (i in row.indices) for (j in 0 until i) {
                if (row[j].word.xMid < row[i].word.xMid && runs[j].size + 1 > runs[i].size) runs[i] = runs[j] + row[i]
            }
            val run = runs.maxByOrNull { it.size }.orEmpty()
            if (run.size > best.size || (run.size == best.size && run.isNotEmpty() && run.minOf { it.word.top } < best.minOf { it.word.top })) best = run
        }
        return best.associateBy { it.day }
    }

    /**
     * The appointments in a weekly plan, from the words read on its picture with their places. [pixels],
     * the same picture made smaller, shows what is marked with a highlighter. [more] are the words of a
     * second reading of the same picture, and [seen] is its text read as a page: they help where the
     * first reading missed a heading, a time or the calendar week. Null when the words are no plan: no
     * row of weekdays over columns, or no appointment under them.
     */
    fun read(words: List<OcrWord>, now: LocalDateTime, pixels: Pixels? = null, more: List<OcrWord> = emptyList(), seen: String = ""): PhotoFind? {
        fun usable(ws: List<OcrWord>) = ws.filter { it.text.isNotBlank() && it.right > it.left && it.bottom > it.top }
        val all = usable(words)
        val sizes = all.filter { w -> w.text.count { it.isLetterOrDigit() } >= 2 }.map { it.height.toFloat() }
        if (sizes.size < 6) return null
        val h = median(sizes)
        val clean = sure(all.filterNot { garbage(it, h) })
        val again = sure(usable(more).filterNot { garbage(it, h) })
        val lines = chain(clean, h)

        val heads = headRow(headCandidates(lines) + headCandidates(chain(again, h)), h)
        if (heads.size < 2) return null
        val days = heads.keys.sorted()
        val xs = days.map { heads.getValue(it).word.xMid }
        // x = a + pitch * day: a column whose name was not read lies where the others say.
        val pitch = fit(days.map { it.toFloat() }, xs).second
        if (pitch < 2.5f * h) return null
        val (c, slope) = fit(xs, days.map { heads.getValue(it).word.bottom.toFloat() })
        fun headLine(x: Float) = c + slope * x
        val headWords = heads.values.map { it.word }
        fun head(w: OcrWord) = headWords.any { it === w || overlap(it, w) > 0.5f * min((it.right - it.left) * it.height, (w.right - w.left) * w.height) }
        val under = clean.filter { w -> !head(w) && w.yMid > headLine(w.xMid) - 0.2f * h }
        // In a cell the lines are centred, so their middles show where a column without a name is.
        val middles = chain(under, h).filter { l -> l.maxOf { it.right } - l.minOf { it.left } <= 0.9f * pitch }
            .map { l -> (l.minOf { it.left } + l.maxOf { it.right }) / 2f }
        val centre = heads.mapValues { it.value.word.xMid }.toMutableMap()
        fun settle(day: Int, guess: Float) {
            val near = middles.filter { abs(it - guess) <= 0.3f * pitch }
            centre[day] = if (near.size >= 3) median(near) else guess
        }
        for ((p, q) in days.zipWithNext()) {
            for (d in p + 1 until q) settle(d, centre.getValue(p) + (centre.getValue(q) - centre.getValue(p)) * (d - p) / (q - p))
        }
        fun filled(guess: Float) = under.count { w -> abs(w.xMid - guess) <= 0.45f * pitch && w.text.count { it.isLetterOrDigit() } >= 2 } >= 4
        // Further columns to the left and right, as far as the week goes and something is written there.
        var lo = days.first()
        while (lo > 0 && filled(centre.getValue(lo) - pitch)) {
            settle(lo - 1, centre.getValue(lo) - pitch)
            lo--
        }
        var hi = days.last()
        while (hi < 6 && filled(centre.getValue(hi) + pitch)) {
            settle(hi + 1, centre.getValue(hi) + pitch)
            hi++
        }
        val columns = (lo..hi).toList()
        val bounds = columns.zipWithNext { p, q -> (centre.getValue(p) + centre.getValue(q)) / 2 }
        fun columnOf(x: Float): Int = columns[bounds.indexOfFirst { x < it }.let { if (it < 0) columns.lastIndex else it }]
        fun headBottom(col: Int): Float = heads[col]?.word?.bottom?.toFloat() ?: headLine(centre.getValue(col))
        val left = centre.getValue(columns.first()) - 0.6f * pitch
        val right = centre.getValue(columns.last()) + 0.6f * pitch
        val above = clean.filter { w -> !head(w) && w.bottom < headBottom(columnOf(w.xMid)) - h }

        // Lines again, now kept within their column unless the words stand as close as in a sentence.
        // A sentence across the columns is a note under the plan, no appointment: it goes, with the
        // scraps of it the recognition left beside it.
        fun rows(words: List<OcrWord>): Map<Int, List<Row>> {
            val body = words.filter { w -> !head(w) && w.yMid > headBottom(columnOf(w.xMid)) - 0.2f * h }
            val allLines = chain(body, h) { p, q, gap -> columnOf(p.xMid) == columnOf(q.xMid) || gap < 0.8f * h }
            fun sentence(l: List<OcrWord>): Boolean {
                val from = l.minOf { it.left }
                val to = l.maxOf { it.right }
                if (to - from > 1.5f * pitch) return true
                return l.size >= 5 && bounds.any { b -> b - from >= 2 * h && to - b >= 2 * h }
            }
            val notes = allLines.filter { sentence(it) }
            val noteLines = notes.map { l -> Triple(fit(l.map { it.xMid }, l.map { it.yMid }), l.minOf { it.left } - 10 * h, l.maxOf { it.right } + 10 * h) }
            // On the same line as a note and beginning near its end: the rest of it.
            fun ofNote(l: List<OcrWord>) = noteLines.any { (line, from, to) ->
                l.minOf { it.left } <= to && l.maxOf { it.right } >= from && l.all { w -> abs(w.yMid - (line.first + line.second * w.xMid)) <= 0.7f * h }
            }
            return allLines.filter { l -> l !in notes && !ofNote(l) }
                .map { l -> l.filter { it.xMid in left..right } }.filter { it.isNotEmpty() }
                .groupBy { l -> columnOf((l.minOf { it.left } + l.maxOf { it.right }) / 2f) }
                .mapValues { (_, ls) -> ls.map { Row(it, h) }.sortedBy { it.y } }
        }
        val firstRows = rows(clean)
        // Where the first reading lost a time or a line, the second may have it.
        val secondRows = rows(again)
        val rowsOf = columns.associateWith { col ->
            val second = secondRows[col].orEmpty()
            val first = firstRows[col].orEmpty().map { r ->
                val other = second.filter { abs(it.y - r.y) <= 0.5f * h }.minByOrNull { abs(it.y - r.y) }
                if (other != null && (other.clocks.size > r.clocks.size || (other.clocks.size == r.clocks.size && r.broken && !other.broken))) other else r
            }
            first.sortedBy { it.y }
        }
        val gaps = rowsOf.values.flatMap { rs -> rs.zipWithNext { p, q -> q.y - p.y }.filter { it > 0.5f * h } }
        val step = if (gaps.isEmpty()) 1.6f * h else median(gaps)

        val untimed = mutableListOf<Untimed>()
        val listed = columns.flatMap { col -> entries(col, rowsOf[col].orEmpty(), step, h, untimed) }
        // A single appointment in the small hours among many by day: a digit was misread.
        val night = listed.filter { it.start.hour < 5 }
        val entries = if (night.size * 8 <= listed.size) listed - night.toSet() else listed
        if (entries.isEmpty()) return null

        // An end read unsurely, or far longer than the plan's appointments last, that the page reading
        // has with one digit otherwise: "09:15-16:30" is "09:15-10:30".
        val pageRanges = ranges(seen)
        val lengths = entries.mapNotNull { e -> e.end?.takeIf { it.isAfter(e.start) }?.let { ChronoUnit.MINUTES.between(e.start, it).toFloat() } }
        val usual = if (lengths.isEmpty()) 60f else median(lengths)
        entries.forEach { e -> e.end = checkedEnd(e, pageRanges, usual) }

        // A title or a room read slightly otherwise in one place is the spelling the plan has more often.
        val texts = lines.map { key(text(it)) } + seen.lines().map { key(it) }.filter { it.isNotEmpty() }
        val titles = fixed(entries.map { it.title }, entries.map { it.sureness }, texts)
        entries.forEachIndexed { i, e -> e.title = titles[i] }
        val details = entries.flatMap { e -> e.detail.map { unbracketed(it) }.filter { d -> d.count { it.isLetterOrDigit() } >= 2 } }
        val betterDetails = fixed(details, details.map { 0f }, texts).iterator()
        entries.forEach { e ->
            val kept = e.detail.map { unbracketed(it) }.filter { d -> d.count { it.isLetterOrDigit() } >= 2 }
            e.detail.clear()
            kept.forEach { _ -> e.detail += betterDetails.next() }
        }
        if (pixels != null) marks(entries + untimed, clean, pixels, centre, pitch)

        val today = now.toLocalDate()
        val byTop = lines.sortedBy { l -> l.minOf { it.top } }.map { text(it) }
        val text = byTop.joinToString("\n")
        val monday = week(byTop + chain(again, h).map { text(it) } + seen.lines(), heads.values, above, today)
        // Without a week on the plan, each weekday is the next one to come.
        fun dayOf(column: Int, at: LocalTime?): LocalDate = monday?.plusDays(column.toLong())
            ?: today.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(column + 1))).let { if (it == today && at != null && at <= now.toLocalTime()) it.plusWeeks(1) else it }
        val timed = entries.mapNotNull { e ->
            val day = dayOf(e.column, e.start)
            if (day.atTime(e.start).isBefore(now)) return@mapNotNull null
            PhotoDate(
                day,
                e.start,
                e.end?.takeIf { it.isAfter(e.start) },
                source = e.rows.joinToString(" ") { it.raw }.take(100),
                chosen = e.mark >= MARKED,
                title = tidy(e.title).take(80),
                detail = e.detail.distinct().joinToString(", ").let { tidy(it) }.take(100).ifEmpty { null },
            )
        }
        // A marked cell without a time is something for that day: "Hausversammlung, Ausweis mitbringen".
        // With a time in it, it is an appointment whose time could not be made out, and no whole day.
        val wholeDays = untimed.filter { u -> u.mark >= MARKED && u.title.count { it.isLetter() } >= 5 && u.sureness >= 60f && !CLOCK.containsMatchIn(u.title) }.mapNotNull { u ->
            val day = dayOf(u.column, null)
            if (day.isBefore(today)) return@mapNotNull null
            PhotoDate(day, source = u.rows.joinToString(" ") { it.raw }.take(100), chosen = true, title = tidy(u.title).take(80), detail = u.detail?.let { tidy(it) }?.take(100))
        }
        val dates = (timed + wholeDays)
            .distinctBy { Triple(it.day, it.time, key(it.title.orEmpty())) }
            .sortedWith(compareBy({ it.day }, { it.time }))
            .take(PhotoReader.MAX_LISTED)
        if (dates.isEmpty()) return null
        val heading = above.let { chain(it, h) }.map { clean(text(it)) }
            .filter { t -> t.count { it.isLetter() } >= 5 && !WEEK.containsMatchIn(t) }
            .maxByOrNull { t -> t.count { it.isLetter() } }
        // What is marked is ticked; when nothing is, everything is.
        return PhotoFind(heading.orEmpty(), null, if (dates.any { it.chosen }) dates else dates.map { it.copy(chosen = true) }, text)
    }

    /**
     * [listed], the appointments someone else read from a plan (the AI), ticked as the phone itself saw
     * them marked in [seen]: its own reading of the same plan, which tells a highlighter by its colour.
     * Appointments are matched by weekday, time and title; one without a match keeps its tick. When the
     * phone saw nothing marked, or everything, [listed] stays as it is.
     */
    fun withMarks(listed: List<PhotoDate>, seen: List<PhotoDate>): List<PhotoDate> {
        if (seen.all { it.chosen } || seen.none { it.chosen }) return listed
        val left = seen.toMutableList()
        val match = arrayOfNulls<PhotoDate>(listed.size)
        fun alike(a: PhotoDate, b: PhotoDate): Boolean {
            val x = key(a.title.orEmpty())
            val y = key(b.title.orEmpty())
            return x.isNotEmpty() && y.isNotEmpty() && distance(x, y) <= (0.3f * max(x.length, y.length)).roundToInt()
        }
        fun sameDay(a: PhotoDate, b: PhotoDate) = a.day.dayOfWeek == b.day.dayOfWeek
        val ways = listOf<(PhotoDate, PhotoDate) -> Boolean>(
            { a, b -> sameDay(a, b) && a.time == b.time && alike(a, b) },
            { a, b -> sameDay(a, b) && a.time == b.time },
            { a, b -> sameDay(a, b) && alike(a, b) },
        )
        for (way in ways) {
            listed.forEachIndexed { i, d ->
                if (match[i] != null) return@forEachIndexed
                // Only when it is clear which one is meant.
                val found = left.filter { way(d, it) }.singleOrNull() ?: return@forEachIndexed
                match[i] = found
                left.remove(found)
            }
        }
        return listed.mapIndexed { i, d -> match[i]?.let { d.copy(chosen = it.chosen) } ?: d }
    }

    /**
     * The appointments in one column, from its lines top to bottom. Lines with words that go with no
     * time are put in [untimed], a block of lines together for each cell.
     */
    private fun entries(column: Int, rows: List<Row>, step: Float, h: Float, untimed: MutableList<Untimed>): List<Entry> {
        val out = mutableListOf<Entry>()
        val pending = mutableListOf<Row>()
        val unused = mutableListOf<Row>()
        var last: Entry? = null
        var lastRow: Row? = null
        fun takeTrailing() {
            val e = last ?: return
            val r = lastRow ?: return
            while (pending.isNotEmpty() && pending[0].place && pending[0].y - r.y <= 1.6f * step * (1 + e.trailing)) {
                val p = pending.removeAt(0)
                e.detail += p.rest
                e.rows += p
                e.trailing++
            }
        }
        for (row in rows) {
            if (row.clocks.isEmpty()) {
                if (row.titled || row.place) pending += row
                continue
            }
            val prev = last
            val prevRow = lastRow
            val close = prevRow != null && row.y - prevRow.y <= 1.6f * step
            // "Sport, 12:45 -" and below it "13:45 (Halle)": the end of the one before.
            if (prev != null && prev.open && close && pending.isEmpty() && row.before.none { it.isLetterOrDigit() }) {
                prev.end = row.clocks[0].time
                prev.open = false
                listOf(row.outside, row.inside).filter { it.isNotEmpty() }.forEach { prev.detail += it }
                prev.rows += row
                lastRow = row
                continue
            }
            // The same time once more right below, and nothing else: one line read twice.
            if (prev != null && close && pending.isEmpty() && !row.titled && row.clocks[0].time == prev.start) continue
            takeTrailing()
            val detail = mutableListOf<String>()
            val own = row.outside.takeIf { row.outside.count { it.isLetter() } >= 3 && !isPlace(it) }
            if (row.outside.isNotEmpty() && own == null) detail += row.outside
            if (row.inside.isNotEmpty()) detail += row.inside
            val titleRows = mutableListOf<Row>()
            val usedRows = mutableListOf<Row>()
            val title = mutableListOf<String>()
            if (own != null) {
                title += own
            } else {
                // The title is right above: one or two lines, perhaps with a room or a remark between.
                val candidates = pending.toMutableList()
                while (candidates.isNotEmpty()) {
                    val p = candidates.last()
                    if (p.place && titleRows.isEmpty()) {
                        candidates.removeAt(candidates.lastIndex)
                        continue
                    }
                    if (p.place || titleRows.size == 2) break
                    val from = titleRows.firstOrNull()?.y ?: row.y
                    if (from - p.y > (if (titleRows.isEmpty()) 2.6f else 1.6f) * step) break
                    titleRows.add(0, p)
                    candidates.removeAt(candidates.lastIndex)
                }
                titleRows.forEach { p ->
                    if (p.outside.isNotEmpty()) title += p.outside
                    if (p.inside.isNotEmpty()) detail += p.inside
                }
                val between = pending.filter { p -> titleRows.isNotEmpty() && p.y > titleRows.last().y && p.place }
                detail.addAll(0, between.map { it.rest })
                usedRows += titleRows
                usedRows += between
            }
            unused += pending.filter { it !in usedRows }
            pending.clear()
            val name = clean(title.joinToString(" "))
            // Only the end of "11:00 – 11:40" was read: a dash before it, or it stands to the right of the
            // middle its title is centred on. A wrong time is worse than a missing entry.
            val endOnly = row.clocks.size == 1 && (
                RANGE_END.containsMatchIn(row.before) ||
                    (row.rest.isEmpty() && titleRows.isNotEmpty() && row.timeMid - titleRows.last().mid > 1.2f * h)
                )
            if (name.count { it.isLetter() } < 3 || endOnly) {
                last = null
                lastRow = null
                continue
            }
            val words = if (titleRows.isEmpty()) row.words else titleRows.flatMap { it.words }
            val e = Entry(column, row.clocks[0].time, row.clocks.getOrNull(1)?.time, name, words, row.open)
            e.detail += detail
            e.rows += titleRows
            e.rows += row
            e.sureness = words.map { it.confidence }.average().toFloat()
            e.timeSureness = row.words.filter { w -> w.text.any { it.isDigit() } }.minOfOrNull { it.confidence } ?: 100f
            out += e
            last = e
            lastRow = row
        }
        takeTrailing()
        unused += pending
        // Lines close together are one cell; one with a title of its own may say what is on that day.
        val blocks = mutableListOf<MutableList<Row>>()
        for (r in unused.filter { it.titled || it.place }.sortedBy { it.y }) {
            val block = blocks.lastOrNull()
            if (block != null && r.y - block.last().y <= 1.6f * step) block += r else if (r.titled) blocks += mutableListOf(r)
        }
        blocks.forEach { untimed += Untimed(column, it) }
        return out
    }

    /** The Monday of the plan's week: from its calendar week, else a date over a column or above. */
    private fun week(lines: List<String>, heads: Collection<Head>, above: List<OcrWord>, today: LocalDate): LocalDate? {
        val kw = lines.firstNotNullOfOrNull { WEEK.find(it)?.groupValues?.get(1)?.toInt() } ?: lines.firstNotNullOfOrNull { misreadWeek(it) }
        kw?.let { weekStart(it, today)?.let { monday -> return monday } }
        heads.forEach { head -> date(head.date, today)?.let { return it.minusDays(head.day.toLong()).with(DayOfWeek.MONDAY) } }
        return date(above.sortedBy { it.top }.joinToString(" ") { it.text }, today)?.with(DayOfWeek.MONDAY)
    }

    /** The calendar week in "KWS48" or "Kw5O": the recognition read a letter too, or the digits as letters. */
    private fun misreadWeek(s: String): Int? {
        val found = WEEK_MISREAD.find(s)?.groupValues?.get(1) ?: return null
        val digits = found.filter { it.isDigit() }
        val number = if (digits.length in 1..2 && found.endsWith(digits)) digits else found.map { digitFor(it) }.joinToString("")
        return number.toIntOrNull()?.takeIf { it in 1..53 }
    }

    private fun digitFor(c: Char): Char = when (c) {
        'O', 'o' -> '0'
        'S', 's' -> '5'
        'I', 'i', 'l', 'ı', '|' -> '1'
        'B' -> '8'
        'Z', 'z' -> '2'
        else -> c
    }

    /** The times from-to in a text read as a page, line by line. */
    private fun ranges(text: String): Set<Pair<LocalTime, LocalTime>> = text.lines().flatMap { line ->
        val clocks = clocksIn(line)
        clocks.zipWithNext().filter { (a, b) -> RANGE.matches(line.substring(a.end, b.start).replace(UHR, " ")) }.map { (a, b) -> a.time to b.time }
    }.toSet()

    /**
     * The end of [e], or the end the page reading has for the same start where only one digit differs:
     * when this reading was unsure of the time, or the appointment would last far longer than [usual]
     * minutes. A wrong end is worse than none, so this only fixes what the page reading clearly has.
     */
    private fun checkedEnd(e: Entry, page: Set<Pair<LocalTime, LocalTime>>, usual: Float): LocalTime? {
        val end = e.end ?: return null
        if (!end.isAfter(e.start) || (e.start to end) in page) return end
        val minutes = ChronoUnit.MINUTES.between(e.start, end)
        if (e.timeSureness >= 60f && minutes <= max(180f, 3 * usual)) return end
        val other = page.filter { it.first == e.start && it.second != end && it.second.isAfter(e.start) }.map { it.second }.distinct().singleOrNull() ?: return end
        val a = "%02d%02d".format(end.hour, end.minute)
        val b = "%02d%02d".format(other.hour, other.minute)
        return if (a.indices.count { a[it] != b[it] } == 1) other else end
    }

    private val CAMEL = Regex("(?<=\\p{Ll})(?=\\p{Lu}\\d)")
    private val ABBREVIATION = Regex("(?<![\\p{L}\\d])([2580])([a-zäöü]{1,2})(?=[.:])")
    private val ABBREVIATIONS = mapOf("zi" to "Zi", "og" to "OG", "eg" to "EG", "ug" to "UG")

    /** Spaces and letters the recognition lost: "RaumB12" is "Raum B12", "2i.: 12" is "Zi.: 12". */
    private fun tidy(s: String): String = s.replace(CAMEL, " ").replace(ABBREVIATION) { m ->
        ABBREVIATIONS[(digitLetter(m.groupValues[1][0]) + m.groupValues[2]).lowercase()] ?: m.value
    }

    private fun digitLetter(c: Char): Char = when (c) {
        '2' -> 'z'
        '5' -> 's'
        '8' -> 'b'
        '0' -> 'o'
        else -> c
    }

    /** The Monday of calendar week [kw] in the year that puts it nearest to [today]. */
    private fun weekStart(kw: Int, today: LocalDate): LocalDate? = (today.year - 1..today.year + 1).mapNotNull { y ->
        val mid = LocalDate.of(y, 6, 1)
        if (kw < 1 || kw > mid.range(IsoFields.WEEK_OF_WEEK_BASED_YEAR).maximum) null else mid.with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, kw.toLong()).with(DayOfWeek.MONDAY)
    }.minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }

    private fun date(text: String, today: LocalDate): LocalDate? {
        val m = DATE.find(text) ?: return null
        val d = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
        return runCatching {
            if (y != null) LocalDate.of(y, mo, d) else (today.year - 1..today.year + 1).map { LocalDate.of(it, mo, d) }.minBy { abs(ChronoUnit.DAYS.between(today, it)) }
        }.getOrNull()
    }

    private fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * The numbers in a text: words mostly of digits, with letters that are often misread for digits
     * read as those ("O7" is "07"). A word with a digit misread in it ("0ffene") is no number.
     */
    private fun numbers(s: String): String = s.split(Regex("[^\\p{L}\\d]+")).filter { t -> 2 * t.count { it.isDigit() } >= t.length && t.isNotEmpty() }.joinToString(" ") { t ->
        t.map { ch ->
            when (ch.lowercaseChar()) {
                's' -> '5'
                'o' -> '0'
                'i', 'l' -> '1'
                'b' -> '8'
                else -> ch
            }
        }.filter { it.isDigit() }.joinToString("")
    }

    /**
     * Each of [values] replaced by a slightly different spelling of it that the plan holds more often, as
     * a value or in its [lines], or that was read more surely. Numbers have to agree: "Raum 1" stays.
     */
    private fun fixed(values: List<String>, sureness: List<Float>, lines: List<String>): List<String> {
        val groups = values.indices.groupBy { key(values[it]) }.filterKeys { it.isNotEmpty() }
        // Written alike but for capitals or a comma: the way it is written most often.
        val spelling = groups.mapValues { (_, idx) ->
            idx.groupBy { values[it] }.entries.maxWith(compareBy({ it.value.size }, { e -> e.value.maxOf { sureness[it] } })).key
        }
        val order = compareBy<Triple<Int, Int, Float>>({ it.first }, { it.second }, { it.third })
        fun occurrences(line: String, k: String): Int {
            var n = 0
            var i = line.indexOf(k)
            while (i >= 0) {
                n++
                i = line.indexOf(k, i + k.length)
            }
            return n
        }
        val score = groups.mapValues { (k, idx) -> Triple(idx.size, lines.sumOf { occurrences(it, k) }, idx.maxOf { sureness[it] }) }
        val numbers = spelling.mapValues { numbers(it.value) }
        val target = groups.keys.associateWith { k ->
            groups.keys
                .filter { o ->
                    o != k && min(o.length, k.length) >= 5 && numbers[o] == numbers[k] && order.compare(score.getValue(o), score.getValue(k)) > 0 &&
                        distance(k, o) <= max(1, (0.2f * max(k.length, o.length)).roundToInt())
                }
                .maxWithOrNull { p, q -> order.compare(score.getValue(p), score.getValue(q)) } ?: k
        }
        return values.map { v -> target[key(v)]?.let { spelling.getValue(it) } ?: v }
    }

    /**
     * How strongly each title is marked with a highlighter: how far the colour behind its words is from
     * the colour of the paper around it. The paper is taken near the title, in its column and well away
     * from any word, because light falls unevenly on a photo and a highlighter only goes over words.
     * Colours are compared without their brightness, so shade and glare do not count. On tinted paper,
     * only a colour stronger than the paper's or another one counts: a title on paper that is a little
     * paler than the paper nearby is not marked.
     */
    private fun marks(items: List<Markable>, words: List<OcrWord>, pixels: Pixels, centre: Map<Int, Float>, pitch: Float) {
        val w = pixels.width
        val ht = pixels.height
        if (w < 4 || ht < 4 || pixels.argb.size < w * ht) return
        val s = pixels.scale
        val nearText = BooleanArray(w * ht)
        for (word in words) {
            val pad = word.height
            val l = ((word.left - pad) / s).toInt().coerceIn(0, w - 1)
            val r = ((word.right + pad) / s).toInt().coerceIn(0, w - 1)
            val t = ((word.top - 0.8f * pad) / s).toInt().coerceIn(0, ht - 1)
            val b = ((word.bottom + 0.8f * pad) / s).toInt().coerceIn(0, ht - 1)
            for (y in t..b) java.util.Arrays.fill(nearText, y * w + l, y * w + r + 1, true)
        }
        for (item in items) {
            val tw = item.titleWords
            if (tw.isEmpty()) continue
            val col = centre[item.column] ?: continue
            val line = max(1, (median(tw.map { it.height.toFloat() }) / s).roundToInt())
            val top = (tw.minOf { it.top } / s).toInt().coerceIn(0, ht - 1)
            val bottom = (tw.maxOf { it.bottom } / s).toInt().coerceIn(0, ht - 1)
            val x0 = ((col - pitch / 2) / s).toInt().coerceIn(0, w - 1)
            val x1 = ((col + pitch / 2) / s).toInt().coerceIn(0, w - 1)
            val paper = paperAround(pixels, nearText, x0, x1, top - 6 * line, bottom + 6 * line)
                ?: paperAround(pixels, nearText, x0, x1, top - 14 * line, bottom + 14 * line)
                ?: continue
            // Behind the words: what is not ink.
            val reds = ArrayList<Float>()
            val yellows = ArrayList<Float>()
            for (word in tw) {
                val l = (word.left / s).toInt().coerceIn(0, w - 1)
                val r = (word.right / s).toInt().coerceIn(0, w - 1)
                val t = (word.top / s).toInt().coerceIn(0, ht - 1)
                val b = (word.bottom / s).toInt().coerceIn(0, ht - 1)
                for (y in t..b) {
                    for (x in l..r) {
                        val p = pixels.argb[y * w + x]
                        if (value(p) < 0.5f * paper.value) continue
                        reds += redness(p)
                        yellows += yellowness(p)
                    }
                }
            }
            if (reds.size < 12) continue
            val dr = median(reds) - paper.red
            val dy = median(yellows) - paper.yellow
            val strength = sqrt(paper.red * paper.red + paper.yellow * paper.yellow)
            item.mark = if (strength < TINTED) {
                sqrt(dr * dr + dy * dy)
            } else {
                // Along the paper's own colour only what is stronger counts; across it, all.
                val ur = paper.red / strength
                val uy = paper.yellow / strength
                val along = dr * ur + dy * uy
                val acrossR = dr - along * ur
                val acrossY = dy - along * uy
                max(0f, along) + sqrt(acrossR * acrossR + acrossY * acrossY)
            }
        }
    }

    private class Paper(val red: Float, val yellow: Float, val value: Int)

    /** The colour of the paper in a part of the picture: its brighter pixels away from any word; null with too few. */
    private fun paperAround(pixels: Pixels, nearText: BooleanArray, x0: Int, x1: Int, top: Int, bottom: Int): Paper? {
        val w = pixels.width
        val y0 = top.coerceIn(0, pixels.height - 1)
        val y1 = bottom.coerceIn(0, pixels.height - 1)
        val values = ArrayList<Int>()
        for (y in y0..y1) for (x in x0..x1) if (!nearText[y * w + x]) values += value(pixels.argb[y * w + x])
        if (values.size < 40) return null
        val sorted = values.sorted()
        val bright = sorted[sorted.size * 3 / 5]
        if (bright < 60) return null
        val reds = ArrayList<Float>()
        val yellows = ArrayList<Float>()
        for (y in y0..y1) {
            for (x in x0..x1) {
                if (nearText[y * w + x]) continue
                val p = pixels.argb[y * w + x]
                // Table lines and shadows are darker than the paper.
                if (value(p) < 0.8f * bright) continue
                reds += redness(p)
                yellows += yellowness(p)
            }
        }
        if (reds.size < 30) return null
        return Paper(median(reds), median(yellows), bright)
    }

    private fun value(p: Int) = max(p shr 16 and 0xff, max(p shr 8 and 0xff, p and 0xff))
    private fun brightness(p: Int) = ((p shr 16 and 0xff) + (p shr 8 and 0xff) + (p and 0xff)) / 3f + 1

    /** Red against green, and red and green against blue, both against the brightness: colour without light. */
    private fun redness(p: Int) = ((p shr 16 and 0xff) - (p shr 8 and 0xff)) / brightness(p)
    private fun yellowness(p: Int) = (((p shr 16 and 0xff) + (p shr 8 and 0xff)) / 2f - (p and 0xff)) / brightness(p)

    /** Least squares: y = a + b * x. */
    private fun fit(xs: List<Float>, ys: List<Float>): Pair<Float, Float> {
        val mx = xs.average().toFloat()
        val my = ys.average().toFloat()
        val sxx = xs.sumOf { ((it - mx) * (it - mx)).toDouble() }.toFloat()
        val sxy = xs.indices.sumOf { ((xs[it] - mx) * (ys[it] - my)).toDouble() }.toFloat()
        val b = if (sxx == 0f) 0f else sxy / sxx
        return (my - b * mx) to b
    }

    private fun median(values: List<Float>): Float {
        val s = values.sorted()
        return if (s.isEmpty()) 0f else if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** How many letters to change, add or drop to make [a] into [b]. */
    internal fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
