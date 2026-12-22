package de.silvertax.merks

import android.Manifest
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.ZoneId

/**
 * The phone's calendars for tests, kept in a real database, so the app's own queries are answered as on a
 * phone: calendar 7 is there from the start. Dates of a series are worked out as Merks does, minus those
 * with an exception. Records what is inserted, changed and deleted.
 */
class PhoneCalendar : ContentProvider() {
    private val db = SQLiteDatabase.create(null)
    val inserted = mutableListOf<ContentValues>()
    val updated = mutableListOf<Pair<Uri, ContentValues>>()
    val deleted = mutableListOf<Uri>()

    override fun onCreate(): Boolean {
        db.execSQL(
            "CREATE TABLE Calendars(${Calendars._ID} INTEGER PRIMARY KEY AUTOINCREMENT, ${Calendars.ACCOUNT_NAME} TEXT, ${Calendars.ACCOUNT_TYPE} TEXT, " +
                "${Calendars.OWNER_ACCOUNT} TEXT, ${Calendars.CALENDAR_DISPLAY_NAME} TEXT, ${Calendars.CALENDAR_ACCESS_LEVEL} INTEGER, ${Calendars.NAME} TEXT, " +
                "${Calendars.CALENDAR_COLOR} INTEGER, ${Calendars.CALENDAR_TIME_ZONE} TEXT, ${Calendars.VISIBLE} INTEGER, ${Calendars.SYNC_EVENTS} INTEGER, ${Calendars.IS_PRIMARY} INTEGER)",
        )
        db.execSQL(
            "CREATE TABLE Events(${Events._ID} INTEGER PRIMARY KEY AUTOINCREMENT, ${Events.CALENDAR_ID} INTEGER, ${Events.TITLE} TEXT, ${Events.DESCRIPTION} TEXT, " +
                "${Events.EVENT_LOCATION} TEXT, ${Events.DTSTART} INTEGER, ${Events.DTEND} INTEGER, ${Events.DURATION} TEXT, ${Events.ALL_DAY} INTEGER DEFAULT 0, " +
                "${Events.EVENT_TIMEZONE} TEXT, ${Events.RRULE} TEXT, ${Events.LAST_DATE} INTEGER, ${Events.STATUS} INTEGER, ${Events.DELETED} INTEGER DEFAULT 0, " +
                "${Events.ORIGINAL_ID} INTEGER, ${Events.ORIGINAL_INSTANCE_TIME} INTEGER)",
        )
        calendar(7, "nutzer@example.org")
        // Numbers of its own, not those of Merks's entries.
        db.execSQL("INSERT INTO Events(${Events._ID}) VALUES(100)")
        db.execSQL("DELETE FROM Events")
        return true
    }

    fun calendar(id: Long, name: String, type: String = "com.google") = db.insertOrThrow(
        "Calendars", null,
        ContentValues().apply {
            put(Calendars._ID, id)
            put(Calendars.ACCOUNT_NAME, "nutzer@example.org")
            put(Calendars.ACCOUNT_TYPE, type)
            put(Calendars.OWNER_ACCOUNT, name)
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
        },
    )

    /** An appointment entered in the calendar app itself; its number. */
    fun add(title: String, start: Long, end: Long? = start + HOUR, more: ContentValues.() -> Unit = {}): Long = db.insertOrThrow(
        "Events", null,
        ContentValues().apply {
            put(Events.CALENDAR_ID, 7)
            put(Events.TITLE, title)
            put(Events.DTSTART, start)
            put(Events.DTEND, end)
            put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
            more()
        },
    )

    /** Changed in the calendar app itself. */
    fun change(id: Long, values: ContentValues.() -> Unit) {
        check(db.update("Events", ContentValues().apply(values), "_id=?", arrayOf(id.toString())) == 1)
    }

    /** Deleted in the calendar app itself. */
    fun drop(id: Long) {
        check(db.delete("Events", "_id=? OR ${Events.ORIGINAL_ID}=?", arrayOf(id.toString(), id.toString())) >= 1)
    }

    /** The whole calendar gone, e.g. with its account. */
    fun dropCalendar(id: Long) {
        db.delete("Calendars", "_id=?", arrayOf(id.toString()))
        db.delete("Events", "${Events.CALENDAR_ID}=?", arrayOf(id.toString()))
    }

    fun event(id: Long): ContentValues? = events().firstOrNull { it.getAsLong(Events._ID) == id }

    fun events(): List<ContentValues> = db.query("Events", null, null, null, null, null, Events._ID).use { c ->
        val out = mutableListOf<ContentValues>()
        while (c.moveToNext()) out += ContentValues().also { android.database.DatabaseUtils.cursorRowToContentValues(c, it) }
        out
    }

