package de.silvertax.merks

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.view.updateLayoutParams
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as M
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import de.silvertax.merks.parse.Kind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The list of everything that was dictated, plus a big button to speak. Three tabs: what is coming up,
 * the notes, the birthdays and other days that come back every year (in the first tab a week before).
 * A tap on the day on top unfolds the month in place of the tabs; the list then has what is on the day chosen there.
 */
class MainActivity : MerksActivity() {
    /** The tabs, in their order. */
    enum class Tab { AGENDA, NOTES, BIRTHDAYS }

    private var tab = Tab.AGENDA
    private var all: List<Entry> = emptyList()

    /** What the tab shows, in its order. */
    private var entries: List<Entry> = emptyList()

    /** What is coming up, as the first tab has it: what sharing sends from there. */
    private var upcoming: List<Entry> = emptyList()

    /** Everything with a date still to come, birthdays far off included: what a note can join. */
    private var coming: List<Entry> = emptyList()
    private var starts: Map<Long, Long?> = emptyMap()

    /**
     * A row of the list: [entry] with the date of it that is meant, under its [day] (none for a note), below the
     * heading [head] where a new part begins. [next]: what comes next, as the widgets have it, larger and with how
     * long until it starts. Without an entry: that nothing is planned on that day.
     */
    private class Row(val entry: Entry?, val start: Long?, val day: LocalDate?, val head: String? = null, val next: Boolean = false)

    /** What the list shows: the entries of the tab, or with the month unfolded what is on the day chosen, and after it. */
    private var rows: List<Row> = emptyList()

    /** The entries of the tab. */
    private var listed: List<Row> = emptyList()

