package de.silvertax.merks

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.withStyledAttributes
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.R as M

/**
 * One setting: its symbol in a circle, its name with one line below it, and a switch at the end if it is something to
 * turn on and off. The line says what is chosen now, in the app's colour, or what the setting is good for, in grey.
 * What else belongs to it, a slider or a field to type in, stands inside it in the layout and comes below that line,
 * flush with the words. All of the row can be tapped, and a screen reader takes it as one thing.
 */
class SettingRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs, 0, R.style.Merks_Setting) {
    private val symbol: ImageView
    private val words: LinearLayout
    private val name: TextView
    private val line: TextView
    private val sign: ImageView

    /** What stands in the place of the symbol, if not a symbol. */
    private var other: View? = null

    /** Its own parts are in their places; what is added now belongs below the words. */
    private var built = false

    /** Something stands below the line. */
    private var more = false

    private var switch: MaterialSwitch? = null
    private var changed: (Boolean) -> Unit = {}

    /** What it is called. */
    var title: CharSequence
        get() = name.text
        set(value) {
            name.text = value
        }

    /** What the line below the name says; [value], [hint] and [fault] change it. */
    val text: CharSequence get() = line.text

    /** Whether there is a symbol in front; without it the words begin further to the left. */
    var withSymbol = true
        set(value) {
            field = value
            symbol.isVisible = value && other == null
            other?.isVisible = value
            setPaddingRelative(px(if (value) 16 else 20), paddingTop, paddingEnd, paddingBottom)
        }

    /** Whether it is turned on. Set from here, nobody is told; [turns] is for what someone does. */
    var isOn: Boolean
        get() = switch?.isChecked == true
        set(value) {
            val told = changed
            changed = {}
            switch?.isChecked = value
            changed = told
        }

    init {
        inflate(ctx, R.layout.setting_row, this)
        symbol = findViewById(R.id.row_symbol)
        words = findViewById(R.id.row_words)
        name = findViewById(R.id.row_name)
        line = findViewById(R.id.row_line)
        sign = findViewById(R.id.row_sign)
        built = true
        clipChildren = false
        wholeTimes(line)
        ctx.withStyledAttributes(attrs, R.styleable.SettingRow) {
            getResourceId(R.styleable.SettingRow_rowIcon, 0).let { if (it != 0) symbol(it) }
            title = getText(R.styleable.SettingRow_rowTitle) ?: ""
            hint(getText(R.styleable.SettingRow_rowHint) ?: "")
        }
    }

    private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams?) {
        if (!built) {
            super.addView(child, index, params)
            return
        }
        words.addView(child, index, params)
        more = true
        if (child is EditText) name.labelFor = child.id
    }

    /** The symbol stands in the middle beside a few lines, and beside the name where there is more. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        gravity = if (more || name.lineCount + line.lineCount > 4) Gravity.TOP else Gravity.CENTER_VERTICAL
    }

    /** What is chosen now, or how it stands. */
    fun value(text: CharSequence) = say(text, androidx.appcompat.R.attr.colorPrimary)

    /** What it is good for. */
    fun hint(text: CharSequence) = say(text, M.attr.colorOnSurfaceVariant)

    /** What does not work. */
    fun fault(text: CharSequence) = say(text, androidx.appcompat.R.attr.colorError)

    private fun say(text: CharSequence, colour: Int) {
        line.text = text
        line.isVisible = text.isNotEmpty()
        line.setTextColor(MaterialColors.getColor(this, colour))
    }

    fun symbol(icon: Int) = symbol.setImageResource(icon)

    /** A [picture] as large as the circle in place of the symbol; null for the symbol. */
    fun instead(picture: Drawable?) = instead(picture?.let { ImageView(context).apply { setImageDrawable(it) } })

    /** The same with a [view], which moves; a ground it has gets the colour of the symbol's. */
    fun instead(view: View?) {
        other?.let { removeView(it) }
        other = view
        if (view != null) {
            // It belongs to the row, which is what can be tapped.
            view.isClickable = false
            view.isFocusable = false
            view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            view.backgroundTintList = symbol.backgroundTintList
            super.addView(view, 0, LayoutParams(symbol.layoutParams as LayoutParams))
        }
        withSymbol = withSymbol
    }

    /** The symbol in a colour of its own, with mixed colours. */
    fun tone(tone: Appearance.Tone) {
        symbol.backgroundTintList = ColorStateList.valueOf(tone.container)
        symbol.imageTintList = ColorStateList.valueOf(tone.onContainer)
        other?.backgroundTintList = symbol.backgroundTintList
    }

    /** A sign at the end, in the app's colour or [pale]. It is not read out, so the words must say it too. */
    fun sign(icon: Int, pale: Boolean = false) {
        sign.isVisible = true
        sign.setImageResource(icon)
        sign.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, if (pale) M.attr.colorOnSurfaceVariant else androidx.appcompat.R.attr.colorPrimary))
    }

    /** Something to turn on and off, now [on]; [changed] hears of it when someone does, by a tap anywhere on the row. */
    fun turns(on: Boolean, changed: (Boolean) -> Unit) {
        val s = switch ?: MaterialSwitch(context).also {
            // The row speaks for it. Its state comes from what is stored, not from the last look of the screen.
            it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            it.isFocusable = false
            it.isSaveEnabled = false
            super.addView(it, childCount, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = px(12) })
            switch = it
        }
        isOn = on
        this.changed = changed
        s.setOnCheckedChangeListener { _, now -> this.changed(now) }
        setOnClickListener { s.toggle() }
    }

    override fun getAccessibilityClassName(): CharSequence = if (switch != null) android.widget.Switch::class.java.name else super.getAccessibilityClassName()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        switch?.let {
            info.isCheckable = true
            info.isChecked = it.isChecked
        }
    }

    override fun onInitializeAccessibilityEvent(event: AccessibilityEvent) {
        super.onInitializeAccessibilityEvent(event)
        switch?.let { event.isChecked = it.isChecked }
    }

    companion object {
        /**
         * Whether the symbols leave the words enough room, on a page [withSwitches] or without. With a large display
         * size or in large print they do not, and the words come first.
         */
        fun roomForSymbols(ctx: Context, withSwitches: Boolean): Boolean {
            val c = ctx.resources.configuration
            return if (withSwitches) (c.screenWidthDp - 188) / c.fontScale >= 150 else (c.screenWidthDp - 124) / c.fontScale >= 130
        }
    }
}

/** What else there is to know about the settings above it, flush with their words. */
class SettingNote @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private val symbol: ImageView

    /** As in the rows: without it the words begin further to the left. */
    var withSymbol = true
        set(value) {
            field = value
            symbol.isVisible = value
            val side = ((if (value) 28 else 20) * resources.displayMetrics.density).toInt()
            setPaddingRelative(side, paddingTop, paddingEnd, paddingBottom)
        }

    init {
        inflate(ctx, R.layout.setting_note, this)
        symbol = findViewById(R.id.note_symbol)
        val note = findViewById<TextView>(R.id.note_text)
        wholeTimes(note)
        ctx.withStyledAttributes(attrs, intArrayOf(android.R.attr.text)) { note.text = getText(0) }
        withSymbol = true
    }
}
