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

    /**
     * Whether [day] needs its year said: not the coming months, whose next "14 January" is plain, but what
     * is almost a year ahead or more, and what was last year.
     */
    private fun needsYear(day: LocalDate, today: LocalDate = LocalDate.now()): Boolean =
        !day.isBefore(today.plusMonths(11)) || (day.year < today.year && day.isBefore(today.minusMonths(1)))

    /** "Freitag, 13. November" / "Friday, November 13"; with the year when it needs one. */
    private fun longDate(ctx: Context, t: ZonedDateTime): String = when {
        needsYear(t.toLocalDate()) -> fullDate(ctx, t.toLocalDate())
        else -> pattern(ctx, if (Lang.isGerman(ctx)) "EEEE, d. MMMM" else "EEEE, MMMM d").format(t)
    }

    /** "Fr., 13. Nov." / "Fri, Nov 13"; with the year when it needs one. */
    fun mediumDate(ctx: Context, day: LocalDate): String {
        val year = needsYear(day)
        return pattern(ctx, if (Lang.isGerman(ctx)) (if (year) "EEE, d. MMM yyyy" else "EEE, d. MMM") else (if (year) "EEE, MMM d, yyyy" else "EEE, MMM d")).format(day)
    }

    private fun mediumDate(ctx: Context, t: ZonedDateTime): String = mediumDate(ctx, t.toLocalDate())

    /** "Fr., 13. Nov., 14:30 Uhr" / "Fri, Nov 13, 2:30 PM", with the end when there is one. */
    private fun dayAndTime(ctx: Context, e: Entry, t: ZonedDateTime): String = mediumDate(ctx, t) + ", " + clock(ctx, e, t)

    /** The last day of an all-day entry that runs over several days, for the occurrence starting at [t]. */
    private fun lastDay(e: Entry, t: ZonedDateTime): ZonedDateTime? =
        Plan.extraDays(e, t.zone).takeIf { it > 0 }?.let { t.plusDays(it) }

    /** When this occurrence of an appointment with a time ends, if that was said. */
    private fun endOf(e: Entry, t: ZonedDateTime): ZonedDateTime? {
        if (e.allDay || e.kind != Kind.APPOINTMENT) return null
        val start = e.start ?: return null
        val end = e.end ?: return null
        if (end <= start) return null
        return t.plus(Duration.ofMillis(end - start))
    }

    /**
     * "14:00 Uhr", or "14:00–16:00 Uhr" / "2:00 PM – 4:00 PM" when the end is known, past midnight too
     * ("22:00–01:00 Uhr"); days later "18:00 Uhr – So., 20. Dez., 12:00 Uhr".
     */
    private fun clock(ctx: Context, e: Entry, t: ZonedDateTime): String {
        val end = endOf(e, t) ?: return time(ctx, t)
        return when {
            Plan.daysApart(t, end) -> time(ctx, t) + " – " + mediumDate(ctx, end) + ", " + time(ctx, end)
            Lang.isGerman(ctx) -> pattern(ctx, "HH:mm").format(t) + "–" + time(ctx, end)
            DateFormat.is24HourFormat(ctx) -> time(ctx, t) + "–" + time(ctx, end)
            else -> time(ctx, t) + " – " + time(ctx, end)
        }
    }

    /** The time of an occurrence, with its end: "10:00 Uhr", "10:00–10:45 Uhr". */
    fun clockText(ctx: Context, e: Entry, start: Long): String = clock(ctx, e, zoned(start))

    /** "Sonntag" / "Sunday". */
    fun weekday(ctx: Context, day: LocalDate): String = pattern(ctx, "EEEE").format(day)

    /** "Dezember", or "Januar 2027" when it is not this year: a heading among the birthdays. */
    fun monthHeading(ctx: Context, month: LocalDate, withYear: Boolean): String =
        pattern(ctx, if (withYear) "LLLL yyyy" else "LLLL").format(month).replaceFirstChar { it.titlecase(Lang.locale(ctx)) }

    /** "13. Dezember" / "December 13". */
    fun dayAndMonth(ctx: Context, day: LocalDate): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "d. MMMM" else "MMMM d").format(day)

    /** "Sonntag, 13. Dezember" / "Sunday, December 13". */
    fun weekdayAndDate(ctx: Context, day: LocalDate): String = weekday(ctx, day) + ", " + dayAndMonth(ctx, day)

    /** "5. Januar bis 21. Dezember 2027": the first and the last of many dates; the year when it is not this one. */
    fun span(ctx: Context, first: LocalDate, last: LocalDate): String {
        val start = if (first.year == last.year) dayAndMonth(ctx, first) else dayOfBirth(ctx, first)
        val end = if (last.year == LocalDate.now().year) dayAndMonth(ctx, last) else dayOfBirth(ctx, last)
        return Lang.context(ctx).getString(R.string.span, start, end)
    }

    /** The start time alone, where there is little room: "10:00" / "10:00 AM". */
    fun startClock(ctx: Context, start: Long): String = plainClock(ctx, zoned(start).toLocalTime())

    /** A time without a word to it, where its place says what it is: "10:00" / "10:00 AM". */
    fun plainClock(ctx: Context, t: LocalTime): String = when {
        Lang.isGerman(ctx) || DateFormat.is24HourFormat(ctx) -> pattern(ctx, "HH:mm")
        else -> pattern(ctx, "h:mm a")
    }.format(t)

    /** From when until when, without a word to it: "10:00–10:45" / "10:00 AM – 10:45 AM". */
    fun clocks(ctx: Context, e: Entry, start: Long): String {
        val t = zoned(start)
        val end = endOf(e, t)?.takeIf { !Plan.daysApart(t, it) } ?: return startClock(ctx, start)
        val plain = Lang.isGerman(ctx) || DateFormat.is24HourFormat(ctx)
        return startClock(ctx, start) + (if (plain) "–" else " – ") + startClock(ctx, end.toInstant().toEpochMilli())
    }

    /**
     * The time on a block of the list, from when until when: "10:00 Uhr", "10:00–11:30 Uhr"; when it ends days
     * later, only when it begins (the rest says [blockLine]). Null for a whole day.
     */
    fun blockTime(ctx: Context, e: Entry, start: Long): String? {
        if (e.allDay) return null
        val t = zoned(start)
        return if (endOf(e, t)?.let { Plan.daysApart(t, it) } == true) time(ctx, t) else clock(ctx, e, t)
    }

    /**
     * What else there is to say on a block, besides the day in front of it and its time: "bis Mi., 23. Dez., 12:00 Uhr",
     * "bis Mi., 23. Dez.", "wird 80", "ganztägig"; nothing for most. The series is added by the list, with its symbol.
     */
    fun blockLine(ctx: Context, e: Entry, start: Long?): String {
        if (start == null) return ""
        val c = Lang.context(ctx)
        val t = zoned(start)
        endOf(e, t)?.takeIf { Plan.daysApart(t, it) }?.let { return c.getString(R.string.until_day, mediumDate(ctx, it) + ", " + time(ctx, it)) }
        if (!e.allDay) return ""
        lastDay(e, t)?.let { return c.getString(R.string.until_day, mediumDate(ctx, it)) }
        // Someone's day is a whole one anyway.
        return turning(ctx, e, start) ?: if (Plan.isBirthday(e)) "" else c.getString(R.string.photo_all_day)
    }

    /** "Heute" or "Morgen", where that is when it is; null for any other day. */
    fun nearDay(ctx: Context, start: Long, today: LocalDate = LocalDate.now()): String? = when (ChronoUnit.DAYS.between(today, zoned(start).toLocalDate())) {
        0L -> Lang.context(ctx).getString(R.string.due_today)
        1L -> Lang.context(ctx).getString(R.string.due_tomorrow)
        else -> null
    }

    /** "wird 80", on a birthday whose year of birth is known; else null. */
    fun turning(ctx: Context, e: Entry, start: Long): String? =
        Plan.turning(e, start, ZoneId.systemDefault())?.let { Lang.context(ctx).getString(R.string.turning, it) }

    /** The same for its next date. */
    fun turning(ctx: Context, e: Entry): String? =
        Plan.currentStart(e, System.currentTimeMillis(), ZoneId.systemDefault())?.let { turning(ctx, e, it) }

    /** How old someone born in [year] gets the next time, whose birthday is on [day] (its year does not matter); null before the first one. */
    private fun nextAge(day: LocalDate, year: Int): Int? = (Store.nextDate(day).year - year).takeIf { it in 1..130 }

    /** "wird 81" for them. */
    fun turning(ctx: Context, day: LocalDate, year: Int): String? = nextAge(day, year)?.let { Lang.context(ctx).getString(R.string.turning, it) }

    /** "Wird 81 am 3. März." for them, "Wird heute 81." on the day. */
    fun age(ctx: Context, day: LocalDate, year: Int): String? {
        val c = Lang.context(ctx)
        val n = nextAge(day, year) ?: return null
        return if (Store.nextDate(day) == LocalDate.now()) c.getString(R.string.birthday_turns_today, n) else c.getString(R.string.birthday_turns_on, n, dayAndMonth(ctx, day))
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

    /** [p] as the entry it would become, to show it before it is saved. */
    fun preview(p: de.silvertax.merks.parse.Parsed, now: Long): Entry {
        fun millis(t: java.time.LocalDateTime?) = t?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        return Entry(0, p.kind, p.title, "", millis(p.start), millis(p.end), p.allDay, null, now, repeat = p.repeat, remind = p.remind, born = p.born)
    }

    /** What the built-in rules read from [p] so far: "Morgen, 10:00 Uhr · jede Woche". */
    fun understood(ctx: Context, p: de.silvertax.merks.parse.Parsed, now: Long): String? {
        val at = p.start ?: return null
        val e = preview(p, now)
        val start = e.start!!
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

    /**
     * One time to remind, in minutes before the start: "2 Stunden vorher", "am Vorabend um 18 Uhr", "zu Beginn";
     * of a [wholeDay], which has no hour to count back from, "am Tag selbst".
     */
    fun lead(ctx: Context, minutes: Int, wholeDay: Boolean = false): String {
        val c = Lang.context(ctx)
        fun some(id: Int, n: Int) = c.resources.getQuantityString(id, n, n)
        // A day and a time, from a calendar file: "am Vorabend um 19:00 Uhr", "3 Tage vorher um 09:00 Uhr".
        de.silvertax.merks.parse.Ahead.dayAndMinute(minutes)?.let { (days, minute) ->
            val time = clockTime(ctx, LocalTime.of(minute / 60, minute % 60))
            return if (days == 1 && minute >= 17 * 60) c.getString(R.string.lead_eve_at, time)
            else c.getString(R.string.lead_at, lead(ctx, days * de.silvertax.merks.parse.Ahead.DAY, wholeDay = true), time)
        }
        return when {
            minutes == de.silvertax.merks.parse.Ahead.EVE -> c.getString(R.string.lead_eve)
            wholeDay && minutes < de.silvertax.merks.parse.Ahead.DAY -> c.getString(R.string.lead_same_day)
            minutes == 0 -> c.getString(R.string.lead_start)
            minutes % de.silvertax.merks.parse.Ahead.WEEK == 0 -> some(R.plurals.lead_weeks, minutes / de.silvertax.merks.parse.Ahead.WEEK)
            minutes % de.silvertax.merks.parse.Ahead.DAY == 0 -> some(R.plurals.lead_days, minutes / de.silvertax.merks.parse.Ahead.DAY)
            minutes % 60 == 0 -> some(R.plurals.lead_hours, minutes / 60)
            minutes == 90 -> c.getString(R.string.lead_90)
            minutes > 120 -> c.resources.getQuantityString(R.plurals.lead_hours_minutes, minutes % 60, minutes / 60, minutes % 60)
            else -> some(R.plurals.lead_minutes, minutes)
        }
    }

    /** "Erinnert 2 Stunden vorher, am Vorabend um 18 Uhr", "Erinnert nicht"; null for as the settings say. */
    fun leads(ctx: Context, remind: List<Int>?, wholeDay: Boolean = false): String? {
        val c = Lang.context(ctx)
        if (remind == null) return null
        if (remind.isEmpty()) return c.getString(R.string.reminds_not)
        return c.getString(R.string.reminds, remind.map { lead(ctx, it, wholeDay) }.distinct().joinToString(", "))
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

    /**
     * The date an entry is confirmed with: its first one; on a birthday the day of birth, or the next one when its
     * year is not known, since the series may begin in a year that says nothing (see Store.saveAll).
     */
    private fun firstShown(e: Entry): Long? {
        val start = e.start ?: return null
        if (!Plan.hasAge(e)) return start
        val zone = ZoneId.systemDefault()
        val year = Plan.birthYear(e, zone) ?: return Plan.currentStart(e, System.currentTimeMillis(), zone)
        return java.time.MonthDay.from(zoned(start)).atYear(year).atTime(zoned(start).toLocalTime()).atZone(zone).toInstant().toEpochMilli()
    }

    /** When it is, for the confirmation; on a birthday "14. Februar 1946 · wird 81", the weekday of a birth says nothing. */
    fun confirmed(ctx: Context, e: Entry): String {
        val first = firstShown(e)
        val age = turning(ctx, e) ?: return whenText(ctx, e, first)
        return dayOfBirth(ctx, zoned(first!!).toLocalDate()) + " · " + age
    }

    /** One line for the confirmation, e.g. "13.11.26, 10:00 Uhr Zahnarzt bei Neupert". */
    fun oneLine(ctx: Context, e: Entry): String {
        val start = firstShown(e) ?: return e.title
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
        if (e.allDay) return listOfNotNull(dayWord, turning(ctx, e, start)).joinToString(" · ")
        return c.getString(R.string.due_at, dayWord, time(ctx, t))
    }

    /** The day for the "Up next" display: "Heute", "Morgen", "Fr., 14. Nov."; [short] gives "14.11." / "Nov 14". */
    fun compactDay(ctx: Context, e: Entry, start: Long, now: Long, short: Boolean = false): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        val days = ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())
        fun date(d: ZonedDateTime) = when {
            !short -> mediumDate(ctx, d)
            Lang.isGerman(ctx) -> pattern(ctx, "d.M.").format(d)
            else -> pattern(ctx, "MMM d").format(d)
        }
        if (days < 0) {
            // A holiday that has already begun: "bis Fr., 20. Nov." / "until Fri, Nov 20"; a night out: "bis 01:00 Uhr".
            lastDay(e, t)?.let { return c.getString(R.string.until_day, date(it)) }
            endOf(e, t)?.let { return c.getString(R.string.until_day, if (it.toLocalDate() == zoned(now).toLocalDate()) time(ctx, it) else date(it)) }
        }
        return when (days) {
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> date(t)
        }
    }

    /** Going on since an earlier day: then its end says more than its start. */
    private fun begunBefore(e: Entry, start: Long, now: Long): Boolean =
        zoned(start).toLocalDate().isBefore(zoned(now).toLocalDate()) && endOf(e, zoned(start)) != null

    /** The time of day for the "Up next" display; nothing for all-day entries. */
    fun compactTime(ctx: Context, e: Entry, start: Long): String? = if (e.allDay) null else time(ctx, zoned(start))

    /** Short "when" for the "Up next" display: "Heute, 10:00 Uhr", "Morgen", "Fr., 14. Nov., 10:00 Uhr". */
    fun compactWhen(ctx: Context, e: Entry, start: Long, now: Long, short: Boolean = false): String =
        listOfNotNull(compactDay(ctx, e, start, now, short), compactTime(ctx, e, start).takeIf { !begunBefore(e, start, now) }).joinToString(", ")

    /**
     * "When" beside the day a widget has in front: "Heute, 18:00 Uhr", "Morgen",
     * "Morgen, 10:00–11:00", "10:00–11:00 Uhr", "Ganztägig", or "bis Fr., 20. Nov." for days off that have
     * already begun. With less room ([tight]) shorter, "Morgen, 10:00".
     */
    private fun tileWhen(ctx: Context, e: Entry, start: Long, now: Long, tight: Boolean = false): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        val days = ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())
        if (days < 0) return compactDay(ctx, e, start, now)
        val day = when (days) {
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> null
        }
        val end = endOf(e, t)
        val time = when {
            e.allDay -> null
            tight && day != null -> startClock(ctx, start)
            // With the day in front there is no room for all of it: "Uhr" goes, or the end where the hours are longer.
            day != null && end != null -> if (Lang.isGerman(ctx) || DateFormat.is24HourFormat(ctx)) clocks(ctx, e, start) else time(ctx, t)
            else -> clock(ctx, e, t)
        }
        return listOfNotNull(day, time).joinToString(", ").ifEmpty { c.getString(R.string.widget_all_day) }
    }

    /**
     * "When" for a widget, the longest way to say it first, so it can take the first that fits:
     * "Mo., 28. Dez., 10:00 Uhr", "28.12., 10:00 Uhr", "28.12., 10:00", "Mo 10:00". Beside the day in front
     * ([tile]), which says the date, "Morgen, 10:00 Uhr", "Morgen, 10:00", "10:00".
     */
    fun whens(ctx: Context, e: Entry, start: Long, now: Long, tile: Boolean): List<String> {
        val days = ChronoUnit.DAYS.between(zoned(now).toLocalDate(), zoned(start).toLocalDate())
        val clock = startClock(ctx, start)
        if (tile) {
            if (days < 0) return listOf(compactDay(ctx, e, start, now), compactDay(ctx, e, start, now, short = true)).distinct()
            val said = tileWhen(ctx, e, start, now)
            // How old someone turns, where there is room for it.
            val age = turning(ctx, e, start)?.let { if (days < 2) "$said · $it" else it.replaceFirstChar { c -> c.titlecase(Lang.locale(ctx)) } }
            return (if (e.allDay) listOfNotNull(age, said) else listOf(said, tileWhen(ctx, e, start, now, tight = true), clock)).distinct()
        }
        val long = compactWhen(ctx, e, start, now)
        val short = compactWhen(ctx, e, start, now, short = true)
        val age = turning(ctx, e, start)?.takeIf { e.allDay }
        if (e.allDay || begunBefore(e, start, now)) return listOfNotNull(age?.let { "$long · $it" }, age?.let { "$short · $it" }, long, short).distinct()
        return listOfNotNull(
            long,
            short,
            compactDay(ctx, e, start, now, short = true) + ", " + clock,
            // The weekday alone says it only for the days ahead; for today the time alone does.
            when (days) {
                0L -> clock
                in 1L..6L -> tileWeekday(ctx, start) + " " + clock
                else -> null
            },
        ).distinct()
    }

    /** The time of a later entry in a widget, short: "10:00" / "10:00 AM"; nothing for all-day entries. */
    fun rowTime(ctx: Context, e: Entry, start: Long): String? = when {
        e.allDay -> null
        Lang.isGerman(ctx) || DateFormat.is24HourFormat(ctx) -> pattern(ctx, "HH:mm").format(zoned(start))
        else -> pattern(ctx, "h:mm a").format(zoned(start))
    }

    /**
     * The day in front of the later entries in a widget: "Heute", "Morgen", "Mo 16." / "Mon 16"; a month
     * ahead or more "14. Feb" / "Feb 14", so it is not taken for the next 14th.
     */
    fun rowDay(ctx: Context, start: Long, now: Long): String {
        val c = Lang.context(ctx)
        val t = zoned(start)
        return when (ChronoUnit.DAYS.between(zoned(now).toLocalDate(), t.toLocalDate())) {
            0L -> c.getString(R.string.due_today)
            1L -> c.getString(R.string.due_tomorrow)
            else -> when {
                t.toLocalDate().isBefore(zoned(now).toLocalDate().plusMonths(1)) -> tileWeekday(ctx, start) + " " + t.dayOfMonth + if (Lang.isGerman(ctx)) "." else ""
                Lang.isGerman(ctx) -> t.dayOfMonth.toString() + ". " + tileMonth(ctx, start)
                else -> tileMonth(ctx, start) + " " + t.dayOfMonth
            }
        }
    }

    /** "Freitag, 20. November 2026" / "Friday, November 20, 2026", for choosing a day. */
    fun fullDate(ctx: Context, day: LocalDate): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "EEEE, d. MMMM yyyy" else "EEEE, MMMM d, yyyy").format(day)

    /** "12. April 1985" / "April 12, 1985". */
    fun dayOfBirth(ctx: Context, day: LocalDate): String =
        pattern(ctx, if (Lang.isGerman(ctx)) "d. MMMM yyyy" else "MMMM d, yyyy").format(day)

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
        // Until some days later: "15:00 Uhr bis Mittwoch, 23. Dezember 2026, 11:00 Uhr".
        d.lastDay?.takeIf { it.isAfter(d.day) }?.let { return clockTime(ctx, t) + " " + c.getString(R.string.photo_until, dayText(ctx, it) + ", " + clockTime(ctx, end)) }
        return when {
            Lang.isGerman(ctx) -> pattern(ctx, "HH:mm").format(t) + "–" + clockTime(ctx, end)
            DateFormat.is24HourFormat(ctx) -> clockTime(ctx, t) + "–" + clockTime(ctx, end)
            else -> clockTime(ctx, t) + " – " + clockTime(ctx, end)
        }
    }

    /** Weekday, day and month for the day in front of an entry: "Mi", "18" and "Nov". */
    fun tileWeekday(ctx: Context, start: Long): String = pattern(ctx, "EEE").format(zoned(start)).trimEnd('.')

    fun tileDay(start: Long): String = zoned(start).dayOfMonth.toString()

    fun tileMonth(ctx: Context, start: Long): String = pattern(ctx, "MMM").format(zoned(start)).trimEnd('.')

    fun stamp(ctx: Context, millis: Long): String = zoned(millis).let { shortDate(ctx, it) + ", " + time(ctx, it) }

    fun savedLabel(ctx: Context, e: Entry): Int = when {
        e.kind == Kind.REMINDER -> R.string.saved_reminder
        e.kind == Kind.NOTE -> R.string.saved_note
        Plan.hasAge(e) -> R.string.saved_birthday
        e.calendarEventId != null -> R.string.saved_appointment
        // Not in the calendar on purpose: nothing to point out.
        Prefs.ownCalendar(ctx) -> R.string.saved_appointment_own
        else -> R.string.saved_appointment_local
    }
}
