package de.silvertax.merks

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.widget.LinearLayout

/**
 * Buttons side by side at the end of the line; where they do not fit (large print, a small phone), one
 * below the other, instead of squeezing the last one until its word breaks.
 */
class ButtonRow @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    init {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            var wanted = paddingLeft + paddingRight
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                child.measure(free, free)
                val room = child.layoutParams as LayoutParams
                wanted += child.measuredWidth + room.leftMargin + room.rightMargin
            }
            val fits = wanted <= MeasureSpec.getSize(widthMeasureSpec)
            if (fits != (orientation == HORIZONTAL)) orientation = if (fits) HORIZONTAL else VERTICAL
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
