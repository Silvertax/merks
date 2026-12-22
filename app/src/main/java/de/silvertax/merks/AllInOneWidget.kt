package de.silvertax.merks

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews

/**
 * Home screen widget "All in one": what comes next, and the buttons to speak, to photograph and to
 * read a file, on one card. Two rows or taller, the buttons sit below what comes next: a long one to
 * speak with its word, and two short ones; narrow, there is only room for speaking and photographing.
 * In a single row, the round buttons to speak and to photograph sit beside it. A tap anywhere else
 * opens the list with everything.
 */
class AllInOneWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = Glance.refresh(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        Glance.refresh(ctx)

    override fun onDisabled(ctx: Context) = Glance.refresh(ctx)

    companion object {
        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, AllInOneWidget::class.java))

        /**
         * How the widget is drawn. [tall]: buttons below what comes next, otherwise one row with
         * round buttons. [head]: what comes next, or null when only the buttons fit. [words]: the
         * button to speak has room for its word. [file]: there is room for the button to read a file.
         */
        data class Look(
            val tall: Boolean, val head: UpNextViews.Look?, val words: Boolean = false, val file: Boolean = false, val tight: Boolean = false,
            /** A size of print of its own, see [UpNextViews.Look.print]. */
            val print: Float? = null,
        )

        private const val MIN = 40f

        /** From this width (dp) what comes next fits beside the round buttons, and the date tile above the long ones. */
        const val HEAD_MIN_W = 200f

        /** From this width the date tile fits in a single row too, and the long buttons have room for their words: four cells of most home screens. */
        const val WIDE_W = 310f

        // Heights (dp) from which each look fits without cutting a line off, measured like those of
        // the "Up next" widget; WidgetSizeTest checks them.

        /**
         * One row: the title, and day and time below it, beside the round buttons. Lower, only the
         * buttons fit; Android then also takes the smallest layout, the buttons alone.
         */
        internal fun rowLowMinH(fs: Float) = maxOf(60f, 38.5f * fs + 13f)

        /** One row: the date tile, or without it the day, the title in two lines and the time. */
        internal fun rowFullMinH(fs: Float) = 72f * fs + 23.5f

        /**
         * What comes next over the long buttons, closer together and without "Up next" above it: two rows
         * on home screens with low rows, as on many Xiaomi phones, or in larger print.
         */
        internal fun tallLowMinH(fs: Float) = 44f * fs + 103f

        /** The same narrower, without the date tile: the title takes more lines there. */
        internal fun narrowTallLowMinH(fs: Float) = 71f * fs + 85f

        /** What comes next, with "Up next" above it, over the long buttons. */
        internal fun tallMinH(fs: Float) = 72f * fs + 104f

        /** And one more entry. */
        internal fun tallList1MinH(fs: Float) = 95f * fs + 119f

        /** And two. */
        internal fun tallList2MinH(fs: Float) = 118.5f * fs + 118.5f

        private fun steps(fs: Float) =
            listOf(rowLowMinH(fs), rowFullMinH(fs), tallLowMinH(fs), narrowTallLowMinH(fs), tallMinH(fs), tallList1MinH(fs), tallList2MinH(fs)).sorted()

        /** The steps of height at which the look changes; in very large print first those of the smaller one. */
        internal fun heights(fs: Float): List<Float> {
            if (fs <= UpNextViews.LARGE) return steps(fs)
            val large = minOf(tallLowMinH(fs), narrowTallLowMinH(fs))
            return (steps(UpNextViews.LARGE).filter { it < maxOf(tallLowMinH(fs), narrowTallLowMinH(fs)) } + steps(fs).filter { it >= large }).sorted()
        }

        /**
         * Each width with each step of height, but a step that looks the same as the one below it only once:
         * narrow, the steps of the entries below change nothing. Android takes at most 16; very large print
         * has more steps, so there an entry below comes only with the full width, and only one.
         */
        internal fun sizes(fs: Float): List<SizeF> =
            listOf(MIN, HEAD_MIN_W, WIDE_W).flatMap { w -> heights(fs).map { h -> SizeF(w, h) } }
                .filter { fs <= UpNextViews.LARGE || (lookFor(it.width, it.height, fs).head?.rows ?: 0) <= (if (it.width >= WIDE_W) 1 else 0) }
                .distinctBy { it.width to lookFor(it.width, it.height, fs) }

        /** [w] and [h] in dp; an unknown size (0) gets the look of the preview. */
        fun lookFor(w: Float, h: Float, fontScale: Float = 1f): Look {
            val look = lookAt(w, h, fontScale)
            if (fontScale <= UpNextViews.LARGE) return look
            // In very large print the buttons alone, or a line cut short beside them: a little smaller it says all.
            if (!look.tall) return lookAt(w, h, UpNextViews.LARGE).let { it.copy(head = it.head?.copy(print = UpNextViews.LARGE), print = UpNextViews.LARGE) }
            return look.copy(head = look.head?.let { it.copy(bare = it.tile) })
        }

        private fun lookAt(w: Float, h: Float, fs: Float): Look {
            if (w <= 0f || h <= 0f) return Look(tall = true, head = UpNextViews.Look(tile = true, label = true), words = true, file = true)
            val tile = w >= HEAD_MIN_W
            if (h >= (if (tile) tallLowMinH(fs) else narrowTallLowMinH(fs))) {
                // Narrow, the buttons below leave no room for the entries after the next one.
                val tight = h < tallMinH(fs)
                val rows = when {
                    !tile || tight -> 0
                    h >= tallList2MinH(fs) -> 2
                    h >= tallList1MinH(fs) -> 1
                    else -> 0
                }
                val head = UpNextViews.Look(tile = tile, label = tile && !tight, rows = rows, compact = !tile)
                return Look(tall = true, head = head, words = w >= WIDE_W, file = tile, tight = tight)
            }
            if (w < HEAD_MIN_W || h < rowLowMinH(fs)) return Look(tall = false, head = null)
            val narrow = w < WIDE_W
            // In a single row the print is a little smaller, so the time beside the tile is not cut off.
            val head = when {
                h < rowFullMinH(fs) -> UpNextViews.Look(tile = false, titleLines = 1, low = true, shortDay = narrow, compact = true)
                narrow -> UpNextViews.Look(tile = false, compact = true)
                else -> UpNextViews.Look(tile = true, compact = true)
            }
            return Look(tall = false, head = head)
        }

        fun views(ctx: Context, next: List<Plan.Upcoming>, now: Long, look: Look): RemoteViews {
            val texts = Lang.context(ctx)
            val layout = when {
                !look.tall -> R.layout.widget_all_row
                look.file -> R.layout.widget_all
                else -> R.layout.widget_all_narrow
            }
            return RemoteViews(ctx.packageName, layout).apply {
                setOnClickPendingIntent(android.R.id.background, UpNextViews.openApp(ctx))
                setOnClickPendingIntent(R.id.all_speak, ButtonWidget.open(ctx, Intent(ctx, RecordActivity::class.java)))
                setOnClickPendingIntent(R.id.all_photo, ButtonWidget.open(ctx, Intent(ctx, PhotoActivity::class.java)))
                setContentDescription(R.id.all_speak, texts.getString(R.string.speak))
                // The mascot in place of the microphone, if one was chosen for the widgets.
                // Both ways each time: the home screen may reuse the views of the last update.
                val mascot = Mascot.forWidgets(ctx)
                setViewVisibility(R.id.all_speak_icon, if (mascot == null) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.all_speak_mascot, if (mascot == null) View.GONE else View.VISIBLE)
                if (mascot != null) setImageViewBitmap(R.id.all_speak_mascot, mascot.picture(ctx, if (look.tall) 36 else 40))
                setContentDescription(R.id.all_photo, texts.getString(R.string.photo))
                if (look.tall) {
                    // Tight: less room above and below, and none extra above the buttons. Both ways each time.
                    val d = ctx.resources.displayMetrics.density
                    val side = Math.round(14 * d)
                    val vertical = Math.round((if (look.tight) 10 else 14) * d)
                    setViewPadding(android.R.id.background, side, vertical, side, vertical)
                    setViewVisibility(R.id.all_gap, if (look.tight) View.GONE else View.VISIBLE)
                    val words = if (look.words) View.VISIBLE else View.GONE
                    setTextViewText(R.id.all_speak_label, texts.getString(R.string.speak))
                    UpNextViews.print(ctx, this, R.id.all_speak_label, 16f, look.print)
                    setViewVisibility(R.id.all_speak_label, words)
                    if (look.file) {
                        setOnClickPendingIntent(R.id.all_file, ButtonWidget.open(ctx, PhotoActivity.pickIntent(ctx)))
                        setContentDescription(R.id.all_file, texts.getString(R.string.file_widget))
                    } else {
                        setTextViewText(R.id.all_photo_label, texts.getString(R.string.photo))
                        setViewVisibility(R.id.all_photo_label, words)
                    }
                }
                val head = look.head
                setViewVisibility(R.id.next_head, if (head == null) View.GONE else View.VISIBLE)
                if (head != null) UpNextViews.fill(this, ctx, next, now, head)
                WidgetTheme.paint(ctx, this) {
                    card()
                    // Each button its own colour in the mixed mode, as the round button widgets.
                    background(R.id.all_speak, 0) { primary }
                    background(R.id.all_photo, 1) { tonal }
                    if (look.tall) {
                        image(R.id.all_speak_icon, 0) { onPrimary }
                        text(R.id.all_speak_label, 0) { onPrimary }
                        image(R.id.all_photo_icon, 1) { onTonal }
                        if (look.file) {
                            background(R.id.all_file, 2) { tonal }
                            image(R.id.all_file_icon, 2) { onTonal }
                        } else {
                            text(R.id.all_photo_label, 1) { onTonal }
                        }
                    } else {
                        image(R.id.all_speak_icon, 0) { onPrimary }
                        image(R.id.all_photo, 1) { onTonal }
                    }
                }
            }
        }

        fun renderAll(ctx: Context, next: List<Plan.Upcoming>, now: Long) {
            val manager = AppWidgetManager.getInstance(ctx)
            val fs = ctx.resources.configuration.fontScale
            for (id in ids(ctx)) {
                if (Build.VERSION.SDK_INT >= 31) {
                    // The home screen picks what fits the real size, in both orientations.
                    manager.updateAppWidget(
                        id,
                        UpNextViews.responsive(sizes(fs)) { w, h -> views(ctx, next, now, lookFor(w, h, fs)) },
                    )
                } else {
                    val (w, h) = NextWidget.size(ctx, manager.getAppWidgetOptions(id))
                    manager.updateAppWidget(id, views(ctx, next, now, lookFor(w, h, fs)))
                }
            }
        }
    }
}
