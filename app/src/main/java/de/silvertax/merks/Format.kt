package de.silvertax.merks

import android.content.Context
import android.text.format.DateFormat
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.PhotoDate
import de.silvertax.merks.parse.Repeat
import de.silvertax.merks.parse.RepeatUnit
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/** Dates and times the way people read them in the app's language. */
object Format {
    private fun zoned(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

    private fun pattern(ctx: Context, pattern: String) = DateTimeFormatter.ofPattern(pattern, Lang.locale(ctx))

    /** "14:30 Uhr" in German; "2:30 PM" or "14:30" in English, as the phone is set. */
    private fun time(ctx: Context, t: ZonedDateTime): String = when {
        Lang.isGerman(ctx) -> pattern(ctx, "HH:mm 'Uhr'")
        DateFormat.is24HourFormat(ctx) -> pattern(ctx, "HH:mm")
        else -> pattern(ctx, "h:mm a")
    }.format(t)

    /** "Freitag, 13. November" / "Friday, November 13". */
    private fun longDate(ctx: Context, t: ZonedDateTime): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "EEEE, d. MMMM" else "EEEE, MMMM d").format(t)

    /** "Fr., 13. Nov., 14:30 Uhr" / "Fri, Nov 13, 2:30 PM", with the end when there is one. */
    private fun dayAndTime(ctx: Context, e: Entry, t: ZonedDateTime): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "EEE, d. MMM" else "EEE, MMM d").format(t) + ", " + clock(ctx, e, t)

    /** The last day of an all-day entry that runs over several days, for the occurrence starting at [t]. */
    private fun lastDay(e: Entry, t: ZonedDateTime): ZonedDateTime? =
        Plan.extraDays(e, t.zone).takeIf { it > 0 }?.let { t.plusDays(it) }

    /** When this occurrence of an appointment ends, if it was said and ends the same day. */
    private fun endOf(e: Entry, t: ZonedDateTime): ZonedDateTime? {
        if (e.allDay || e.kind != Kind.APPOINTMENT) return null
        val start = e.start ?: return null
        val end = e.end ?: return null
        if (end <= start) return null
        return t.plus(Duration.ofMillis(end - start)).takeIf { it.toLocalDate() == t.toLocalDate() }
    }

    /** "14:00 Uhr", or "14:00–16:00 Uhr" / "2:00 PM – 4:00 PM" when the end is known. */
    private fun clock(ctx: Context, e: Entry, t: ZonedDateTime): String {
        val end = endOf(e, t) ?: return time(ctx, t)
        return when {
            Lang.isGerman(ctx) -> pattern(ctx, "HH:mm").format(t) + "–" + time(ctx, end)
            DateFormat.is24HourFormat(ctx) -> time(ctx, t) + "–" + time(ctx, end)
            else -> time(ctx, t) + " – " + time(ctx, end)
        }
    }

    /** "Sonntag" / "Sunday". */
    fun weekday(ctx: Context, day: LocalDate): String = pattern(ctx, "EEEE").format(day)

    /** "Dezember", or "Januar 2027" when it is not this year: a heading among the birthdays. */
    fun monthHeading(ctx: Context, month: LocalDate, withYear: Boolean): String =
        pattern(ctx, if (withYear) "LLLL yyyy" else "LLLL").format(month).replaceFirstChar { it.titlecase(Lang.locale(ctx)) }

    /** "13. Dezember" / "December 13". */
    fun dayAndMonth(ctx: Context, day: LocalDate): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "d. MMMM" else "MMMM d").format(day)

    /** The start time alone, large on the list's cards: "10:00" / "10:00 AM". */
    fun startClock(ctx: Context, start: Long): String = when {
        Lang.isGerman(ctx) || DateFormat.is24HourFormat(ctx) -> pattern(ctx, "HH:mm")
        else -> pattern(ctx, "h:mm a")
    }.format(zoned(start))

    /**
     * The line below a card's title, without what the date tile, the time beside it and the heading
     * already say: "Erinnerung", "bis 12:00 Uhr", "ganztägig", "bis Mi., 23. Dez.". Ticked off, the
     * tile shows a tick, so the whole date. The series is added by the list, with its symbol.
     */
    fun cardLine(ctx: Context, e: Entry, start: Long?): String {
        if (start == null) return ""
        if (e.done) return whenText(ctx, e, start)
        val c = Lang.context(ctx)
        val t = zoned(start)
        val parts = mutableListOf<String>()
        if (e.kind == Kind.REMINDER) parts += c.getString(R.string.kind_reminder)
        endOf(e, t)?.let { parts += c.getString(R.string.until_day, time(ctx, it)) }
        if (e.allDay) {
            parts += lastDay(e, t)?.let { c.getString(R.string.until_day, pattern(ctx, if (Lang.isGerman(ctx)) "EEE, d. MMM" else "EEE, MMM d").format(it)) }
                ?: c.getString(R.string.photo_all_day)
        }
        return parts.joinToString(" · ")
    }

    /**
     * How long until it starts, for "Up next": "in 45 Min.", "in 1 Std. 30 Min.", "in 5 Std.", "Morgen", "in 4 Tagen",
     * "Jetzt" while it is going on; for a whole day "Heute", "Morgen", "in 4 Tagen".
     */
    fun countdown(ctx: Context, e: Entry, start: Long, now: Long): String {
        val c = Lang.context(ctx)
        val days = ChronoUnit.DAYS.between(zoned(now).toLocalDate(), zoned(start).toLocalDate())
        fun inDays() = c.resources.getQuantityString(R.plurals.countdown_days, days.toInt(), days.toInt())
        if (e.allDay) {
            return when {
                days <= 0L -> c.getString(R.string.due_today)
                days == 1L -> c.getString(R.string.due_tomorrow)
                else -> inDays()
            }
        }
        val minutes = (start - now) / 60_000L
        return when {
            minutes <= 0L -> c.getString(R.string.countdown_now)
            minutes < 60L -> c.getString(R.string.countdown_minutes, minutes.toInt())
            // Close by to the minute ("in 1 Std. 30 Min."), later in whole hours.
            minutes < 3 * 60L && minutes % 60 != 0L -> c.getString(R.string.countdown_hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt())
            minutes < 24 * 60L -> c.getString(R.string.countdown_hours, ((minutes + 30) / 60).toInt())
            days == 1L -> c.getString(R.string.due_tomorrow)
            else -> inDays()
        }
    }

    /** What the built-in rules read from [p] so far: "Morgen, 10:00 Uhr · jede Woche". */
    fun understood(ctx: Context, p: de.silvertax.merks.parse.Parsed, now: Long): String? {
        val at = p.start ?: return null
        val zone = java.time.ZoneId.systemDefault()
        val start = at.atZone(zone).toInstant().toEpochMilli()
        val e = Entry(0, p.kind, p.title, "", start, p.end?.atZone(zone)?.toInstant()?.toEpochMilli(), p.allDay, null, now, repeat = p.repeat)
        val day = compactDay(ctx, e, start, now)
        // "10:00 Uhr" kept together on a narrow card.
        val text = if (p.allDay) day else day + ", " + clock(ctx, e, zoned(start)).replace(' ', '\u00A0')
        return if (p.repeat != null) text + " · " + repeatText(ctx, p.repeat, at.toLocalDate()) else text
    }

    /** "Gleichzeitig: „Zahnarzt“ um 10:00 Uhr", for the first of [overlaps] (see Plan.overlaps). */
    fun overlap(ctx: Context, overlaps: List<Pair<Entry, Long>>): String? {
        val (other, at) = overlaps.firstOrNull() ?: return null
        return Lang.context(ctx).getString(R.string.overlap, other.title, time(ctx, zoned(at)).replace(' ', '\u00A0'))
    }

    /** "13.11.26" / "11/13/26", as usual in the language and region. */
    private fun shortDate(ctx: Context, t: ZonedDateTime): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(Lang.locale(ctx)).format(t)

    /**
     * "jährlich", "alle 2 Wochen", "wöchentlich bis 3. März 2027"; with a date of the series, [on], also
     * "jeden ersten Montag im Monat".
     */
    fun repeatText(ctx: Context, r: Repeat, on: LocalDate? = null): String {
        val rhythm = rhythmText(ctx, r, on)
        val until = r.until ?: return rhythm
        val day = pattern(ctx, if (Lang.isGerman(ctx)) "d. MMMM yyyy" else "MMMM d, yyyy").format(until)
        return Lang.context(ctx).getString(R.string.repeat_until, rhythm, day)
    }

    /** The same for an entry's series, at the date it shows. */
    fun repeatText(ctx: Context, r: Repeat, on: Long): String = repeatText(ctx, r, zoned(on).toLocalDate())

    private fun rhythmText(ctx: Context, r: Repeat, on: LocalDate?): String {
        val c = Lang.context(ctx)
        if (r.unit == RepeatUnit.WORKDAY) return c.getString(R.string.repeat_workdays)
        if ((r.unit == RepeatUnit.NTH_WEEKDAY || r.unit == RepeatUnit.LAST_WEEKDAY) && on != null) {
            val nth = Repeat.nth(on)
            val which = c.getString(
                when {
                    r.unit == RepeatUnit.LAST_WEEKDAY || nth > 4 -> R.string.nth_last
                    nth == 1 -> R.string.nth_1
                    nth == 2 -> R.string.nth_2
                    nth == 3 -> R.string.nth_3
                    else -> R.string.nth_4
                },
            )
            return if (r.every == 1) c.getString(R.string.repeat_nth, which, weekday(ctx, on))
            else c.getString(R.string.repeat_nth_some, which, weekday(ctx, on), r.every)
        }
        return if (r.every == 1) {
            c.getString(
                when (r.unit) {
                    RepeatUnit.DAY -> R.string.repeat_daily
                    RepeatUnit.WEEK -> R.string.repeat_weekly
                    RepeatUnit.MONTH, RepeatUnit.NTH_WEEKDAY, RepeatUnit.LAST_WEEKDAY -> R.string.repeat_monthly
                    RepeatUnit.YEAR, RepeatUnit.WORKDAY -> R.string.repeat_yearly
                },
            )
        } else {
            c.getString(
                when (r.unit) {
                    RepeatUnit.DAY -> R.string.repeat_every_days
                    RepeatUnit.WEEK -> R.string.repeat_every_weeks
                    RepeatUnit.MONTH, RepeatUnit.NTH_WEEKDAY, RepeatUnit.LAST_WEEKDAY -> R.string.repeat_every_months
                    RepeatUnit.YEAR, RepeatUnit.WORKDAY -> R.string.repeat_every_years
                },
                r.every,
            )
        }
    }

    /** One time to remind, in minutes before the start: "2 Stunden vorher", "am Vorabend um 18 Uhr", "zu Beginn". */
    fun lead(ctx: Context, minutes: Int): String {
        val c = Lang.context(ctx)
        fun some(id: Int, n: Int) = c.resources.getQuantityString(id, n, n)
        return when {
            minutes == de.silvertax.merks.parse.Ahead.EVE -> c.getString(R.string.lead_eve)
            minutes == 0 -> c.getString(R.string.lead_start)
            minutes % de.silvertax.merks.parse.Ahead.WEEK == 0 -> some(R.plurals.lead_weeks, minutes / de.silvertax.merks.parse.Ahead.WEEK)
            minutes % de.silvertax.merks.parse.Ahead.DAY == 0 -> some(R.plurals.lead_days, minutes / de.silvertax.merks.parse.Ahead.DAY)
            minutes % 60 == 0 -> some(R.plurals.lead_hours, minutes / 60)
            minutes == 90 -> c.getString(R.string.lead_90)
            else -> some(R.plurals.lead_minutes, minutes)
        }
    }

    /** "Erinnert 2 Stunden vorher und am Vorabend um 18 Uhr", "Erinnert nicht"; null for as the settings say. */
    fun leads(ctx: Context, remind: List<Int>?): String? {
        val c = Lang.context(ctx)
        if (remind == null) return null
        if (remind.isEmpty()) return c.getString(R.string.reminds_not)
        return c.getString(R.string.reminds, android.text.TextUtils.join(", ", remind.map { lead(ctx, it) }))
    }

    /** Date line for the list; [start] is the occurrence to show (the next one for a series). */
    fun whenText(ctx: Context, e: Entry, start: Long? = e.start): String {
        if (start == null) return ""
        val t = zoned(start)
        val text = when {
            !e.allDay -> dayAndTime(ctx, e, t)
            lastDay(e, t) != null -> longDate(ctx, t) + " – " + longDate(ctx, lastDay(e, t)!!)
            else -> longDate(ctx, t)
        }
        return if (e.repeat != null) "$text · ${repeatText(ctx, e.repeat, start)}" else text
    }

    /** One line for the confirmation, e.g. "13.11.26, 10:00 Uhr Zahnarzt bei Neupert". */
    fun oneLine(ctx: Context, e: Entry): String {
        val start = e.start ?: return e.title
        val t = zoned(start)
        val date = when {
            !e.allDay -> shortDate(ctx, t) + ", " + clock(ctx, e, t)
            lastDay(e, t) != null -> shortDate(ctx, t) + " – " + shortDate(ctx, lastDay(e, t)!!)
            else -> shortDate(ctx, t)
        }
        return "$date ${e.title}" + if (e.repeat != null) " (${repeatText(ctx, e.repeat, start)})" else ""
    }

    /** "Heute um 14:30 Uhr", "Tomorrow at 2:30 PM", ... for the reminder notification. */
    fun dueText(ctx: Context, e: Entry, start: Long, now: Long): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        val dayWord = when (ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())) {
            -1L -> c.getString(R.string.due_yesterday)
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> longDate(ctx, t)
        }
        return if (e.allDay) dayWord else c.getString(R.string.due_at, dayWord, time(ctx, t))
    }

    /** The day for the "Up next" display: "Heute", "Morgen", "Fr., 14. Nov."; [short] gives "14.11." / "Nov 14". */
    fun compactDay(ctx: Context, e: Entry, start: Long, now: Long, short: Boolean = false): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        val days = ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())
        val date = when {
            !short -> pattern(ctx, if (Lang.isGerman(ctx)) "EEE, d. MMM" else "EEE, MMM d")
            Lang.isGerman(ctx) -> pattern(ctx, "d.M.")
            else -> pattern(ctx, "MMM d")
        }
        // A holiday that has already begun: "bis Fr., 20. Nov." / "until Fri, Nov 20".
        lastDay(e, t)?.takeIf { days < 0 }?.let { last -> return c.getString(R.string.until_day, date.format(last)) }
        return when (days) {
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> date.format(t)
        }
    }

    /** The time of day for the "Up next" display; nothing for all-day entries. */
    fun compactTime(ctx: Context, e: Entry, start: Long): String? = if (e.allDay) null else time(ctx, zoned(start))

    /** Short "when" for the "Up next" display: "Heute, 10:00 Uhr", "Morgen", "Fr., 14. Nov., 10:00 Uhr". */
    fun compactWhen(ctx: Context, e: Entry, start: Long, now: Long, short: Boolean = false): String =
        listOfNotNull(compactDay(ctx, e, start, now, short), compactTime(ctx, e, start)).joinToString(", ")

    /**
     * "When" beside a widget's date tile, which already shows the day: "Heute, 18:00 Uhr", "Morgen",
     * "10:00–11:00 Uhr", "Ganztägig", or "bis Fr., 20. Nov." for days off that have already begun.
     */
    fun tileWhen(ctx: Context, e: Entry, start: Long, now: Long): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        val days = ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())
        if (days < 0) return compactDay(ctx, e, start, now)
        val time = if (e.allDay) null else clock(ctx, e, t)
        val day = when (days) {
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> null
        }
        return listOfNotNull(day, time).joinToString(", ").ifEmpty { c.getString(R.string.widget_all_day) }
    }

    /** The time of a later entry in a widget, short: "10:00" / "10:00 AM"; nothing for all-day entries. */
    fun rowTime(ctx: Context, e: Entry, start: Long): String? = when {
        e.allDay -> null
        Lang.isGerman(ctx) || DateFormat.is24HourFormat(ctx) -> pattern(ctx, "HH:mm").format(zoned(start))
        else -> pattern(ctx, "h:mm a").format(zoned(start))
    }

    /** The day in front of the later entries in a widget: "Heute", "Morgen", "Mo 16." / "Mon 16". */
    fun rowDay(ctx: Context, start: Long, now: Long): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        return when (ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())) {
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> tileWeekday(ctx, start) + " " + t.dayOfMonth + if (Lang.isGerman(ctx)) "." else ""
        }
    }

    /** "Freitag, 20. November 2026" / "Friday, November 20, 2026", for choosing a day. */
    fun fullDate(ctx: Context, day: LocalDate): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "EEEE, d. MMMM yyyy" else "EEEE, MMMM d, yyyy").format(day)

    /** "Dienstag, 17. November", with the year only when it is not this year's. */
    fun dayText(ctx: Context, day: LocalDate): String =
        if (day.year == LocalDate.now().year) {
            pattern(ctx, if (Lang.isGerman(ctx)) "EEEE, d. MMMM" else "EEEE, MMMM d").format(day)
        } else {
            fullDate(ctx, day)
        }

    /** "14:30 Uhr" / "2:30 PM", for choosing a time. */
    fun clockTime(ctx: Context, t: LocalTime): String = when {
        Lang.isGerman(ctx) -> pattern(ctx, "HH:mm 'Uhr'")
        DateFormat.is24HourFormat(ctx) -> pattern(ctx, "HH:mm")
        else -> pattern(ctx, "h:mm a")
    }.format(t)

    /** The time of a date found on a photo: "10:30 Uhr", "14:30–17:00 Uhr", "ganztägig", "bis Mittwoch, 23. Dezember 2026". */
    fun photoTime(ctx: Context, d: PhotoDate): String {
        val c = Lang.context(ctx)
        val t = d.time ?: return d.lastDay?.let { c.getString(R.string.photo_until, dayText(ctx, it)) } ?: c.getString(R.string.photo_all_day)
        val end = d.end ?: return clockTime(ctx, t)
        return when {
            Lang.isGerman(ctx) -> pattern(ctx, "HH:mm").format(t) + "–" + clockTime(ctx, end)
            DateFormat.is24HourFormat(ctx) -> clockTime(ctx, t) + "–" + clockTime(ctx, end)
            else -> clockTime(ctx, t) + " – " + clockTime(ctx, end)
        }
    }

    /** Weekday, day and month for the date tile of a list entry: "Mi", "18" and "Nov". */
    fun tileWeekday(ctx: Context, start: Long): String = pattern(ctx, "EEE").format(zoned(start)).trimEnd('.')

    fun tileDay(start: Long): String = zoned(start).dayOfMonth.toString()

    fun tileMonth(ctx: Context, start: Long): String = pattern(ctx, "MMM").format(zoned(start)).trimEnd('.')

    fun stamp(ctx: Context, millis: Long): String = zoned(millis).let { shortDate(ctx, it) + ", " + time(ctx, it) }

    fun savedLabel(ctx: Context, e: Entry): Int = when {
        e.kind == Kind.REMINDER -> R.string.saved_reminder
        e.kind == Kind.NOTE -> R.string.saved_note
        e.calendarEventId != null -> R.string.saved_appointment
        // Not in the calendar on purpose: nothing to point out.
        Prefs.ownCalendar(ctx) -> R.string.saved_appointment_own
        else -> R.string.saved_appointment_local
    }
}
