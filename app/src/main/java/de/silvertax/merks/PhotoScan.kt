package de.silvertax.merks

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.pdf.PdfRenderer
import android.hardware.display.DisplayManager
import android.os.ParcelFileDescriptor
import android.view.Display
import androidx.annotation.VisibleForTesting
import com.googlecode.tesseract.android.TessBaseAPI
import de.silvertax.merks.parse.AiParser
import de.silvertax.merks.parse.AiPhotoResult
import de.silvertax.merks.parse.BirthdayReader
import de.silvertax.merks.parse.IcsReader
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Letters
import de.silvertax.merks.parse.OcrWord
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.PhotoDate
import de.silvertax.merks.parse.PhotoFind
import de.silvertax.merks.parse.PhotoReader
import de.silvertax.merks.parse.Pixels
import de.silvertax.merks.parse.PlanReader
import de.silvertax.merks.parse.ScreenReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipInputStream

/**
 * From a photo, a picture, a PDF, a calendar file or a text to the appointments in it. With an AI
 * key, the AI reads pictures and texts, which also works for handwriting. Without one, or when the
 * AI cannot be reached, the phone reads the text itself and fixed rules find the dates. A calendar
 * file says exactly what it holds and is just read. Whoever reads it, nothing is kept.
 */
object PhotoScan {
    /** Small print in a letter still has enough pixels at this size, and reading stays quick. */
    private const val READ_SIDE = 2400
    private const val READ_SIDE_MIN = 1800

    /** The longest side the AI reads at; it would shrink a larger photo anyway. */
    private const val AI_SIDE = 1568

    /** A letter's appointment is on its first pages; more would only take long. */
    private const val MAX_PAGES = 3
    private const val MAX_PICTURES = 4

    /** So many appointments with titles of their own are a plan. */
    private const val PLAN_SIZE = 6


    /** A message or a text file; longer is no message about an appointment. */
    const val MAX_TEXT = 20_000

    /** From an archive so many calendars are read, and so much of it is unpacked at most. */
    private const val MAX_UNPACKED = 25
    private const val MAX_UNPACKED_BYTES = 60L * 1024 * 1024

    /** The parts that need a camera picture, native code or the network. Tests put stand-ins here. */
    interface Parts {
        /** The photo upright and at most [maxSide] pixels long, or null when it cannot be opened. */
        fun load(file: File, maxSide: Int, minSide: Int): Bitmap?

        /** The text on [picture]. Pass 1 reads it as one block, pass 2 looks for columns. */
        fun text(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): String

        /**
         * The words on [picture] one by one, with their places: for a table, whose columns a text mixes.
         * Pass 1 and pass 2 tell ink from paper in two ways; each reads some words the other misses.
         */
        fun words(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): List<OcrWord>

        /** The AI's reading of the pictures; [screen] when they show the phone's screen, not paper. */
        fun ai(key: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime, zone: ZoneId, screen: Boolean): AiPhotoResult

        fun aiText(key: String, model: String, text: String, now: LocalDateTime, zone: ZoneId): AiPhotoResult

        /** The AI's reading of a list of birthdays. */
        fun aiBirthdays(key: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime): AiPhotoResult = AiPhotoResult(null, null)

        /** The first [max] pages of the PDF in [file] as pictures in [dir]; empty when it cannot be opened. */
        fun pages(file: File, dir: File, maxSide: Int, max: Int): List<File>

        /**
         * When the picture in [file] is as large as this phone's screen, so a picture of the screen,
         * the parts of its height the status bar at the top and the navigation bar at the bottom take;
         * otherwise null.
         */
        fun screenBars(ctx: Context, file: File): Pair<Float, Float>? = null
    }

    @VisibleForTesting
    var parts: Parts = Real

    /** Why nothing could be read at all. */
    class Unreadable(val why: Int) : Exception()

    /** What a file is, by its first bytes: names and types given by other apps are often wrong. */
    enum class Content { PICTURE, PDF, CALENDAR, TEXT, ARCHIVE }

