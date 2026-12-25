package de.silvertax.merks

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import de.silvertax.merks.parse.Kind
import java.time.ZoneId

object Scheduler {
    internal const val CHANNEL = "reminders"
    internal const val CONFIRM_CHANNEL = "confirm"
    const val ACTION_DONE = "de.silvertax.merks.DONE"
    const val ACTION_SEEN = "de.silvertax.merks.SEEN"
    const val ACTION_SNOOZE = "de.silvertax.merks.SNOOZE"

    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    /** The alarm of entry [id], and for when it is ([at]): so the same reminder is never shown twice. */
    private fun pending(ctx: Context, id: Long, at: Long): PendingIntent = PendingIntent.getBroadcast(
        ctx, id.toInt(), Intent(ctx, AlarmReceiver::class.java).putExtra("id", id).putExtra(EXTRA_AT, at), FLAGS,
    )

    /** When the alarm that rang was set for. */
    const val EXTRA_AT = "at"

    /** The alarm of entry [id] if one was ever made, without making one. */
    private fun existing(ctx: Context, id: Long): PendingIntent? = PendingIntent.getBroadcast(
        ctx, id.toInt(), Intent(ctx, AlarmReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * How far ahead an alarm is set. Android lets an app have about 500 alarms at a time, and a calendar
     * taken over can bring more appointments than that: what is further ahead gets its alarm from the
     * daily look ahead (see [lookAhead]) once it comes this near.
     */
    const val HORIZON = 30L * 24 * 60 * 60 * 1000

    const val ACTION_LOOK_AHEAD = "de.silvertax.merks.LOOK_AHEAD"

    /** Sets the alarm for the entry's next notification, or clears it when nothing is left. */
    @Synchronized
    fun schedule(ctx: Context, e: Entry, reminding: Reminding = Prefs.reminding(ctx)) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val at = Plan.nextTrigger(e, now, reminding, ZoneId.systemDefault())
        if (at == null || at > now + HORIZON) {
            existing(ctx, e.id)?.let { am.cancel(it) }
            if (at != null) lookAhead(ctx)
            return
        }
        val pi = pending(ctx, e.id, at)
        try {
            if (exact(ctx)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (ex: IllegalStateException) {
            // Too many alarms after all: this one is tried again by the look ahead, rather than the app crashing.
            lookAhead(ctx)
        }
    }

    /**
     * Once a day, at 3 at night, the alarms are set anew, so what was too far ahead gets its alarm in
     * time. The same time each day, so that saving entries again and again cannot keep putting it off.
     */
    private fun lookAhead(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val zone = ZoneId.systemDefault()
        val now = java.time.ZonedDateTime.now(zone)
        val today = now.toLocalDate().atTime(3, 0).atZone(zone)
        val at = (if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(3, 0).atZone(zone)).toInstant().toEpochMilli()
        val pi = PendingIntent.getBroadcast(
            ctx, LOOK_AHEAD_ID, Intent(ctx, BootReceiver::class.java).setAction(ACTION_LOOK_AHEAD), FLAGS,
        )
        // Not to the minute, and without waking the phone: a few hours either way do not matter here.
        am.set(AlarmManager.RTC, at, pi)
    }

    private const val LOOK_AHEAD_ID = -77

    fun cancel(ctx: Context, id: Long) {
        existing(ctx, id)?.let { ctx.getSystemService(AlarmManager::class.java).cancel(it) }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancel(id.toInt())
        nm.cancel(confirmId(id))
    }

    fun dismiss(ctx: Context, id: Long) = ctx.getSystemService(NotificationManager::class.java).cancel(id.toInt())

    fun dismissConfirm(ctx: Context, id: Long) = ctx.getSystemService(NotificationManager::class.java).cancel(confirmId(id))

    /** Sets every alarm anew. Each entry is read right before, so one changed meanwhile gets its new alarm. */
    fun rescheduleAll(ctx: Context) {
        val db = Db(ctx)
        val reminding = Prefs.reminding(ctx)
        for (id in db.all().map { it.id }) {
            synchronized(this) { db.get(id)?.let { schedule(ctx, it, reminding) } }
        }
    }

    /**
     * Shows the reminder of entry [id] that was due at [at], unless that one was shown already: the
     * alarm and the look back after a restart ([catchUp]) may both come for it. Then lines up the next
     * one: the hour before after the evening before, or the next date of a series.
     */
    @Synchronized
    fun ring(ctx: Context, id: Long, at: Long, now: Long = System.currentTimeMillis()) {
        val db = Db(ctx)
        val e = db.get(id) ?: return
        // A clock set back since then must not keep a reminder from being shown.
        val shown = e.reminded?.takeIf { it <= now }
        if (!e.done && (shown == null || shown < at)) {
            notify(ctx, e, at)
            db.setReminded(id, now)
        }
        db.get(id)?.let { schedule(ctx, it) }
    }

    /**
     * Makes up for reminders that came due while the phone was off or the app was stopped: Android
     * keeps no alarms across that. Only what still matters (see [Plan.missed]). Returns how many.
     */
    fun catchUp(ctx: Context, now: Long = System.currentTimeMillis()): Int {
        val since = Prefs.remindersSince(ctx, now)
        val zone = ZoneId.systemDefault()
        val reminding = Prefs.reminding(ctx)
        var n = 0
        for (e in Db(ctx).all()) {
            val at = Plan.missed(e, now, reminding, zone, since) ?: continue
            ring(ctx, e.id, at, now)
            n++
        }
        return n
    }

    /** Whether reminders can be seen at all: notifications are allowed, and so is the channel for reminders. */
    fun canRemind(ctx: Context): Boolean = channelOn(ctx, CHANNEL)

    /** A channel not made yet counts as on: it will be, when first used. */
    private fun channelOn(ctx: Context, id: String): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return nm.areNotificationsEnabled() && nm.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Whether alarms ring to the minute; Android 12 lets the user switch that off. */
    fun exact(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun action(ctx: Context, e: Entry, action: String, minutes: Int, label: Int): Notification.Action {
        val texts = Lang.context(ctx)
        val intent = Intent(ctx, ActionReceiver::class.java)
            .setAction(if (minutes > 0) "$action.$minutes" else action)
            .putExtra("id", e.id).putExtra("minutes", minutes)
        return Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_mic),
            texts.getString(label),
            PendingIntent.getBroadcast(ctx, e.id.toInt(), intent, FLAGS),
        ).build()
    }

    /** From when on a reminder counts as late, and says what time it was for. */
    private const val LATE = 5 * 60_000L

    /** A tap on a notification: the list with the details of [e] open, where it can be ticked off or changed. */
    private fun open(ctx: Context, e: Entry): PendingIntent =
        PendingIntent.getActivity(ctx, e.id.toInt(), MainActivity.entryIntent(ctx, e.id), FLAGS)

    /**
     * The reminder itself, with "Erledigt" and two "later" buttons. An appointment gets "OK" instead: it
     * is not done before it took place, and "OK" a day ahead must not cancel the reminder an hour ahead.
     */
    fun notify(ctx: Context, e: Entry, at: Long = System.currentTimeMillis()) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val texts = Lang.context(ctx)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, texts.getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH),
        )
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val start = (if (e.kind == Kind.APPOINTMENT) Plan.upcoming(e, minOf(at, now), zone)?.start else null)
            ?: Plan.currentStart(e, now, zone) ?: return
        // A reminder made up for later says when it was meant for.
        val late = e.kind == Kind.REMINDER && now - at > LATE
        val birthday = Plan.isBirthday(e)
        // Reminded ahead of its time, by a time of its own or of the birthdays: then it says when it is due.
        val ahead = e.kind == Kind.REMINDER && (!e.remind.isNullOrEmpty() || birthday) && start - now >= 2 * 60_000L
        val text = when {
            // It is about the day, whatever time it rings at: "Heute · wird 80", "Morgen · wird 80".
            birthday -> Format.dueText(ctx, e.copy(allDay = true), start, now)
            late -> texts.getString(R.string.notif_reminder_late, Format.dueText(ctx, e, at, now))
            e.kind == Kind.REMINDER && !ahead -> texts.getString(R.string.notif_reminder)
            else -> Format.dueText(ctx, e, start, now)
        }
        // The note is what matters now, e.g. what to bring: shown right away, with an appointment's time.
        val note = e.note?.takeIf { it.isNotBlank() }
        val line = when {
            note == null -> text
            e.kind == Kind.REMINDER && !late && !ahead && !birthday -> note
            else -> text + " · " + note.lines().joinToString(" · ") { it.trim() }
        }
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_merks)
            .setColor(ctx.getColor(R.color.brand_teal))
            .setContentTitle(e.title)
            .setContentText(line)
            .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(note, text).joinToString("\n")))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open(ctx, e))
            .setAutoCancel(true)
            .addAction(
                if (e.kind == Kind.APPOINTMENT) action(ctx, e, ACTION_SEEN, 0, R.string.action_seen)
                else action(ctx, e, ACTION_DONE, 0, R.string.action_done),
            )
            .addAction(action(ctx, e, ACTION_SNOOZE, 15, R.string.action_snooze_15))
            .addAction(action(ctx, e, ACTION_SNOOZE, 60, R.string.action_snooze_60))
            .build()
        nm.notify(e.id.toInt(), n)
    }

    private fun confirmId(id: Long): Int = (id + 1_000_000).toInt()

    fun canConfirmByNotification(ctx: Context): Boolean = channelOn(ctx, CONFIRM_CHANNEL)

    /** What a confirmation is about: a new entry, a new date for one, a note added to one, one deleted, or one date of a series left out. */
    enum class Confirm { NEW, CHANGED, NOTED, REMOVED, LEFT_OUT }

    /**
     * Tells the user what was just saved, with a way to take it back, one to change the date by voice and
     * one to add a note by voice. For a change or a note, "Undo" puts the old version back instead of
     * deleting; [added] is the note that was just added, or the date left out. A birthday that was there
     * already and only gained its year counts as changed.
     */
    fun confirm(ctx: Context, e: Entry, said: Confirm = Confirm.NEW, added: String? = null) {
        val how = if (said == Confirm.NEW && Prefs.hasBefore(ctx, e.id)) Confirm.CHANGED else said
        val changed = how != Confirm.NEW
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val texts = Lang.context(ctx)
        nm.createNotificationChannel(
            NotificationChannel(CONFIRM_CHANNEL, texts.getString(R.string.channel_confirm), NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null) },
        )
        val undo = PendingIntent.getBroadcast(
            ctx, confirmId(e.id), Intent(ctx, UndoReceiver::class.java).putExtra("id", e.id).putExtra("changed", changed), FLAGS,
        )
        val change = PendingIntent.getActivity(
            ctx, confirmId(e.id),
            RecordActivity.changeIntent(ctx, e.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            FLAGS,
        )
        // Its own request code: two intents for the same screen that differ only in extras would be one.
        val addNote = PendingIntent.getActivity(
            ctx, (e.id + 2_000_000).toInt(),
            RecordActivity.noteIntent(ctx, e.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            FLAGS,
        )
        // With another appointment at the same time, said right away: on one line while small, below when opened.
        val lines = when (how) {
            Confirm.NOTED -> listOf(e.title + ": " + Store.tidyNote(added.orEmpty()))
            Confirm.LEFT_OUT -> listOf(e.title + ": " + added.orEmpty())
            Confirm.REMOVED -> listOf(Format.oneLine(ctx, e))
            else -> listOfNotNull(Format.oneLine(ctx, e), Format.turning(ctx, e), Format.leads(ctx, e.remind, e.allDay), Store.warning(ctx, e))
        }
        val text = lines.joinToString(" · ")
        val title = when (how) {
            Confirm.NEW -> Format.savedLabel(ctx, e)
            Confirm.CHANGED -> R.string.changed_label
            Confirm.NOTED -> R.string.note_added
            Confirm.REMOVED -> R.string.removed_label
            Confirm.LEFT_OUT -> R.string.left_out_label
        }
        fun button(label: Int, intent: PendingIntent) =
            Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_mic), texts.getString(label), intent).build()
        val n = Notification.Builder(ctx, CONFIRM_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_merks)
            .setColor(ctx.getColor(R.color.brand_teal))
            .setContentTitle(texts.getString(title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setContentIntent(if (how == Confirm.REMOVED) PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), FLAGS) else open(ctx, e))
            .setAutoCancel(true)
            .addAction(button(R.string.undo, undo))
            .apply {
                if (how == Confirm.REMOVED) return@apply
                addAction(button(R.string.change, change))
                // A note goes with an appointment or a reminder, e.g. what to bring.
                if (e.kind != Kind.NOTE) addAction(button(R.string.note_add_short, addNote))
            }
            .build()
        nm.notify(confirmId(e.id), n)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val now = System.currentTimeMillis()
        // Moved in the phone's calendar meanwhile: then it reminds at the new time instead.
        if (CalendarSync.beforeRinging(ctx, id)) return
        Scheduler.ring(ctx, id, intent.getLongExtra(Scheduler.EXTRA_AT, now).coerceAtMost(now), now)
        Glance.refresh(ctx)
    }
}

