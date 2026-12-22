package de.silvertax.merks

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import de.silvertax.merks.parse.Kind
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What is changed in the phone's calendar app comes into Merks: an appointment moved, renamed or made
 * longer there is so here too, and reminds at its new time. That goes for those Merks put into the
 * calendar as well as for copies taken over from it ("Termine übernehmen"). One deleted there is asked
 * about in the list, never deleted here without a word.
 *
 * How an appointment looked when it was last read is kept with the entry ([Entry.calendarState]): only a
 * difference to that is a change made there. So what was changed in Merks alone (a copy with another
 * name) stays as it is.
 */
object CalendarSync {
    /** The [Entry.calendarState] of an entry whose appointment was deleted in the phone's calendar. */
    const val GONE = "gone"

    private const val HOUR = 60 * 60 * 1000L
    private const val SEPARATOR = "\u001f"

    /** Looks for changes in the phone's calendar and takes them over. Returns whether anything changed in Merks. */
    @Synchronized
    fun run(ctx: Context): Boolean {
        if (!Store.hasCalendarPermission(ctx)) return false
        return try {
            Links.check(ctx)
            Links.findAgain(ctx)
            val all = Db(ctx).all().filter { it.calendarState != GONE }
            val changed = linked(ctx, all.filter { it.calendarEventId != null }) or
                copies(ctx, all.filter { eventOf(it.source) != null })
            if (changed) Glance.refresh(ctx)
            changed
        } catch (e: Exception) {
            // The calendar did not answer: everything stays, the next look finds it.
            false
        }
    }

    /**
     * The alarm of entry [id] rings: is its appointment still when Merks thinks? True when it was moved
     * in the calendar, so this reminder is void; the one for the new time is set then.
     */
    @Synchronized
    fun beforeRinging(ctx: Context, id: Long): Boolean {
        val e = Db(ctx).get(id) ?: return false
        if (e.calendarEventId == null || !Store.hasCalendarPermission(ctx)) return false
        return try {
            if (!linked(ctx, listOf(e))) return false
            val after = Db(ctx).get(id) ?: return false
            if (after.start == e.start) return false
            Scheduler.catchUp(ctx)
            Glance.refresh(ctx)
            true
        } catch (ex: Exception) {
            false
        }
    }

    /** The number of the calendar's event in a [source] like "cal:12", "cal:12#MO" or "cal:12@1767225600000". */
    fun eventOf(source: String?): Long? =
        source?.takeIf { it.startsWith("cal:") }?.removePrefix("cal:")?.takeWhile { it.isDigit() }?.toLongOrNull()

    /** How the event [id] looks in the calendar now; null when it is not there. */
    fun stateOf(ctx: Context, id: Long): String? = states(ctx, listOf(id))[id]

    /** How the events [ids] look now. */
    fun states(ctx: Context, ids: Collection<Long>): Map<Long, String> = try {
        if (ids.isEmpty() || !CalendarImport.canRead(ctx)) {
            emptyMap()
        } else {
            val rows = CalendarImport.byId(ctx.contentResolver, ids)
            val exceptions = CalendarImport.exceptions(ctx.contentResolver, rows.values.filter { it.rule != null }.map { it.id })
            rows.mapValues { (_, row) -> state(row, exceptions) }
        }
    } catch (e: Exception) {
        emptyMap()
    }

    /** Everything about an event that matters here, as one text; its calendar first. */
    internal fun state(e: CalEvent, exceptions: List<CalEvent> = emptyList()): String {
        fun fields(x: CalEvent) = listOf(x.calendar, x.title, x.start, x.end, x.duration, x.allDay, x.rule, x.cancelled).joinToString(SEPARATOR)
        val own = exceptions.filter { it.changes == e.id }.sortedBy { it.id }
        return fields(e) + if (own.isEmpty()) "" else SEPARATOR + own.joinToString("|") { "${it.id}/${it.changesAt}/" + fields(it) }.hashCode()
    }

    private fun calendarOf(state: String?): Long? = state?.substringBefore(SEPARATOR)?.toLongOrNull()

