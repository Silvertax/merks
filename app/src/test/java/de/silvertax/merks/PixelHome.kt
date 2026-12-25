package de.silvertax.merks

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.content.res.Configuration
import android.util.SizeF
import android.view.View.MeasureSpec
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowViewGroup

/**
 * The home screen of a Pixel 7 Pro: how large it makes a widget, after the arithmetic of its launcher
 * (Android 17). That goes by the display size chosen in the settings and by the grid ("Small" has five
 * columns, "Medium", the usual one, four, "Large" three and "XL" two), and it is why the same two rows can
 * be 248 dp or 139 dp high.
 */
class PixelHome(private val dpi: Int, val columns: Int) {
    val rows = if (columns >= 4) 6 else columns
    private val d = dpi / 160f
    private fun px(dp: Float) = Math.round(dp * d)
    private val cellW: Int
    private val cellH: Int
    private val gapX: Int
    private val gapY: Int

    init {
        val icon = mapOf(5 to 57f, 4 to 66f, 3 to 90f, 2 to 158f).getValue(columns)
        val search = if (columns < 4 && HEIGHT / d > 847) 36f else 24f
        // The status bar on top; the dock with the search bar and the gesture bar below.
        val high = HEIGHT - px(41.142857f) - px(icon) - px(search) - (px(63f) - 2 * px(6f)) - px(48f)
        if (columns >= 4) {
            gapX = Math.round(.036117382f * WIDTH)
            gapY = Math.round(.016096579f * high)
            cellW = (WIDTH - 2 * Math.round(.045146726f * WIDTH) - gapX * (columns - 1)) / columns
            cellH = (high - gapY - Math.round(.052313883f * high) - gapY * (rows - 1)) / rows
        } else {
            gapX = px(16f)
            gapY = px(16f)
            cellW = Math.round((if (columns == 3) .2718f else .4271f) * WIDTH)
            val room = high / d
            cellH = if (columns == 3) when {
                room <= 544 -> (high - Math.round(.0744f * high) - 2 * gapY) / 3
                room <= 590 -> Math.round(.2757f * high)
                room <= 657 -> px(158f)
                else -> Math.round(.2544f * high)
            } else when {
                room <= 480 -> (high - Math.round(.08247f * high) - gapY) / 2
                room <= 528 -> Math.round(.3942f * high)
                room <= 595 -> px(210f)
                else -> Math.round(.391f * high)
            }
        }
    }

    /** The size in pixels of a widget [nx] cells wide and [ny] high. */
    fun pixels(nx: Int, ny: Int): Pair<Int, Int> = (nx * cellW + (nx - 1) * gapX) to (ny * cellH + (ny - 1) * gapY)

    /** The same in dp, as the home screen tells the widget. */
    fun dp(nx: Int, ny: Int): SizeF = pixels(nx, ny).let { (w, h) -> SizeF(w / d, h / d) }

    /** The phone with this display size and [print]. */
    fun context(ctx: Context, print: Float): Context = ctx.createConfigurationContext(
        Configuration(ctx.resources.configuration).apply {
            densityDpi = dpi
            fontScale = print
            screenWidthDp = (WIDTH / d).toInt()
            screenHeightDp = (HEIGHT / d).toInt()
        },
    )

    /** Android's own view for a widget on the home screen, in place of the simulation's stand-in; see [show]. */
    @Implements(AppWidgetHostView::class)
    class RealHost : ShadowViewGroup()

    companion object {
        private const val WIDTH = 1440
        private const val HEIGHT = 3120

        /** The five display sizes in the settings, from the smallest to the largest. */
        val DISPLAYS = listOf(476, 560, 612, 666, 720)

        /** The sizes of print in the settings. */
        val PRINTS = listOf(.85f, 1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)

        fun show(host: AppWidgetHostView, size: Pair<Int, Int>) = repeat(2) {
            host.measure(MeasureSpec.makeMeasureSpec(size.first, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(size.second, MeasureSpec.EXACTLY))
            host.layout(0, 0, size.first, size.second)
        }
    }
}