    fun contentOf(file: File): Content {
        val head = headOf(file)
        val wide = Letters.utf16(head)
        val text = String(head, wide ?: Charsets.UTF_8)
        return when {
            text.startsWith("%PDF-") -> Content.PDF
            text.startsWith("PK\u0003\u0004") -> Content.ARCHIVE
            IcsReader.isCalendar(text) -> Content.CALENDAR
            // Pictures start with bytes no text has: JPEG, PNG, GIF, WebP, HEIC.
            head.isNotEmpty() && (wide != null || head.none { it == 0.toByte() }) && looksLikeText(text) -> Content.TEXT
            else -> Content.PICTURE
        }
    }

    private fun headOf(file: File): ByteArray = file.inputStream().use { input -> ByteArray(1024).let { it.copyOf(input.read(it).coerceAtLeast(0)) } }

    // An "ü" as Windows wrote it is no sign in UTF-8, and a German text has some.
    private fun looksLikeText(s: String): Boolean =
        s.count { it < ' ' && it != '\n' && it != '\r' && it != '\t' } <= s.length / 50 && s.count { it == '\uFFFD' } <= s.length / 12

    /** Whether [file] begins like a picture; what is none is another kind of file, which Merks cannot read. */
    private fun isPicture(file: File): Boolean {
        val head = runCatching { headOf(file) }.getOrNull() ?: return false
        fun has(at: Int, vararg bytes: Int) = head.size >= at + bytes.size && bytes.indices.all { head[at + it].toInt() and 0xFF == bytes[it] }
        fun says(at: Int, word: String) = has(at, *word.map { it.code }.toIntArray())
        return has(0, 0xFF, 0xD8) || has(0, 0x89, 0x50, 0x4E, 0x47) || says(0, "GIF8") || says(0, "RIFF") && says(8, "WEBP") || says(0, "BM") || says(4, "ftyp")
    }

    /**
     * Reads what came in: files of any kind (pictures, PDFs, calendar files, texts) and a [text]
     * shared on its own. A calendar file says exactly what it holds and goes first; then pictures
     * and pages; then texts. Throws [Unreadable] when nothing could be opened at all. With [birthdays]
     * what is read is a list of birthdays, not appointments.
     */
    fun readAll(ctx: Context, files: List<File>, text: String?, birthdays: Boolean = false): PhotoFind {
        fun kind(f: File) = runCatching { contentOf(f) }.getOrNull()
        val contents = files.flatMap { f -> if (kind(f) == Content.ARCHIVE) unpacked(f).ifEmpty { listOf(f) } else listOf(f) }.associateWith { kind(it) }
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        val calendars = contents.filterValues { it == Content.CALENDAR }.keys.map { f -> f.inputStream().use { IcsReader.read(IcsReader.lines(it), now, zone) } }
        if (calendars.any { it.dates.isNotEmpty() }) return merged(calendars)
        val texts = (listOfNotNull(text?.let { if (IcsReader.isCalendar(it.take(1024))) it else it.take(MAX_TEXT) }) + contents.filterValues { it == Content.TEXT }.keys.map { Letters.text(it.readBytes()).take(MAX_TEXT) })
            .map { it.trim() }.filter { it.isNotEmpty() }
        val pictures = contents.filterValues { it == Content.PICTURE || it == Content.PDF }.keys.toList()
        if (pictures.isNotEmpty()) {
            val read = try {
                read(ctx, pictures, birthdays = birthdays)
            } catch (e: Unreadable) {
                // No picture at all, but a song or a letter from a word processor: say what can be read.
                if (texts.isEmpty() && calendars.isEmpty()) throw if (e.why == R.string.photo_unreadable && pictures.none { isPicture(it) }) Unreadable(R.string.photo_file_kind) else e
                null
            }
            if (read != null && (read.dates.isNotEmpty() || texts.isEmpty())) return read
        }
        // A calendar with nothing to come says so itself, more plainly than the mail it came with.
        if (calendars.isNotEmpty() && (texts.isEmpty() || calendars.any { it.over > 0 })) return merged(calendars)
        if (texts.isNotEmpty()) return texts.joinToString("\n\n").let { if (birthdays) birthdaysIn(it, now) else readText(ctx, it) }
        throw Unreadable(if (contents.containsValue(Content.ARCHIVE)) R.string.photo_file_kind else R.string.photo_file_unreadable)
    }

