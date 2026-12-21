package de.silvertax.merks

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.provider.CalendarContract
import de.silvertax.merks.parse.AiOutcome
import de.silvertax.merks.parse.AiParser
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import de.silvertax.merks.parse.RuleParser
import de.silvertax.merks.parse.RuleParserEn
import de.silvertax.merks.parse.SpokenChange
import de.silvertax.merks.parse.Yearly
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.TimeZone

/**
 * The entries. Every Db shares one connection to the database file, as Android wants it: a connection
 * of its own each time would cost time on every save, alarm and widget update, and stay open until the
 * garbage collector finds it.
 */
class Db(ctx: Context) {
    private val helper = Helper.of(ctx)
    private val writableDatabase: SQLiteDatabase get() = helper.writableDatabase
    private val readableDatabase: SQLiteDatabase get() = helper.readableDatabase

    private class Helper(app: Context) : SQLiteOpenHelper(app, "merks.db", null, 4) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, raw TEXT, " +
                    "start INTEGER, end_ INTEGER, all_day INTEGER, cal_id INTEGER, created INTEGER)",
            )
            addVersion2Columns(db)
            addVersion3Columns(db)
            addVersion4Columns(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) addVersion2Columns(db)
            if (oldVersion < 3) addVersion3Columns(db)
            if (oldVersion < 4) addVersion4Columns(db)
        }

        /** The last day of a series (as a day count), and where an entry was taken over from. */
        private fun addVersion4Columns(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE entries ADD COLUMN repeat_until INTEGER")
            db.execSQL("ALTER TABLE entries ADD COLUMN source TEXT")
        }

        private fun addVersion3Columns(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE entries ADD COLUMN note TEXT")
        }

        private fun addVersion2Columns(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE entries ADD COLUMN done INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE entries ADD COLUMN snooze INTEGER")
            db.execSQL("ALTER TABLE entries ADD COLUMN repeat_unit TEXT")
            db.execSQL("ALTER TABLE entries ADD COLUMN repeat_every INTEGER")
        }

        companion object {
            /** The one helper, with the application it belongs to (in tests, each test has its own). */
            @Volatile
            private var shared: Pair<Context, Helper>? = null

            fun of(ctx: Context): Helper {
                val app = ctx.applicationContext
                shared?.let { (owner, helper) -> if (owner === app) return helper }
                synchronized(this) {
                    shared?.let { (owner, helper) -> if (owner === app) return helper }
                    shared?.second?.let { old -> runCatching { old.close() } }
                    return Helper(app).also { shared = app to it }
                }
            }
        }
    }

    fun insert(e: Entry): Long = writableDatabase.insert(
        "entries", null,
        ContentValues().apply {
            put("kind", e.kind.name)
            put("title", e.title)
            put("raw", e.raw)
            put("start", e.start)
            put("end_", e.end)
            put("all_day", if (e.allDay) 1 else 0)
            put("cal_id", e.calendarEventId)
            put("created", e.created)
            put("done", if (e.done) 1 else 0)
            put("snooze", e.snooze)
            put("repeat_unit", e.repeat?.unit?.name)
            put("repeat_every", e.repeat?.every)
            put("repeat_until", e.repeat?.until?.toEpochDay())
            put("note", e.note)
            put("source", e.source)
        },
    )

    /** Writes all fields of [e] into its existing row. */
    fun replace(e: Entry) {
        writableDatabase.update(
            "entries",
            ContentValues().apply {
                put("kind", e.kind.name)
                put("title", e.title)
                put("raw", e.raw)
                put("start", e.start)
                put("end_", e.end)
                put("all_day", if (e.allDay) 1 else 0)
                put("cal_id", e.calendarEventId)
                put("created", e.created)
                put("done", if (e.done) 1 else 0)
                put("snooze", e.snooze)
                put("repeat_unit", e.repeat?.unit?.name)
                put("repeat_every", e.repeat?.every)
                put("repeat_until", e.repeat?.until?.toEpochDay())
                put("note", e.note)
                put("source", e.source)
            },
            "id=?", arrayOf(e.id.toString()),
        )
    }

    fun delete(id: Long) {
        writableDatabase.delete("entries", "id=?", arrayOf(id.toString()))
    }

    /** Many changes at once, written together: quicker, and all or nothing. */
    fun <T> batch(work: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = work()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    fun setDone(id: Long, done: Boolean) = update(id, ContentValues().apply { put("done", if (done) 1 else 0) })

    fun setSnooze(id: Long, until: Long?) = update(id, ContentValues().apply { put("snooze", until) })

    private fun update(id: Long, values: ContentValues) {
        writableDatabase.update("entries", values, "id=?", arrayOf(id.toString()))
    }

    fun get(id: Long): Entry? = query("id=?", arrayOf(id.toString())).firstOrNull()

    fun all(): List<Entry> = query(null, null)

    private fun query(where: String?, args: Array<String>?): List<Entry> {
        val out = ArrayList<Entry>()
        readableDatabase.query("entries", null, where, args, null, null, "created DESC").use { c ->
            fun col(name: String) = c.getColumnIndexOrThrow(name)
            fun long(name: String): Long? = col(name).let { if (c.isNull(it)) null else c.getLong(it) }
            while (c.moveToNext()) {
                val unit = c.getString(col("repeat_unit"))
                val every = long("repeat_every")?.toInt()
                val until = long("repeat_until")?.let { LocalDate.ofEpochDay(it) }
                out += Entry(
                    id = c.getLong(col("id")),
                    kind = Kind.valueOf(c.getString(col("kind"))),
                    title = c.getString(col("title")),
                    raw = c.getString(col("raw")),
                    start = long("start"),
                    end = long("end_"),
                    allDay = c.getInt(col("all_day")) == 1,
                    calendarEventId = long("cal_id"),
                    created = c.getLong(col("created")),
                    done = c.getInt(col("done")) == 1,
                    snooze = long("snooze"),
                    repeat = if (unit != null && every != null && every >= 1) Repeat(RepeatUnit.valueOf(unit), every, until) else null,
                    note = c.getString(col("note"))?.takeIf { it.isNotBlank() },
                    source = c.getString(col("source")),
                )
            }
        }
        return out
    }
}

