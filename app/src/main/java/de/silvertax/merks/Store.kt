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
import de.silvertax.merks.parse.Several
import de.silvertax.merks.parse.SpokenChange
import de.silvertax.merks.parse.Wording
import de.silvertax.merks.parse.Yearly
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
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

    private class Helper(app: Context) : SQLiteOpenHelper(app, "merks.db", null, 6) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, raw TEXT, " +
                    "start INTEGER, end_ INTEGER, all_day INTEGER, cal_id INTEGER, created INTEGER)",
            )
            addVersion2Columns(db)
            addVersion3Columns(db)
            addVersion4Columns(db)
            addVersion5Columns(db)
            addVersion6Columns(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) addVersion2Columns(db)
            if (oldVersion < 3) addVersion3Columns(db)
            if (oldVersion < 4) addVersion4Columns(db)
            if (oldVersion < 5) addVersion5Columns(db)
            if (oldVersion < 6) addVersion6Columns(db)
        }

        /** The year of birth on a birthday. */
        private fun addVersion6Columns(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE entries ADD COLUMN born INTEGER")
        }

        /** Reminder times of its own, when it last reminded, how it looked in the phone's calendar, dates left out. */
        private fun addVersion5Columns(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE entries ADD COLUMN remind TEXT")
            db.execSQL("ALTER TABLE entries ADD COLUMN reminded INTEGER")
            db.execSQL("ALTER TABLE entries ADD COLUMN cal_state TEXT")
            db.execSQL("ALTER TABLE entries ADD COLUMN without TEXT")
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

    private fun values(e: Entry) = ContentValues().apply {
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
        put("remind", e.remind?.joinToString(","))
        put("reminded", e.reminded)
        put("cal_state", e.calendarState)
        put("without", e.without.joinToString(",").ifEmpty { null })
        put("born", e.born)
    }

    fun insert(e: Entry): Long = writableDatabase.insert("entries", null, values(e))

    /** Writes all fields of [e] into its existing row. */
    fun replace(e: Entry) {
        writableDatabase.update("entries", values(e), "id=?", arrayOf(e.id.toString()))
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

    fun setReminded(id: Long, at: Long) = update(id, ContentValues().apply { put("reminded", at) })

    fun setBorn(id: Long, year: Int) = update(id, ContentValues().apply { put("born", year) })

    /** Which entry of the phone's calendar belongs to it (none: null), and how that looked when last read. */
    fun setCalendar(id: Long, event: Long?, state: String?) =
        update(id, ContentValues().apply { put("cal_id", event); put("cal_state", state) })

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
                    remind = c.getString(col("remind"))?.let { readRemind(it) },
                    reminded = long("reminded"),
                    calendarState = c.getString(col("cal_state")),
                    without = c.getString(col("without"))?.let { readDays(it) }.orEmpty(),
                    born = long("born")?.toInt(),
                )
            }
        }
        return out
    }

    companion object {
        /** "120,-1": the times as numbers; "" is none at all. */
        fun readRemind(text: String): List<Int> = text.split(',').mapNotNull { it.trim().toIntOrNull() }

        fun readDays(text: String): List<Long> = text.split(',').mapNotNull { it.trim().toLongOrNull() }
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

    /** When appointments remind. Until chosen, what the former "evening before" switch said. */
    fun leads(ctx: Context): Set<Lead> = Lead.parse(p(ctx).getString("leads", null))
        ?: if (p(ctx).getBoolean("eve_before", true)) Lead.DEFAULT else setOf(Lead.HOUR)

    /** The birthdays keep the times they had until now: they have a setting of their own. */
    fun setLeads(ctx: Context, leads: Set<Lead>) {
        val birthdays = birthdayLeads(ctx)
        p(ctx).edit().putString("leads", Lead.write(leads)).putString("birthday_leads", birthdays.joinToString(",")).apply()
    }

    /**
     * When birthdays remind, in the numbers of [Lead.code]. Until chosen, what the times for appointments come
     * to on a whole day: so it was before birthdays had times of their own.
     */
    fun birthdayLeads(ctx: Context): List<Int> =
        p(ctx).getString("birthday_leads", null)?.let { Db.readRemind(it) } ?: Reminding.wholeDay(leads(ctx).map { it.code })

    fun setBirthdayLeads(ctx: Context, times: List<Int>) = p(ctx).edit().putString("birthday_leads", times.joinToString(",")).apply()

    /** The time of day at which birthdays remind. */
    fun birthdayTime(ctx: Context): LocalTime =
        LocalTime.MIDNIGHT.plusMinutes(p(ctx).getInt("birthday_time", Reminding.MORNING.hour * 60).coerceIn(0, 24 * 60 - 1).toLong())

    fun setBirthdayTime(ctx: Context, at: LocalTime) = p(ctx).edit().putInt("birthday_time", at.hour * 60 + at.minute).apply()

    /** When entries without times of their own remind. */
    fun reminding(ctx: Context) = Reminding(leads(ctx).map { it.code }, birthdayLeads(ctx), birthdayTime(ctx))

    /** "Merks als Kalender": appointments stay in the app, the phone's calendar gets none. */
    fun ownCalendar(ctx: Context): Boolean = p(ctx).getBoolean("own_calendar", false)
    fun setOwnCalendar(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("own_calendar", on).apply()

    /** With [ownCalendar]: the appointments in a calendar "Merks" on the phone, for other apps to read. */
    fun showToOthers(ctx: Context): Boolean = p(ctx).getBoolean("show_to_others", false)
    fun setShowToOthers(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("show_to_others", on).apply()

    /** "" follows the phone, otherwise "de" or "en". */
    fun lang(ctx: Context): String = p(ctx).getString("lang", "")!!
    fun setLang(ctx: Context, lang: String) = p(ctx).edit().putString("lang", lang).apply()

    /**
     * The key lies in a file of its own, which Android's backup in the cloud leaves out (see
     * res/xml/backup_rules.xml); from before that, it is moved there once.
     */
    fun apiKey(ctx: Context): String {
        val own = secret(ctx)
        p(ctx).getString("api_key", null)?.let { old ->
            if (!own.contains("api_key")) own.edit().putString("api_key", old).apply()
            p(ctx).edit().remove("api_key").apply()
        }
        return own.getString("api_key", "")!!.trim()
    }
    fun setApiKey(ctx: Context, key: String) {
        p(ctx).edit().remove("api_key").apply()
        secret(ctx).edit().putString("api_key", key.trim()).apply()
    }
    private fun secret(ctx: Context) = ctx.getSharedPreferences("secret", Context.MODE_PRIVATE)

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

    /** How entries looked before the last change to them, so "Undo" can bring them back: those of one change at a time. */
    fun rememberBefore(ctx: Context, e: Entry) = rememberBefore(ctx, listOf(e))

    fun rememberBefore(ctx: Context, entries: List<Entry>) =
        p(ctx).edit().putString("before", org.json.JSONArray(entries.map { org.json.JSONObject(EntryJson.write(it)) }).toString()).apply()

    private fun before(ctx: Context): List<Entry> {
        val json = p(ctx).getString("before", null) ?: return emptyList()
        return try {
            // One alone, as versions before this one kept it.
            if (json.startsWith("{")) listOf(json) else org.json.JSONArray(json).let { a -> (0 until a.length()).map { a.getJSONObject(it).toString() } }
        } catch (e: org.json.JSONException) {
            emptyList()
        }.mapNotNull { EntryJson.read(it) }
    }

    /** Whether the last change was to entry [id], among others maybe, and can be taken back. */
    fun hasBefore(ctx: Context, id: Long): Boolean = before(ctx).any { it.id == id }

    /** The remembered version of entry [id], if the last change was to that entry; it is forgotten then. */
    fun takeBefore(ctx: Context, id: Long): Entry? {
        val all = before(ctx)
        val e = all.find { it.id == id } ?: return null
        if (all.size > 1) rememberBefore(ctx, all - e) else forgetBefore(ctx)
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

    /**
     * From when on missed reminders are made up for (see Scheduler.catchUp): the first start of a version
     * that does so, else all reminders of the past weeks would ring at once after that update.
     */
    fun remindersSince(ctx: Context, now: Long): Long {
        val at = p(ctx).getLong("reminders_since", 0L)
        if (at in 1..now) return at
        p(ctx).edit().putLong("reminders_since", now).apply()
        return now
    }

    /** "Later" on the notice that reminders cannot be shown: it stays away for a week. */
    fun reminderTroubleLater(ctx: Context, now: Long): Boolean = now - p(ctx).getLong("remind_later", 0L) in 0 until 7 * 24 * 60 * 60 * 1000L
    fun setReminderTroubleLater(ctx: Context, at: Long) = p(ctx).edit().putLong("remind_later", at).apply()

    /** The time zone the phone was in when the entries were last looked after (see Store.followZone). */
    fun zone(ctx: Context): String? = p(ctx).getString("zone", null)
    fun setZone(ctx: Context, zone: String) = p(ctx).edit().putString("zone", zone).apply()

    /** Until when links to appointments in the calendar of a new phone are looked for (see Links). */
    fun searchLinks(ctx: Context): Long = p(ctx).getLong("search_links", 0L)
    fun setSearchLinks(ctx: Context, until: Long) = p(ctx).edit().putLong("search_links", until).apply()

    /** Entries came from a backup: their links to the phone's calendar are checked before they are used. */
    fun checkLinks(ctx: Context): Boolean = p(ctx).getBoolean("check_links", false)
    fun setCheckLinks(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("check_links", on).apply()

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

    /** [text] read with the built-in rules only, as it is typed or spoken: quick and without the internet. */
    fun readByRules(ctx: Context, text: String, now: LocalDateTime = LocalDateTime.now()): Parsed =
        if (Lang.isGerman(ctx)) RuleParser.parse(text, now) else RuleParserEn.parse(text, now)

    /**
     * The same, for a text that may name several appointments at once ("morgen um 10 Zahnarzt und um 12 Friseur").
     * [on]: a day chosen in the calendar, for what names none.
     */
    fun readAllByRules(ctx: Context, text: String, now: LocalDateTime = LocalDateTime.now(), on: LocalDate? = null): List<Parsed> =
        Several.read(text, now, english = !Lang.isGerman(ctx), on = on).map { born(ctx, it, now) }

    /**
     * A name with a day of years ago ("Ronny 14. Februar 1985") is no appointment but a birthday: from
     * then on every year; and so is one said to be born in a year ("Opa Karl 5. Mai, 1944 geboren"). What has
     * a time, an end or a rhythm, or is no short name, stays as it is.
     */
    private fun born(ctx: Context, p: Parsed, now: LocalDateTime): Parsed {
        val start = p.start ?: return p
        // Not "Klassentreffen Jahrgang 1964": that is a birthday only among the birthdays.
        val said = Yearly.birth(p.title)?.takeIf { it.year != null && Regex("geb|birth|born", RegexOption.IGNORE_CASE).containsMatchIn(p.title) }
        val old = start.year <= now.year - 3 && start.year >= 1900
        if ((!old && said == null) || !p.allDay || p.repeat != null || p.end != null || p.kind == Kind.NOTE) return p
        val name = Yearly.whose(Yearly.tidy(said?.rest ?: p.title))
        if (name.split(' ').size > 4 || name.any { it.isDigit() }) return p
        return asBirthday(ctx, p) ?: p
    }

    /** Letters and digits only, so "Dr. Neupert" and "Dr Neupert" are the same. */
    private fun plain(title: String) = title.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Whether [p] is among [all] already, from the same letter photographed before or entered by hand: the
     * same day, or time, under the same name. A series counts with its date there.
     */
    fun isKnown(p: Parsed, all: List<Entry>, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val start = p.start ?: return false
        val title = plain(p.title)
        if (title.isEmpty()) return false
        val at = start.atZone(zone).toInstant().toEpochMilli()
        return all.any { e ->
            e.start != null && e.kind != Kind.NOTE && plain(e.title) == title && when {
                // A birthday is the same one, whatever year it was first written with.
                p.repeat?.unit == RepeatUnit.YEAR && e.repeat?.unit == RepeatUnit.YEAR ->
                    MonthDay.from(java.time.Instant.ofEpochMilli(e.start).atZone(zone)) == MonthDay.from(start) &&
                        // Unless it brings the year of birth, which was missing.
                        !(isBirthday(p) && (bornIn(p) ?: 0) > 0 && Plan.hasAge(e) && Plan.birthYear(e, zone) == null)
                p.allDay != e.allDay -> false
                else -> Plan.starts(e, zone).takeWhile { it <= at }.lastOrNull() == at
            }
        }
    }

    /** "Gleichzeitig: …" when [e] overlaps another appointment with a time, else null. */
    fun overlapWarning(ctx: Context, e: Entry, all: List<Entry> = Db(ctx).all()): String? =
        Format.overlap(ctx, Plan.overlaps(e, all, ZoneId.systemDefault()))

    /** The first of what [text] says, where only one thing is wanted (see [sortAll]). */
    fun sort(ctx: Context, text: String): Parsed = sortAll(ctx, text).first()

    /**
     * Sorts the spoken text, which may name several appointments at once: with the AI when a key is set
     * and the request works, with the built-in rules otherwise. Never empty. [on]: a day chosen in the
     * calendar, for what names none.
     */
    fun sortAll(ctx: Context, text: String, on: LocalDate? = null): List<Parsed> {
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        // A birthday the AI left single still comes back every year, as with the built-in rules.
        askAi(ctx) { key, model -> AiParser.parse(key, model, text, now, zone, on) }?.all?.takeIf { it.isNotEmpty() }
            ?.let { found -> return withYearsSaid(ctx, found.map { Yearly.apply(it, timeSaid = !it.allDay) }, text, ::isBirthday) }
        return readAllByRules(ctx, text, now, on)
    }

    /**
     * What to point out about [e] as it is saved: that its time is over already, that it cannot remind
     * without one, or another appointment at the same time.
     */
    fun warning(ctx: Context, e: Entry, all: List<Entry> = Db(ctx).all(), now: Long = System.currentTimeMillis()): String? =
        when {
            // "Erinnere mich an …" without a day or time: said, rather than waited for in vain.
            e.kind == Kind.NOTE -> Lang.context(ctx).getString(R.string.warn_no_time).takeIf { asksToRemind(ctx, e.raw) }
            Plan.isOver(e, now, ZoneId.systemDefault()) -> Lang.context(ctx).getString(R.string.warn_past)
            else -> overlapWarning(ctx, e, all)
        }

    private fun asksToRemind(ctx: Context, said: String): Boolean =
        if (Lang.isGerman(ctx)) RuleParser.asksToRemind(said) else RuleParserEn.asksToRemind(said)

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

    /** What is to be saved: read as [parsed] from [raw], with a [note], a series without the dates in [without]. */
    class New(val parsed: Parsed, val raw: String, val note: String? = null, val without: List<LocalDate> = emptyList())

    /** Saves the entry, puts appointments into the phone calendar and schedules the reminder. */
    fun save(ctx: Context, p: Parsed, raw: String, note: String? = null): Entry = saveAll(ctx, listOf(New(p, raw, note))).single()

    /**
     * The same for several at once, e.g. the hundred dates of a calendar file: written together, and the widgets
     * are told once. A birthday that is there already is not made a second time: it only gains what is new, the
     * year of birth or a note ("Undo" is [takeBack]).
     */
    fun saveAll(ctx: Context, items: List<New>): List<Entry> {
        val db = Db(ctx)
        val birthdays = if (items.any { isBirthday(it.parsed) }) db.all().filter { Plan.hasAge(it) } else emptyList()
        val there = items.map { new -> if (isBirthday(new.parsed)) sameBirthday(new.parsed, birthdays) else null }
        val made = addAll(ctx, items.filterIndexed { i, _ -> there[i] == null }).iterator()
        if (there.any { it != null }) Prefs.rememberBefore(ctx, there.filterNotNull().distinctBy { it.id })
        return items.mapIndexed { i, new -> there[i]?.let { gain(ctx, it, new) } ?: made.next() }.distinctBy { it.id }
    }

    /** Whether [p] is the day someone was born, coming back every year. */
    private fun isBirthday(p: Parsed): Boolean =
        p.start != null && p.repeat?.unit == RepeatUnit.YEAR && p.repeat.every == 1 && (p.allDay || p.kind == Kind.REMINDER) && Yearly.isBirthday(p.title)

    /** The one among the [birthdays] that [p] is about: of the same person, on the same day. */
    private fun sameBirthday(p: Parsed, birthdays: List<Entry>): Entry? {
        val zone = ZoneId.systemDefault()
        val who = Yearly.person(p.title).ifEmpty { return null }
        val day = MonthDay.from(p.start!!)
        return birthdays.find { e -> MonthDay.from(java.time.Instant.ofEpochMilli(e.start!!).atZone(zone)) == day && Yearly.person(e.title) == who }
    }

    /** The birthday [e] with what [new] says beyond it. */
    private fun gain(ctx: Context, e: Entry, new: New): Entry {
        val born = bornIn(new.parsed)?.takeIf { it > 0 && it != Plan.birthYear(e, ZoneId.systemDefault()) }
        val more = new.note?.trim()?.takeIf { it.isNotEmpty() && it !in e.note.orEmpty() }
        val known = if (born == null) e else setBorn(ctx, e, born)
        return if (more == null) known else addNote(ctx, known, more)
    }

    /**
     * The year of birth that [p], a birthday, brings along: as entered, else that of its day when it lies in the
     * past, since such a day is only read from words with a year in them. Null when there is none.
     */
    private fun bornIn(p: Parsed): Int? = p.born ?: p.start?.toLocalDate()?.takeIf { it.isBefore(LocalDate.now()) }?.year

    private fun addAll(ctx: Context, items: List<New>): List<Entry> {
        val zone = ZoneId.systemDefault()
        fun ms(t: LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        val db = Db(ctx)
        val drafts = items.map { new ->
            // A calendar may begin the series of a birthday in any year.
            val birthday = isBirthday(new.parsed) && !new.raw.startsWith(CALENDAR_MARK)
            val p = if (birthday) withYears(new.parsed) else new.parsed
            val note = new.note?.trim()?.takeIf { it.isNotEmpty() }
            val dated = p.start != null
            val calId = if (p.kind == Kind.APPOINTMENT && dated) insertCalendarEvent(ctx, p, description(new.raw, note)) else null
            val draft = Entry(
                0, p.kind, p.title, new.raw, ms(p.start), ms(p.end), p.allDay, calId, System.currentTimeMillis(),
                repeat = p.repeat.takeIf { dated }, note = note, remind = p.remind.takeIf { dated },
                without = new.without.takeIf { p.repeat != null }.orEmpty().map { it.toEpochDay() }.sorted(),
                born = p.born.takeIf { birthday },
            )
            for (day in draft.without) cancelDate(ctx, draft, LocalDate.ofEpochDay(day))
            draft
        }
        val states = CalendarSync.states(ctx, drafts.mapNotNull { it.calendarEventId })
        val saved = db.batch { drafts.map { d -> d.copy(calendarState = states[d.calendarEventId]).let { it.copy(id = db.insert(it)) } } }
        for (e in saved) Scheduler.schedule(ctx, e)
        Glance.refresh(ctx)
        if (saved.any { it.calendarEventId != null }) CalendarWatch.start(ctx)
        return saved
    }

    /** The birthday [p] with its year of birth, if there is one, and beginning where its series does (see [firstBirthday]). */
    private fun withYears(p: Parsed): Parsed {
        val born = bornIn(p)?.takeIf { it > 0 }
        val at = p.start!!
        return p.copy(start = firstBirthday(at.toLocalDate(), born).atTime(at.toLocalTime()), born = born ?: 0)
    }

    /**
     * The first date of the series of a birthday on the day and month of [day]: the day of birth when the year
     * is known ([born]), else the next one. One on 29 February begins in a leap year that was: from the next one
     * on, the years until then would have none.
     */
    private fun firstBirthday(day: LocalDate, born: Int?): LocalDate {
        val date = MonthDay.from(day)
        val today = LocalDate.now()
        return when {
            born != null -> date.atYear(born)
            date == LEAP_DAY -> date.atYear(generateSequence(today.year) { it - 1 }.first { date.isValidYear(it) && !date.atYear(it).isAfter(today) })
            else -> nextDate(day)
        }
    }

    private val LEAP_DAY = MonthDay.of(2, 29)

    /** The day and month of [day] the next time they come, today included. */
    fun nextDate(day: LocalDate): LocalDate {
        val today = LocalDate.now()
        val date = MonthDay.from(day)
        return date.atYear(today.year).let { if (it.isBefore(today)) date.atYear(today.year + 1) else it }
    }

    /** Whether someone whose birthday is on [day] can be born in [year]: not before 1900, nor in days to come. */
    fun canBeBorn(day: LocalDate, year: Int): Boolean =
        year in 1900..LocalDate.now().year && MonthDay.from(day).let { it.isValidYear(year) && !it.atYear(year).isAfter(LocalDate.now()) }

    /**
     * Saves appointments taken over from the phone's calendars, each with the name of its calendar.
     * They stay copies: nothing goes into a calendar, and the reminders are Merks's own.
     */
    fun takeOver(ctx: Context, items: List<Pair<Taken, String>>): List<Entry> {
        val zone = ZoneId.systemDefault()
        val db = Db(ctx)
        val now = System.currentTimeMillis()
        fun ms(t: LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        // As they look in the calendar now, so a change there later on is seen (see CalendarSync).
        val states = CalendarSync.states(ctx, items.mapNotNull { (t, _) -> CalendarSync.eventOf(t.source) })
        val saved = db.batch {
            items.map { (t, calendar) ->
                val p = t.parsed
                val draft = Entry(
                    0, p.kind, p.title, CALENDAR_MARK + calendar, ms(p.start), ms(p.end), p.allDay, null, now,
                    repeat = p.repeat, note = t.note, source = t.source, without = t.without,
                    calendarState = states[CalendarSync.eventOf(t.source)],
                )
                draft.copy(id = db.insert(draft))
            }
        }
        for (e in saved) Scheduler.schedule(ctx, e)
        Glance.refresh(ctx)
        CalendarWatch.start(ctx)
        return saved
    }

    /**
     * "Undo" of [saveAll]: what was new goes. A birthday that was there [before] is as it was; or it stays, when
     * something else was changed meanwhile, so nobody knows any more how it was.
     */
    fun takeBack(ctx: Context, entries: List<Entry>, before: Collection<Long>) {
        for (e in entries) if (e.id in before) Prefs.takeBefore(ctx, e.id)?.let { restore(ctx, e, it) }
        removeAll(ctx, entries.filter { it.id !in before })
    }

    fun remove(ctx: Context, e: Entry) = removeAll(ctx, listOf(e))

    /** Several at once, as they came with [saveAll]. */
    fun removeAll(ctx: Context, entries: List<Entry>) {
        val db = Db(ctx)
        for (e in entries) {
            Scheduler.cancel(ctx, e.id)
            deleteCalendarEvent(ctx, e)
        }
        db.batch { for (e in entries) db.delete(e.id) }
        Glance.refresh(ctx)
    }

    /** "Undo" of [remove]: [e] as it was, in the calendar too and with its reminders. */
    fun bringBack(ctx: Context, e: Entry): Entry {
        val fresh = e.copy(calendarEventId = null, calendarState = e.calendarState.takeIf { e.source != null })
        val linked = withEvent(ctx, fresh)
        val saved = linked.copy(id = Db(ctx).insert(linked))
        Scheduler.schedule(ctx, saved)
        Glance.refresh(ctx)
        return saved
    }

    /**
     * Leaves out one date of the series [e], the one on [day] ("no choir this week"): the others stay, in
     * the phone's calendar too. "Undo" is [restore] with the entry as it was.
     */
    fun leaveOut(ctx: Context, e: Entry, day: LocalDate): Entry {
        val saved = e.copy(without = (e.without + day.toEpochDay()).distinct().sorted(), snooze = null)
        cancelDate(ctx, saved, day)
        val known = saved.copy(calendarState = saved.calendarEventId?.let { CalendarSync.stateOf(ctx, it) } ?: saved.calendarState)
        Db(ctx).replace(known)
        Scheduler.dismiss(ctx, e.id)
        Scheduler.schedule(ctx, known)
        Glance.refresh(ctx)
        return known
    }

    /**
     * After a journey, or any change of the phone's time zone: a whole day stays the day it was, and a
     * reminder rings at the same time on the clock. (An appointment is at its moment, as in the calendar.)
     * Kept as moments in time, they would otherwise slip: a birthday to the day before, in a zone further
     * west. Returns whether the zone had changed.
     */
    @Synchronized
    fun followZone(ctx: Context): Boolean {
        val zone = ZoneId.systemDefault()
        val before = Prefs.zone(ctx)
        if (before == zone.id) return false
        val old = before?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        if (old != null) {
            val db = Db(ctx)
            db.batch { for (e in db.all()) moveZone(e, old, zone)?.let { db.replace(it) } }
        }
        Prefs.setZone(ctx, zone.id)
        return old != null
    }

    /** [e] with the clock times it had in [from], now in [to]; null when it stays as it is. */
    fun moveZone(e: Entry, from: ZoneId, to: ZoneId): Entry? {
        if (e.start == null || !(e.allDay || e.kind == Kind.REMINDER)) return null
        fun moved(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(from).toLocalDateTime().atZone(to).toInstant().toEpochMilli()
        val after = e.copy(start = moved(e.start), end = e.end?.let { moved(it) })
        return after.takeIf { it != e }
    }

    /**
     * What is over leaves the app by itself, so the list shows only what is still to come: a single
     * appointment after its time, a reminder once ticked off (or not touched for a day), a series after its
     * last date. Appointments stay in the phone's calendar, if they went there: that is where the past
     * belongs. Notes and endless series stay.
     */
    fun clearPast(ctx: Context, now: Long = System.currentTimeMillis()): Int {
        val db = Db(ctx)
        val zone = ZoneId.systemDefault()
        val past = db.all().filter { Plan.isPast(it, now, zone) }
        if (past.isEmpty()) return 0
        val since = Prefs.remindersSince(ctx, now)
        val reminding = Prefs.reminding(ctx)
        // A reminder that came due while the phone was off was never seen: it is shown now, and stays a while.
        val (late, over) = past.partition { Plan.missed(it, now, reminding, zone, since) != null }
        for (e in late) Scheduler.ring(ctx, e.id, Plan.missed(e, now, reminding, zone, since)!!, now)
        for (e in over) {
            Scheduler.cancel(ctx, e.id)
            db.delete(e.id)
        }
        Glance.refresh(ctx)
        return over.size
    }

    /** Whether the series [e] has a date on [day]. */
    private fun hasDate(e: Entry, day: LocalDate): Boolean {
        val zone = ZoneId.systemDefault()
        return Plan.starts(e, zone).map { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.takeWhile { !it.isAfter(day) }.any { it == day }
    }

    /** [e] as it is at its current date: a series at its next one, or the last one when it is over. */
    fun current(e: Entry, now: Long = System.currentTimeMillis()): Parsed {
        val zone = ZoneId.systemDefault()
        fun local(ms: Long?) = ms?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone) }
        val start = e.start?.let { Plan.currentStart(e, now, zone) ?: it }
        val end = if (e.start != null && start != null) e.end?.let { it - e.start + start } else null
        return Parsed(e.kind, e.title, local(start), local(end), e.allDay, e.repeat, e.remind)
    }

    /**
     * A change said by voice, done: the entry after it, and whether only its note changed. [removed]: it
     * was to be deleted, and is; [leftOut]: one date of the series was left out, the one on that day.
     */
    class Changed(val entry: Entry, val noteOnly: Boolean, val added: String?, val removed: Boolean = false, val leftOut: LocalDate? = null)

    /**
     * Changes [old] the way [said] says: another day or time, another name, something for the note, how
     * often it comes back, another kind. With the AI when there is a key, else with the built-in rules.
     * The version before is remembered for "Undo". Null when the words change nothing.
     */
    fun changeBySpeech(ctx: Context, old: Entry, said: String): Changed? {
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        birthSaid(old, said)?.let { year ->
            Prefs.rememberBefore(ctx, old)
            return Changed(setBorn(ctx, old, year), noteOnly = false, added = null)
        }
        val cur = current(old)
        val ai = askAi(ctx) { key, model -> AiParser.change(key, model, cur, old.note, said, now, zone) }?.changed
        val change = ai ?: SpokenChange.read(said, cur, now, english = !Lang.isGerman(ctx)) ?: return null
        return apply(ctx, old, cur, change, said, now)
    }

    /**
     * The year of birth when [said] is about that of the birthday [e] and nothing else: "Geburtsjahr 1946", "ist
     * 1946 geboren", "1946", "wird 80". Null when it is not, or says what is known already.
     */
    fun birthSaid(e: Entry, said: String): Int? {
        if (!Plan.hasAge(e)) return null
        val birth = Yearly.birthOnly(said, e.title) ?: return null
        val zone = ZoneId.systemDefault()
        val day = java.time.Instant.ofEpochMilli(e.start!!).atZone(zone).toLocalDate()
        val year = birth.year ?: (nextDate(day).year - birth.turns!!)
        return year.takeIf { canBeBorn(day, it) && it != Plan.birthYear(e, zone) }
    }

    private fun apply(ctx: Context, old: Entry, cur: Parsed, r: SpokenChange.Result, said: String, now: LocalDateTime): Changed? {
        val zone = ZoneId.systemDefault()
        fun ms(t: LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        val note = when {
            r.clearNote -> null
            r.addNote != null -> listOfNotNull(old.note?.takeIf { it.isNotBlank() }, tidyNote(r.addNote).takeIf { it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
            else -> old.note
        }
        val p = r.entry
        if (r.remove) {
            Prefs.rememberBefore(ctx, old)
            // "Fällt aus": of a series only one date, the next or the one named; the rest goes on.
            val next = (r.day?.takeIf { hasDate(old, it) } ?: cur.start?.toLocalDate()).takeIf { r.oneDate && old.repeat != null }
            if (next != null) return Changed(leaveOut(ctx, old, next), noteOnly = false, added = null, leftOut = next)
            remove(ctx, old)
            return Changed(old, noteOnly = false, added = null, removed = true)
        }
        val moved = p.kind != cur.kind || p.start != cur.start || p.end != cur.end || p.allDay != cur.allDay || p.repeat != cur.repeat
        val renamed = p.title.trim() != old.title
        val reminds = p.remind != cur.remind
        if (!moved && !renamed && !reminds && note == old.note) return null
        Prefs.rememberBefore(ctx, old)
        if (!moved && !renamed && !reminds) {
            // Only the note: the date, the alarms and everything else stay as they are.
            val saved = old.copy(note = note)
            Db(ctx).replace(saved)
            updateCalendarDescription(ctx, saved, old.note)
            Glance.refresh(ctx)
            return Changed(saved, noteOnly = true, added = r.addNote)
        }
        val target = if (!moved) {
            // Another name or other reminders: a series keeps its first date.
            old.copy(title = p.title.trim(), raw = old.raw + " → " + said, note = note, remind = p.remind)
        } else {
            // On another day a birthday keeps the year of birth, unless one was said ("3. März 1946").
            val day = p.start?.toLocalDate()?.takeIf { Plan.hasAge(old) && p.repeat == cur.repeat }
            val born = day?.let { d -> d.year.takeIf { d.isBefore(now.toLocalDate()) } ?: Plan.birthYear(old, zone) }
            old.copy(
                kind = p.kind,
                title = p.title.trim(),
                raw = old.raw + " → " + said,
                start = ms(if (day != null) firstBirthday(day, born).atTime(p.start.toLocalTime()) else p.start),
                born = if (day != null) born ?: 0 else null,
                end = ms(p.end),
                allDay = p.allDay,
                repeat = p.repeat.takeIf { p.start != null },
                note = note,
                created = System.currentTimeMillis(),
                done = false,
                snooze = null,
                remind = p.remind.takeIf { p.start != null },
                without = emptyList(),
            )
        }
        return Changed(rewrite(ctx, old, target), noteOnly = false, added = r.addNote)
    }

    /**
     * When something ends, as set by hand: for whole days on a [lastDay]; else at a [time], on the day it begins
     * or, past midnight, the next one, unless [lastDay] says a later one.
     */
    class Until(val time: LocalTime?, val lastDay: LocalDate?)

    /**
     * A change made by typing: another text and, when [day] is given, another day and time ([time] null
     * means the whole day), how often it comes back and when it reminds. The kind stays; a note that gets
     * a date becomes an appointment. The calendar entry and the reminders follow. Its length stays,
     * unless [until] says when it ends.
     */
    fun edit(
        ctx: Context, old: Entry, title: String, day: LocalDate?, time: LocalTime?, note: String? = old.note,
        repeat: Repeat? = old.repeat, remind: List<Int>? = old.remind, until: Until? = null,
    ): Entry {
        var target = old.copy(
            title = title.trim().ifEmpty { old.title }, note = note?.trim()?.takeIf { it.isNotEmpty() },
            // Known so far from the day the series begins with, which may change now.
            born = old.born ?: Plan.birthYear(old, ZoneId.systemDefault()),
        )
        if (day != null) {
            val zone = ZoneId.systemDefault()
            // A reminder needs a time to ring at.
            val at = time ?: if (old.kind == Kind.REMINDER) LocalTime.of(9, 0) else null
            val allDay = at == null
            val start = (if (at == null) day.atStartOfDay() else day.atTime(at)).atZone(zone).toInstant().toEpochMilli()
            val end = when {
                old.kind == Kind.REMINDER -> null
                until != null -> endOf(day, at, until)?.atZone(zone)?.toInstant()?.toEpochMilli()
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
                // Dates left out belong to the series as it was.
                without = if (start == old.start && repeat == old.repeat) old.without else emptyList(),
            )
        }
        // Only what has a date can come back, and can remind.
        target = target.copy(repeat = repeat.takeIf { target.start != null }, remind = remind.takeIf { target.start != null })
        return rewrite(ctx, old, target)
    }

    /** The day on which something ends at [end] that begins on [day] at [at], unless it goes on for days: past midnight the next one. */
    fun endDay(day: LocalDate, at: LocalTime, end: LocalTime): LocalDate = if (end.isBefore(at)) day.plusDays(1) else day

    /** The end on [day] at [at] (null: the whole day) that [until] stands for; null for none. */
    fun endOf(day: LocalDate, at: LocalTime?, until: Until): LocalDateTime? {
        if (at == null) return until.lastDay?.takeIf { it.isAfter(day) }?.atStartOfDay()
        val end = until.time ?: return null
        val usual = endDay(day, at, end)
        return (until.lastDay?.takeIf { it.isAfter(usual) } ?: usual).atTime(end).takeIf { it.isAfter(day.atTime(at)) }
    }

    /** A spoken note as it is kept: without spaces around it, starting with a capital letter. */
    fun tidyNote(text: String): String = text.trim().replaceFirstChar { it.uppercase() }

    /** What a note said as one says, without "Notiz:" or "Schreib auf" in front; empty when nothing else was said. */
    fun noteText(ctx: Context, said: String): String = Wording.note(said, english = !Lang.isGerman(ctx))

    /**
     * [p] as a birthday, as said or typed in the birthdays tab: its day every year, all day long, with a
     * title that names the day ("Ronny" becomes "Geburtstag Ronny"), and from the day of birth on when its
     * year is known, also as "Jahrgang 1944" or "wird 80". Null without a day or without whose.
     */
    fun asBirthday(ctx: Context, p: Parsed): Parsed? {
        val day = p.start?.toLocalDate() ?: return null
        val today = LocalDate.now()
        val said = Yearly.birth(p.title)?.takeIf { (it.year ?: 0) <= today.year }
        val name = Yearly.whose(Yearly.tidy(said?.rest ?: p.title).trim(' ', ',', '.', ':', ';', '-'))
        // Only a day was said: the rules call it "Termin", which says nothing about whose it is.
        if (name.isEmpty() || name.lowercase() in PLACEHOLDER_TITLES) return null
        // A day in the past was said with its year. The age is the one reached the next time.
        val born = p.born ?: day.year.takeIf { day.isBefore(today) } ?: said?.let { it.year ?: nextDate(day).year - it.turns!! }
        val first = if (born != null && born > 0) MonthDay.from(day).atYear(born) else day
        return Parsed(Kind.APPOINTMENT, birthdayTitle(ctx, name), first.atStartOfDay(), null, true, Repeat(RepeatUnit.YEAR, 1), p.remind, born)
    }

    // What the rules call an entry with nothing but its day and time ("14. Februar").
    private val PLACEHOLDER_TITLES = setOf("termin", "erinnerung", "appointment", "reminder")

    /** [name] as the title of a birthday: as it is when it names the day already, else "Geburtstag Ronny". */
    fun birthdayTitle(ctx: Context, name: String): String =
        if (Yearly.mentionsDay(name)) name else Lang.context(ctx).getString(R.string.birthday_of, name)

    /** Birthdays said in the birthdays tab, one or several ("Ronny 14. Februar und Mia 3. März"); empty when no day or no name was understood. */
    fun saveBirthdays(ctx: Context, said: String): List<Entry> =
        saveAll(ctx, withYearsSaid(ctx, sortAll(ctx, said), said) { true }.mapNotNull { asBirthday(ctx, it) }.map { New(it, said) })

    /**
     * [found] by the AI, which looks ahead, with the years of birth the built-in rules read in the same [text]:
     * for the birthdays among them ([birthday]) on the same day and month.
     */
    private fun withYearsSaid(ctx: Context, found: List<Parsed>, text: String, birthday: (Parsed) -> Boolean): List<Parsed> {
        val today = LocalDate.now()
        val missing = found.filter { it.start != null && it.allDay && !it.start.toLocalDate().isBefore(today) && birthday(it) }
        if (missing.isEmpty()) return found
        val days = readAllByRules(ctx, text).mapNotNull { it.start?.toLocalDate() }.filter { it.isBefore(today) }
        return found.map { p -> if (p in missing) days.find { MonthDay.from(it) == MonthDay.from(p.start) }?.let { p.copy(start = it.atStartOfDay()) } ?: p else p }
    }

    /** The birthday [e] with its year of birth, or without one again. Its day, the calendar and the reminders stay as they are. */
    fun setBorn(ctx: Context, e: Entry, year: Int?): Entry {
        Db(ctx).setBorn(e.id, year ?: 0)
        Glance.refresh(ctx)
        return e.copy(born = year ?: 0)
    }

    /**
     * A birthday changed by hand: whose it is, the day and month of [day] (its year does not matter), the year of
     * birth ([born], null when it is not known), its note and when it reminds; one that rings at a time, at [time].
     */
    fun editBirthday(
        ctx: Context, old: Entry, title: String, day: LocalDate, born: Int?, note: String? = old.note, remind: List<Int>? = old.remind, time: LocalTime? = null,
    ): Entry {
        val name = title.trim().ifEmpty { old.title }
        val first = java.time.Instant.ofEpochMilli(old.start!!).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val at = if (old.allDay) LocalTime.MIDNIGHT else time ?: first.toLocalTime()
        val begins = firstBirthday(day, born)
        // The same day: the series stays, and with it what is in the phone's calendar. (Not one on 29 February that would only begin in a year to come.)
        val same = MonthDay.from(first) == MonthDay.from(day) && first.toLocalTime() == at && (MonthDay.from(day) != LEAP_DAY || !first.toLocalDate().isAfter(LocalDate.now()))
        val target = old.copy(
            // It stays among the birthdays also when only the name is left. From a calendar of birthdays the names are like that.
            title = if (Plan.isBirthday(old.copy(title = name))) name else birthdayTitle(ctx, name),
            note = note?.trim()?.takeIf { it.isNotEmpty() }, remind = remind, born = born ?: 0,
        )
        return rewrite(
            ctx, old,
            if (same) target else target.copy(
                start = begins.atTime(at).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), end = null,
                created = System.currentTimeMillis(), done = false, snooze = null, without = emptyList(),
            ),
        )
    }

    /** [e], a single day, as a birthday from now on: every year, and in the birthdays tab. */
    fun makeBirthday(ctx: Context, e: Entry): Entry {
        // "Oma wird 80": whose it is, and the year of birth with it.
        val said = Yearly.birth(e.title)?.let { asBirthday(ctx, current(e)) }
        val day = java.time.Instant.ofEpochMilli(e.start!!).atZone(ZoneId.systemDefault()).toLocalDate()
        return editBirthday(ctx, e.copy(repeat = Repeat(RepeatUnit.YEAR, 1), end = null), said?.title ?: birthdayTitle(ctx, Yearly.tidy(e.title)), day, said?.born)
    }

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
        updateCalendarDescription(ctx, saved, e.note)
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

    /**
     * Replaces [current] with [target] under the same id, with fresh alarms. Its appointment in the phone's
     * calendar is changed, not made anew: what was added there (a place, guests, a colour) stays.
     */
    private fun rewrite(ctx: Context, current: Entry, target: Entry): Entry {
        Scheduler.cancel(ctx, current.id)
        val same = target.copy(id = current.id, calendarEventId = current.calendarEventId, calendarState = current.calendarState)
        val saved = if (changeEvent(ctx, current, same)) {
            same.copy(calendarState = CalendarSync.stateOf(ctx, current.calendarEventId!!))
        } else {
            deleteCalendarEvent(ctx, current)
            withEvent(ctx, same.copy(calendarEventId = null, calendarState = same.calendarState.takeIf { target.source != null }))
        }
        Db(ctx).replace(saved)
        Scheduler.schedule(ctx, saved)
        Glance.refresh(ctx)
        return saved
    }

    /** [e] with an appointment of its own in the phone's calendar, when it is one that goes there. */
    private fun withEvent(ctx: Context, e: Entry): Entry {
        // A copy of an appointment from the phone's calendar never goes back into it.
        if (e.kind != Kind.APPOINTMENT || e.start == null || e.source != null) return e
        val id = insertCalendarEvent(ctx, parsed(e), description(e.raw, e.note)) ?: return e
        val linked = e.copy(calendarEventId = id)
        for (day in e.without) cancelDate(ctx, linked, LocalDate.ofEpochDay(day))
        return linked.copy(calendarState = CalendarSync.stateOf(ctx, id))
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
            if (e.calendarEventId == null) continue
            deleteCalendarEvent(ctx, e)
            db.setCalendar(e.id, null, null)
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
        for (e in linked) if (e.calendarEventId !in there) db.setCalendar(e.id, null, null)
    }

    /** Puts the appointments that are only in the app into the phone's calendar, as when they were entered. */
    fun joinCalendar(ctx: Context): Int {
        val db = Db(ctx)
        var n = 0
        for (e in db.all()) {
            // What was taken over from a calendar is there already.
            if (e.kind != Kind.APPOINTMENT || e.start == null || e.calendarEventId != null || e.source != null) continue
            val linked = withEvent(ctx, e)
            if (linked.calendarEventId == null) continue
            db.setCalendar(e.id, linked.calendarEventId, linked.calendarState)
            n++
        }
        if (n > 0) CalendarWatch.start(ctx)
        return n
    }

    /** What the calendar entry says below its title: the note first, then what was said. */
    private fun description(raw: String, note: String?): String =
        listOfNotNull(note?.takeIf { it.isNotBlank() }, raw).joinToString("\n\n")

    /** The note of [e] was [before]: what the calendar shows below its title follows. */
    private fun updateCalendarDescription(ctx: Context, e: Entry, before: String?) {
        val id = trusted(ctx, e) ?: return
        try {
            val values = ContentValues()
            newDescription(ctx, id, description(e.raw, before), description(e.raw, e.note))?.let { values.put(CalendarContract.Events.DESCRIPTION, it) }
            if (values.size() > 0) ctx.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), values, null, null)
        } catch (ex: Exception) {
            // The calendar entry may be gone; the note is kept in the app all the same.
        }
    }

    /** The calendar's text below the title with [old], Merks's part of it, become [new]; null when it stays. */
    private fun newDescription(ctx: Context, id: Long, old: String, new: String): String? {
        if (old == new) return null
        val there = ctx.contentResolver.query(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), arrayOf(CalendarContract.Events.DESCRIPTION), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
        return when {
            there.isBlank() || there == old -> new
            // Something was added in the calendar app: only Merks's own part changes.
            old.isNotBlank() && there.contains(old) -> there.replace(old, new)
            else -> null
        }
    }

    /**
     * The number of [e]'s appointment in the phone's calendar, sure to be from this phone (see [Links]);
     * null when it has none or the calendar is not allowed.
     */
    private fun trusted(ctx: Context, e: Entry): Long? {
        if (e.calendarEventId == null || !hasCalendarPermission(ctx)) return null
        if (Links.sure(ctx)) return e.calendarEventId
        Links.check(ctx)
        return Db(ctx).get(e.id)?.calendarEventId
    }

    /**
     * Changes [old]'s appointment in the phone's calendar into [new]. False when there is none to change,
     * or it has to be made anew: a series with dates left out, which belong to its old times.
     */
    private fun changeEvent(ctx: Context, old: Entry, new: Entry): Boolean {
        if (new.kind != Kind.APPOINTMENT || new.start == null || new.source != null) return false
        if (old.without.isNotEmpty() || new.without.isNotEmpty()) return false
        val id = trusted(ctx, old) ?: return false
        return try {
            val values = eventValues(parsed(new))
            newDescription(ctx, id, description(old.raw, old.note), description(new.raw, new.note))?.let { values.put(CalendarContract.Events.DESCRIPTION, it) }
            ctx.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), values, null, null) > 0
        } catch (ex: Exception) {
            false
        }
    }

    private fun deleteCalendarEvent(ctx: Context, e: Entry) {
        val id = trusted(ctx, e) ?: return
        try {
            ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null)
        } catch (ex: Exception) {
            // Calendar entry may already be gone.
        }
    }

    /** Takes the date on [day] out of [e]'s series in the phone's calendar, as "only this event" does there. */
    private fun cancelDate(ctx: Context, e: Entry, day: LocalDate) {
        val id = trusted(ctx, e) ?: e.calendarEventId?.takeIf { hasCalendarPermission(ctx) } ?: return
        val zone = ZoneId.systemDefault()
        val begin = if (e.allDay) {
            day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        } else {
            day.atTime(java.time.Instant.ofEpochMilli(e.start ?: return).atZone(zone).toLocalTime()).atZone(zone).toInstant().toEpochMilli()
        }
        try {
            ctx.contentResolver.insert(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_EXCEPTION_URI, id),
                ContentValues().apply {
                    put(CalendarContract.Events.ORIGINAL_INSTANCE_TIME, begin)
                    put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CANCELED)
                },
            )
        } catch (ex: Exception) {
            // The series stays whole in the calendar; in Merks the date is out.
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

    /**
     * The rule the calendar keeps a series by, for one beginning on [first]; a series with a last day ends
     * with it ([allDay]: as a date).
     */
    fun rrule(r: Repeat, allDay: Boolean = false, zone: ZoneId = ZoneId.systemDefault(), first: LocalDate? = null): String {
        val parts = mutableListOf<String>()
        parts += when (r.unit) {
            RepeatUnit.DAY -> "FREQ=DAILY"
            RepeatUnit.WEEK, RepeatUnit.WORKDAY -> "FREQ=WEEKLY"
            RepeatUnit.MONTH, RepeatUnit.NTH_WEEKDAY, RepeatUnit.LAST_WEEKDAY -> "FREQ=MONTHLY"
            RepeatUnit.YEAR -> "FREQ=YEARLY"
        }
        if (r.every > 1) parts += "INTERVAL=${r.every}"
        val weekday = first?.dayOfWeek?.name?.take(2)
        when {
            r.unit == RepeatUnit.WORKDAY -> parts += "BYDAY=MO,TU,WE,TH,FR"
            r.unit == RepeatUnit.LAST_WEEKDAY || (r.unit == RepeatUnit.NTH_WEEKDAY && first != null && Repeat.nth(first) > 4) -> parts += "BYDAY=-1$weekday"
            r.unit == RepeatUnit.NTH_WEEKDAY && first != null -> parts += "BYDAY=${Repeat.nth(first)}$weekday"
            // On the last day where a month is shorter, as in Merks; the calendar would leave that month out.
            r.unit == RepeatUnit.MONTH && first?.dayOfMonth == 31 -> parts += "BYMONTHDAY=-1"
            r.unit == RepeatUnit.YEAR && first?.monthValue == 2 && first.dayOfMonth == 29 -> parts += "BYMONTH=2;BYMONTHDAY=-1"
        }
        val rule = parts.joinToString(";")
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
            val values = eventValues(p).apply {
                put(CalendarContract.Events.CALENDAR_ID, calendar)
                put(CalendarContract.Events.DESCRIPTION, description)
            }
            val uri = if (own) MerksCalendar.asOwner(CalendarContract.Events.CONTENT_URI) else CalendarContract.Events.CONTENT_URI
            ctx.contentResolver.insert(uri, values)?.lastPathSegment?.toLongOrNull()
        } catch (e: Exception) {
            null
        }
    }

    /** Title, day, time, length and rhythm of [p] as the calendar keeps them; what does not apply is empty, for a change. */
    private fun eventValues(p: Parsed): ContentValues {
        val start = p.start!!
        return ContentValues().apply {
            put(CalendarContract.Events.TITLE, p.title)
            val startMillis: Long
            val length: Duration
            put(CalendarContract.Events.ALL_DAY, if (p.allDay) 1 else 0)
            if (p.allDay) {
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
                put(CalendarContract.Events.RRULE, rrule(p.repeat, p.allDay, first = start.toLocalDate()))
                put(CalendarContract.Events.DURATION, if (p.allDay) "P${length.toDays()}D" else "PT${length.seconds}S")
                putNull(CalendarContract.Events.DTEND)
            } else {
                put(CalendarContract.Events.DTEND, startMillis + length.toMillis())
                putNull(CalendarContract.Events.RRULE)
                putNull(CalendarContract.Events.DURATION)
            }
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
        e.remind?.let { put("remind", it.joinToString(",")) }
        e.reminded?.let { put("reminded", it) }
        e.calendarState?.let { put("calendarState", it) }
        if (e.without.isNotEmpty()) put("without", e.without.joinToString(","))
        e.born?.let { put("born", it) }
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
            remind = if (o.has("remind")) Db.readRemind(o.getString("remind")) else null,
            reminded = long("reminded"),
            calendarState = if (o.has("calendarState")) o.getString("calendarState") else null,
            without = if (o.has("without")) Db.readDays(o.getString("without")) else emptyList(),
            born = if (o.has("born")) o.getInt("born") else null,
        )
    } catch (e: Exception) {
        null
    }
}
