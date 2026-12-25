package de.silvertax.merks

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * Everything in Merks in one file, e.g. for a new phone or before trying another version of the app:
 * all entries and the settings. The AI key stays out: a backup file is easily passed on.
 */
object Backup {
    private const val FORMAT = 1

    /** The settings that go along: what was chosen on the settings screen, nothing the app keeps for itself. */
    private val SETTINGS = listOf(
        "theme", "oled", "accent", "mixed_accents", "compact", "pause", "leads", "eve_before", "birthday_leads", "birthday_time",
        "own_calendar", "show_to_others", "lang", "model", "next_up", "auto_updates", "mascot", "mascot_widget",
    )

    /** [zone] is the time zone it was written in: whole days and reminders keep their day and hour in another one. */
    class Content(val entries: List<Entry>, val settings: Map<String, Any?>, val saved: Long, val zone: java.time.ZoneId? = null)

    /** Writes all entries and settings to [out]. Returns how many entries were written. */
    fun write(ctx: Context, out: OutputStream, now: Long = System.currentTimeMillis()): Int {
        val entries = Db(ctx).all()
        val prefs = Prefs.prefs(ctx).all
        val json = JSONObject().apply {
            put("app", "merks")
            put("format", FORMAT)
            put("version", Updater.currentVersion(ctx))
            put("saved", now)
            put("zone", java.time.ZoneId.systemDefault().id)
            put("entries", JSONArray().apply { for (e in entries) put(entry(e)) })
            put("settings", JSONObject().apply { for (k in SETTINGS) prefs[k]?.let { put(k, it) } })
        }
        out.writer(Charsets.UTF_8).use { it.write(json.toString(1)) }
        return entries.size
    }

    private fun entry(e: Entry) = JSONObject(EntryJson.write(e)).apply {
        remove("id")
        // Only meaningful on the phone it came from; checked again when read back (see restore).
        e.calendarEventId?.let { put("calendarEventId", it) }
    }

    /** Reads a backup; null when it is not one (another file, or damaged). */
    fun read(input: InputStream): Content? = try {
        val o = JSONObject(input.reader(Charsets.UTF_8).use { it.readText() })
        if (o.optString("app") != "merks" || o.optInt("format") !in 1..FORMAT) {
            null
        } else {
            val list = o.getJSONArray("entries")
            val entries = (0 until list.length()).mapNotNull { i ->
                val e = list.getJSONObject(i)
                val calendar = if (e.has("calendarEventId")) e.getLong("calendarEventId") else null
                EntryJson.read(e.apply { put("id", 0L) }.toString())?.copy(calendarEventId = calendar)
            }
            val s = o.optJSONObject("settings") ?: JSONObject()
            val zone = o.optString("zone").ifEmpty { null }?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() }
            Content(entries, SETTINGS.filter { s.has(it) }.associateWith { s.get(it) }, o.optLong("saved"), zone)
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Puts [content] in place of what is in Merks now: entries, settings, reminders and widgets. The
     * entries change all together or, should something go wrong, not at all.
     */
    fun restore(ctx: Context, content: Content) {
        val db = Db(ctx)
        val before = db.all()
        db.batch {
            for (old in before) db.delete(old.id)
            for (e in here(content)) db.insert(e)
        }
        for (old in before) Scheduler.cancel(ctx, old.id)
        Prefs.prefs(ctx).edit().apply {
            for ((k, v) in content.settings) {
                when (v) {
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is String -> putString(k, v)
                }
            }
        }.commit()
        settle(ctx)
        // The calendar "Merks" for other apps does not come along: it is made on this phone, or off.
        if (Prefs.showToOthers(ctx) && (!Prefs.ownCalendar(ctx) || Store.showToOthers(ctx) < 0)) Prefs.setShowToOthers(ctx, false)
        // Open screens follow at once, which only their own thread may do.
        android.os.Handler(android.os.Looper.getMainLooper()).post { Appearance.applyNightMode(ctx) }
        ButtonWidget.updateAll(ctx)
    }

    /** Takes from [content] only the entries that are not in Merks yet; everything here stays. Returns how many. */
    fun add(ctx: Context, content: Content): Int {
        val db = Db(ctx)
        val there = db.all().map { key(it) }.toSet()
        val missing = here(content).filter { key(it) !in there }.distinctBy { key(it) }
        db.batch { for (e in missing) db.insert(e) }
        settle(ctx)
        ButtonWidget.updateAll(ctx)
        return missing.size
    }

    /**
     * What makes an entry the same one: what it is, its text and its time; of a birthday the day and month, whatever
     * year its series begins with.
     */
    private fun key(e: Entry): List<Any?> {
        val at = if (Plan.isBirthday(e)) java.time.MonthDay.from(java.time.Instant.ofEpochMilli(e.start!!).atZone(java.time.ZoneId.systemDefault())) else e.start
        return listOf(e.kind, e.title.trim().lowercase(), at, e.repeat?.unit, e.note.orEmpty().trim().takeIf { e.start == null })
    }

    /** The entries of [content] in the time zone of this phone, oldest first. */
    private fun here(content: Content): List<Entry> {
        val zone = java.time.ZoneId.systemDefault()
        // Backups from before the zone was written say nothing about what rang already: all until they were written.
        val rang = content.saved.takeIf { content.zone == null && it > 0 }
        return content.entries.sortedBy { it.created }.map { e ->
            (if (content.zone == null || content.zone == zone) e else Store.moveZone(e, content.zone, zone) ?: e).copy(id = 0, reminded = e.reminded ?: rang)
        }
    }

    /**
     * After entries came in: a link to an appointment in the phone's calendar stays only when that very
     * appointment is there, so a backup from another phone never changes or deletes a stranger's; and the
     * reminders are set.
     */
    private fun settle(ctx: Context) {
        Links.afterBackup(ctx)
        Scheduler.rescheduleAll(ctx)
        Glance.refresh(ctx)
    }

    /** "Merks-Sicherung-2026-11-19.json": the name offered for a new backup. */
    fun fileName(ctx: Context, today: java.time.LocalDate = java.time.LocalDate.now()): String =
        Lang.context(ctx).getString(R.string.backup_file_name, today.toString())
}
