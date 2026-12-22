package de.silvertax.merks

import android.text.TextPaint
import android.util.TypedValue
import android.widget.TextView

/** Room for large print where there is little of it. */
object Fit {
    /**
     * Single words side by side, the tabs or the small buttons: in large print all of them only as large as
     * the longest one can be, so that none is cut or broken in the middle and they still look alike.
     */
    fun alike(views: List<TextView>) {
        val full = views.map { it.textSize }
        fun fit() {
            val share = views.indices.minOf { i ->
                val v = views[i]
                val room = v.width - v.compoundPaddingLeft - v.compoundPaddingRight
                val word = TextPaint(v.paint).apply { textSize = full[i] }.measureText(v.text.toString())
                if (room <= 0 || word <= room) 1f else room / word * 0.98f
            }
            views.forEachIndexed { i, v ->
                val size = full[i] * share
                if (kotlin.math.abs(v.textSize - size) > 0.5f) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }
        }
        views.first().addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) v.post { fit() }
        }
    }
}
