package de.silvertax.merks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors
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
        /** The colour of the tiles, as an attribute: white on the light paper, a step lighter than the ground when dark or black. */
        internal fun ground(ctx: Context, dark: Boolean = Appearance.isDark(ctx)): Int = when {
            !dark -> M.attr.colorSurfaceContainerLowest
            Prefs.oled(ctx) -> M.attr.colorSurfaceContainerHigh
            else -> M.attr.colorSurfaceContainer
        }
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