    /** The day chosen in the month; null while that is folded. */
    private var chosen: LocalDate? = null
    private var agenda = Agenda(emptyList(), 0L, ZoneId.systemDefault())
    private lateinit var month: MonthPanel
    private val folding = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = fold()
    }

    // While the list is on screen: "in 3 hr" counts down, and at midnight the header turns to the new day.
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            // Also what is over by now leaves the top.
            reload()
            ticker.postDelayed(this, 60_000L)
        }
    }

    // The colours in use; several in the mixed mode (see Appearance.mix).
    private lateinit var tones: List<Appearance.Tone>
    private lateinit var list: ListView
    private lateinit var empty: View
    private lateinit var tabs: TabLayout
    private lateinit var widgets: WidgetPicker

    // What has to be said (reminders switched off, a new version), and the place for it at the top of the list.
    private lateinit var notices: View
    private lateinit var noticeHead: android.widget.FrameLayout

    /** Short lines, with large print or on a small phone: in widths of a letter, so to say, the room divided by the size of the print. */
    private val shortLines by lazy { resources.configuration.let { (if (sideways) it.screenWidthDp * 3 / 5 else it.screenWidthDp) / it.fontScale < 340 } }

    /** The hint at the end of the list that Merks has widgets, until one is on the home screen. */
    internal lateinit var widgetHint: View
        private set

    /** Little room between the header and the buttons, see [fitRoom]. */
    private var low = false

    /** Plenty of it: also for a big picture in an empty tab. */
    private var roomy = false

    /** Held sideways, with the buttons beside the list (see layout-w560dp-land). */
    private val sideways get() = resources.configuration.let { it.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && it.screenWidthDp >= 560 }

    // When the list was left: something added meanwhile (spoken, from a widget) is shown in its tab.
    private var leftAt = Long.MAX_VALUE

    // An entry tapped in the notes widget or on its reminder, or open when the screen was turned: opened once the list is there.
    private var openEntry: Long? = null

    /** The entry whose details are open, and at which date of it. */
    private var shownEntry: Long? = null
    private var shownStart: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<RoomLayout>(R.id.main_root).onRoom = ::fitRoom
        val slot = findViewById<ViewGroup>(R.id.notices_slot)
        notices = layoutInflater.inflate(R.layout.main_notices, slot, false).also { slot.addView(it) }
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        // Short lines: closer to the edges, all of it alike.
        val side = px(if (shortLines) 10 else 16)
        if (shortLines) {
            list.setPaddingRelative(px(6), list.paddingTop, side, list.paddingBottom)
            for (id in listOf(R.id.notices_slot, R.id.empty_words, R.id.buttons)) findViewById<View>(id).run { setPaddingRelative(side, paddingTop, side, paddingBottom) }
            findViewById<View>(R.id.tabs).updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = side; marginEnd = side }
            findViewById<View>(R.id.header).run { setPaddingRelative(px(6), paddingTop, px(2), paddingBottom) }
        }
        // The notices above the list are as wide as the tabs and the buttons.
        noticeHead = android.widget.FrameLayout(this).apply { setPaddingRelative(side - list.paddingStart, 0, side - list.paddingEnd, 0) }
        widgetHint = layoutInflater.inflate(R.layout.main_hint, list, false)
        list.adapter = adapter
        tab = savedInstanceState?.getString(STATE_TAB)?.let { name -> Tab.entries.find { it.name == name } }
            ?: tabFrom(intent) ?: Tab.AGENDA
        openEntry = if (savedInstanceState == null) entryFrom(intent) else savedInstanceState.getLong(STATE_ENTRY, -1L).takeIf { it > 0 }
        shownStart = savedInstanceState?.getLong(STATE_START, -1L)?.takeIf { it > 0 }
        chosen = savedInstanceState?.getLong(STATE_DAY, -1L)?.takeIf { it > 0 }?.let { LocalDate.ofEpochDay(it) }
        tabs = findViewById(R.id.tabs)
        setUpTabs()
        setUpMonth()

        // In the notes tab a note, in the birthdays tab a birthday: what is added goes where it was added. And with
        // a day chosen in the month, on that day.
        findViewById<View>(R.id.speak).setOnClickListener {
            startActivity(RecordActivity.takingIntent(this, taking(), meantDay()))
        }
        // From the notes tab, what is read is kept as a note (a receipt, a slip), dates or not; from the
        // birthdays tab as birthdays (a list of them).
        findViewById<View>(R.id.photo).setOnClickListener {
            startActivity(Intent(this, PhotoActivity::class.java).putExtra(Taking.EXTRA, taking().name))
        }
        // Typed instead of spoken: what, and when.
        findViewById<View>(R.id.write).setOnClickListener {
            startActivity(EditActivity.newIntent(this, taking(), meantDay()))
        }
        // A picture someone sent, a PDF, a calendar file: read like a photo.
        findViewById<View>(R.id.empty_import).setOnClickListener { startActivity(SettingsActivity.importIntent(this)) }
        findViewById<View>(R.id.from_file).setOnClickListener {
            startActivity(PhotoActivity.pickIntent(this).putExtra(Taking.EXTRA, taking().name))
        }
        findViewById<View>(R.id.settings).setOnClickListener {
            startActivity(SettingsActivity.intent(this))
        }
        widgets = WidgetPicker(this)
        widgetHint.findViewById<View>(R.id.add_widget).setOnClickListener { widgets.show() }
        findViewById<View>(R.id.empty_widget).setOnClickListener { widgets.show() }
        // "Type" on the app icon (long press): typing right away, then back to this list with the entry in it.
        if (savedInstanceState == null && intent?.action == ACTION_WRITE) startActivity(EditActivity.newIntent(this))
        tones = Appearance.tones(this)
        if (tones.size > 1) mixButtons()
        // Everything that is coming up as a text, e.g. for the family chat.
        // From the notes or the birthdays tab: those.
        findViewById<View>(R.id.share).setOnClickListener {
            val heading = when (tab) {
                Tab.AGENDA -> R.string.share_heading
                Tab.NOTES -> R.string.share_heading_notes
                Tab.BIRTHDAYS -> R.string.share_heading_birthdays
            }
            val shown = if (tab == Tab.AGENDA) upcoming else entries.filter { !it.done }
            Share.send(this, Share.list(this, shown.map { it to starts[it.id] }, heading))
        }

        if (!Prefs.askedPermissions(this)) {
            Prefs.setAskedPermissions(this)
            val wanted = arrayListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR,
            )
            if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
            requestPermissions(wanted.toTypedArray(), 1)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // From a widget: the tab it is about. Asked for, so it wins over showing what was added meanwhile.
        tabFrom(intent)?.let {
            chosen = null
            select(it)
            leftAt = Long.MAX_VALUE
        }
        openEntry = entryFrom(intent)?.also { chosen = null }
        // The list is usually shown again right after this; at once, in case it is already on the screen.
        reload()
        showOpenEntry()
    }

    /** The entry asked for (from the notes widget, a reminder): its details, as if tapped here, in the tab it is in. */
    private fun showOpenEntry() {
        val id = openEntry ?: return
        val start = shownStart
        openEntry = null
        shownStart = null
        val e = all.find { it.id == id } ?: return
        if (chosen == null && entries.none { it.id == id }) {
            select(tabOf(e, System.currentTimeMillis(), ZoneId.systemDefault()))
            reload()
        }
        if (chosen == null) rows.indexOfFirst { it.entry?.id == id }.takeIf { it >= 0 }?.let { list.setSelection(it + list.headerViewsCount) }
        details(e, start ?: starts[id])
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, tab.name)
        shownEntry?.let { outState.putLong(STATE_ENTRY, it) }
        shownStart?.let { outState.putLong(STATE_START, it) }
        chosen?.let { outState.putLong(STATE_DAY, it.toEpochDay()) }
    }

    // ---------- The month ----------

    private fun setUpMonth() {
        month = findViewById(R.id.month)
        month.onChoose = ::choose
        val toggle = findViewById<View>(R.id.month_toggle)
        toggle.setOnClickListener { if (chosen == null) unfold() else fold() }
        findViewById<View>(R.id.month_before).setOnClickListener { month.turn(-1) }
        findViewById<View>(R.id.month_next).setOnClickListener { month.turn(1) }
        findViewById<View>(R.id.month_today).setOnClickListener { choose(LocalDate.now()) }
        onBackPressedDispatcher.addCallback(this, folding)
    }

    private fun unfold() {
        smoothly()
        chosen = LocalDate.now()
        reload()
        if (rows.isNotEmpty()) list.setSelection(0)
    }

    private fun fold() {
        smoothly()
        chosen = null
        reload()
        if (rows.isNotEmpty()) list.setSelection(0)
    }

    /** Shows what is on [day], or on today if that is over. */
    private fun choose(day: LocalDate) {
        val today = LocalDate.now()
        if (chosen == null) return
        chosen = maxOf(day, today)
        showRows()
        list.setSelection(0)
    }

    /** The day chosen in the month, for what is added there without a day of its own; none for today, where the usual rules find the next time. */
    private fun meantDay(): LocalDate? = chosen?.takeIf { it != LocalDate.now() }

    /** What unfolds and folds moves into place instead of jumping; what is in the list and in the month is simply there. */
    private fun smoothly() {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val motion = android.transition.TransitionSet()
        for (t in listOf(android.transition.Fade(), android.transition.ChangeBounds())) {
            for (v in listOf(list, tabs, month)) t.excludeChildren(v, true)
            motion.addTransition(t)
        }
        android.transition.TransitionManager.beginDelayedTransition(findViewById(android.R.id.content), motion.setDuration(MOVE_MS))
    }

    /** The month, or the tabs in its place; and in the header what goes with it. */
    private fun showMonth() {
        val day = chosen
        fun seen(id: Int, on: Boolean) { findViewById<View>(id).visibility = if (on) View.VISIBLE else View.GONE }
        folding.isEnabled = day != null
        fitMonth()
        seen(R.id.month, day != null)
        if (day != null) month.show(agenda, day)
        tabs.visibility = if (day != null || all.isEmpty()) View.GONE else View.VISIBLE
        val shareable = if (tab == Tab.AGENDA) upcoming else entries.filter { !it.done }
        seen(R.id.share, day == null && shareable.isNotEmpty())
        seen(R.id.settings, day == null)
        for (id in listOf(R.id.month_before, R.id.month_next)) seen(id, day != null)
        // Its place is kept on today too, so that nothing in the header moves when another day is chosen.
        findViewById<View>(R.id.month_today).visibility = if (day == null) View.GONE else if (day == LocalDate.now()) View.INVISIBLE else View.VISIBLE
        findViewById<TextView>(R.id.month_today_number).text = LocalDate.now().dayOfMonth.toString()
        findViewById<View>(R.id.month_before).isEnabled = day != null && java.time.YearMonth.from(day) > java.time.YearMonth.now()
        findViewById<View>(R.id.month_arrow).run { if (isLaidOut) animate().rotation(if (day != null) 180f else 0f).setDuration(MOVE_MS) else rotation = if (day != null) 180f else 0f }
        androidx.core.view.ViewCompat.replaceAccessibilityAction(
            findViewById(R.id.month_toggle), androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
            getString(if (day == null) R.string.month_show else R.string.month_hide), null,
        )
    }

    /** What is on [day], or that there is nothing; then what comes after it, further on under the names of the months. */
    private fun rowsOf(day: LocalDate): List<Row> {
        val today = LocalDate.now()
        val near = Format.nearDay(this, day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), today)
        val name = listOfNotNull(near, Format.weekdayAndDate(this, day)).joinToString(" · ")
        val there = agenda.on(day).map { Row(it.entry, it.start, day) }.ifEmpty { listOf(Row(null, null, day)) }
        val after = agenda.after(day)
        val days = after.map { agenda.dayOf(it) }
        fun monthOf(d: LocalDate) = Format.monthHeading(this, d, withYear = d.year != today.year)
        return there.mapIndexed { i, r -> if (i == 0) Row(r.entry, r.start, r.day, name) else r } + after.mapIndexed { i, u ->
            val new = java.time.YearMonth.from(days[i]) != java.time.YearMonth.from(if (i == 0) day else days[i - 1])
            val head = listOfNotNull(getString(R.string.month_after).takeIf { i == 0 }, if (new) monthOf(days[i]) else null).joinToString(" · ")
            Row(u.entry, u.start, days[i], head.ifEmpty { null })
        }
    }

    // A swipe to the side over the list goes to the next tab, or to the next day of the month; one down from the
    // header unfolds the month, and one up over it folds it again.
    private val swipe by lazy {
        android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(from: android.view.MotionEvent?, to: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = to.rawX - (from ?: return false).rawX
                val dy = to.rawY - from.rawY
                val far = 72 * resources.displayMetrics.density
                if (touched != Touched.LIST) {
                    val upright = kotlin.math.abs(dy) >= far / 2 && kotlin.math.abs(dy) >= 2 * kotlin.math.abs(dx)
                    if (!upright || (dy > 0) != (touched == Touched.HEADER)) return false
                    if (dy > 0) unfold() else fold()
                    return true
                }
                if (kotlin.math.abs(dx) < far || kotlin.math.abs(dx) < 2 * kotlin.math.abs(dy)) return false
                val on = if (dx < 0) 1 else -1
                chosen?.let {
                    if (on < 0 && it <= LocalDate.now()) return false
                    choose(it.plusDays(on.toLong()))
                    return true
                }
                val next = Tab.entries.getOrNull(tab.ordinal + on) ?: return false
                tabs.getTabAt(next.ordinal)?.select()
                return true
            }
        })
    }

    /** Where the finger came down, if a swipe means something there. */
    private enum class Touched { LIST, HEADER, MONTH }
    private var touched: Touched? = null

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            fun on(v: View) = v.isShown && android.graphics.Rect().also { v.getGlobalVisibleRect(it) }.contains(ev.rawX.toInt(), ev.rawY.toInt())
            touched = when {
                (tabs.visibility == View.VISIBLE || chosen != null) && on(if (rows.isEmpty()) empty else list) -> Touched.LIST
                // Held sideways these scroll.
                sideways -> null
                chosen == null && on(findViewById(R.id.header)) -> Touched.HEADER
                chosen != null && on(month) -> Touched.MONTH
                else -> null
            }
        }
        if (touched != null && swipe.onTouchEvent(ev)) {
            // The finger went to another tab or day: what it started on is not tapped.
            val cancel = android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /**
     * The three tabs, tiles side by side as the rows of the settings are one below the other: round at both ends,
     * slight corners between. The one shown is round all over, in the app's colour.
     */
    private fun setUpTabs() {
        fun colour(attr: Int) = MaterialColors.getColor(tabs, attr)
        val density = resources.displayMetrics.density
        fun tile(colour: Int, start: Float, end: Float) = android.graphics.drawable.GradientDrawable().apply {
            setColor(colour)
            cornerRadii = floatArrayOf(start, start, end, end, end, end, start, start).map { it * density }.toFloatArray()
        }
        val selected = intArrayOf(android.R.attr.state_selected)
        val ink = ColorStateList(arrayOf(selected, intArrayOf()), intArrayOf(colour(M.attr.colorOnPrimaryContainer), colour(M.attr.colorOnSurfaceVariant)))
        for (t in Tab.entries) {
            val view = layoutInflater.inflate(R.layout.tab_main, tabs, false)
            val first = t.ordinal == 0
            val last = t.ordinal == Tab.entries.size - 1
            view.background = android.graphics.drawable.StateListDrawable().apply {
                addState(selected, tile(colour(M.attr.colorPrimaryContainer), 24f, 24f))
                addState(intArrayOf(android.R.attr.state_pressed), tile(colour(M.attr.colorSurfaceContainerHighest), if (first) 24f else 8f, if (last) 24f else 8f))
                addState(intArrayOf(), tile(colour(M.attr.colorSurfaceContainer), if (first) 24f else 8f, if (last) 24f else 8f))
                setEnterFadeDuration(120)
                setExitFadeDuration(120)
            }
            if (!last) view.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginEnd = px(TAB_GAP) }
            view.findViewById<TextView>(R.id.tab_label).apply {
                setText(tabName(t))
                setTextColor(ink)
            }
            view.findViewById<TextView>(R.id.tab_count).setTextColor(ink)
            tabs.addTab(tabs.newTab().setCustomView(view).setTag(t).setContentDescription(tabName(t)), t == tab)
        }
        tabs.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ -> if (right - left != oldRight - oldLeft) tabs.post { fitTabs() } }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(chosen: TabLayout.Tab) {
                val t = chosen.tag as? Tab ?: return
                // Chosen here, not by a tap: already shown.
                if (t == tab) return
                tab = t
                reload()
                // To the top, but only with something there: the list would ask an empty tab for its first entry.
                if (entries.isNotEmpty()) list.setSelection(0)
            }

            override fun onTabUnselected(chosen: TabLayout.Tab) {}

            // Tapped again: back to the top.
            override fun onTabReselected(chosen: TabLayout.Tab) {
                if (entries.isNotEmpty()) list.smoothScrollToPosition(0)
            }
        })
    }

    /**
     * Each tab as wide as its name needs, and the names as large as the print is set, all alike, as far as they fit
     * side by side: in large print they get smaller, and the numbers beside them give way first.
     */
    private fun fitTabs() {
        if (tabs.width == 0) return
        val views = Tab.entries.map { tabs.getTabAt(it.ordinal)!!.customView!! }
        val labels = views.map { it.findViewById<TextView>(R.id.tab_label) }
        val counts = views.map { it.findViewById<TextView>(R.id.tab_count) }
        val full = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        val names = labels.map { l -> android.text.TextPaint(l.paint).apply { textSize = full }.measureText(l.text.toString()) }
        val numbers = counts.map { c -> if (c.text.isNullOrEmpty()) 0f else c.paint.measureText(c.text.toString()) + px(6) }
        val room = tabs.width - 2 * px(TAB_GAP) - 3f * 2 * px(TAB_SIDE)
        val numbered = names.sum() + numbers.sum() <= room
        val size = full * (room / names.sum()).coerceAtMost(1f)
        views.indices.forEach { i ->
            counts[i].visibility = if (numbered && !counts[i].text.isNullOrEmpty()) View.VISIBLE else View.GONE
            if (kotlin.math.abs(labels[i].textSize - size) > .5f) labels[i].setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
            (views[i].parent as View).updateLayoutParams<LinearLayout.LayoutParams> {
                weight = names[i] * size / full + (if (numbered) numbers[i] else 0f) + 2 * px(TAB_SIDE)
            }
        }
    }

    /**
     * Whether [e] can be made a birthday: a single date still open, for the whole day, or a reminder
     * that names such a day ("Annes Geburtstag" at 9).
     */
    private fun canBeBirthday(e: Entry): Boolean =
        e.start != null && e.repeat == null && !e.done && e.kind != Kind.NOTE &&
            ((e.kind == Kind.APPOINTMENT && e.allDay) || de.silvertax.merks.parse.Yearly.mentionsDay(e.title))

    /** What is added from the tab shown: anything in the first, a note among the notes, a birthday among the birthdays; in the month anything. */
    private fun taking() = when {
        chosen != null || tab == Tab.AGENDA -> Taking.ANYTHING
        tab == Tab.NOTES -> Taking.NOTE
        else -> Taking.BIRTHDAY
    }

    /** Shows tab [t]; the list follows with the next [reload]. */
    private fun select(t: Tab) {
        tab = t
        tabs.getTabAt(t.ordinal)?.takeIf { !it.isSelected }?.select()
    }

    private fun tabName(t: Tab) = when (t) {
        Tab.AGENDA -> R.string.tab_agenda
        Tab.NOTES -> R.string.tab_notes
        Tab.BIRTHDAYS -> R.string.tab_birthdays
    }

    /** How many are in each tab: beside the name where there is room, and read out with it. */
    private fun showCounts(counts: Map<Tab, Int>) {
        for (t in Tab.entries) {
            val n = counts[t] ?: 0
            val item = tabs.getTabAt(t.ordinal) ?: continue
            item.customView?.findViewById<TextView>(R.id.tab_count)?.apply {
                text = if (n > 0) java.text.NumberFormat.getIntegerInstance(Lang.locale(this@MainActivity)).format(n) else null
                visibility = if (n > 0) View.VISIBLE else View.GONE
            }
            item.contentDescription = if (n > 0) resources.getQuantityString(R.plurals.tab_description, n, getString(tabName(t)), n) else getString(tabName(t))
        }
        fitTabs()
    }

    /** Where [e] is found: the notes, the first tab, or with the birthdays when that is still more than a week off. */
    private fun tabOf(e: Entry, now: Long, zone: ZoneId): Tab = when {
        e.start == null -> Tab.NOTES
        Plan.inAgenda(e, now, zone) -> Tab.AGENDA
        else -> Tab.BIRTHDAYS
    }

    override fun onStart() {
        super.onStart()
        // Opening the app looks for a new version; the notice shows what was found, even offline.
        showUpdate()
        Updater.checkNow(this) { runOnUiThread { if (!isDestroyed) showUpdate() } }
        // What was changed in the phone's calendar meanwhile comes along.
        Upkeep.onChange = onChange
        Upkeep.lookAtCalendar(this)
    }

    /** Entries changed in the background (the calendar, a reminder made up for): shown right away. */
    private val onChange: () -> Unit = { if (!isDestroyed) reload() }

    override fun onStop() {
        if (Upkeep.onChange === onChange) Upkeep.onChange = null
        super.onStop()
    }

    /**
     * Reminders that cannot be seen or come late, said where it is noticed, with the way to switch them on:
     * otherwise one waits for them in vain. "Later" puts it off for a week. While it shows, the notice about
     * an update waits.
     */
    private fun showReminderTrouble() {
        val off = !Scheduler.canRemind(this)
        val late = !off && !Scheduler.exact(this)
        val now = System.currentTimeMillis()
        val banner = findViewById<View>(R.id.remind_banner)
        val waiting = (off || late) && Prefs.askedPermissions(this) && !Prefs.reminderTroubleLater(this, now) &&
            all.any { !it.done && Plan.nextTrigger(it, now, Prefs.reminding(this), ZoneId.systemDefault()) != null }
        banner.visibility = if (waiting) View.VISIBLE else View.GONE
        if (!waiting) return
        findViewById<View>(R.id.update_banner).visibility = View.GONE
        findViewById<TextView>(R.id.remind_banner_text).setText(if (off) R.string.remind_banner_off else R.string.remind_banner_late)
        findViewById<View>(R.id.remind_on).setOnClickListener { if (off) allowReminders() else allowExact() }
        findViewById<View>(R.id.remind_later).setOnClickListener {
            Prefs.setReminderTroubleLater(this, System.currentTimeMillis())
            banner.visibility = View.GONE
            showUpdate()
        }
    }

    /** Android's own question while it still asks, else the page of its settings. */
    private fun allowReminders() {
        if (Build.VERSION.SDK_INT >= 33) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED && shouldShowRequestPermissionRationale(permission)) {
                requestPermissions(arrayOf(permission), 2)
                return
            }
        }
        openSettings(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun allowExact() {
        if (Build.VERSION.SDK_INT < 31) return
        openSettings(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.fromParts("package", packageName, null)))
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        }
    }

    // The question about what was deleted in the phone's calendar; one at a time.
    private var goneDialog: androidx.appcompat.app.AlertDialog? = null

    /** Deleted in the phone's calendar: gone here too, or kept? Until answered it stays, and reminds. */
    private fun askAboutGone() {
        val gone = all.filter { it.calendarState == CalendarSync.GONE }
        if (gone.isEmpty() || goneDialog?.isShowing == true || shownEntry != null) return
        // A whole calendar emptied is a long list: the first of them tell enough.
        val more = gone.size - GONE_SHOWN
        val names = (gone.take(GONE_SHOWN).map { "• " + it.title + ", " + Format.whenText(this, it, starts[it.id]) } +
            listOfNotNull(resources.getQuantityString(R.plurals.answer_more, more, more).takeIf { more > 0 })).joinToString("\n")
        fun answer(remove: Boolean) {
            if (remove) Store.removeAll(this, gone) else for (e in gone) Db(this).setCalendar(e.id, null, null)
            reload()
        }
        goneDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gone_title)
            .setMessage(getString(R.string.gone_text, names))
            .setPositiveButton(R.string.gone_remove) { _, _ -> answer(true) }
            .setNegativeButton(R.string.gone_keep) { _, _ -> answer(false) }
            .setOnCancelListener { answer(false) }
            .open()
    }

    private fun snack(text: CharSequence) = com.google.android.material.snackbar.Snackbar
        .make(findViewById(android.R.id.content), text, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
        // Above the big buttons, not over them.
        .setAnchorView(R.id.buttons)

    /** "Version … is out": "Update now" goes on in the settings, where the download is shown; "Later" waits a day. */
    private fun showUpdate() {
        val banner = findViewById<View>(R.id.update_banner)
        val info = Updater.pending(this)
        banner.visibility = if (info == null || findViewById<View>(R.id.remind_banner).visibility == View.VISIBLE) View.GONE else View.VISIBLE
        placeNotices()
        if (info == null) return
        findViewById<TextView>(R.id.update_banner_text).text = getString(R.string.update_banner, info.tag.removePrefix("v"))
        findViewById<View>(R.id.update_now).setOnClickListener { startActivity(SettingsActivity.updateIntent(this, info)) }
        findViewById<View>(R.id.update_later).setOnClickListener {
            Prefs.setUpdateLater(this, info.tag)
            banner.visibility = View.GONE
            placeNotices()
        }
    }

    /**
     * Puts the notices at the top of the list, so they scroll with it and take no room from it on a small
     * screen; above the welcome while there is nothing in the list.
     */
    private fun placeNotices() {
        val any = listOf(R.id.remind_banner, R.id.update_banner).any { notices.findViewById<View>(it).visibility == View.VISIBLE }
        // Not in the month, where the list has little room.
        val inList = any && chosen == null && entries.isNotEmpty()
        val place = if (inList) noticeHead else findViewById<ViewGroup>(R.id.notices_slot)
        if (notices.parent !== place) {
            (notices.parent as? ViewGroup)?.removeView(notices)
            place.addView(notices)
        }
        if (inList && list.headerViewsCount == 0) list.addHeaderView(noticeHead, null, false)
        if (!inList && list.headerViewsCount > 0) list.removeHeaderView(noticeHead)
    }

    override fun onResume() {
        super.onResume()
        reload()
        showOpenEntry()
        Glance.refresh(this)
        ticker.postDelayed(tick, 60_000L)
    }

    /**
     * "Put on the home screen": only until a widget is there; then it waits in the settings, out of the way. At the
     * end of what is coming up, so that it takes no room from it; with the welcome while there is nothing in the app.
     */
    private fun showWidgetHint() {
        val none = !WidgetPicker.anyPlaced(this)
        findViewById<View>(R.id.empty_widget).visibility = if (none && all.isEmpty()) View.VISIBLE else View.GONE
        val here = none && chosen == null && tab == Tab.AGENDA && entries.isNotEmpty()
        if (here && list.footerViewsCount == 0) list.addFooterView(widgetHint, null, false)
        if (!here && list.footerViewsCount > 0) list.removeFooterView(widgetHint)
    }

    private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    /**
     * The [height] there is, in dp, decides how high the header and the buttons are: with a large display size or in
     * large print the list between them needs all the room it can get. Held sideways the buttons stand beside the
     * list, with sizes of their own (see dimens.xml).
     */
    private fun fitRoom(height: Float) {
        room = height
        if (sideways) {
            fitMonth()
            return
        }
        val print = resources.configuration.fontScale.coerceIn(1f, 1.5f)
        low = height < 270 + 410 * print
        roomy = height / print >= 700
        findViewById<View>(R.id.header).run {
            minimumHeight = px(if (low) 56 else 60)
            setPaddingRelative(paddingStart, px(4), paddingEnd, 0)
        }
        findViewById<View>(R.id.buttons).run { setPaddingRelative(paddingStart, px(if (low) 6 else 8), paddingEnd, px(if (low) 6 else 12)) }
        for (id in listOf(R.id.speak, R.id.photo, R.id.write, R.id.from_file)) findViewById<MaterialButton>(id).run {
            minHeight = px(if (low) 58 else 64)
            minimumHeight = minHeight
        }
        fitMonth()
        showMascot()
    }

    /** How high the screen is without the bars of the phone, in dp. */
    private var room = 0f

    /**
     * The weeks of the month only so high that below them something is seen of the day chosen; where that is not
     * enough, the small buttons wait until it is folded again: "Speak" stays, and typing is a tap on a day without anything.
     * Held sideways the month stands beside the list, and only the buttons are below it.
     */
    private fun fitMonth() {
        val c = resources.configuration
        val print = c.fontScale.coerceIn(1f, 1.35f)
        val tiles = findViewById<View>(R.id.tiles)
        if (sideways) {
            // Most months have five weeks.
            month.week = MonthPanel.weekFor(this, px(((room - 72 * print - 22 * print - 76) * 6 / 5).toInt()))
            return
        }
        // The header, the weekdays and "Speak"; a heading and two entries of the list; the buttons where they need a line of their own.
        val rest = room - 62 - 24 * print - 84 - 175 * print
        val second = if (shortLines) 66 else 0
        val crowded = chosen != null && (rest - second) / 6 < 38
        tiles.visibility = if (crowded && second > 0) View.GONE else View.VISIBLE
        month.week = MonthPanel.weekFor(this, px((rest - (if (crowded) 0 else second)).toInt()))
    }

    override fun onPause() {
        ticker.removeCallbacks(tick)
        leftAt = System.currentTimeMillis()
        super.onPause()
    }

    /**
     * "Sonntag, 13. Dezember": the day at a glance; where the line is too short for that, the weekday above the date.
     * With the month unfolded, the one that is shown there: "Januar 2027", or the year above it.
     */
    private fun showToday() {
        val today = LocalDate.now()
        val date = findViewById<TextView>(R.id.today_date)
        val c = resources.configuration
        val beside = 20 + 28 + 8 + 2 * 48 + (if (entries.isNotEmpty() && Prefs.mascot(this) != null) 48 else 0)
        val room = px((if (sideways) c.screenWidthDp * 2 / 5 else c.screenWidthDp) - beside)
        // The same for every day of the year, whatever its name: otherwise the header would be higher on some.
        val oneLine = longestDay * .72f <= room
        val day = chosen
        findViewById<TextView>(R.id.today_weekday).run {
            visibility = if (oneLine) View.GONE else View.VISIBLE
            text = day?.year?.toString() ?: Format.weekday(this@MainActivity, today)
        }
        date.text = when {
            day != null -> Format.monthHeading(this, day, withYear = oneLine)
            oneLine -> Format.weekdayAndDate(this, today)
            else -> Format.dayAndMonth(this, today)
        }
    }

    /** How wide the longest day is, "Donnerstag, 24. September" or so, in the full size of the header. */
    private val longestDay by lazy {
        val paint = android.text.TextPaint(findViewById<TextView>(R.id.today_date).paint).apply {
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 24f, resources.displayMetrics)
        }
        val monday = LocalDate.of(2024, 1, 1)
        val weekday = (0L..6L).map { Format.weekday(this, monday.plusDays(it)) }.maxBy { paint.measureText(it) }
        val date = (1..12).map { Format.dayAndMonth(this, LocalDate.of(2024, it, 28)) }.maxBy { paint.measureText(it) }
        paint.measureText("$weekday, $date")
    }

    /**
     * The mascot chosen in the settings: in the header, or, when the list is empty, big above the words (and only
     * there, not twice). Without one, there stands the app's mark for the welcome, and in an empty tab its symbol.
     * Where there is little room, the words come first: no big picture.
     */
    private fun showMascot() {
        val m = Prefs.mascot(this)
        val big = rows.isEmpty() && (roomy || (!low && all.isNotEmpty()))
        // Beside the month there is no room for it.
        findViewById<MascotView>(R.id.mascot).mascot = m.takeIf { !big && chosen == null }
        findViewById<MascotView>(R.id.empty_mascot).mascot = m.takeIf { big }
        findViewById<ImageView>(R.id.empty_picture).run {
            visibility = if (m == null && big) View.VISIBLE else View.GONE
            val welcome = all.isEmpty()
            setImageResource(
                when {
                    welcome -> R.drawable.ic_logo
                    tab == Tab.AGENDA -> R.drawable.ic_event
                    tab == Tab.NOTES -> R.drawable.ic_note
                    else -> R.drawable.ic_cake
                },
            )
            imageTintList = if (welcome) null else ColorStateList.valueOf(MaterialColors.getColor(this, M.attr.colorOnPrimaryContainer))
            background = if (welcome) null else androidx.core.content.ContextCompat.getDrawable(context, R.drawable.circle_bg)
            backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, M.attr.colorPrimaryContainer))
            val around = if (welcome) 0 else px(24)
            setPadding(around, around, around, around)
        }
    }

    private fun reload() {
        val now = System.currentTimeMillis()
        // What is over leaves first; the calendar keeps the appointments.
        Store.clearPast(this, now)
        all = Db(this).all()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        // The date that counts is the one still going on or coming next: for a series whose time today
        // is over, its next one; for a reminder put off, its new time. Ticked off: the date it had.
        starts = all.associate { it.id to (Plan.upcoming(it, now, zone)?.start ?: Plan.currentStart(it, now, zone)) }
        // Added while the list was away (spoken, from a widget, a photo): shown where it went, in the month on its day.
        val added = all.filter { it.created > leftAt }
        added.maxByOrNull { it.created }?.let { newest ->
            val first = added.mapNotNull { starts[it.id] }.minOrNull()
            if (chosen != null && newest.start != null && first != null) {
                chosen = Instant.ofEpochMilli(first).atZone(zone).toLocalDate()
            } else {
                chosen = null
                val there = tabOf(newest, now, zone)
                if (there != tab && !(tab == Tab.BIRTHDAYS && Plan.isBirthday(newest))) select(there)
            }
        }
        leftAt = Long.MAX_VALUE
        // After midnight as well: there is nothing to see on days that are over.
        chosen = chosen?.let { maxOf(it, today) }
        agenda = Agenda(all, now, zone)
        // What is still to come, soonest on top, so what is now or next is always at the top.
        coming = all.filter { e -> !e.done && e.start != null }.sortedWith(compareBy({ starts[it.id] }, { it.title.lowercase() }))
        // A birthday is among them only in its last week before; until then it waits in its own tab.
        upcoming = coming.filter { Plan.inAgenda(it, now, zone) }
        val notes = NotesWidget.notes(all).sortedBy { it.done }
        val birthdays = all.filter { Plan.isBirthday(it) }.sortedWith(compareBy({ starts[it.id] }, { it.title.lowercase() }))
        showCounts(mapOf(Tab.AGENDA to upcoming.size, Tab.NOTES to notes.size, Tab.BIRTHDAYS to birthdays.size))
        var hero: Entry? = null
        var heads = emptyMap<Int, String>()
        when (tab) {
            Tab.AGENDA -> {
                // What comes next goes first, larger: the same as "Up next" in the widgets (something with
                // a time that is near comes before an all-day entry that has begun). Then the rest, and
                // what is ticked off but not over yet.
                hero = Plan.nextUp(upcoming, now, zone, limit = 1).firstOrNull()?.entry
                // What rang and is not ticked off yet comes right after it, before the rest of the day.
                val (over, rest) = upcoming.filter { it.id != hero?.id }.partition { Plan.isOver(it, now, zone) }
                val (rang, missed) = over.partition { it.kind == Kind.REMINDER }
                val done = all.filter { it.done && it.start != null && Plan.inAgenda(it, now, zone) }.sortedBy { starts[it.id] }
                entries = listOfNotNull(hero) + rang + missed + rest + done
                // A heading where a new part of the list begins: today, tomorrow, this week, next week,
                // later, ticked off. So a date further away is seen to be further away. Only with two
                // parts or more; the card for what comes next has its own, and the one after it always gets one.
                val firstDay = java.time.temporal.WeekFields.of(Lang.locale(this)).firstDayOfWeek
                val sections = entries.map { Plan.section(it, starts[it.id], now, zone, firstDay) }
                val from = if (hero != null) 1 else 0
                // What is far ahead goes by its months, as among the birthdays.
                val names = sections.mapIndexed { i, s -> if (s == Plan.Section.LATER) laterName(starts[entries[i].id]!!, today, zone) else sectionName(s) }
                heads = if (hero == null && names.distinct().size < 2) emptyMap() else
                    names.withIndex().filter { (i, s) -> i >= from && (i == from || names[i - 1] != s) }.associate { (i, s) -> i to s }
            }
            // Newest first, as they were said; no headings.
            Tab.NOTES -> entries = notes
            Tab.BIRTHDAYS -> {
                // The next one first, under the name of its month; the year only when it is not this one.
                entries = birthdays
                val months = entries.map { e -> starts[e.id]?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().withDayOfMonth(1) } }
                heads = months.withIndex().filter { (i, m) -> m != null && (i == 0 || months[i - 1] != m) }
                    .associate { (i, m) -> i to Format.monthHeading(this, m!!, withYear = m.year != today.year) }
            }
        }
        listed = entries.mapIndexed { i, e -> Row(e, starts[e.id], dayOf(e, now, zone), heads[i], next = i == 0 && e === hero) }
        showReminderTrouble()
        showRows()
        askAboutGone()
    }

    /** What the tab has, or with the month unfolded what is on the day chosen there. */
    private fun showRows() {
        rows = chosen?.let { rowsOf(it) } ?: listed
        showMonth()
        showToday()
        adapter.notifyDataSetChanged()
        showEmpty()
        showMascot()
        list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        placeNotices()
        showWidgetHint()
    }

    /** The day [e] stands under: the one it begins on, or today when it goes on since an earlier one. */
    private fun dayOf(e: Entry, now: Long, zone: ZoneId): LocalDate? {
        val day = Instant.ofEpochMilli(starts[e.id] ?: return null).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return if (day.isBefore(today) && !e.done && !Plan.isOver(e, now, zone)) today else day
    }

    /** "Später im Dezember", "Januar 2027": the heading for what is further away than next week. */
    private fun laterName(start: Long, today: LocalDate, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val month = Format.monthHeading(this, day, withYear = day.year != today.year)
        return if (day.year == today.year && day.month == today.month) getString(R.string.section_later_in, month) else month
    }

    /**
     * Nothing in the tab: what goes there and how to get it there. Nothing at all: the welcome, without
     * the tabs, which have nothing to tell apart yet.
     */
    private fun showEmpty() {
        val nothing = all.isEmpty()
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        if (rows.isNotEmpty()) return
        val (title, text) = when {
            nothing -> R.string.empty_title to R.string.empty_text
            tab == Tab.AGENDA -> R.string.agenda_none_title to R.string.agenda_none_text
            tab == Tab.NOTES -> R.string.notes_none_title to R.string.notes_none_text
            else -> R.string.birthdays_none_title to R.string.birthdays_none_text
        }
        findViewById<TextView>(R.id.empty_title).setText(title)
        findViewById<TextView>(R.id.empty_text).setText(text)
        // Appointments and birthdays can come from the phone's calendars; notes cannot.
        findViewById<View>(R.id.empty_import).visibility = if (tab == Tab.NOTES && !nothing) View.GONE else View.VISIBLE
    }

    /** Mixed colours: "Speak" keeps the first, the tiles below it take the next ones. */
    private fun mixButtons() {
        fun tone(i: Int) = tones[i % tones.size]
        for ((id, i) in listOf(R.id.photo to 1, R.id.write to 2, R.id.from_file to 3)) {
            findViewById<MaterialButton>(id).apply {
                backgroundTintList = ColorStateList.valueOf(tone(i).container)
                setTextColor(tone(i).onContainer)
                iconTint = ColorStateList.valueOf(tone(i).onContainer)
            }
        }
        widgetHint.findViewById<MaterialButton>(R.id.add_widget).run {
            setTextColor(tone(4).primary)
            iconTint = ColorStateList.valueOf(tone(4).primary)
        }
    }

    private fun sectionName(s: Plan.Section): String = getString(
        when (s) {
            Plan.Section.OPEN -> R.string.section_open
            Plan.Section.OVER -> R.string.section_over
            Plan.Section.TODAY -> R.string.section_today
            Plan.Section.TOMORROW -> R.string.section_tomorrow
            Plan.Section.THIS_WEEK -> R.string.section_this_week
            Plan.Section.NEXT_WEEK -> R.string.section_next_week
            Plan.Section.LATER -> R.string.section_later
            Plan.Section.NOTES -> R.string.section_notes
            Plan.Section.DONE -> R.string.section_done
        },
    )

    private fun label(e: Entry): String = getString(
        when (e.kind) {
            Kind.APPOINTMENT -> R.string.kind_appointment
            Kind.REMINDER -> R.string.kind_reminder
            Kind.NOTE -> R.string.kind_note
        },
    )

    /**
     * An entry's details, from below, laid out as the form it can be changed in: what it is, large, then a row each
     * for when it is, how often, when it reminds, its note and where it came from; at the bottom, where the thumb is,
     * what can be done with it.
     */
    @android.annotation.SuppressLint("InflateParams") // a sheet of its own, with no parent to fit into
    private fun details(e: Entry, start: Long?) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.sheet_entry, null)
        sheet.setContentView(v)
        // All of it at once, not half: what is in it should be seen without pulling it up.
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        val now = System.currentTimeMillis()
        val birthday = Plan.hasAge(e)

        /** A row with what [text] says, or none. */
        fun say(row: Int, words: Int, text: CharSequence?) = v.findViewById<TextView>(words).also {
            it.text = text
            v.findViewById<View>(row).visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        wholeTimes(v.findViewById(R.id.entry_when), v.findViewById(R.id.entry_reminder), v.findViewById(R.id.entry_overlap), v.findViewById(R.id.entry_source))
        v.findViewById<TextView>(R.id.entry_title).text = e.title
        v.findViewById<TextView>(R.id.entry_about).text =
            listOfNotNull(if (birthday) getString(R.string.kind_birthday) else label(e), getString(R.string.is_done).takeIf { e.done }).joinToString(" · ")

        // When it is, and below it how long until then; how often has a row of its own.
        say(R.id.row_when, R.id.entry_when, start?.let { Format.whenText(this, e.copy(repeat = null), it) })
        v.findViewById<ImageView>(R.id.when_icon).setImageResource(if (Plan.isBirthday(e)) R.drawable.ic_cake else R.drawable.ic_clock)
        v.findViewById<TextView>(R.id.entry_soon).run {
            text = start?.takeIf { !e.done }?.let { listOfNotNull(Format.turning(context, e, it), Format.countdown(context, e, it, now)) }
                ?.joinToString(" · ")?.replaceFirstChar { it.titlecase(Lang.locale(context)) }
            visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        say(R.id.row_series, R.id.entry_series, start?.let { e.repeat?.let { r -> Format.repeatText(this, r, it) } }?.replaceFirstChar { it.titlecase(Lang.locale(this)) })
        // When it rings next, so nobody has to wonder; and when it cannot.
        val reminding = Prefs.reminding(this)
        val at = Plan.nextTrigger(e, now, reminding, ZoneId.systemDefault())
        val quiet = at != null && !Scheduler.canRemind(this)
        say(
            R.id.row_reminder, R.id.entry_reminder,
            when {
                e.done || e.kind == Kind.NOTE -> null
                quiet -> getString(R.string.reminders_off)
                at != null -> getString(R.string.next_reminder, Format.dueText(this, e.copy(allDay = false), at, now))
                e.remind?.isEmpty() == true -> getString(R.string.reminds_not)
                e.kind == Kind.APPOINTMENT && e.remind == null && (if (Plan.isBirthday(e)) reminding.birthdays else reminding.usual).isEmpty() -> getString(R.string.reminds_not)
                else -> null
            },
        ).run { if (quiet) setTextColor(MaterialColors.getColor(this, M.attr.colorError)) }
        // Another appointment at the same time, so a double booking is noticed.
        say(
            R.id.row_overlap, R.id.entry_overlap,
            if (e.done || start == null) null else Store.overlapWarning(this, e.copy(start = start, end = e.end?.let { it - (e.start ?: it) + start }), all),
        )
        say(R.id.row_note, R.id.entry_note_text, e.note)
        // Where it came from: what was said, the words on the photo, or in a file or message; the words
        // only when they say more than the title already does.
        val (icon, words) = source(e)
        v.findViewById<ImageView>(R.id.source_icon).setImageResource(icon)
        val origin = say(R.id.row_source, R.id.entry_source, words)
        v.findViewById<View>(R.id.row_source).setOnClickListener { origin.maxLines = if (origin.maxLines == 3) Int.MAX_VALUE else 3 }

        fun action(id: Int, run: () -> Unit) = v.findViewById<View>(id).setOnClickListener {
            sheet.dismiss()
            run()
        }
        action(R.id.change_entry) { startActivity(RecordActivity.changeIntent(this, e.id)) }
        action(R.id.edit_entry) { startActivity(EditActivity.intent(this, e.id)) }
        // A single whole day that is someone's: every year from now on, among the birthdays. For what
        // went in as an appointment because it was not said to be a birthday ("Ronny 14. Februar").
        v.findViewById<View>(R.id.birthday_entry).visibility =
            if (canBeBirthday(e)) View.VISIBLE else View.GONE
        action(R.id.birthday_entry) {
            val made = Store.makeBirthday(this, e)
            reload()
            snack(getString(R.string.made_birthday, made.title))
                .setAction(R.string.show_birthdays) {
                    select(Tab.BIRTHDAYS)
                    reload()
                }
                .show()
        }
        // A birthday without its year: it can be added right here, so it always says how old someone turns.
        v.findViewById<View>(R.id.born_entry).visibility =
            if (birthday && Plan.birthYear(e, ZoneId.systemDefault()) == null) View.VISIBLE else View.GONE
        action(R.id.born_entry) { askBorn(e) }
        action(R.id.share_entry) { Share.send(this, Share.line(this, e, start)) }
        action(R.id.delete_entry) { delete(e, start) }
        // A note on its own can join one of the coming appointments instead, a birthday too (the present).
        val attachTo = coming.filter { it.kind != Kind.NOTE && it.id != e.id }
        if (e.kind == Kind.NOTE) {
            v.findViewById<TextView>(R.id.note_entry_text).setText(R.string.note_attach)
            v.findViewById<ImageView>(R.id.note_entry_icon).setImageResource(R.drawable.ic_event)
            v.findViewById<View>(R.id.note_entry).visibility = if (attachTo.isEmpty()) View.GONE else View.VISIBLE
        } else if (!e.note.isNullOrBlank()) {
            // Below the note that is there, which has the symbol.
            v.findViewById<View>(R.id.note_entry_icon).visibility = View.INVISIBLE
        }
        action(R.id.note_entry) { if (e.kind == Kind.NOTE) attach(e, attachTo) else startActivity(RecordActivity.noteIntent(this, e.id)) }
        action(R.id.close_entry) {}
        // Single appointments and reminders can be ticked off; a series simply carries on.
        v.findViewById<MaterialButton>(R.id.done_entry).run {
            visibility = if (e.start != null && e.repeat == null) View.VISIBLE else View.GONE
            setText(if (e.done) R.string.mark_open else R.string.action_done)
            setIconResource(if (e.done) R.drawable.ic_undo else R.drawable.ic_check)
        }
        action(R.id.done_entry) { tick(e, !e.done) }
        shownEntry = e.id
        shownStart = start
        sheet.setOnDismissListener {
            shownEntry = null
            shownStart = null
            if (!isChangingConfigurations && !isFinishing) askAboutGone()
        }
        sheet.show()
    }

    /** Asks for the year of birth on the birthday [e]. */
    private fun askBorn(e: Entry) {
        val day = Instant.ofEpochMilli(e.start ?: return).atZone(ZoneId.systemDefault()).toLocalDate()
        BirthYear.ask(this, e.title, day, null) { year ->
            // Asked again: it may be gone or changed meanwhile.
            val now = Db(this).get(e.id)
            if (year != null && now != null) {
                Store.setBorn(this, now, year)
                snack(listOfNotNull(e.title, Format.age(this, day, year)).joinToString(": ")).show()
            }
            reload()
        }
    }

    /** Ticks [e] off, or opens it again. */
    private fun tick(e: Entry, done: Boolean) {
        val db = Db(this)
        db.setDone(e.id, done)
        db.setSnooze(e.id, null)
        Scheduler.dismiss(this, e.id)
        db.get(e.id)?.let { Scheduler.schedule(this, it) }
        Glance.refresh(this)
        reload()
    }

    /** Deletes [e], with a moment to bring it back; of a series, only the date that begins at [start] if that is what is meant. */
    private fun delete(e: Entry, start: Long?) {
        fun all() {
            Store.remove(this, e)
            reload()
            snack(getString(R.string.deleted, e.title)).setAction(R.string.undo) {
                Store.bringBack(this, e)
                reload()
            }.show()
        }
        // A birthday is not called off for a year.
        if (e.repeat == null || start == null || Plan.isBirthday(e)) {
            all()
            return
        }
        val day = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_series_title, e.title))
            .setItems(arrayOf(getString(R.string.delete_one_date, Format.dayText(this, day)), getString(R.string.delete_series))) { _, which ->
                if (which == 1) {
                    all()
                } else {
                    val before = Db(this).get(e.id) ?: return@setItems
                    val after = Store.leaveOut(this, before, day)
                    reload()
                    snack(getString(R.string.left_out, e.title, Format.dayText(this, day))).setAction(R.string.undo) {
                        Store.restore(this, Db(this).get(after.id) ?: after, before)
                        reload()
                    }.show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    /**
     * Where [e] came from, with a symbol: "Gesprochen", "Vom Foto gelesen: „…“". The words come along
     * only when they say more than the title; a calendar always by its name.
     */
    private fun source(e: Entry): Pair<Int, String> {
        fun words(mark: String, plain: Int, with: Int): String {
            val raw = e.raw.removePrefix(mark).trim()
            return if (raw.isEmpty() || raw.equals(e.title.trim(), ignoreCase = true)) getString(plain) else getString(with, raw)
        }
        return when {
            e.raw.startsWith(Store.PHOTO_MARK) -> R.drawable.ic_camera to words(Store.PHOTO_MARK, R.string.read_from_photo_plain, R.string.read_from_photo)
            e.raw.startsWith(Store.FILE_MARK) -> R.drawable.ic_attach to words(Store.FILE_MARK, R.string.read_from_file_plain, R.string.read_from_file)
            e.raw.startsWith(Store.SCREEN_MARK) -> R.drawable.ic_screen to words(Store.SCREEN_MARK, R.string.read_from_screen_plain, R.string.read_from_screen)
            e.raw.startsWith(Store.TYPED_MARK) -> R.drawable.ic_edit to words(Store.TYPED_MARK, R.string.written_plain, R.string.written)
            e.raw.startsWith(Store.CALENDAR_MARK) -> R.drawable.ic_event to getString(R.string.taken_from_calendar, e.raw.removePrefix(Store.CALENDAR_MARK))
            else -> R.drawable.ic_mic to words("", R.string.said_plain, R.string.said)
        }
    }

    /** Takes a note off the list, with a moment to bring it back in case the finger slipped. */
    private fun takeOff(note: Entry) {
        Store.remove(this, note)
        reload()
        snack(getString(R.string.note_taken_off, note.title))
            .setAction(R.string.undo) {
                Store.bringBack(this, note)
                reload()
            }
            .show()
    }

    /** Ticks off a reminder that rang, right on its card, with the same moment. */
    private fun tickOff(e: Entry) {
        tick(e, done = true)
        snack(getString(R.string.ticked_off, e.title)).setAction(R.string.undo) { tick(e, done = false) }.show()
    }

    /** A note spoken on its own goes with one of the coming appointments, e.g. what to bring there. */
    private fun attach(note: Entry, choices: List<Entry>) {
        val names = choices.map { it.title + " · " + Format.whenText(this, it, starts[it.id]) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.note_attach_title)
            .setItems(names) { _, which ->
                val target = Db(this).get(choices[which].id)
                val current = Db(this).get(note.id)
                if (target != null && current != null) {
                    Store.attachNote(this, current, target)
                    android.widget.Toast.makeText(this, getString(R.string.note_attached, target.title), android.widget.Toast.LENGTH_SHORT).show()
                }
                reload()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .open()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        // The list may ask for a place that is no longer there, right after a tab was emptied or switched.
        override fun getItemId(position: Int) = rows.getOrNull(position)?.entry?.id ?: -1L

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_entry, parent, false).also { wholeDates(it.findViewById(R.id.section)) }
            val row = rows[position]
            val day = row.day
            val isNote = day == null
            val head = row.head
            // The day stands at the first of its blocks.
            val newDay = position == 0 || head != null || rows[position - 1].day != day
            v.findViewById<DayMark>(R.id.badge).run {
                if (isNote) visibility = View.GONE else show(day.takeIf { newDay })
            }
            v.findViewById<TextView>(R.id.section).run {
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, head != null)
                text = head
                visibility = if (head == null) View.GONE else View.VISIBLE
                // In line with the blocks below it; the very first one close under the tabs.
                updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = DayMark.width(this@MainActivity) + px(12) }
                setPadding(0, px(if (position == 0) 2 else 14), 0, paddingBottom)
            }
            // Close together what is on the same day, a little apart what is not.
            v.setPadding(0, px(if (position == 0 || head != null) 0 else if (isNote) 3 else if (newDay) 10 else 4), 0, 0)

            val block = v.findViewById<EntryBlock>(R.id.card)
            block.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = if (isNote && !shortLines) px(4) else 0 }
            if (isNote) block.among(first = position == 0, last = position == rows.size - 1)
            val e = row.entry
            if (e == null) {
                nothingOn(day!!, block)
                return v
            }
            val start = row.start
            block.setOnClickListener { details(e, start) }
            val isHero = row.next
            val rang = e.kind == Kind.REMINDER && Plan.isOver(e, System.currentTimeMillis(), ZoneId.systemDefault())
            val kind = Block.look(e)
            val look = if (e.done) Block.Look.DONE else if (isHero) Block.Look.NEXT else kind
            block.show(
                Block.of(
                    this@MainActivity, e, start, look,
                    // The tick of one that rang says enough.
                    symbol = if (e.done) R.drawable.ic_check else if (rang) null else Block.symbol(kind),
                    more = if (chosen == null && tab == Tab.BIRTHDAYS && start != null) untilThen(e, start) else Block.more(this@MainActivity, e, start),
                    soon = if (isHero && start != null) Format.countdown(this@MainActivity, e, start, System.currentTimeMillis()) else null,
                ),
                Block.tone(tones, kind, day.takeIf { !e.done }),
                shortLines,
            )
            // Read out as one: the day in front of it is not read on its own.
            block.contentDescription = listOfNotNull(
                getString(R.string.next_up_label).takeIf { isHero },
                e.title,
                if (start != null) "${label(e)}, ${Format.whenText(this@MainActivity, e, start)}" else label(e),
                e.note?.takeIf { it.isNotBlank() },
            ).joinToString(", ")

            // What has no date, the notes, goes with one tap, as an appointment goes by itself once it is over.
            // So does a reminder that rang.
            block.tick.run {
                val plain = isNote && !e.done
                visibility = if (plain || rang) View.VISIBLE else View.GONE
                contentDescription = getString(R.string.note_done, e.title)
                setOnClickListener { if (plain) takeOff(e) else if (rang) tickOff(e) }
            }
            return v
        }

        /** Nothing planned on the [day] chosen in the month: a tap adds something. */
        private fun nothingOn(day: LocalDate, block: EntryBlock) {
            block.show(Block(Block.Look.FREE, getString(R.string.next_up_none), symbol = R.drawable.ic_add), short = shortLines)
            block.contentDescription = getString(R.string.next_up_none) + ", " + getString(R.string.month_add)
            block.tick.visibility = View.GONE
            block.setOnClickListener { startActivity(EditActivity.newIntent(this@MainActivity, Taking.ANYTHING, day)) }
        }

        /** Among the birthdays, which all come back every year: how old someone turns, and how long until it is there. */
        private fun untilThen(e: Entry, start: Long): String =
            listOfNotNull(Format.turning(this@MainActivity, e, start), Format.countdown(this@MainActivity, e, start, System.currentTimeMillis()))
                .joinToString(" · ").replaceFirstChar { it.titlecase(Lang.locale(this@MainActivity)) }
    }

    companion object {
        /** The "Type" shortcut on the app icon. */
        const val ACTION_WRITE = "de.silvertax.merks.action.WRITE"

        /** Between the tabs, and on both sides of a name in one, in dp. */
        private const val TAB_GAP = 3
        private const val TAB_SIDE = 8

        /** So many appointments are named in the question about what was deleted in the phone's calendar. */
        private const val GONE_SHOWN = 8

        /** The tab to show, by its name (see [Tab]). */
        const val EXTRA_TAB = "de.silvertax.merks.extra.TAB"

        /** An entry to open right away, e.g. a note tapped in the notes widget. */
        const val EXTRA_ENTRY = "de.silvertax.merks.extra.ENTRY"

        private const val STATE_TAB = "tab"
        private const val STATE_ENTRY = "entry"
        private const val STATE_START = "start"
        private const val STATE_DAY = "day"

        /** How long the month takes to unfold. */
        private const val MOVE_MS = 200L

        /**
         * The list on tab [t], e.g. from a widget. Already open on top: it switches there; else it opens
         * over what is open, which stays as it was (something half typed, say).
         */
        fun tabIntent(ctx: Context, t: Tab): Intent = Intent(ctx, MainActivity::class.java)
            .putExtra(EXTRA_TAB, t.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /**
         * The list with the details of entry [id] open, e.g. from its reminder. With an action of its own,
         * so it is never mixed up with the plain way to the list.
         */
        fun entryIntent(ctx: Context, id: Long): Intent = Intent(ctx, MainActivity::class.java)
            .setAction(ACTION_ENTRY)
            .putExtra(EXTRA_ENTRY, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private const val ACTION_ENTRY = "de.silvertax.merks.action.ENTRY"

        /** The notes, as the notes widget opens them. */
        fun notesIntent(ctx: Context): Intent = tabIntent(ctx, Tab.NOTES)

        private fun tabFrom(intent: Intent?): Tab? = intent?.getStringExtra(EXTRA_TAB)?.let { name -> Tab.entries.find { it.name == name } }

        private fun entryFrom(intent: Intent?): Long? = intent?.getLongExtra(EXTRA_ENTRY, -1L)?.takeIf { it > 0 }
    }
}
