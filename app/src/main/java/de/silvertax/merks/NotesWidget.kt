package de.silvertax.merks

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/**
 * Home screen widget "Notizen": everything without a date at a glance, newest first, scrolling when
 * there are many, and a round button to say a new note. A tap on a note opens it in the app, on the
 * notes tab; anywhere else opens that tab.
 */
class NotesWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = renderAll(ctx, Db(ctx).all())

    override fun onAppWidgetOptionsChanged(ctx: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        renderAll(ctx, Db(ctx).all())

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
            val count = notes(entries).size
            for (id in ids) manager.updateAppWidget(id, views(ctx, id, count))
            manager.notifyAppWidgetViewDataChanged(ids, R.id.notes_list)
        }

        fun views(ctx: Context, id: Int, count: Int): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_notes).apply {
            val texts = Lang.context(ctx)
            val name = texts.getString(R.string.tab_notes)
            setTextViewText(R.id.notes_title, if (count == 0) name else texts.getString(R.string.notes_count, name, count))
            setTextViewText(R.id.notes_empty, texts.getString(R.string.notes_none_title))
            setContentDescription(R.id.notes_speak, texts.getString(R.string.note_new))
            // Each widget its own list, so the home screen does not mix them up.
            val service = Intent(ctx, NotesWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            service.data = Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME))
            setRemoteAdapter(R.id.notes_list, service)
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
                image(R.id.notes_icon) { accent }
                text(R.id.notes_title) { onSurface }
                text(R.id.notes_empty) { onSurfaceVariant }
                background(R.id.notes_speak) { primary }
                image(R.id.notes_speak) { onPrimary }
            }
        }
    }
}

/** The rows of the notes widget's list. */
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

        override fun getViewAt(position: Int): RemoteViews {
            val row = RemoteViews(ctx.packageName, R.layout.widget_notes_item)
            val e = notes.getOrNull(position) ?: return row
            row.setTextViewText(R.id.note_text, e.title)
            row.setOnClickFillInIntent(R.id.note_row, Intent().putExtra(MainActivity.EXTRA_ENTRY, e.id))
            WidgetTheme.paint(ctx, row) {
                text(R.id.note_dot) { accent }
                text(R.id.note_text) { onSurface }
            }
            return row
        }

        override fun getLoadingView(): RemoteViews? = null

        override fun getViewTypeCount() = 1

        override fun getItemId(position: Int): Long = notes.getOrNull(position)?.id ?: position.toLong()

        override fun hasStableIds() = true
    }
}
