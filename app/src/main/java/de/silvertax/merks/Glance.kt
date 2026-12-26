package de.silvertax.merks

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import java.time.ZoneId

/**
 * What comes next, at a glance: the "Up next" and the all-in-one widget and, if switched on, a quiet
 * notification that also shows on the lock screen. They are redrawn whenever entries change and
 * whenever the next thing is over, a new one starts or the day changes.
 */
object Glance {
    private const val CHANNEL = "next_up"
    const val NOTIFICATION_ID = 1_999_999
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    /** As much of what comes next as a large widget shows. */
    private const val MOST = 1 + UpNextViews.MOST

    /** What comes next, as the list of appointments has it: a birthday only in its last week before. */
    fun nextUp(ctx: Context, limit: Int = MOST): List<Plan.Upcoming> {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        return Plan.nextUp(Db(ctx).all().filter { Plan.inAgenda(it, now, zone) }, now, zone, limit)
    }

    /** What comes next right now, for drawing one widget alone. */
    internal fun moment(ctx: Context): UpNextViews.Moment =
        UpNextViews.Moment(ctx.applicationContext, nextUp(ctx), System.currentTimeMillis())

    /** Whether a widget with print on it is on the home screen. */
    internal fun shown(ctx: Context): Boolean =
        NextWidget.ids(ctx).isNotEmpty() || AllInOneWidget.ids(ctx).isNotEmpty() || NotesWidget.ids(ctx).isNotEmpty()

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        val nextWidgets = NextWidget.ids(app)
        val allWidgets = AllInOneWidget.ids(app)
        val notification = Prefs.nextUpNotification(app)
        val entries = Db(app).all()
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        // A birthday counts as coming next only in its last week before, as in the list.
        val next = Plan.nextUp(entries.filter { Plan.inAgenda(it, now, zone) }, now, zone, MOST)
        NotesWidget.renderAll(app, entries)
        if (nextWidgets.isNotEmpty() || allWidgets.isNotEmpty()) {
            val moment = UpNextViews.Moment(app, next, now)
            NextWidget.renderAll(app, moment)
            AllInOneWidget.renderAll(app, moment)
        }
        PrintWatch.start(app, needed = shown(app))
        if (notification) show(app, next, now) else app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        // Only keep a wake-up when something shows what comes next.
        val am = app.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(app, 7, Intent(app, GlanceReceiver::class.java), FLAGS)
        if (nextWidgets.isEmpty() && allWidgets.isEmpty() && !notification) {
            am.cancel(pi)
            return
        }
        val at = Plan.nextChange(entries, now, zone)
        if (Scheduler.exact(ctx)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC, at, pi)
        }
    }

    private fun show(ctx: Context, next: List<Plan.Upcoming>, now: Long) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val first = next.firstOrNull()
        if (first == null) {
            nm.cancel(NOTIFICATION_ID)
            return
        }
        val texts = Lang.context(ctx)
        nm.createNotificationChannel(
            // Not "low": many phones hide silent notifications on the lock screen, the very place
            // this is meant for. Default importance, but without sound or vibration.
            NotificationChannel(CHANNEL, texts.getString(R.string.channel_next_up), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        // "Morgen · wird 80" on a birthday.
        fun said(u: Plan.Upcoming) = listOfNotNull(Format.compactWhen(ctx, u.entry, u.start, now), Format.turning(ctx, u.entry, u.start)).joinToString(" · ")
        val text = said(first)
        val more = next.drop(1).take(2).joinToString("\n") { said(it) + " · " + it.entry.title }
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), FLAGS)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_merks)
            .setColor(ctx.getColor(R.color.brand_teal))
            .setSubText(texts.getString(R.string.next_up_label))
            .setContentTitle(first.entry.title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(if (more.isEmpty()) text else "$text\n\n$more"))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }
}

/** Redraws after the time was changed, after the planned wake-up, and when the language changes. */
class GlanceReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // The planned wake-up comes without an action; everything else must be one of these.
        if (intent.action != null && intent.action !in SYSTEM) return
        // Another time or time zone: whole days stay the days they were, and the alarms follow the new clock.
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) Store.followZone(ctx)
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED || intent.action == Intent.ACTION_TIME_CHANGED) {
            Scheduler.catchUp(ctx)
            Scheduler.rescheduleAll(ctx)
        }
        Glance.refresh(ctx)
    }

    private companion object {
        val SYSTEM = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED)
    }
}