    /**
     * What became of an entry whose event is missing: deleted there, or its whole calendar went (the
     * account was removed, its appointments are no longer kept on the phone), which says nothing about
     * the appointment.
     */
    private fun missing(ctx: Context, e: Entry): String? {
        val calendar = calendarOf(e.calendarState) ?: return null
        val kept = ctx.contentResolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID), "${Calendars._ID}=? AND ${Calendars.SYNC_EVENTS}=1", arrayOf(calendar.toString()), null,
        )?.use { it.moveToFirst() } ?: false
        val used = kept && ctx.contentResolver.query(
            Events.CONTENT_URI, arrayOf(Events._ID), "${Events.CALENDAR_ID}=? AND ${Events.DELETED}=0", arrayOf(calendar.toString()), null,
        )?.use { it.moveToFirst() } ?: false
        // The very last appointment of a calendar deleted there cannot be told from an emptied calendar; it just stays.
        return if (used) GONE else null
    }

    /** Appointments Merks put into the calendar. */
    private fun linked(ctx: Context, entries: List<Entry>): Boolean {
        if (entries.isEmpty()) return false
        val db = Db(ctx)
        val zone = ZoneId.systemDefault()
        val rows = CalendarImport.byId(ctx.contentResolver, entries.map { it.calendarEventId!! })
        val series = rows.values.filter { it.rule != null }.map { it.id }
        val exceptions = CalendarImport.exceptions(ctx.contentResolver, series)
        var changed = false
        for (e in entries) {
            val row = rows[e.calendarEventId!!]
            if (row == null || row.cancelled) {
                val what = missing(ctx, e)
                db.setCalendar(e.id, null, what)
                changed = changed || what == GONE
                continue
            }
            val state = state(row, exceptions)
            if (state == e.calendarState) continue
            val own = exceptions.filter { it.changes == row.id }
            val after = takeOver(e, row, own, zone)
            if (same(e, after)) {
                db.setCalendar(e.id, row.id, state)
                continue
            }
            db.replace(after.copy(calendarState = state))
            Scheduler.schedule(ctx, after)
            changed = true
            // Single dates changed there stand on their own now.
            changed = singles(ctx, own, zone) || changed
            // "This and all following" changed there: the calendar ends this series and begins another one.
            if (e.repeat != null && e.repeat.until == null && after.repeat?.until != null) goesOn(ctx, after, row, zone)
        }
        return changed
    }

    private fun same(a: Entry, b: Entry) =
        a.title == b.title && a.start == b.start && a.end == b.end && a.allDay == b.allDay && a.repeat == b.repeat && a.without == b.without

    /** [e] with what [row] says about its title, day, time, length and rhythm. */
    private fun takeOver(e: Entry, row: CalEvent, exceptions: List<CalEvent>, zone: ZoneId): Entry {
        val length = Takeover.lengthOf(row)
        val start: Long
        val end: Long?
        if (row.allDay) {
            val first = Takeover.utcDay(row.start)
            val last = if (length > 0) Takeover.utcDay(row.start + length - 1) else first
            start = midnight(first, zone)
            end = if (last.isAfter(first)) midnight(last, zone) else null
        } else {
            start = row.start
            // Merks gives the calendar an hour where no end was said; that is no end.
            end = if (length <= 0 || (length == HOUR && e.end == null)) null else row.start + length
        }
        val repeat = if (row.rule == null) null else Takeover.repeatOf(row, zone) ?: e.repeat
        val out = if (repeat == null) emptyList() else exceptions.mapNotNull { x -> x.changesAt?.let { dayOf(it, row.allDay, zone).toEpochDay() } }
        val moved = start != e.start || row.allDay != e.allDay || repeat != e.repeat
        return e.copy(
            title = row.title.trim().ifEmpty { e.title },
            start = start, end = end, allDay = row.allDay, repeat = repeat,
            without = (e.without + out).distinct().sorted().takeIf { repeat != null }.orEmpty(),
            done = e.done && !moved, snooze = e.snooze.takeIf { !moved },
        )
    }

    private fun midnight(day: LocalDate, zone: ZoneId): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun dayOf(ms: Long, allDay: Boolean, zone: ZoneId): LocalDate =
        if (allDay) Takeover.utcDay(ms) else Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** Single dates of a series that were moved or renamed in the calendar, as entries of their own: copies. */
    private fun singles(ctx: Context, exceptions: List<CalEvent>, zone: ZoneId): Boolean {
        val db = Db(ctx)
        val known = db.all().mapNotNull { it.source }.toSet()
        val now = System.currentTimeMillis()
        val untitled = Lang.context(ctx).getString(R.string.untitled_appointment)
        val new = Takeover.plan(exceptions.filter { !it.cancelled && it.rule == null }, emptyList(), now, zone, untitled).filter { it.source !in known }
        if (new.isEmpty()) return false
        val names = CalendarImport.names(ctx.contentResolver)
        Store.takeOver(ctx, new.map { it to names[it.calendar].orEmpty() })
        return true
    }

    /** The series that carries on where [before] was made to end: with the same name, in the same calendar. */
    private fun goesOn(ctx: Context, before: Entry, row: CalEvent, zone: ZoneId) {
        val db = Db(ctx)
        val known = db.all().mapNotNull { it.calendarEventId }.toSet()
        val from = midnight(before.repeat!!.until!!, zone)
        val next = CalendarImport.events(
            ctx.contentResolver,
            "${Events.CALENDAR_ID}=? AND ${Events.TITLE}=? AND ${Events.RRULE} IS NOT NULL AND ${Events.DTSTART}>? AND ${Events.DELETED}=0",
            arrayOf(row.calendar.toString(), row.title, from.toString()),
        ).filter { it.id !in known }.minByOrNull { it.start } ?: return
        val after = takeOver(before.copy(repeat = null, without = emptyList()), next, emptyList(), zone)
        if (after.repeat == null) return
        val new = after.copy(id = 0, calendarEventId = next.id, calendarState = state(next), done = false, reminded = null)
        Scheduler.schedule(ctx, new.copy(id = db.insert(new)))
    }

    /** Copies of appointments from the phone's calendars. */
    private fun copies(ctx: Context, entries: List<Entry>): Boolean {
        if (entries.isEmpty()) return false
        val db = Db(ctx)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val cr = ctx.contentResolver
        val ids = entries.mapNotNull { eventOf(it.source) }.distinct()
        val rows = CalendarImport.byId(cr, ids)
        val exceptions = CalendarImport.exceptions(cr, rows.values.filter { it.rule != null }.map { it.id })
        var changed = false
        for ((id, mine) in entries.groupBy { eventOf(it.source)!! }) {
            val row = rows[id]
            if (row == null || row.cancelled) {
                for (e in mine) {
                    // What is over leaves by itself.
                    if (Plan.upcoming(e, now, zone) == null) continue
                    val what = missing(ctx, e)
                    if (what == GONE) changed = true
                    db.setCalendar(e.id, null, what)
                }
                continue
            }
            val state = state(row, exceptions)
            val behind = mine.filter { it.calendarState != state }
            if (behind.isEmpty()) continue
            // Taken over before Merks kept such notes: from now on it is known.
            val first = behind.filter { it.calendarState == null }
            for (e in first) db.setCalendar(e.id, null, state)
            if (first.size == behind.size) continue
            changed = follow(ctx, row, exceptions.filter { it.changes == id }, mine, state, now, zone) || changed
        }
        return changed
    }

    /** [row] was changed: its copies [mine] become what they would be if it were taken over now. */
    private fun follow(ctx: Context, row: CalEvent, exceptions: List<CalEvent>, mine: List<Entry>, state: String, now: Long, zone: ZoneId): Boolean {
        val db = Db(ctx)
        val dates = if (row.rule == null) emptyList() else
            CalendarImport.dates(ctx.contentResolver, "${CalendarContract.Instances.EVENT_ID}=${row.id}", Takeover.from(now, zone), Takeover.until(now, zone))
        val untitled = Lang.context(ctx).getString(R.string.untitled_appointment)
        val taken = Takeover.plan(listOf(row) + exceptions, dates, now, zone, untitled)
        var changed = false
        fun ms(t: java.time.LocalDateTime?) = t?.atZone(zone)?.toInstant()?.toEpochMilli()
        for (t in taken.filter { t -> mine.any { it.source == t.source } }) {
            val e = mine.first { it.source == t.source }
            val p = t.parsed
            val after = e.copy(
                title = p.title, start = ms(p.start), end = ms(p.end), allDay = p.allDay, repeat = p.repeat, without = t.without,
                calendarState = state, done = e.done && ms(p.start) == e.start,
            )
            if (!same(e, after)) changed = true
            db.replace(after)
            Scheduler.schedule(ctx, after)
        }
        // Parts of the series that are no longer there (another weekday now), and new ones.
        val over = mine.filter { e -> taken.none { it.source == e.source } }
        for (e in over) {
            if (Plan.upcoming(e, now, zone) == null) db.setCalendar(e.id, null, state) else {
                Store.remove(ctx, e)
                changed = true
            }
        }
        val known = db.all().mapNotNull { it.source }.toSet()
        val new = taken.filter { it.source !in known }
        if (new.isNotEmpty()) {
            val names = CalendarImport.names(ctx.contentResolver)
            Store.takeOver(ctx, new.map { it to names[it.calendar].orEmpty() })
            changed = true
        }
        return changed
    }
}

