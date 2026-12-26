package de.silvertax.merks

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews

/**
 * Home screen widget "All in one": what comes next, and the buttons to speak, to photograph and to
 * read a file, on one card. Two rows or taller there are two lanes: what comes next, and below it the
 * buttons, "Speak" long and with its word where there is room. In a single row, the round buttons to
 * speak and to photograph sit beside what comes next. A tap anywhere else opens the list with everything.
 */
class AllInOneWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = Glance.refresh(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        render(manager, id, newOptions, Glance.moment(ctx))

    override fun onDisabled(ctx: Context) = Glance.refresh(ctx)

    companion object {
        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, AllInOneWidget::class.java))

        /**
         * How the widget is drawn. [tall]: two lanes, the buttons below what comes next; otherwise one row
         * with round buttons. [head]: what comes next, or null when only the buttons fit. [wide]: "Speak" is
         * the long button; narrow, all are alike. [word]: the size (sp) of its word, null without room for
         * it. [file]: there is room for the button to read a file. [tight]: less room around everything.
         */
        internal data class Look(
            val tall: Boolean, val head: UpNextViews.Look?, val wide: Boolean = true, val word: Float? = null, val file: Boolean = false, val tight: Boolean = false,
        )

        /**
         * From this height (dp) there are two lanes, in every size of print. No single row of a home screen is
         * that high, unless there are only two or three rows on it; and two rows are, also with the largest
         * display size (139 dp on a Pixel 7 Pro).
         */
        const val LANES_MIN_H = 122f

        /** From this width what comes next fits beside the round buttons, and the day in front of it above the long ones. */
        const val HEAD_MIN_W = 200f

        /** From this width there is room for all three buttons side by side. */
        const val FILE_MIN_W = 156f

        /** The layouts for the sizes in between, see [WidgetRoom.views]; the most important first. */
        internal val STEPS: List<SizeF> = listOf(
            SizeF(40f, 40f), SizeF(200f, LANES_MIN_H), SizeF(200f, 60f), SizeF(290f, 60f), SizeF(290f, LANES_MIN_H), SizeF(108f, LANES_MIN_H), SizeF(160f, LANES_MIN_H),
            SizeF(290f, 150f), SizeF(200f, 150f), SizeF(290f, 185f), SizeF(200f, 185f), SizeF(160f, 165f), SizeF(290f, 82f), SizeF(108f, 165f), SizeF(290f, 235f), SizeF(200f, 235f),
        )

        // What is around the texts in dp, as in the layouts: at the sides, and above and below with the buttons.
        private const val SIDE = 12f
        private const val EASY = 24f + 52f + 10f
        private const val CLOSE = 16f + 46f + 6f
        private const val ROW = 8f

        /** The round buttons in a single row with what is around them, and the buttons beside "Speak" in the long lane. */
        private const val ROUND_BUTTONS = 10f + 50f + 8f + 50f
        private const val BESIDE_SPEAK = 8f + 48f + 3f + 48f

        /** What fits into [w] x [h] dp, as much as possible; an unknown size (0) gets the look of the preview. */
        internal fun look(m: UpNextViews.Moment, w: Float, h: Float): Look = when {
            w <= 0f || h <= 0f -> Look(tall = true, head = UpNextViews.Look(day = true, label = true, block = 8f), word = WORD, file = true)
            h >= LANES_MIN_H -> lanes(m, w, h)
            else -> row(m, w, h)
        }

        private fun lanes(m: UpNextViews.Moment, w: Float, h: Float): Look {
            val wide = w >= HEAD_MIN_W
            val base = UpNextViews.Look(day = wide, compact = !wide, room = w - 2 * SIDE)
            fun fits(head: UpNextViews.Look, around: Float) = UpNextViews.height(m, head) + around <= h
            val easy = UpNextViews.roomy(m, base).firstOrNull { fits(it, EASY) }
            val low = base.copy(day = false, titleLines = 1, low = true, compact = false)
            // The title, and day and time below it; a little smaller where that does not fit in large print.
            val head = easy
                ?: UpNextViews.best(m, sequenceOf(base, base.copy(titleLines = 1), low).flatMap { UpNextViews.close(it) }) { fits(it, CLOSE) }
                ?: smaller(m, low) { fits(it, CLOSE) }
            return Look(
                tall = true, head = head, wide = wide, word = if (wide) word(m, w - 2 * SIDE - BESIDE_SPEAK) else null,
                file = w >= FILE_MIN_W, tight = easy == null,
            )
        }

        /** [low] in the first smaller print in which it fits. */
        private fun smaller(m: UpNextViews.Moment, low: UpNextViews.Look, fits: (UpNextViews.Look) -> Boolean): UpNextViews.Look =
            m.prints.drop(1).asSequence().flatMap { UpNextViews.close(low.copy(print = it)) }.firstOrNull(fits) ?: low.copy(print = m.prints.last())

        private fun row(m: UpNextViews.Moment, w: Float, h: Float): Look {
            if (w < HEAD_MIN_W || h < 46f) return Look(tall = false, head = null)
            val room = w - 22f - ROUND_BUTTONS
            // In a single row the print is a little smaller, so the time beside the day is not cut off.
            val base = UpNextViews.Look(day = false, compact = true, room = room)
            val low = base.copy(titleLines = 1, low = true, compact = false)
            fun fits(head: UpNextViews.Look) = UpNextViews.height(m, head) + ROW <= h
            val looks = listOfNotNull(base.copy(day = true).takeIf { UpNextViews.roomBesideDay(m, room) }, base, low)
            val head = UpNextViews.best(m, looks.asSequence().flatMap { UpNextViews.close(it) }, ::fits) ?: smaller(m, low, ::fits)
            return Look(tall = false, head = head)
        }

        /** The size of the word on the long button in sp. */
        private const val WORD = 16f

        /** The size (sp) in which "Speak" fits beside its symbol on a button [room] wide, or null. */
        private fun word(m: UpNextViews.Moment, room: Float): Float? {
            val icon = if (Mascot.forWidgets(m.ctx) == null) 26f else 36f
            val left = room - 24f - icon - 8f
            // In large print it may be smaller, down to the normal size: the symbol says it as well.
            val size = m.ruler().fit(m.speak, WORD, true, left, minOf(UpNextViews.LEAST, 1f / m.ctx.resources.configuration.fontScale))
            return size.takeIf { m.ruler().width(m.speak, it, true) <= left }
        }

        fun views(ctx: Context, next: List<Plan.Upcoming>, now: Long, w: Float, h: Float): RemoteViews =
            views(UpNextViews.Moment(ctx, next, now), w, h)

        internal fun views(m: UpNextViews.Moment, w: Float, h: Float): RemoteViews {
            val ctx = m.ctx
            val look = look(m, w, h)
            val texts = Lang.context(ctx)
            val layout = when {
                !look.tall -> R.layout.widget_all_row
                look.wide -> if (look.tight) R.layout.widget_all_tight else R.layout.widget_all
                else -> if (look.tight) R.layout.widget_all_narrow_tight else R.layout.widget_all_narrow
            }
            return RemoteViews(ctx.packageName, layout).apply {
                setOnClickPendingIntent(android.R.id.background, m.open)
                setOnClickPendingIntent(R.id.all_speak, m.toSpeak)
                setOnClickPendingIntent(R.id.all_photo, m.toPhotograph)
                setContentDescription(R.id.all_speak, m.speak)
                setContentDescription(R.id.all_photo, texts.getString(R.string.photo))
                // The mascot in place of the microphone, if one was chosen for the widgets.
                // Both ways each time: the home screen may reuse the views of the last update.
                val mascot = Mascot.forWidgets(ctx)
                setViewVisibility(R.id.all_speak_icon, if (mascot == null) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.all_speak_mascot, if (mascot == null) View.GONE else View.VISIBLE)
                if (mascot != null) setImageViewBitmap(R.id.all_speak_mascot, mascot.picture(ctx, if (look.tall) 36 else 40))
                if (look.tall) {
                    setViewVisibility(R.id.all_file, if (look.file) View.VISIBLE else View.GONE)
                    // The two small ones close together; one alone is round on both sides.
                    setInt(R.id.all_photo, "setBackgroundResource", if (look.file) R.drawable.w_tile_start else R.drawable.w_tile_alone)
                    setOnClickPendingIntent(R.id.all_file, m.toReadFile)
                    setContentDescription(R.id.all_file, texts.getString(R.string.file_widget))
                }
                if (look.tall && look.wide) {
                    setTextViewText(R.id.all_speak_label, m.speak)
                    setViewVisibility(R.id.all_speak_label, if (look.word == null) View.GONE else View.VISIBLE)
                    m.ruler().set(this, R.id.all_speak_label, look.word ?: WORD)
                }
                setViewVisibility(R.id.next_head, if (look.head == null) View.GONE else View.VISIBLE)
                if (look.head != null) UpNextViews.fill(this, m, look.head)
                WidgetTheme.paint(ctx, this) {
                    card()
                    // Each button its own colour in the mixed mode, as the round button widgets.
                    background(R.id.all_speak, 0) { primary }
                    image(R.id.all_speak_icon, 0) { onPrimary }
                    button(R.id.all_photo, if (look.tall) R.id.all_photo_icon else R.id.all_photo, 1)
                    if (look.tall) {
                        button(R.id.all_file, R.id.all_file_icon, 2)
                        if (look.wide) text(R.id.all_speak_label, 0) { onPrimary }
                    }
                }
            }
        }

        internal fun render(manager: AppWidgetManager, id: Int, options: Bundle?, m: UpNextViews.Moment) {
            if (Build.VERSION.SDK_INT >= 31) {
                manager.updateAppWidget(id, WidgetRoom.views(WidgetRoom.told(options), STEPS) { w, h -> views(m, w, h) })
            } else {
                val (w, h) = NextWidget.size(m.ctx, options ?: Bundle.EMPTY)
                manager.updateAppWidget(id, views(m, w, h))
            }
        }

        internal fun renderAll(ctx: Context, m: UpNextViews.Moment) {
            val manager = AppWidgetManager.getInstance(ctx)
            for (id in ids(ctx)) render(manager, id, manager.getAppWidgetOptions(id), m)
        }
    }
}