/**
 * Home screen widget "Up next": the next appointment or reminder as the app's list has it, its day in front
 * of a block in its colour; a taller widget also lists those after it, and in a small one the card itself is
 * the block. Tapping it opens the app, so at two cells wide it doubles as a big button to the list, next to "Speak".
 */
class NextWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = Glance.refresh(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        render(manager, id, newOptions, Glance.moment(ctx))

    override fun onDisabled(ctx: Context) = Glance.refresh(ctx)

    companion object {
        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, NextWidget::class.java))

        /** From this width (dp) the day fits in front of the title. */
        const val DAY_MIN_W = 200f

        /** The room at both sides, as in the layout. */
        private const val SIDE = 12f

        /** Room above and below: of what matters most, and of what is only there when there is plenty. */
        private const val CLOSE = 5f
        private const val EASY = 10f

        /** The layouts for the sizes in between, see [WidgetRoom.views]; the most important first. */
        internal val STEPS: List<SizeF> = listOf(
            SizeF(40f, 40f), SizeF(108f, 60f), SizeF(200f, 60f), SizeF(200f, 82f), SizeF(108f, 82f), SizeF(200f, 110f), SizeF(108f, 110f),
            SizeF(200f, 150f), SizeF(108f, 160f), SizeF(290f, 60f), SizeF(290f, 150f), SizeF(200f, 180f), SizeF(108f, 200f), SizeF(290f, 94f),
        )

        /** What fits into [w] x [h] dp, as much as possible; an unknown size (0) gets the look of the preview. */
        internal fun look(m: UpNextViews.Moment, w: Float, h: Float): UpNextViews.Look {
            if (w <= 0f || h <= 0f) return UpNextViews.Look(day = true, label = true, block = 6f)
            val base = UpNextViews.Look(day = w >= DAY_MIN_W, compact = w < DAY_MIN_W, room = w - 2 * SIDE)
            fun fits(look: UpNextViews.Look, above: Float) = UpNextViews.height(m, look) + 2 * above <= h
            UpNextViews.roomy(m, base, bare = true).firstOrNull { fits(it, EASY) }?.let { return it }
            val low = base.copy(day = false, titleLines = 1, low = true, compact = false)
            val looks = sequenceOf(base, base.copy(titleLines = 1), low).flatMap { if (it.day) UpNextViews.close(it) else sequenceOf(it) }
            UpNextViews.best(m, looks) { fits(it, CLOSE) }?.let { return it }
            // In large print a line cut short, or everything in one: a little smaller it says all.
            val smaller = m.prints.drop(1).map { low.copy(print = it) } + m.prints.map { low.copy(oneLine = true, print = it) }
            return smaller.firstOrNull { fits(it, CLOSE) } ?: low.copy(oneLine = true, print = m.prints.last())
        }

        fun views(ctx: Context, next: List<Plan.Upcoming>, now: Long, w: Float, h: Float): RemoteViews =
            views(UpNextViews.Moment(ctx, next, now), w, h)

        internal fun views(m: UpNextViews.Moment, w: Float, h: Float): RemoteViews =
            RemoteViews(m.ctx.packageName, R.layout.widget_next).apply {
                val look = look(m, w, h)
                setOnClickPendingIntent(android.R.id.background, m.open)
                WidgetTheme.paint(m.ctx, this) { card() }
                // With nothing beside it the card itself is the block.
                UpNextViews.fill(this, m, look, ground = android.R.id.background.takeIf { !look.day && look.rows == 0 && m.first != null })
            }

        internal fun render(manager: AppWidgetManager, id: Int, options: Bundle?, m: UpNextViews.Moment) {
            if (Build.VERSION.SDK_INT >= 31) {
                manager.updateAppWidget(id, WidgetRoom.views(WidgetRoom.told(options), STEPS) { w, h -> views(m, w, h) })
            } else {
                val (w, h) = size(m.ctx, options ?: Bundle.EMPTY)
                manager.updateAppWidget(id, views(m, w, h))
            }
        }

        internal fun renderAll(ctx: Context, m: UpNextViews.Moment) {
            val manager = AppWidgetManager.getInstance(ctx)
            for (id in ids(ctx)) render(manager, id, manager.getAppWidgetOptions(id), m)
        }

        /** Older Android: the options hold portrait as min width x max height, landscape as max width x min height. */
        fun size(ctx: Context, o: Bundle): Pair<Float, Float> {
            val portrait = ctx.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
            val w = o.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
            val h = o.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            return w.toFloat() to h.toFloat()
        }
    }
}
