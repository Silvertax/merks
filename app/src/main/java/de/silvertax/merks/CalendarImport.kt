package de.silvertax.merks

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.time.ZoneId

/**
 * "Termine übernehmen": the coming appointments of the calendars on the phone (Google's, those of
 * DAVx⁵ or any other app that keeps its calendars there, birthdays included) come into Merks as copies.
 * Merks only reads those calendars: nothing there is changed, and the copies never go back into them.
 * What is in Merks already is left out, so this can be done again later for what is new.
 */
object CalendarImport {
    /** A calendar on the phone, as the choice shows it. */
    data class Cal(val id: Long, val name: String, val account: String, val owner: String, val visible: Boolean) {
        /**
         * One of Google's ready-made calendars (holidays, week numbers, moon phases) rather than one's
         * own appointments; not ticked at first. The birthdays of one's contacts are one's own.
         */
        val readyMade: Boolean
            get() = owner.endsWith("group.v.calendar.google.com", ignoreCase = true) && !owner.contains("#contacts@", ignoreCase = true)
    }

    /** What the calendars have that is not in Merks yet. */
    class Found(val calendars: List<Cal>, val taken: List<Taken>) {
        fun count(calendar: Long): Int = taken.count { it.calendar == calendar }
    }

    fun canRead(ctx: Context): Boolean = ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Reads the calendars and what of them could come over; away from the screen, it can take a moment. */
    fun find(ctx: Context, now: Long = System.currentTimeMillis()): Found {
        val zone = ZoneId.systemDefault()
        val cr = ctx.contentResolver
        val calendars = calendars(cr)
        if (calendars.isEmpty()) return Found(emptyList(), emptyList())
        val ids = calendars.map { it.id }
        val existing = Db(ctx).all()
        // What Merks put into the calendar itself is in Merks already.
        val own = existing.mapNotNull { it.calendarEventId }.toSet()
        val sources = existing.mapNotNull { it.source }.toSet()
        val from = Takeover.from(now, zone)
        val events = coming(cr, ids, from).filter { it.id !in own && (it.changes == null || it.changes !in own) }
        val dates = dates(cr, "${Instances.CALENDAR_ID} IN (${ids.joinToString(",")})", from, Takeover.until(now, zone))
        val untitled = Lang.context(ctx).getString(R.string.untitled_appointment)
        val taken = Takeover.plan(events, dates, now, zone, untitled).filter { !Takeover.isThere(it, existing, sources, zone) }
        return Found(calendars, taken)
    }

    /**
     * Saves what [found] has of the [chosen] calendars, each appointment once even when two calendars
     * share it. Returns how many entries there are now in addition.
     */
    fun take(ctx: Context, found: Found, chosen: Set<Long>): Int {
        val names = found.calendars.associate { it.id to it.name }
        val picked = found.taken.filter { it.calendar in chosen }
            .distinctBy { Triple(it.parsed.title.trim().lowercase(), it.parsed.start, it.parsed.repeat?.unit) }
        return Store.takeOver(ctx, picked.map { it to names[it.calendar].orEmpty() }).size
    }

    private fun calendars(cr: ContentResolver): List<Cal> {
        val cols = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.OWNER_ACCOUNT, Calendars.VISIBLE)
        val out = ArrayList<Cal>()
        // Merks's own calendar holds what is in Merks already.
        val where = "${Calendars.ACCOUNT_TYPE} IS NULL OR ${Calendars.ACCOUNT_TYPE}!=?"
        cr.query(Calendars.CONTENT_URI, cols, where, arrayOf(MerksCalendar.ACCOUNT_TYPE), "${Calendars._ID} ASC")?.use { c ->
            while (c.moveToNext()) {
                val account = c.getString(2).orEmpty()
                out += Cal(c.getLong(0), c.getString(1)?.takeIf { it.isNotBlank() } ?: account, account, c.getString(3).orEmpty(), c.getInt(4) == 1)
            }
        }
        return out
    }

    /** The names of the calendars on the phone. */
    fun names(cr: ContentResolver): Map<Long, String> = calendars(cr).associate { it.id to it.name }

    /** Series that still go on, and what ends today or later; the years before stay where they are. */
    private fun coming(cr: ContentResolver, calendars: List<Long>, from: Long): List<CalEvent> = events(
        cr,
        "${Events.CALENDAR_ID} IN (${calendars.joinToString(",")}) AND ${Events.DELETED}=0 AND (" +
            "(${Events.RRULE} IS NOT NULL AND (${Events.LAST_DATE} IS NULL OR ${Events.LAST_DATE}>=?)) OR " +
            "${Events.DTEND}>=? OR ${Events.DTSTART}>=?)",
        arrayOf(from.toString(), from.toString(), (from - 24 * 60 * 60 * 1000L).toString()),
    )

    /** The events with these numbers that are still there. */
    fun byId(cr: ContentResolver, ids: Collection<Long>): Map<Long, CalEvent> = ids.distinct().chunked(500)
        .flatMap { part -> events(cr, "${Events._ID} IN (${part.joinToString(",")}) AND ${Events.DELETED}=0", null) }
        .associateBy { it.id }

    /** Single dates of the series [ids] that were moved, renamed or left out in the calendar. */
    fun exceptions(cr: ContentResolver, ids: Collection<Long>): List<CalEvent> = ids.distinct().chunked(500)
        .flatMap { part -> events(cr, "${Events.ORIGINAL_ID} IN (${part.joinToString(",")}) AND ${Events.DELETED}=0", null) }

    fun events(cr: ContentResolver, where: String, args: Array<String>?): List<CalEvent> {
        val cols = arrayOf(
            Events._ID, Events.CALENDAR_ID, Events.TITLE, Events.DTSTART, Events.DTEND, Events.DURATION, Events.ALL_DAY,
            Events.RRULE, Events.LAST_DATE, Events.ORIGINAL_ID, Events.STATUS, Events.EVENT_LOCATION, Events.DESCRIPTION,
            Events.ORIGINAL_INSTANCE_TIME,
        )
        val out = ArrayList<CalEvent>()
        cr.query(Events.CONTENT_URI, cols, where, args, null)?.use { c ->
            fun long(i: Int): Long? = if (c.isNull(i)) null else c.getLong(i)
            while (c.moveToNext()) {
                val changesAt = long(13)
                out += CalEvent(
                    id = c.getLong(0),
                    calendar = c.getLong(1),
                    title = c.getString(2).orEmpty(),
                    // A date left out may come without a start of its own.
                    start = long(3) ?: changesAt ?: continue,
                    end = long(4),
                    duration = c.getString(5),
                    allDay = c.getInt(6) == 1,
                    rule = c.getString(7)?.takeIf { it.isNotBlank() },
                    lastDate = long(8),
                    changes = long(9),
                    changesAt = changesAt,
                    cancelled = long(10) == Events.STATUS_CANCELED.toLong(),
                    place = c.getString(11).orEmpty(),
                    details = c.getString(12).orEmpty(),
                )
            }
        }
        return out
    }

    /** The dates the calendar works out between [from] and [until] for what [where] picks. */
    fun dates(cr: ContentResolver, where: String, from: Long, until: Long): List<CalDate> {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, until)
        }.build()
        val cols = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END)
        val out = ArrayList<CalDate>()
        cr.query(uri, cols, where, null, null)?.use { c ->
            while (c.moveToNext()) out += CalDate(c.getLong(0), c.getLong(1), c.getLong(2))
        }
        return out
    }
}