object Prefs {
    fun prefs(ctx: Context) = ctx.getSharedPreferences("merks", Context.MODE_PRIVATE)
    private fun p(ctx: Context) = prefs(ctx)

    /** Small info while listening, confirmation as a notification. */
    fun compact(ctx: Context): Boolean = p(ctx).getBoolean("compact", true)
    fun setCompact(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("compact", on).apply()
    /** Pure black background when the app is dark. */
    fun oled(ctx: Context): Boolean = p(ctx).getBoolean("oled", false)

    /**
     * Light, dark or like the phone. Until 0.5.0 the OLED mode made the app dark by itself;
     * whoever had it on keeps a dark app.
     */
    fun theme(ctx: Context): String =
        p(ctx).getString("theme", null) ?: if (oled(ctx)) Appearance.DARK else Appearance.AUTO
    fun setTheme(ctx: Context, theme: String) = p(ctx).edit().putString("theme", theme).apply()
    fun setOled(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("oled", on).apply()

    /** The accent colour of the app and its widgets; teal until another is chosen. */
    fun accent(ctx: Context): String =
        p(ctx).getString("accent", null)?.takeIf { it in Appearance.ACCENTS || it == Appearance.MIXED } ?: Appearance.TEAL
    fun setAccent(ctx: Context, accent: String) = p(ctx).edit().putString("accent", accent).apply()

    /** The mascot shown in the app, or null for none (the default). */
    fun mascot(ctx: Context): Mascot? = Mascot.of(p(ctx).getString("mascot", null))
    fun setMascot(ctx: Context, m: Mascot?) = p(ctx).edit().putString("mascot", m?.key).apply()

    /** Whether the mascot also sits on the "Speak" button of the widgets, in place of the microphone. */
    fun mascotInWidgets(ctx: Context): Boolean = p(ctx).getBoolean("mascot_widget", true)
    fun setMascotInWidgets(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("mascot_widget", on).apply()

    /** The colours mixed in the mixed mode, in the order of the list; all of them until some are picked. */
    fun mixedAccents(ctx: Context): List<String> {
        val picked = p(ctx).getString("mixed_accents", null)?.split(',')?.toSet() ?: return Appearance.ACCENTS
        return Appearance.ACCENTS.filter { it in picked }.ifEmpty { Appearance.ACCENTS }
    }
    fun setMixedAccents(ctx: Context, accents: Collection<String>) =
        p(ctx).edit().putString("mixed_accents", accents.joinToString(",")).apply()

    /** Extra notification at 18:00 on the day before an appointment. */
    /** When appointments remind. Until chosen, what the former "evening before" switch said. */
    fun leads(ctx: Context): Set<Lead> = Lead.parse(p(ctx).getString("leads", null))
        ?: if (p(ctx).getBoolean("eve_before", true)) Lead.DEFAULT else setOf(Lead.HOUR)

    fun setLeads(ctx: Context, leads: Set<Lead>) = p(ctx).edit().putString("leads", Lead.write(leads)).apply()

    /** "Merks als Kalender": appointments stay in the app, the phone's calendar gets none. */
    fun ownCalendar(ctx: Context): Boolean = p(ctx).getBoolean("own_calendar", false)
    fun setOwnCalendar(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("own_calendar", on).apply()

    /** With [ownCalendar]: the appointments in a calendar "Merks" on the phone, for other apps to read. */
    fun showToOthers(ctx: Context): Boolean = p(ctx).getBoolean("show_to_others", false)
    fun setShowToOthers(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("show_to_others", on).apply()

    /** "" follows the phone, otherwise "de" or "en". */
    fun lang(ctx: Context): String = p(ctx).getString("lang", "")!!
    fun setLang(ctx: Context, lang: String) = p(ctx).edit().putString("lang", lang).apply()

    fun apiKey(ctx: Context): String = p(ctx).getString("api_key", "")!!.trim()
    fun setApiKey(ctx: Context, key: String) = p(ctx).edit().putString("api_key", key.trim()).apply()

    /**
     * Stored tidied ("Sonnet 5.5" becomes "claude-sonnet-5-5"). The default is stored as empty,
     * so a new default in a later version applies automatically.
     */
    fun model(ctx: Context): String = AiParser.normalizeModel(p(ctx).getString("model", "")!!)
    fun setModel(ctx: Context, model: String) {
        val m = AiParser.normalizeModel(model)
        p(ctx).edit().putString("model", if (m == AiParser.DEFAULT_MODEL) "" else m).apply()
    }

    fun setAiStatus(ctx: Context, ok: Boolean, error: String?) = p(ctx).edit()
        .putLong("ai_at", System.currentTimeMillis()).putBoolean("ai_ok", ok).putString("ai_error", error).apply()
    fun aiAt(ctx: Context): Long = p(ctx).getLong("ai_at", 0)
    fun aiOk(ctx: Context): Boolean = p(ctx).getBoolean("ai_ok", false)
    fun aiError(ctx: Context): String? = p(ctx).getString("ai_error", null)

    /** A quiet notification that always shows what comes next, also on the lock screen. */
    fun nextUpNotification(ctx: Context): Boolean = p(ctx).getBoolean("next_up", false)
    fun setNextUpNotification(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("next_up", on).apply()

    /**
     * The version whose downloaded update waits for the permission to install, e.g. "v0.7.0". Kept here
     * because some phones restart the app when that permission is given.
     */
    fun pendingUpdate(ctx: Context): String? {
        val raw = p(ctx).getString("pending_update", null) ?: return null
        val since = System.currentTimeMillis() - (raw.substringAfter('|', "").toLongOrNull() ?: 0L)
        // Only for the few minutes that step takes; later the installer should not pop up out of nowhere.
        return raw.substringBefore('|').takeIf { since in 0..10 * 60_000L }
    }

    /** Whether the app asks GitHub for a new version whenever it is opened. */
    fun autoUpdates(ctx: Context): Boolean = p(ctx).getBoolean("auto_updates", true)
    fun setAutoUpdates(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("auto_updates", on).apply()

    /** When GitHub was last asked by itself, so switching back and forth does not ask again and again. */
    fun lastUpdateCheck(ctx: Context): Long = p(ctx).getLong("update_checked", 0L)
    fun setLastUpdateCheck(ctx: Context, at: Long) = p(ctx).edit().putLong("update_checked", at).apply()

    /** The newer version GitHub named last, or null. */
    fun foundUpdate(ctx: Context): Updater.Info? {
        val parts = p(ctx).getString("update_found", null)?.split('\n') ?: return null
        return if (parts.size == 3) Updater.Info(parts[0], parts[1], parts[2]) else null
    }
    fun setFoundUpdate(ctx: Context, info: Updater.Info?) = p(ctx).edit()
        .apply { if (info == null) remove("update_found") else putString("update_found", listOf(info.tag, info.url, info.apk).joinToString("\n")) }
        .apply()

    /** "Later" on the notice about [tag]: it stays away for a day. */
    fun updateLater(ctx: Context, tag: String): Boolean {
        val raw = p(ctx).getString("update_later", null) ?: return false
        val at = raw.substringAfter('|', "").toLongOrNull() ?: return false
        return raw.substringBefore('|') == tag && System.currentTimeMillis() - at < 24 * 60 * 60 * 1000L
    }
    fun setUpdateLater(ctx: Context, tag: String) =
        p(ctx).edit().putString("update_later", tag + "|" + System.currentTimeMillis()).apply()

    fun setPendingUpdate(ctx: Context, tag: String?) = p(ctx).edit()
        .apply { if (tag == null) remove("pending_update") else putString("pending_update", tag + "|" + System.currentTimeMillis()) }
        .apply()

    /** How an entry looked before its last change by voice, so "Undo" can bring it back. One at a time. */
    fun rememberBefore(ctx: Context, e: Entry) = p(ctx).edit().putString("before", EntryJson.write(e)).apply()

    /** The remembered version of entry [id], if the last change was to that entry; it is forgotten either way. */
    fun takeBefore(ctx: Context, id: Long): Entry? {
        val json = p(ctx).getString("before", null) ?: return null
        val e = EntryJson.read(json) ?: return null
        if (e.id != id) return null
        p(ctx).edit().remove("before").apply()
        return e
    }

    fun forgetBefore(ctx: Context) = p(ctx).edit().remove("before").apply()

    /**
     * How long a pause to think may be while speaking, in milliseconds, up to [MAX_PAUSE_MS]. 0 is "off":
     * the recording then ends only with "Done speaking", however long the pauses.
     */
    fun speechPause(ctx: Context): Long = pauseMillis(p(ctx).getString("pause", null))
    fun setSpeechPause(ctx: Context, ms: Long) = p(ctx).edit().putString("pause", ms.coerceIn(0L, MAX_PAUSE_MS).toString()).apply()

    /** The recording ends only with "Done speaking", however long the pauses. */
    fun waitsForTap(ctx: Context): Boolean = speechPause(ctx) == 0L

    /**
     * Kept as text, so the choices from before the slider still count, from the settings and from older
     * backups: "short", "normal", "long" and "manual".
     */
    fun pauseMillis(stored: String?): Long = when (stored) {
        "short" -> 1500L
        "long" -> 6000L
        "manual" -> 0L
        null, "normal" -> RecordActivity.PAUSE_MS
        else -> stored.toLongOrNull()?.coerceIn(0L, MAX_PAUSE_MS) ?: RecordActivity.PAUSE_MS
    }

    const val MAX_PAUSE_MS = 20_000L

    fun askedPermissions(ctx: Context): Boolean = p(ctx).getBoolean("asked", false)
    fun setAskedPermissions(ctx: Context) = p(ctx).edit().putBoolean("asked", true).apply()
}

object Store {
    /** In front of what an entry was read from when it came from a photo, not from speaking. */
    const val PHOTO_MARK = "📷 "

    /** The same for a picture, a file or a text that came from another app. */
    const val FILE_MARK = "📄 "

    /** The same for what was on the screen, read on a long press on the bar at the bottom. */
    const val SCREEN_MARK = "📱 "

    /** The same for what was typed by hand. */
    const val TYPED_MARK = "✏️ "

    /** The same for an appointment taken over from a calendar on the phone, with the calendar's name. */
    const val CALENDAR_MARK = "📅 "

    /** Sorts the spoken text: AI when a key is set and the request works, fixed rules otherwise. */
    /** [text] read with the built-in rules only, as it is typed or spoken: quick and without the internet. */
    fun readByRules(ctx: Context, text: String, now: LocalDateTime = LocalDateTime.now()): Parsed =
        if (Lang.isGerman(ctx)) RuleParser.parse(text, now) else RuleParserEn.parse(text, now)

    /** "Gleichzeitig: …" when [e] overlaps another appointment with a time, else null. */
    fun overlapWarning(ctx: Context, e: Entry, all: List<Entry> = Db(ctx).all()): String? =
        Format.overlap(ctx, Plan.overlaps(e, all, ZoneId.systemDefault()))

    fun sort(ctx: Context, text: String): Parsed {
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        // A birthday the AI left single still comes back every year, as with the built-in rules.
        askAi(ctx) { key, model -> AiParser.parse(key, model, text, now, zone) }?.parsed?.let { return Yearly.apply(it, timeSaid = !it.allDay) }
        return if (Lang.isGerman(ctx)) RuleParser.parse(text, now) else RuleParserEn.parse(text, now)
    }

    /**
     * Asks the AI with the key and model from the settings, or returns null without a key. A model
     * name the API does not know is reset to the default and asked once more. How it went is
     * remembered, so the settings can show whether the AI really works.
     */
    fun <T : AiOutcome> askAi(ctx: Context, ask: (key: String, model: String) -> T): T? {
        val key = Prefs.apiKey(ctx)
        if (key.isEmpty()) return null
        val model = Prefs.model(ctx)
        var ai = ask(key, model)
        var note = ai.error?.text(ctx)
        if (ai.modelUnknown && model != AiParser.DEFAULT_MODEL) {
            // A mistyped model must not switch the AI off for good: back to the default, try again.
            Prefs.setModel(ctx, "")
            ai = ask(key, AiParser.DEFAULT_MODEL)
            val reset = Lang.context(ctx).getString(R.string.ai_model_reset, model)
            note = listOfNotNull(reset, ai.error?.text(ctx)).joinToString("\n")
        }
        Prefs.setAiStatus(ctx, ai.ok, note)
        return ai
    }

    /** Saves the entry, puts appointments into the phone calendar and schedules the reminder. */
    fun save(ctx: Context, p: Parsed, raw: String, note: String? = null): Entry {
        val zone = ZoneId.systemDefault()
        val start = p.start?.atZone(zone)?.toInstant()?.toEpochMilli()
        val end = p.end?.atZone(zone)?.toInstant()?.toEpochMilli()
        val tidyNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val calId = if (p.kind == Kind.APPOINTMENT && p.start != null) insertCalendarEvent(ctx, p, description(raw, tidyNote)) else null
        val draft = Entry(
            0, p.kind, p.title, raw, start, end, p.allDay, calId, System.currentTimeMillis(),
            repeat = if (start != null) p.repeat else null,
            note = tidyNote,
        )
        val entry = draft.copy(id = Db(ctx).insert(draft))
        Scheduler.schedule(ctx, entry)
        Glance.refresh(ctx)
        return entry
    }

    /**
     * Saves appointments taken over from the phone's calendars, each with the name of its calendar.
     * They stay copies: nothing goes into a calendar, and the reminders are Merks's own.
     */
    fun takeOver(ctx: Context, items: List<Pair<Taken, String>>): List<Entry> {
        val zone = ZoneId.systemDefault()
        val db = Db(ctx)
        val now = System.currentTimeMillis()
        fun ms(t: LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        val saved = db.batch {
            items.map { (t, calendar) ->
                val p = t.parsed
                val draft = Entry(
                    0, p.kind, p.title, CALENDAR_MARK + calendar, ms(p.start), ms(p.end), p.allDay, null, now,
                    repeat = p.repeat, note = t.note, source = t.source,
                )
                draft.copy(id = db.insert(draft))
            }
        }
        for (e in saved) Scheduler.schedule(ctx, e)
        Glance.refresh(ctx)
        return saved
    }

    fun remove(ctx: Context, e: Entry) {
        Scheduler.cancel(ctx, e.id)
        Db(ctx).delete(e.id)
        deleteCalendarEvent(ctx, e.calendarEventId)
        Glance.refresh(ctx)
    }

    /**
     * Single appointments and reminders whose time is over leave the app by themselves, done or not, so
     * the list shows only what is still to come; so does a series after its last date. Appointments stay
     * in the phone's calendar, if they went there: that is where the past belongs. Notes and endless series stay.
     */
    fun clearPast(ctx: Context, now: Long = System.currentTimeMillis()): Int {
        val db = Db(ctx)
        val zone = ZoneId.systemDefault()
        val past = db.all().filter { Plan.isPast(it, now, zone) }
        for (e in past) {
            Scheduler.cancel(ctx, e.id)
            db.delete(e.id)
        }
        if (past.isNotEmpty()) Glance.refresh(ctx)
        return past.size
    }

    /** [e] as it is at its current date: a series at its next one, or the last one when it is over. */
    fun current(e: Entry, now: Long = System.currentTimeMillis()): Parsed {
        val zone = ZoneId.systemDefault()
        fun local(ms: Long?) = ms?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone) }
        val start = e.start?.let { Plan.currentStart(e, now, zone) ?: it }
        val end = if (e.start != null && start != null) e.end?.let { it - e.start + start } else null
        return Parsed(e.kind, e.title, local(start), local(end), e.allDay, e.repeat)
    }

    /** A change said by voice, done: the entry after it, and whether only its note changed. */
    class Changed(val entry: Entry, val noteOnly: Boolean, val added: String?)

    /**
     * Changes [old] the way [said] says: another day or time, another name, something for the note, how
     * often it comes back, another kind. With the AI when there is a key, else with the built-in rules.
     * The version before is remembered for "Undo". Null when the words change nothing.
     */
    fun changeBySpeech(ctx: Context, old: Entry, said: String): Changed? {
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        val cur = current(old)
        val ai = askAi(ctx) { key, model -> AiParser.change(key, model, cur, old.note, said, now, zone) }?.changed
        val change = ai ?: SpokenChange.read(said, cur, now, english = !Lang.isGerman(ctx)) ?: return null
        return apply(ctx, old, cur, change, said)
    }

    private fun apply(ctx: Context, old: Entry, cur: Parsed, r: SpokenChange.Result, said: String): Changed? {
        val zone = ZoneId.systemDefault()
        fun ms(t: LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        val note = when {
            r.clearNote -> null
            r.addNote != null -> listOfNotNull(old.note?.takeIf { it.isNotBlank() }, tidyNote(r.addNote).takeIf { it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
            else -> old.note
        }
        val p = r.entry
        val moved = p.kind != cur.kind || p.start != cur.start || p.end != cur.end || p.allDay != cur.allDay || p.repeat != cur.repeat
        val renamed = p.title.trim() != old.title
        if (!moved && !renamed && note == old.note) return null
        Prefs.rememberBefore(ctx, old)
        if (!moved && !renamed) {
            // Only the note: the date, the alarms and everything else stay as they are.
            val saved = old.copy(note = note)
            Db(ctx).replace(saved)
            updateCalendarDescription(ctx, saved)
            Glance.refresh(ctx)
            return Changed(saved, noteOnly = true, added = r.addNote)
        }
        val target = if (!moved) {
            // Another name: a series keeps its first date.
            old.copy(title = p.title.trim(), raw = old.raw + " → " + said, note = note)
        } else {
            old.copy(
                kind = p.kind,
                title = p.title.trim(),
                raw = old.raw + " → " + said,
                start = ms(p.start),
                end = ms(p.end),
                allDay = p.allDay,
                repeat = p.repeat.takeIf { p.start != null },
                note = note,
                created = System.currentTimeMillis(),
                done = false,
                snooze = null,
            )
        }
        return Changed(rewrite(ctx, old, target), noteOnly = false, added = r.addNote)
    }

    /**
     * A change made by typing: another text and, when [day] is given, another day and time ([time] null
     * means the whole day), and how often it comes back. The kind stays; a note that gets a date becomes
     * an appointment. The calendar entry and the reminders follow.
     */
    fun edit(
        ctx: Context, old: Entry, title: String, day: LocalDate?, time: LocalTime?, note: String? = old.note,
        repeat: Repeat? = old.repeat,
    ): Entry {
        var target = old.copy(title = title.trim().ifEmpty { old.title }, note = note?.trim()?.takeIf { it.isNotEmpty() })
        if (day != null) {
            val zone = ZoneId.systemDefault()
            // A reminder needs a time to ring at.
            val at = time ?: if (old.kind == Kind.REMINDER) LocalTime.of(9, 0) else null
            val allDay = at == null
            val start = (if (at == null) day.atStartOfDay() else day.atTime(at)).atZone(zone).toInstant().toEpochMilli()
            val end = when {
                old.start == null || old.end == null || old.end <= old.start || old.allDay != allDay -> null
                // Several days stay as many days, a time span as long as it was.
                allDay -> day.plusDays(Plan.extraDays(old, zone)).atStartOfDay(zone).toInstant().toEpochMilli().takeIf { it > start }
                else -> start + (old.end - old.start)
            }
            target = target.copy(
                kind = if (old.kind == Kind.NOTE) Kind.APPOINTMENT else old.kind,
                start = start,
                end = end,
                allDay = allDay,
                created = System.currentTimeMillis(),
                done = false,
                snooze = null,
            )
        }
        // Only what has a date can come back.
        target = target.copy(repeat = repeat.takeIf { target.start != null })
        return rewrite(ctx, old, target)
    }

    /** A spoken note as it is kept: without spaces around it, starting with a capital letter. */
    fun tidyNote(text: String): String = text.trim().replaceFirstChar { it.uppercase() }

    // "Notiz: …", "Notiere …", "Note: …" in front of a note said as one: the note is what follows.
    // ("Note" only in English: in German it is a word of its own, a mark at school.)
    private val NOTE_LEAD_DE = Regex("^(?:neue\\s+)?(?:notiz|notiere|schreib\\s+auf)\\b[\\s:,.-]*", RegexOption.IGNORE_CASE)
    private val NOTE_LEAD_EN = Regex("^(?:new\\s+)?(?:note|write\\s+down)\\b[\\s:,.-]*", RegexOption.IGNORE_CASE)

    /** What a note said as one says, without "Notiz:" in front; empty when nothing else was said. */
    fun noteText(ctx: Context, said: String): String =
        tidyNote(said.trim().replace(if (Lang.isGerman(ctx)) NOTE_LEAD_DE else NOTE_LEAD_EN, ""))

    /**
     * [p] as a birthday, as said or typed in the birthdays tab: its day every year, all day long, with a
     * title that names the day ("Ronny" becomes "Geburtstag Ronny"). Null without a day or without whose.
     */
    fun asBirthday(ctx: Context, p: Parsed): Parsed? {
        val day = p.start?.toLocalDate() ?: return null
        val name = Yearly.tidy(p.title).trim(' ', ',', '.', ':', ';', '-')
        // Only a day was said: the rules call it "Termin", which says nothing about whose it is.
        if (name.isEmpty() || name.lowercase() in PLACEHOLDER_TITLES) return null
        return Parsed(Kind.APPOINTMENT, birthdayTitle(ctx, name), day.atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1))
    }

    // What the rules call an entry with nothing but its day and time ("14. Februar").
    private val PLACEHOLDER_TITLES = setOf("termin", "erinnerung", "appointment", "reminder")

    /** [name] as the title of a birthday: as it is when it names the day already, else "Geburtstag Ronny". */
    fun birthdayTitle(ctx: Context, name: String): String =
        if (Yearly.mentionsDay(name)) name else Lang.context(ctx).getString(R.string.birthday_of, name)

    /** A birthday said in the birthdays tab ("Ronny 14. Februar"); null when no day or no name was understood. */
    fun saveBirthday(ctx: Context, said: String): Entry? {
        val p = asBirthday(ctx, sort(ctx, said)) ?: return null
        return save(ctx, p, said)
    }

    /** [e], a single day, as a birthday from now on: every year, and in the birthdays tab. */
    fun makeBirthday(ctx: Context, e: Entry): Entry =
        edit(ctx, e, birthdayTitle(ctx, Yearly.tidy(e.title)), null, null, e.note, Repeat(RepeatUnit.YEAR, 1))

    /** A note said as one (the notes widget): the words as they are, no day or time read into them. */
    fun saveNote(ctx: Context, said: String): Entry? {
        val text = noteText(ctx, said).ifEmpty { return null }
        return save(ctx, Parsed(Kind.NOTE, text, null, null, false), said)
    }

    /**
     * Adds [text] to the note of [e] on a new line, e.g. what to bring to an appointment. The calendar
     * entry shows it too; date, alarms and everything else stay as they are.
     */
    fun addNote(ctx: Context, e: Entry, text: String): Entry {
        val note = listOfNotNull(e.note?.takeIf { it.isNotBlank() }, tidyNote(text).takeIf { it.isNotEmpty() }).joinToString("\n")
        val saved = e.copy(note = note.ifEmpty { null })
        Db(ctx).replace(saved)
        updateCalendarDescription(ctx, saved)
        Glance.refresh(ctx)
        return saved
    }

    /** A note that was spoken on its own goes with [target] instead, and is gone as an entry of its own. */
    fun attachNote(ctx: Context, note: Entry, target: Entry): Entry {
        val text = listOfNotNull(note.title, note.note).joinToString("\n")
        val saved = addNote(ctx, target, text)
        remove(ctx, note)
        return saved
    }

    /** Puts [current] back the way [before] was (the "Undo" of a change). */
    fun restore(ctx: Context, current: Entry, before: Entry): Entry = rewrite(ctx, current, before.copy(id = current.id))

    /** Replaces [current] with [target] under the same id, with a fresh calendar entry and alarms. */
    private fun rewrite(ctx: Context, current: Entry, target: Entry): Entry {
        Scheduler.cancel(ctx, current.id)
        deleteCalendarEvent(ctx, current.calendarEventId)
        // A copy of an appointment from the phone's calendar never goes back into it.
        val calId = if (target.kind == Kind.APPOINTMENT && target.start != null && target.source == null) {
            insertCalendarEvent(ctx, parsed(target), description(target.raw, target.note))
        } else {
            null
        }
        val saved = target.copy(id = current.id, calendarEventId = calId)
        Db(ctx).replace(saved)
        Scheduler.schedule(ctx, saved)
        Glance.refresh(ctx)
        return saved
    }

    private fun parsed(e: Entry): Parsed {
        val zone = ZoneId.systemDefault()
        fun local(ms: Long?) = ms?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone) }
        return Parsed(e.kind, e.title, local(e.start), local(e.end), e.allDay, e.repeat)
    }

    /** How many entries Merks has put into the phone's calendar. */
    fun inCalendar(ctx: Context): Int = Db(ctx).all().count { it.calendarEventId != null }

    /** How many appointments are only in the app, e.g. from the time Merks was the calendar. */
    fun onlyInApp(ctx: Context): Int =
        Db(ctx).all().count { it.kind == Kind.APPOINTMENT && it.start != null && it.calendarEventId == null && it.source == null }

    /**
     * Takes what Merks put into the phone's calendar out of it again, when Merks becomes the calendar:
     * otherwise the calendar app would remind as well. In the app everything stays as it was.
     */
    fun leaveCalendar(ctx: Context): Int {
        if (!hasCalendarPermission(ctx)) return 0
        val db = Db(ctx)
        var n = 0
        for (e in db.all()) {
            val id = e.calendarEventId ?: continue
            deleteCalendarEvent(ctx, id)
            db.replace(e.copy(calendarEventId = null))
            n++
        }
        return n
    }

    /**
     * "Für andere Apps sichtbar" on: Merks's own calendar on the phone, with the appointments that are
     * only in the app. How many went there, or -1 when the phone does not allow the calendar.
     */
    fun showToOthers(ctx: Context): Int {
        if (!hasCalendarPermission(ctx) || MerksCalendar.make(ctx) == null) return -1
        return joinCalendar(ctx)
    }

    /** Off again: the calendar goes with what is in it. In the app everything stays as it was. */
    fun hideFromOthers(ctx: Context) {
        MerksCalendar.remove(ctx)
        forgetMissingEvents(ctx)
    }

    /**
     * Entries whose calendar entry is gone (its calendar was removed, e.g. with the "Merks" account in
     * the phone's settings) no longer point to it, so they can go into a calendar again.
     */
    fun forgetMissingEvents(ctx: Context) {
        if (!hasCalendarPermission(ctx)) return
        val db = Db(ctx)
        val linked = db.all().filter { it.calendarEventId != null }
        val there = MerksCalendar.existing(ctx, linked.map { it.calendarEventId!! })
        for (e in linked) if (e.calendarEventId !in there) db.replace(e.copy(calendarEventId = null))
    }

    /** Puts the appointments that are only in the app into the phone's calendar, as when they were entered. */
    fun joinCalendar(ctx: Context): Int {
        val db = Db(ctx)
        var n = 0
        for (e in db.all()) {
            // What was taken over from a calendar is there already.
            if (e.kind != Kind.APPOINTMENT || e.start == null || e.calendarEventId != null || e.source != null) continue
            val calId = insertCalendarEvent(ctx, parsed(e), description(e.raw, e.note)) ?: continue
            db.replace(e.copy(calendarEventId = calId))
            n++
        }
        return n
    }

    /** What the calendar entry says below its title: the note first, then what was said. */
    private fun description(raw: String, note: String?): String =
        listOfNotNull(note?.takeIf { it.isNotBlank() }, raw).joinToString("\n\n")

    private fun updateCalendarDescription(ctx: Context, e: Entry) {
        val id = e.calendarEventId ?: return
        if (!hasCalendarPermission(ctx)) return
        try {
            ctx.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                ContentValues().apply { put(CalendarContract.Events.DESCRIPTION, description(e.raw, e.note)) },
                null, null,
            )
        } catch (ex: Exception) {
            // The calendar entry may be gone; the note is kept in the app all the same.
        }
    }

    private fun deleteCalendarEvent(ctx: Context, id: Long?) {
        if (id == null || !hasCalendarPermission(ctx)) return
        try {
            ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null)
        } catch (ex: Exception) {
            // Calendar entry may already be gone.
        }
    }

    fun hasCalendarPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun findCalendar(ctx: Context): Long? {
        val cols = arrayOf(CalendarContract.Calendars._ID)
        // Merks's own calendar is only for "Merks als Kalender".
        val where = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=? AND ${CalendarContract.Calendars.VISIBLE}=1 AND " +
            "(${CalendarContract.Calendars.ACCOUNT_TYPE} IS NULL OR ${CalendarContract.Calendars.ACCOUNT_TYPE}!=?)"
        val args = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString(), MerksCalendar.ACCOUNT_TYPE)
        val order = "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars._ID} ASC"
        ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, cols, where, args, order)?.use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return null
    }

    /** The rule the calendar keeps a series by; a series with a last day ends with it ([allDay]: as a date). */
    fun rrule(r: Repeat, allDay: Boolean = false, zone: ZoneId = ZoneId.systemDefault()): String {
        val rule = if (r.unit == RepeatUnit.WORKDAY) {
            "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
        } else {
            val freq = when (r.unit) {
                RepeatUnit.DAY -> "DAILY"
                RepeatUnit.WEEK -> "WEEKLY"
                RepeatUnit.MONTH -> "MONTHLY"
                RepeatUnit.YEAR -> "YEARLY"
                RepeatUnit.WORKDAY -> "WEEKLY"
            }
            if (r.every > 1) "FREQ=$freq;INTERVAL=${r.every}" else "FREQ=$freq"
        }
        val until = r.until ?: return rule
        val end = if (allDay) {
            until.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
        } else {
            until.atTime(23, 59, 59).atZone(zone).withZoneSameInstant(ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))
        }
        return "$rule;UNTIL=$end"
    }

    /**
     * Which calendar appointments go into: the phone's main one, or with "Merks als Kalender" and "Für
     * andere Apps sichtbar" Merks's own (true); none with "Merks als Kalender" alone.
     */
    private fun targetCalendar(ctx: Context): Pair<Long, Boolean>? {
        if (!hasCalendarPermission(ctx)) return null
        if (Prefs.ownCalendar(ctx)) return if (Prefs.showToOthers(ctx)) MerksCalendar.find(ctx)?.let { it to true } else null
        return findCalendar(ctx)?.let { it to false }
    }

    private fun insertCalendarEvent(ctx: Context, p: Parsed, description: String): Long? {
        return try {
            val (calendar, own) = targetCalendar(ctx) ?: return null
            val start = p.start!!
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendar)
                put(CalendarContract.Events.TITLE, p.title)
                put(CalendarContract.Events.DESCRIPTION, description)
                val startMillis: Long
                val length: Duration
                if (p.allDay) {
                    put(CalendarContract.Events.ALL_DAY, 1)
                    put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                    startMillis = start.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
                    // Several days ("vom 20. bis 23. Dezember"): the end is the last day.
                    val days = p.end?.let { ChronoUnit.DAYS.between(start.toLocalDate(), it.toLocalDate()) + 1 } ?: 1
                    length = Duration.ofDays(days.coerceIn(1, 366))
                } else {
                    val end = p.end?.takeIf { it.isAfter(start) } ?: start.plusHours(1)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                    startMillis = start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    length = Duration.between(start, end)
                }
                put(CalendarContract.Events.DTSTART, startMillis)
                if (p.repeat != null) {
                    // The calendar wants a duration instead of an end for a series.
                    put(CalendarContract.Events.RRULE, rrule(p.repeat, p.allDay))
                    put(CalendarContract.Events.DURATION, if (p.allDay) "P${length.toDays()}D" else "PT${length.seconds}S")
                } else {
                    put(CalendarContract.Events.DTEND, startMillis + length.toMillis())
                }
            }
            val uri = if (own) MerksCalendar.asOwner(CalendarContract.Events.CONTENT_URI) else CalendarContract.Events.CONTENT_URI
            ctx.contentResolver.insert(uri, values)?.lastPathSegment?.toLongOrNull()
        } catch (e: Exception) {
            null
        }
    }
}

