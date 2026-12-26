package de.silvertax.merks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.R as M

/**
 * Rows that belong together, one below the other, each on a tile of its own: close to one another, with round
 * corners at both ends of the group and slight ones between. A row that is hidden leaves no gap, and the one
 * next to it gets its corners.
 */
class RowGroup @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private val density = resources.displayMetrics.density
    private val round = 24 * density
    private val slight = 6 * density
    private val corners = FloatArray(8)
    private val tile = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MaterialColors.getColor(ctx, ground(ctx), 0) }

    /** In a dialog, whose ground is not that of the screens. */
    var over = false
        set(value) {
            field = value
            fill.color = MaterialColors.getColor(context, ground(context, over = value), 0)
            invalidate()
        }

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        dividerDrawable = GradientDrawable().apply { setSize(0, (3 * density).toInt()) }
        showDividers = SHOW_DIVIDER_MIDDLE
    }

    private inline fun rows(action: (View) -> Unit) {
        for (i in 0 until childCount) getChildAt(i).let { if (it.visibility == VISIBLE) action(it) }
    }

    /** The outline of the tile [row] stands on. */
    private fun outline(row: View): Path {
        var first: View? = null
        var last: View? = null
        rows {
            if (first == null) first = it
            last = it
        }
        corners.fill(if (row === first) round else slight, 0, 4)
        corners.fill(if (row === last) round else slight, 4, 8)
        tile.rewind()
        tile.addRoundRect(row.left.toFloat(), row.top.toFloat(), row.right.toFloat(), row.bottom.toFloat(), corners, Path.Direction.CW)
        return tile
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        rows { canvas.drawPath(outline(it), fill) }
    }

    /** What lights up under a finger stays within its tile. */
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val before = canvas.save()
        if (child.visibility == VISIBLE) canvas.clipPath(outline(child))
        return super.drawChild(canvas, child, drawingTime).also { canvas.restoreToCount(before) }
    }

    companion object {
        /**
         * The colour of the tiles, as an attribute: white on the light paper, a step lighter than the ground when dark
         * or black, and one more on what opens [over] a screen, a dialog or a sheet.
         */
        internal fun ground(ctx: Context, dark: Boolean = Appearance.isDark(ctx), over: Boolean = false): Int = when {
            !dark -> M.attr.colorSurfaceContainerLowest
            Prefs.oled(ctx) -> if (over) M.attr.colorSurfaceContainerHighest else M.attr.colorSurfaceContainerHigh
            else -> if (over) M.attr.colorSurfaceContainerHigh else M.attr.colorSurfaceContainer
        }

        /** [rows] to choose from in a dialog, below a few [words] in line with its title; all of it scrolls. */
        fun inDialog(ctx: Context, words: CharSequence?, rows: RowGroup): View {
            val pad = (16 * ctx.resources.displayMetrics.density).toInt()
            rows.over = true
            val box = LinearLayout(ctx).apply {
                orientation = VERTICAL
                setPadding(pad, pad / 6, pad, pad / 2)
                if (words != null) addView(
                    TextView(ctx).apply {
                        text = words
                        wholeTimes(this)
                        setPadding(pad / 2, 0, pad / 2, pad * 3 / 4)
                        val look = TypedValue()
                        ctx.theme.resolveAttribute(M.attr.textAppearanceBodyMedium, look, true)
                        TextViewCompat.setTextAppearance(this, look.resourceId)
                        setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
                    },
                )
                addView(rows)
            }
            return NestedScrollView(ctx).apply { addView(box) }
        }
    }
}

/**
 * Small buttons side by side, close to one another and all as wide, as a [RowGroup] has its rows one below the
 * other: round at both ends, slight corners between. One that is hidden leaves no gap. None of their words is cut:
 * in large print all of them get smaller together.
 */
class TileRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private val density = resources.displayMetrics.density
    private var shown: List<View> = emptyList()

    init {
        orientation = HORIZONTAL
        isBaselineAligned = false
        isMeasureWithLargestChildEnabled = true
        dividerDrawable = GradientDrawable().apply { setSize((3 * density).toInt(), 0) }
        showDividers = SHOW_DIVIDER_MIDDLE
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        Fit.alike((0 until childCount).map { getChildAt(it) as TextView })
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val now = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        if (now != shown) {
            shown = now
            now.forEachIndexed { i, tile ->
                val start = if (i == 0) ROUND else SLIGHT
                val end = if (i == now.size - 1) ROUND else SLIGHT
                (tile as? MaterialButton)?.shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setTopLeftCornerSize(start * density).setBottomLeftCornerSize(start * density)
                    .setTopRightCornerSize(end * density).setBottomRightCornerSize(end * density)
                    .build()
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private companion object {
        const val ROUND = 28f
        const val SLIGHT = 8f
    }
}

/**
 * A row with its symbol in front, the first child: beside the first line of the words that follow, however many
 * lines there are and however large the print. The symbol may be left out (invisible) and keeps its place.
 */
class IconRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private val at = Rect()

    private fun firstWords(v: View): TextView? = when {
        v.visibility == GONE -> null
        v is TextView -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { firstWords(v.getChildAt(it)) }
        else -> null
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val icon = getChildAt(0) ?: return
        val words = firstWords(this) ?: return
        val line = words.layout?.let { (it.getLineTop(0) + it.getLineBottom(0)) / 2 } ?: return
        at.set(0, words.totalPaddingTop + line, 0, 0)
        offsetDescendantRectToMyCoords(words, at)
        icon.offsetTopAndBottom(at.top - (icon.top + icon.height / 2))
    }
}
