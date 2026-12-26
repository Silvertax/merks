package de.silvertax.merks

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/**
 * Home screen widget "Notizen": everything without a date at a glance, newest first, scrolling when
 * there are many, and a round button to say a new note. A tap on a note opens it in the app, on the
 * notes tab; anywhere else opens that tab.
 */
class NotesWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = Glance.refresh(ctx)

    override fun onDisabled(ctx: Context) = Glance.refresh(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        render(ctx, manager, id, newOptions, notes(Db(ctx).all()))

    companion object {
        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, NotesWidget::class.java))

        /** The notes, as the notes tab has them: newest first. */
        fun notes(entries: List<Entry>): List<Entry> = entries.filter { it.start == null }.sortedByDescending { it.created }

        /** Redraws every notes widget with [entries]; nothing to do without one. */
        fun renderAll(ctx: Context, entries: List<Entry>) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            val manager = AppWidgetManager.getInstance(ctx)
            val notes = notes(entries)
            for (id in ids) render(ctx, manager, id, manager.getAppWidgetOptions(id), notes)
            if (!TOGETHER) @Suppress("DEPRECATION") manager.notifyAppWidgetViewDataChanged(ids, R.id.notes_list)
        }

        private fun render(ctx: Context, manager: AppWidgetManager, id: Int, options: Bundle?, notes: List<Entry>) {
            if (Build.VERSION.SDK_INT >= 31) {
                // Few steps: each carries all the notes.
                val told = WidgetRoom.told(options).take(2)
                manager.updateAppWidget(id, WidgetRoom.views(told, STEPS) { w, h -> views(ctx, id, notes, w, h) })
            } else {
                val (w, h) = NextWidget.size(ctx, options ?: Bundle.EMPTY)
                manager.updateAppWidget(id, views(ctx, id, notes, w, h))
            }
        }

        /** Lower than this (dp), and with room beside the notes, the button stands there instead of above them. */
        private const val TALL_MIN_H = 170f

        /** A single row: there it stands beside them in a narrow widget too. */
        private const val ROW_MAX_H = 110f

        /** From this width there is room for that, and in a taller widget for the symbol in front of the heading. */
        private const val WIDE_MIN_W = 200f

        internal val STEPS = listOf(SizeF(100f, 60f), SizeF(WIDE_MIN_W, 60f), SizeF(WIDE_MIN_W, TALL_MIN_H))

        /**
         * The notes go to the home screen together with the widget. Before Android 12L it is only told where to
         * fetch them ([NotesWidgetService]): sending them was too slow then. Android 16 and newer would fetch
         * them on their own account, but mix up what was fetched when: the number in the heading was the new one
         * and the notes below it the old ones, or the other way round, until the next change.
         */
        private val TOGETHER = Build.VERSION.SDK_INT > 31

        /** As many notes, and as much of each, as a widget can carry; all of them are in the app. */
        private const val MOST = 50
        private const val LONGEST = 300

        /** One note in the list. */
        fun row(ctx: Context, e: Entry): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_notes_item).apply {
            setTextViewText(R.id.note_text, e.title.take(LONGEST))
            setOnClickFillInIntent(R.id.note_row, Intent().putExtra(MainActivity.EXTRA_ENTRY, e.id))
            WidgetTheme.paint(ctx, this) {
                background(R.id.note_text) { tile }
                text(R.id.note_text) { onSurface }
            }
        }

        /** Widget [id] with [notes] in [w] x [h] dp; an unknown size (0) gets the look of the preview. */
        fun views(ctx: Context, id: Int, notes: List<Entry>, w: Float, h: Float): RemoteViews {
            val low = h > 0f && (h < TALL_MIN_H && w >= WIDE_MIN_W || h < ROW_MAX_H && w >= 150f)
            return RemoteViews(ctx.packageName, if (low) R.layout.widget_notes_low else R.layout.widget_notes).apply {
                val texts = Lang.context(ctx)
                val name = texts.getString(R.string.tab_notes)
                val count = notes.size
                // The number only where it is not cut short.
                val headings = if (count == 0) listOf(name) else listOf(texts.getString(R.string.notes_count, name, count), name)
                val icon = !low && (w <= 0f || w >= WIDE_MIN_W)
                val room = if (w <= 0f) 10_000f else if (low) w - 84f else w - 76f - (if (icon) 28f else 0f)
                val ruler = Ruler(ctx)
                val (heading, size) = ruler.choose(headings, if (low) 13f else 16f, room)
                setTextViewText(R.id.notes_title, heading)
                ruler.set(this, R.id.notes_title, size)
                // So low that no whole line would be left below the heading: the notes speak for themselves.
                val bare = low && h - 15f - ruler.line(size) < 6f + 1.15f * ruler.line(15f)
                setViewVisibility(R.id.notes_title, if (bare) View.GONE else View.VISIBLE)
                if (!low) setViewVisibility(R.id.notes_icon, if (icon) View.VISIBLE else View.GONE)
                setTextViewText(R.id.notes_empty, texts.getString(R.string.notes_none_title))
                setContentDescription(R.id.notes_speak, texts.getString(R.string.note_new))
                if (Build.VERSION.SDK_INT > 31) {
                    val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
                    for (e in notes.take(MOST)) items.addItem(e.id, row(ctx, e))
                    setRemoteAdapter(R.id.notes_list, items.build())
                } else {
                    // Each widget its own list, so the home screen does not mix them up.
                    val service = Intent(ctx, NotesWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    service.data = Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME))
                    @Suppress("DEPRECATION")
                    setRemoteAdapter(R.id.notes_list, service)
                }
                setEmptyView(R.id.notes_list, R.id.notes_empty)
                val open = PendingIntent.getActivity(ctx, 20, MainActivity.notesIntent(ctx), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                setOnClickPendingIntent(android.R.id.background, open)
                // A note tapped: the same, and the note's id filled in (so this one must be mutable).
                val note = PendingIntent.getActivity(ctx, 21, MainActivity.notesIntent(ctx), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                setPendingIntentTemplate(R.id.notes_list, note)
                // As the other widgets open the recording, but with a request code of its own: the same screen
                // with other extras would otherwise be the one intent, and "Speak" would make notes too.
                val speak = PendingIntent.getActivity(
                    ctx, 22, RecordActivity.newNoteIntent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                setOnClickPendingIntent(R.id.notes_speak, speak)
                WidgetTheme.paint(ctx, this) {
                    card()
                    if (!low) image(R.id.notes_icon) { accent }
                    text(R.id.notes_title) { if (low) accent else onSurface }
                    text(R.id.notes_empty) { onSurfaceVariant }
                    background(R.id.notes_speak) { primary }
                    image(R.id.notes_speak) { onPrimary }
                }
            }
        }
    }
}

/** The rows of the notes widget's list, for Android 11 and older. */
class NotesWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Rows(applicationContext)

    private class Rows(private val ctx: Context) : RemoteViewsFactory {
        private var notes: List<Entry> = emptyList()

        override fun onCreate() {}

        override fun onDataSetChanged() {
            notes = NotesWidget.notes(Db(ctx).all())
        }

        override fun onDestroy() {}

        override fun getCount() = notes.size

        override fun getViewAt(position: Int): RemoteViews =
            notes.getOrNull(position)?.let { NotesWidget.row(ctx, it) } ?: RemoteViews(ctx.packageName, R.layout.widget_notes_item)

        override fun getLoadingView(): RemoteViews? = null

        override fun getViewTypeCount() = 1

        override fun getItemId(position: Int): Long = notes.getOrNull(position)?.id ?: position.toLong()

        override fun hasStableIds() = true
    }
}