    /** The calendar files in the archive [file], unpacked beside it: Google hands out its calendars in one. */
    private fun unpacked(file: File): List<File> {
        val dir = File(file.parentFile, file.name + "-files").apply { mkdirs() }
        val out = mutableListOf<File>()
        var room = MAX_UNPACKED_BYTES
        try {
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                while (out.size < MAX_UNPACKED && room > 0) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory || CALENDAR_ENDS.none { entry.name.endsWith(it, ignoreCase = true) }) continue
                    // Under a name of its own: the one in the archive could lead anywhere.
                    val to = File(dir, "in${out.size}")
                    to.outputStream().use { room -= copy(zip, it, room) }
                    if (contentOf(to) == Content.CALENDAR) out += to
                }
            }
        } catch (e: java.io.IOException) {
            // Damaged, or locked with a password: what came out of it until then counts.
        }
        return out
    }

    /** Copies [from] until it ends or [most] bytes are through, and returns how many there were. */
    private fun copy(from: InputStream, to: OutputStream, most: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total < most) {
            val n = from.read(buffer, 0, minOf(buffer.size.toLong(), most - total).toInt())
            if (n < 0) break
            to.write(buffer, 0, n)
            total += n
        }
        return total
    }

    /** How the names of calendar files end. */
    private val CALENDAR_ENDS = listOf(".ics", ".ical", ".icalendar", ".ifb", ".vcs")

    private fun merged(finds: List<PhotoFind>): PhotoFind {
        if (finds.size == 1) return finds[0]
        val first = finds.firstOrNull { it.dates.isNotEmpty() } ?: finds.first()
        // Several calendars at once: every date by its own name and with its own note.
        val dates = finds.flatMap { f -> f.dates.map { it.copy(title = it.title ?: f.title.ifEmpty { null }, detail = it.detail ?: f.note) } }
            .sortedWith(compareBy({ it.day }, { it.time }))
        val shown = dates.take(IcsReader.MAX)
        return first.copy(
            note = null, dates = shown, text = finds.joinToString("\n\n") { it.text }, left = finds.sumOf { it.left } + dates.size - shown.size,
            over = if (dates.isEmpty()) finds.sumOf { it.over } else 0,
        )
    }

    /** Reads the photo in [file]. */
    fun read(ctx: Context, file: File, birthdays: Boolean = false): PhotoFind = read(ctx, listOf(file), birthdays = birthdays)

    /** Reads the picture of the screen in [file], as the phone passes it on a long press on the bar at the bottom. */
    fun readScreen(ctx: Context, file: File): PhotoFind = read(ctx, listOf(file), screen = true)

    /**
     * Reads the pictures in [files]: photos and the pages of PDFs. Throws [Unreadable] when nothing
     * can be opened or the phone cannot read text; otherwise returns what was found, possibly
     * without any date. A picture of the screen ([screen], or a screenshot passed on) is read without
     * the bars at its top and bottom, and by the rules for what screens show. With [birthdays] it is a
     * list of birthdays.
     */
    fun read(ctx: Context, files: List<File>, screen: Boolean = false, birthdays: Boolean = false): PhotoFind {
        val pictures = files.flatMap { f ->
            if (runCatching { contentOf(f) }.getOrNull() == Content.PDF) {
                parts.pages(f, File(f.parentFile, f.name + "-pages").apply { mkdirs() }, READ_SIDE, MAX_PAGES)
            } else {
                listOf(f)
            }
        }.take(MAX_PICTURES)
        if (pictures.isEmpty()) throw Unreadable(R.string.photo_file_unreadable)
        val bars = pictures.singleOrNull()?.let { runCatching { parts.screenBars(ctx, it) }.getOrNull() }
        val asScreen = screen || bars != null
        // One picture is opened once for both readings; several one after the other, to spare memory.
        val single = if (pictures.size == 1) {
            parts.load(pictures[0], READ_SIDE, READ_SIDE_MIN)?.let { if (asScreen) screenReady(it, bars) else it } ?: throw Unreadable(R.string.photo_unreadable)
        } else {
            null
        }
        fun open(f: File): Bitmap? = single ?: parts.load(f, READ_SIDE, READ_SIDE_MIN)
        fun done(b: Bitmap) {
            if (b !== single) b.recycle()
        }
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        val small = lazy { pictures.mapNotNull { f -> open(f)?.let { b -> jpeg(b, AI_SIDE).also { done(b) } } } }
        if (birthdays) return birthdays(ctx, pictures, ::open, ::done, small, now)
        val ai = Store.askAi(ctx) { key, model -> parts.ai(key, model, small.value, now, zone, asScreen) }?.find
        if (ai != null && ai.dates.isNotEmpty()) return marked(ctx, ai, pictures, ::open, ::done, now)
        // The AI saw no date (or could not be asked): the phone has a look of its own.
        val offline = try {
            offline(ctx, pictures, ::open, ::done, now, asScreen)
        } catch (e: Throwable) {
            // Native code that does not load on this phone, or recognition data that cannot be unpacked.
            if (ai != null) return ai
            throw Unreadable(R.string.photo_ocr_failed)
        }
        // Neither saw a date: the AI's reading, with the phone's text for showing it or keeping it as a note.
        return if (offline.dates.isEmpty() && ai != null) ai.copy(text = ai.text.ifBlank { offline.text }) else offline
    }

    private fun birthdaysIn(text: String, now: LocalDateTime): PhotoFind =
        PhotoFind("", null, BirthdayReader.read(text, now.toLocalDate()), text.trim())

    /**
     * The birthdays on [pictures]: with a key the AI writes the list down, else the phone reads it both
     * ways. Names and days in two columns are mixed by one way and kept apart by the other, so the one that
     * finds more counts.
     */
    private fun birthdays(
        ctx: Context, pictures: List<File>, open: (File) -> Bitmap?, done: (Bitmap) -> Unit, small: Lazy<List<ByteArray>>, now: LocalDateTime,
    ): PhotoFind {
        val ai = Store.askAi(ctx) { key, model -> parts.aiBirthdays(key, model, small.value, now) }?.find
        if (ai != null && ai.dates.isNotEmpty()) return ai
        val german = Lang.isGerman(ctx)
        return try {
            fun text(pass: Int) = pictures.mapNotNull { f -> open(f)?.let { b -> parts.text(ctx, b, german, pass).also { done(b) } } }.joinToString("\n")
            val upright = listOf(1, 2).map { birthdaysIn(text(it), now) }.sortedByDescending { it.text.length }.maxByOrNull { it.dates.size }!!
            if (upright.dates.isNotEmpty() || pictures.size != 1 || plainWords(upright.text)) return upright
            turned(pictures[0], open, done) { b, _ -> birthdaysIn(parts.text(ctx, b, german, 1), now) } ?: upright
        } catch (e: Throwable) {
            throw Unreadable(R.string.photo_ocr_failed)
        }
    }

    private fun offline(ctx: Context, pictures: List<File>, open: (File) -> Bitmap?, done: (Bitmap) -> Unit, now: LocalDateTime, screen: Boolean): PhotoFind {
        val german = Lang.isGerman(ctx)
        fun read(f: File, pass: Int) = open(f)?.let { b -> parts.text(ctx, b, german, pass).also { done(b) } }
        fun readAll(pass: Int) = pictures.mapNotNull { read(it, pass) }.joinToString("\n\n")
        fun found(t: String) = if (screen) ScreenReader.read(t, now, german) else PhotoReader.read(t, now)
        val texts = pictures.map { read(it, 1) }
        val text = texts.filterNotNull().joinToString("\n\n")
        // A weekly plan is a table: read as one text, its columns get mixed. So it is read once more,
        // word by word with their places, and put back together column by column. A chat with the
        // time beside each message is none.
        fun isPlan(t: String) = PlanReader.looksLikePlan(if (screen) ScreenReader.withoutSentTimes(t) else t)
        val plans = pictures.zip(texts).mapNotNull { (f, t) -> if (t != null && isPlan(t)) plan(ctx, f, t, open, done, german, now) else null }
        if (plans.isNotEmpty()) return merged(plans).copy(text = text)
        val first = found(text)
        if (first.dates.isNotEmpty()) return first
        // Read once more the other way: columns kept apart, another threshold for the light.
        val second = found(readAll(2))
        val upright = when {
            second.dates.isNotEmpty() -> second
            second.text.length > first.text.length -> second
            else -> first
        }
        // A screen is always upright.
        if (upright.dates.isNotEmpty() || pictures.size != 1 || screen || plainWords(text)) return upright
        return turned(pictures[0], open, done) { b, openTurned ->
            val turnedText = parts.text(ctx, b, german, 1)
            val plan = if (PlanReader.looksLikePlan(turnedText)) plan(ctx, pictures[0], turnedText, openTurned, done, german, now) else null
            plan?.copy(text = turnedText) ?: PhotoReader.read(turnedText, now)
        } ?: upright
    }

    /**
     * Whether a text read is plainly words, as from an upright photo: most of its pieces are words. From
     * a photo lying on its side come mostly scraps. Too little to tell counts as words.
     */
    private fun plainWords(text: String): Boolean {
        val pieces = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (pieces.size < 6) return true
        val words = pieces.count { p -> p.count { it.isLetter() }.let { letters -> letters >= 3 && letters >= 0.7f * p.length } }
        return words >= 0.6f * pieces.size
    }

    /**
     * A photo taken flat over a table is often saved lying on its side or upside down: then only scraps
     * are read, and no date. Turned a quarter each way and then half, it is read as the upright photo
     * was, until a turn shows a date. Null when none does.
     */
    private fun turned(file: File, open: (File) -> Bitmap?, done: (Bitmap) -> Unit, find: (Bitmap, (File) -> Bitmap?) -> PhotoFind): PhotoFind? {
        for (degrees in listOf(90f, 270f, 180f)) {
            fun openTurned(f: File): Bitmap? = open(f)?.let { b ->
                val t = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees) }, true)
                if (t !== b) done(b)
                t
            }
            val picture = openTurned(file) ?: return null
            val found = find(picture, ::openTurned)
            done(picture)
            if (found.dates.isNotEmpty()) return found
        }
        return null
    }

    /**
     * A plan the AI read with everything ticked: the AI often does not see what is marked with a
     * highlighter. The phone tells it by the colour, so it reads the plan itself and sets the ticks.
     */
    private fun marked(ctx: Context, ai: PhotoFind, pictures: List<File>, open: (File) -> Bitmap?, done: (Bitmap) -> Unit, now: LocalDateTime): PhotoFind {
        if (ai.dates.size < PLAN_SIZE || ai.dates.any { !it.chosen } || ai.dates.count { it.title != null } < ai.dates.size - 1) return ai
        return try {
            val german = Lang.isGerman(ctx)
            // From the start of the week, so that what is over today is matched as well.
            val monday = now.toLocalDate().with(java.time.DayOfWeek.MONDAY).atStartOfDay()
            val own = pictures.mapNotNull { plan(ctx, it, "", open, done, german, monday) }.flatMap { it.dates }
            ai.copy(dates = PlanReader.withMarks(ai.dates, own))
        } catch (e: Throwable) {
            // Text recognition that does not run on this phone: the AI's list stays as it is.
            ai
        }
    }

    /**
     * The appointments in the weekly plan on the picture in [file], whose text read as a page is [seen];
     * null when it is no plan after all.
     */
    private fun plan(ctx: Context, file: File, seen: String, open: (File) -> Bitmap?, done: (Bitmap) -> Unit, german: Boolean, now: LocalDateTime): PhotoFind? {
        val picture = open(file) ?: return null
        return try {
            val words = parts.words(ctx, picture, german, 1)
            // Read twice: the second reading finds headings and times the first one lost.
            val more = runCatching { parts.words(ctx, picture, german, 2) }.getOrDefault(emptyList())
            PlanReader.read(words, now, pixels(picture), more, seen)
        } catch (e: Exception) {
            // The plain reading follows.
            null
        } finally {
            done(picture)
        }
    }

    /**
     * A picture of the screen made ready for reading: without the status bar and the navigation bar
     * ([bars], parts of its height), whose clock and icons are read as scraps, and dark mode turned
     * light, as dark letters on light ground read far better. [picture] is recycled when a new one is made.
     */
    @VisibleForTesting
    fun screenReady(picture: Bitmap, bars: Pair<Float, Float>?): Bitmap {
        var out = picture
        if (bars != null) {
            val top = (picture.height * bars.first).toInt().coerceAtLeast(0)
            val bottom = (picture.height * bars.second).toInt().coerceAtLeast(0)
            if (top + bottom in 1 until picture.height / 2) out = Bitmap.createBitmap(picture, 0, top, picture.width, picture.height - top - bottom)
        }
        if (dark(out)) {
            val light = inverted(out)
            if (out !== picture) out.recycle()
            out = light
        }
        if (out !== picture) picture.recycle()
        return out
    }

    /** Whether most of [picture] is dark, as a screen in dark mode is: every eighth pixel of every eighth row. */
    private fun dark(picture: Bitmap): Boolean {
        val row = IntArray(picture.width)
        var dark = 0
        var all = 0
        for (y in 0 until picture.height step 8) {
            picture.getPixels(row, 0, picture.width, 0, y, picture.width, 1)
            for (x in row.indices step 8) {
                val c = row[x]
                if (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114 < 128_000) dark++
                all++
            }
        }
        return dark * 2 > all
    }

    private fun inverted(picture: Bitmap): Bitmap {
        val px = IntArray(picture.width * picture.height)
        picture.getPixels(px, 0, picture.width, 0, 0, picture.width, picture.height)
        for (i in px.indices) px[i] = px[i] xor 0x00ffffff
        return Bitmap.createBitmap(px, picture.width, picture.height, Bitmap.Config.ARGB_8888)
    }

    /** The picture a third of its size, as pixels: enough to see the colour of a highlighter. */
    private fun pixels(picture: Bitmap): Pixels? = try {
        val small = Bitmap.createScaledBitmap(picture, (picture.width / 3).coerceAtLeast(1), (picture.height / 3).coerceAtLeast(1), true)
        val argb = IntArray(small.width * small.height)
        small.getPixels(argb, 0, small.width, 0, 0, small.width, small.height)
        Pixels(small.width, small.height, argb, picture.width.toFloat() / small.width).also { if (small !== picture) small.recycle() }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /**
     * Finds the appointments in a text: a message passed on from another app, or a text file. A
     * letter's dates are found as on a photo; a short message as one says it ("tomorrow at 10
     * dentist") by the rules for speaking.
     */
    fun readText(ctx: Context, text: String): PhotoFind {
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        // Read whole: cut off after some pages, a calendar would lose dates.
        if (IcsReader.isCalendar(text.take(1024))) return IcsReader.read(text, now, zone)
        val clean = text.trim().take(MAX_TEXT)
        val ai = Store.askAi(ctx) { key, model -> parts.aiText(key, model, clean, now, zone) }?.find
        if (ai != null && ai.dates.isNotEmpty()) return ai.copy(text = clean)
        val spoken = Store.readAllByRules(ctx, clean, now).filter { p ->
            p.kind != Kind.NOTE && p.start != null && (if (p.allDay) !p.start.toLocalDate().isBefore(now.toLocalDate()) else p.start.isAfter(now))
        }
        val found = PhotoReader.read(clean, now)
        // A line or two that name several, as one says it: as a letter, they would be one date.
        val several = spoken.size > 1 && spoken.size >= found.dates.size && clean.length <= 300
        if (found.dates.isNotEmpty() && !several) return found.copy(text = clean)
        return when (spoken.size) {
            0 -> (ai ?: found).copy(text = clean)
            1 -> PhotoFind(spoken[0].title, null, listOf(dateOf(spoken[0], clean)), clean)
            // Several in one message: each with its own name.
            else -> PhotoFind("", null, spoken.map { dateOf(it, clean).copy(title = it.title) }, clean)
        }
    }

    /** What the rules for speaking read, as a date to check before it is saved. */
    private fun dateOf(p: Parsed, source: String): PhotoDate {
        val start = p.start!!
        return PhotoDate(
            start.toLocalDate(),
            start.toLocalTime().takeUnless { p.allDay },
            p.end?.takeIf { !p.allDay && it.isBefore(start.plusHours(18)) }?.toLocalTime(),
            p.end?.toLocalDate()?.takeIf { p.allDay && it.isAfter(start.toLocalDate()) },
            source = source.take(100),
            repeat = p.repeat,
        )
    }


    /** The picture as a JPEG of at most [side] pixels, as the AI gets it. */
    fun jpeg(picture: Bitmap, side: Int): ByteArray {
        val small = scaled(picture, side)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (small !== picture) small.recycle()
        return out.toByteArray()
    }

    private fun scaled(b: Bitmap, side: Int): Bitmap {
        val long = maxOf(b.width, b.height)
        if (long <= side) return b
        val f = side.toFloat() / long
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    private object Real : Parts {
        // The platform's ExifInterface had its known flaws before Android 7.1; the app needs 8.0 or newer.
        @SuppressLint("ExifInterface")
        override fun load(file: File, maxSide: Int, minSide: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val long = maxOf(bounds.outWidth, bounds.outHeight)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            // Decoded at a fraction straight away: a 12-megapixel photo in full would take 48 MB.
            var sample = 1
            while (long / (sample * 2) >= minSide) sample *= 2
            val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val picture = scaled(decoded, maxSide).also { if (it !== decoded) decoded.recycle() }
            // Many cameras save the photo lying on its side and only note how to turn it.
            val exif = runCatching { android.media.ExifInterface(file.path) }.getOrNull()
            val turn = when (exif?.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (turn == 0f) return picture
            val upright = Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn) }, true)
            if (upright !== picture) picture.recycle()
            return upright
        }

        override fun text(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): String {
            val lang = if (german) "deu" else "eng"
            val dir = Ocr.data(ctx, lang)
            val api = TessBaseAPI()
            try {
                if (!api.init(dir.path, lang, TessBaseAPI.OEM_LSTM_ONLY)) return ""
                if (pass == 1) {
                    // One block of text, with a threshold that copes with uneven light (Sauvola).
                    api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                    api.setVariable("thresholding_method", "2")
                } else {
                    api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                }
                // Tesseract takes only this pixel format.
                val pixels = if (picture.config == Bitmap.Config.ARGB_8888) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
                api.setImage(pixels)
                return api.getUTF8Text().orEmpty()
            } finally {
                api.recycle()
            }
        }

        override fun words(ctx: Context, picture: Bitmap, german: Boolean, pass: Int): List<OcrWord> {
            val lang = if (german) "deu" else "eng"
            val dir = Ocr.data(ctx, lang)
            val api = TessBaseAPI()
            try {
                if (!api.init(dir.path, lang, TessBaseAPI.OEM_LSTM_ONLY)) return emptyList()
                // Words wherever they stand, not the lines of a page. First with the threshold that copes
                // with uneven light (Sauvola), then with the plain one (Otsu).
                api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                api.setVariable("thresholding_method", if (pass == 1) "2" else "0")
                val pixels = if (picture.config == Bitmap.Config.ARGB_8888) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
                api.setImage(pixels)
                api.getUTF8Text()
                val word = TessBaseAPI.PageIteratorLevel.RIL_WORD
                val it = api.resultIterator ?: return emptyList()
                val out = mutableListOf<OcrWord>()
                try {
                    it.begin()
                    do {
                        val text = it.getUTF8Text(word) ?: continue
                        val box = it.getBoundingRect(word)
                        out += OcrWord(text, box.left, box.top, box.right, box.bottom, it.confidence(word))
                    } while (it.next(word))
                } finally {
                    it.delete()
                }
                return out
            } finally {
                api.recycle()
            }
        }

        override fun ai(key: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime, zone: ZoneId, screen: Boolean): AiPhotoResult =
            AiParser.readPhoto(key, model, jpegs, now, zone, screen)

        override fun aiText(key: String, model: String, text: String, now: LocalDateTime, zone: ZoneId): AiPhotoResult =
            AiParser.readText(key, model, text, now, zone)

        override fun aiBirthdays(key: String, model: String, jpegs: List<ByteArray>, now: LocalDateTime): AiPhotoResult =
            AiParser.readBirthdays(key, model, jpegs, now)

        // The heights of the bars are none of Android's public resources: found by their names.
        @SuppressLint("DiscouragedApi")
        override fun screenBars(ctx: Context, file: File): Pair<Float, Float>? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            val display = ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            // The whole screen, bars included, as a screenshot holds it.
            @Suppress("DEPRECATION")
            val size = Point().also { display.getRealSize(it) }
            if (!((w == size.x && h == size.y) || (w == size.y && h == size.x))) return null
            fun bar(name: String): Int {
                val id = ctx.resources.getIdentifier(name, "dimen", "android")
                return if (id == 0) 0 else ctx.resources.getDimensionPixelSize(id)
            }
            return bar("status_bar_height").toFloat() / h to bar("navigation_bar_height").toFloat() / h
        }

        /** Each page drawn on white, its longer side [maxSide] pixels: sharp print, which reads well. */
        override fun pages(file: File, dir: File, maxSide: Int, max: Int): List<File> {
            val out = mutableListOf<File>()
            try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { pdf ->
                        for (i in 0 until minOf(pdf.pageCount, max)) {
                            pdf.openPage(i).use { page ->
                                val f = maxSide.toFloat() / maxOf(page.width, page.height)
                                val picture = Bitmap.createBitmap((page.width * f).toInt().coerceAtLeast(1), (page.height * f).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                picture.eraseColor(Color.WHITE)
                                page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val target = File(dir, "page${i + 1}.png")
                                target.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                picture.recycle()
                                out += target
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Locked with a password, or not a PDF after all: what was drawn is used.
            }
            return out
        }
    }
}

/** The recognition data comes inside the app and is unpacked once for Tesseract, which reads files. */
object Ocr {
    /** The folder that holds "tessdata/[lang].traineddata", unpacked from the app if needed. */
    @Synchronized
    fun data(ctx: Context, lang: String): File {
        val root = File(ctx.noBackupFilesDir, "ocr")
        val dir = File(root, "tessdata").apply { mkdirs() }
        val target = File(dir, "$lang.traineddata")
        val stamp = File(dir, "$lang.version")
        val version = BuildConfig.VERSION_CODE.toString()
        if (target.isFile && stamp.isFile && stamp.readText() == version) return root
        val part = File(dir, "$lang.part")
        ctx.assets.open("tessdata/$lang.traineddata").use { input -> part.outputStream().use { input.copyTo(it) } }
        if (!part.renameTo(target)) {
            target.delete()
            part.renameTo(target)
        }
        stamp.writeText(version)
        return root
    }
}