/** An entry as text, for the one remembered version before a change. */
object EntryJson {
    fun write(e: Entry): String = org.json.JSONObject().apply {
        put("id", e.id)
        put("kind", e.kind.name)
        put("title", e.title)
        put("raw", e.raw)
        e.start?.let { put("start", it) }
        e.end?.let { put("end", it) }
        put("allDay", e.allDay)
        put("created", e.created)
        put("done", e.done)
        e.snooze?.let { put("snooze", it) }
        e.repeat?.let { r ->
            put("repeatUnit", r.unit.name)
            put("repeatEvery", r.every)
            r.until?.let { put("repeatUntil", it.toString()) }
        }
        e.note?.let { put("note", it) }
        e.source?.let { put("source", it) }
    }.toString()

    fun read(json: String): Entry? = try {
        val o = org.json.JSONObject(json)
        fun long(k: String): Long? = if (o.has(k)) o.getLong(k) else null
        Entry(
            id = o.getLong("id"),
            kind = Kind.valueOf(o.getString("kind")),
            title = o.getString("title"),
            raw = o.getString("raw"),
            start = long("start"),
            end = long("end"),
            allDay = o.getBoolean("allDay"),
            calendarEventId = null,
            created = o.getLong("created"),
            done = o.optBoolean("done"),
            snooze = long("snooze"),
            repeat = if (o.has("repeatUnit")) {
                Repeat(
                    RepeatUnit.valueOf(o.getString("repeatUnit")), o.getInt("repeatEvery"),
                    if (o.has("repeatUntil")) LocalDate.parse(o.getString("repeatUntil")) else null,
                )
            } else {
                null
            },
            note = if (o.has("note")) o.getString("note") else null,
            source = if (o.has("source")) o.getString("source") else null,
        )
    } catch (e: Exception) {
        null
    }
}