/** "Erledigt", "OK" and "Später erinnern" on the reminder notification. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val db = Db(ctx)
        val e = db.get(id) ?: run {
            // Already gone, e.g. tidied away as past: the notification goes too.
            Scheduler.dismiss(ctx, id)
            return
        }
        val minutes = intent.getIntExtra("minutes", 0)
        when {
            minutes > 0 -> db.setSnooze(id, System.currentTimeMillis() + minutes * 60_000L)
            // Only this notification goes; the reminders still to come for the appointment stay.
            intent.action == Scheduler.ACTION_SEEN -> db.setSnooze(id, null)
            else -> {
                db.setSnooze(id, null)
                // A series goes on; "Erledigt" only settles this one date.
                if (e.repeat == null) db.setDone(id, true)
            }
        }
        Scheduler.dismiss(ctx, id)
        db.get(id)?.let { Scheduler.schedule(ctx, it) }
        Glance.refresh(ctx)
    }
}

/** "Rückgängig" on the confirmation notification. */
class UndoReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val e = Db(ctx).get(id)
        val changed = intent.getBooleanExtra("changed", false)
        val before = Prefs.takeBefore(ctx, id)
        when {
            e != null && before != null -> {
                Store.restore(ctx, e, before)
                Scheduler.dismissConfirm(ctx, id)
            }
            // Deleted by voice: back as it was.
            before != null -> {
                Store.bringBack(ctx, before)
                Scheduler.dismissConfirm(ctx, id)
            }
            e == null -> Scheduler.cancel(ctx, id)
            // A change that can no longer be taken back, since another one came after it: the entry stays.
            changed -> Scheduler.dismissConfirm(ctx, id)
            else -> Store.remove(ctx, e)
        }
    }
}

/**
 * Alarms are lost on reboot and on app updates, so they are set again here, and what came due meanwhile
 * is made up for; and once a day, for what was too far ahead to get an alarm before (see [Scheduler.HORIZON]).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updater.cleanUp(ctx)
        Scheduler.catchUp(ctx)
        Scheduler.rescheduleAll(ctx)
        when (intent.action) {
            // After an update every widget is drawn anew, so it takes on a new look right away.
            Intent.ACTION_MY_PACKAGE_REPLACED -> ButtonWidget.updateAll(ctx)
            Intent.ACTION_BOOT_COMPLETED -> Glance.refresh(ctx)
        }
        CalendarWatch.start(ctx)
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Scheduler.ACTION_LOOK_AHEAD,
            // Android 12: "Alarms & reminders" was allowed (again) in the phone's settings; then to the minute.
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