/**
 * Whether the numbers by which Merks knows appointments in the phone's calendar belong to this phone.
 * Android's own backup and the move to a new phone bring the entries along, but the new phone numbers
 * its calendar anew: what was number 214 may be somebody else's appointment there, which a change or a
 * deletion in Merks must not touch. So on each phone the links are checked once, and what does not fit
 * is looked for by its title and time.
 */
object Links {
    // Not part of any backup, so a new phone does not have it.
    private fun marker(ctx: Context) = File(ctx.noBackupFilesDir, "calendar_links")

    /** Appointments of the account may arrive on a new phone only after a while: that long they are looked for. */
    private const val SEARCH_DAYS = 14L

    /** Whether they were checked on this phone. */
    fun sure(ctx: Context): Boolean = marker(ctx).exists()

    /** Once on each phone; without the permission for the calendar later, when it is there: until then nothing can go wrong. */
    @Synchronized
    fun check(ctx: Context) {
        val done = marker(ctx)
        if (done.exists() || !Store.hasCalendarPermission(ctx)) return
        val entries = Db(ctx).all().filter { it.calendarEventId != null || CalendarSync.eventOf(it.source) != null }
        val installed = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime
        } catch (e: Exception) {
            0L
        }
        // Entries older than the app on this phone came from another one; those from a backup may have.
        if (entries.any { it.created < installed } || Prefs.checkLinks(ctx)) verify(ctx, entries)
        Prefs.setCheckLinks(ctx, false)
        runCatching { done.createNewFile() }
    }

    /**
     * Entries came from a backup, maybe from another phone: their links are checked now, or once the
     * calendar is allowed. Until then none of them is used.
     */
    fun afterBackup(ctx: Context) {
        Prefs.setCheckLinks(ctx, true)
        marker(ctx).delete()
        check(ctx)
    }

    /** Keeps of [entries] only the links that fit: the same title at the same time. The others are looked for. */
    fun verify(ctx: Context, entries: List<Entry>) {
        if (!Store.hasCalendarPermission(ctx)) {
            // Nothing can be compared: no link at all rather than a wrong one.
            for (e in entries) Db(ctx).replace(loose(e))
            return
        }
        val db = Db(ctx)
        val zone = ZoneId.systemDefault()
        val cr = ctx.contentResolver
        val ids = entries.mapNotNull { it.calendarEventId ?: CalendarSync.eventOf(it.source) }.distinct()
        val rows = CalendarImport.byId(cr, ids)
        for (e in entries) {
            val own = e.calendarEventId
            if (own != null) {
                val row = rows[own]
                if (row != null && fits(e, row, zone)) continue
                val there = find(ctx, e)
                db.setCalendar(e.id, there, there?.let { CalendarSync.stateOf(ctx, it) })
            } else {
                val row = rows[CalendarSync.eventOf(e.source)!!]
                if (row == null || !fits(e, row, zone)) db.replace(loose(e))
            }
        }
        Prefs.setSearchLinks(ctx, System.currentTimeMillis() + SEARCH_DAYS * 24 * 60 * 60 * 1000L)
    }

    /** [e] without a link; a copy stays marked as one, so it never goes into a calendar. */
    private fun loose(e: Entry) =
        e.copy(calendarEventId = null, calendarState = null, source = e.source?.let { if (it.startsWith("cal:")) "old:$it" else it })

    /** Whether [row] is the appointment [e] is about. A series is known by its title and its time of day. */
    private fun fits(e: Entry, row: CalEvent, zone: ZoneId): Boolean {
        if (!row.title.trim().equals(e.title.trim(), ignoreCase = true) || row.allDay != e.allDay || (row.rule != null) != (e.repeat != null)) return false
        val start = e.start ?: return false
        if (row.allDay) {
            return e.repeat != null || Takeover.utcDay(row.start) == Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        }
        if (row.start == start) return true
        fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
        return e.repeat != null && clock(row.start) == clock(start)
    }

    /**
     * The event Merks once made for [e], by its title and start, and by what Merks writes below it: what
     * was said. Without that it is someone else's, even with the same title at the same time.
     */
    fun find(ctx: Context, e: Entry): Long? {
        val start = e.start ?: return null
        val zone = ZoneId.systemDefault()
        val at = if (e.allDay) {
            Instant.ofEpochMilli(start).atZone(zone).toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        } else {
            start
        }
        val taken = Db(ctx).all().mapNotNull { it.calendarEventId }.toSet()
        return CalendarImport.events(
            ctx.contentResolver,
            "${Events.TITLE}=? AND ${Events.DTSTART}=? AND ${Events.ALL_DAY}=? AND ${Events.DELETED}=0",
            arrayOf(e.title, at.toString(), if (e.allDay) "1" else "0"),
        ).firstOrNull { it.id !in taken && it.details.contains(e.raw.trim()) }?.id
    }

    /** For a while after a move to this phone: the links that were not found at first. */
    fun findAgain(ctx: Context) {
        if (System.currentTimeMillis() > Prefs.searchLinks(ctx) || Prefs.ownCalendar(ctx)) return
        val db = Db(ctx)
        for (e in db.all()) {
            if (e.kind != Kind.APPOINTMENT || e.start == null || e.calendarEventId != null || e.source != null || e.calendarState != null) continue
            val there = find(ctx, e) ?: continue
            db.setCalendar(e.id, there, CalendarSync.stateOf(ctx, there))
        }
    }
}

/**
 * Started by Android shortly after something changed in the phone's calendar, also while Merks is not
 * open, so an appointment moved there reminds at its new time. Only set up when Merks has appointments
 * from or in that calendar.
 */
class CalendarWatch : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            CalendarSync.run(this)
            // It rings once per setting up.
            start(this)
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val JOB = 71

        fun start(ctx: Context) {
            val jobs = ctx.getSystemService(JobScheduler::class.java) ?: return
            val needed = Store.hasCalendarPermission(ctx) &&
                Db(ctx).all().any { it.calendarEventId != null || CalendarSync.eventOf(it.source) != null }
            if (!needed) {
                jobs.cancel(JOB)
                return
            }
            val job = JobInfo.Builder(JOB, ComponentName(ctx, CalendarWatch::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(Events.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                // A sync writes many rows in a row: once they have settled.
                .setTriggerContentUpdateDelay(5_000L)
                .setTriggerContentMaxDelay(60_000L)
                .build()
            runCatching { jobs.schedule(job) }
        }
    }
}