    fun titles() = events().mapNotNull { it.getAsString(Events.TITLE) }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val path = uri.pathSegments
        return when {
            path[0] == "instances" -> dates(p!!, s, path[2].toLong(), path[3].toLong())
            path[0] == "calendars" -> db.query("Calendars", p, s, a, null, null, o)
            path.size == 2 -> db.query("Events", p, "_id=?", arrayOf(path[1]), null, null, null)
            else -> db.query("Events", p, s, a, null, null, o)
        }
    }

    /** The dates between [from] and [until] of the events that fit [where] (names Instances' columns for the event). */
    private fun dates(cols: Array<out String>, where: String?, from: Long, until: Long): Cursor {
        val out = MatrixCursor(cols)
        val zone = ZoneId.systemDefault()
        val all = CalendarImport.events(context!!.contentResolver, "${Events.DELETED}=0", null)
        val picked = db.query("Events", arrayOf(Events._ID), where?.replace(Instances.EVENT_ID, "_id"), null, null, null, null).use { c ->
            generateSequence { if (c.moveToNext()) c.getLong(0) else null }.toSet()
        }
        for (e in all.filter { it.id in picked && !it.cancelled }) {
            val length = Takeover.lengthOf(e)
            val left = all.filter { it.changes == e.id }.mapNotNull { it.changesAt }.toSet()
            val starts = if (e.rule == null) sequenceOf(e.start) else {
                val at = if (e.allDay) Takeover.utcDay(e.start).atStartOfDay(zone).toInstant().toEpochMilli() else e.start
                val entry = Entry(1, de.silvertax.merks.parse.Kind.APPOINTMENT, "", "", at, null, e.allDay, null, 0, repeat = Takeover.repeatOf(e, zone))
                Plan.starts(entry, zone).map {
                    if (e.allDay) Instant.ofEpochMilli(it).atZone(zone).toLocalDate().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() else it
                }
            }
            for (b in starts.takeWhile { it < until }.filter { it >= from && it !in left }) {
                out.addRow(cols.map { if (it == Instances.EVENT_ID) e.id else if (it == Instances.BEGIN) b else b + length }.toTypedArray())
            }
        }
        return out
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val v = ContentValues(values ?: ContentValues())
        val path = uri.pathSegments
        if (path[0] == "calendars") return ContentUris.withAppendedId(uri, db.insertOrThrow("Calendars", null, v))
        if (path[0] == "exception") {
            // Android copies what is not given from the series.
            val series = event(path[1].toLong())!!
            v.put(Events.ORIGINAL_ID, path[1].toLong())
            v.put(Events.CALENDAR_ID, series.getAsLong(Events.CALENDAR_ID))
            if (!v.containsKey(Events.TITLE)) v.put(Events.TITLE, series.getAsString(Events.TITLE))
            if (!v.containsKey(Events.DTSTART)) v.put(Events.DTSTART, v.getAsLong(Events.ORIGINAL_INSTANCE_TIME))
            return ContentUris.withAppendedId(Events.CONTENT_URI, db.insertOrThrow("Events", null, v))
        }
        checkRules(v)
        inserted += v
        return ContentUris.withAppendedId(Events.CONTENT_URI, db.insertOrThrow("Events", null, v))
    }

    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int {
        val id = ContentUris.parseId(uri)
        val merged = ContentValues(event(id) ?: return 0).apply { putAll(v) }
        checkRules(merged)
        updated += uri to ContentValues(v)
        return db.update("Events", v, "_id=?", arrayOf(id.toString()))
    }

    /** What Android's calendar insists on: a series has a duration and no end, a single date an end and no duration. */
    private fun checkRules(v: ContentValues) {
        checkNotNull(v.getAsLong(Events.DTSTART))
        checkNotNull(v.getAsString(Events.EVENT_TIMEZONE))
        if (v.getAsString(Events.RRULE) != null) {
            check(v.getAsLong(Events.DTEND) == null && v.getAsString(Events.DURATION) != null) { "a series needs a duration, no end: $v" }
        } else {
            check(v.getAsLong(Events.DTEND) != null && v.getAsString(Events.DURATION) == null) { "a single date needs an end, no duration: $v" }
        }
    }

    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int {
        val id = ContentUris.parseId(uri)
        deleted += uri
        if (uri.pathSegments[0] == "calendars") {
            db.delete("Events", "${Events.CALENDAR_ID}=?", arrayOf(id.toString()))
            return db.delete("Calendars", "_id=?", arrayOf(id.toString()))
        }
        return db.delete("Events", "_id=? OR ${Events.ORIGINAL_ID}=?", arrayOf(id.toString(), id.toString()))
    }

    override fun getType(uri: Uri): String? = null

    companion object {
        const val HOUR = 60 * 60 * 1000L

        /** Set up on the simulated phone, with the permission for it. */
        fun onPhone(): PhoneCalendar {
            shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            return Robolectric.setupContentProvider(PhoneCalendar::class.java, CalendarContract.AUTHORITY)
        }
    }
}
