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
    private var heads: Map<Int, String> = emptyMap()

    /** What comes next, as the widgets have it: the first card, larger, with how long until it starts. */
    private var hero: Entry? = null

    // While the list is on screen: "in 3 hr" counts down, and at midnight the header turns to the new day.
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private var shownDay: java.time.LocalDate? = null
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

    /**
     * Whether a line of the list holds the title beside the time: not with large print or on a small phone,
     * where the time goes below it. In widths of a letter, so to say: the room divided by the size of the print.
     */
    private val wideLines by lazy {
        val c = resources.configuration
        val list = if (sideways) c.screenWidthDp * 3 / 5 else c.screenWidthDp
        // "10:00 AM" is wider than "10:00".
        list / c.fontScale >= (if (Lang.isGerman(this) || android.text.format.DateFormat.is24HourFormat(this)) 350 else 380)
    }

    /** Little room between the header and the big buttons, see [fitRoom]. */
    private var low = false

    /** Plenty of it: also for the hint about the widgets below the buttons. */
    private var roomy = false

    /** Held sideways, with the buttons beside the list (see layout-w560dp-land). */
    private val sideways get() = resources.configuration.let { it.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && it.screenWidthDp >= 560 }

    // When the list was left: something added meanwhile (spoken, from a widget) is shown in its tab.
    private var leftAt = Long.MAX_VALUE

    // An entry tapped in the notes widget or on its reminder, or open when the screen was turned: opened once the list is there.
    private var openEntry: Long? = null

    /** The entry whose details are open. */
    private var shownEntry: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<RoomLayout>(R.id.main_root)?.onRoom = ::fitRoom
        val slot = findViewById<ViewGroup>(R.id.notices_slot)
        notices = layoutInflater.inflate(R.layout.main_notices, slot, false).also { slot.addView(it) }
        noticeHead = android.widget.FrameLayout(this)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        // Short lines: more of the width for the cards.
        if (!wideLines) list.setPadding(px(10), list.paddingTop, px(10), list.paddingBottom)
        list.adapter = adapter
        tab = savedInstanceState?.getString(STATE_TAB)?.let { name -> Tab.entries.find { it.name == name } }
            ?: tabFrom(intent) ?: Tab.AGENDA
        openEntry = if (savedInstanceState == null) entryFrom(intent) else savedInstanceState.getLong(STATE_ENTRY, -1L).takeIf { it > 0 }
        tabs = findViewById(R.id.tabs)
        setUpTabs()

        // In the notes tab a note, in the birthdays tab a birthday: what is added goes where it was added.
        findViewById<View>(R.id.speak).setOnClickListener {
            startActivity(RecordActivity.takingIntent(this, taking()))
        }
        // From the notes tab, what is read is kept as a note (a receipt, a slip), dates or not; from the
        // birthdays tab as birthdays (a list of them).
        findViewById<View>(R.id.photo).setOnClickListener {
            startActivity(Intent(this, PhotoActivity::class.java).putExtra(Taking.EXTRA, taking().name))
        }
        // Typed instead of spoken: what, and when.
        findViewById<View>(R.id.write).setOnClickListener {
            startActivity(EditActivity.newIntent(this, taking()))
        }
        // A picture someone sent, a PDF, a calendar file: read like a photo.
        findViewById<View>(R.id.empty_import).setOnClickListener { startActivity(SettingsActivity.importIntent(this)) }
        findViewById<View>(R.id.from_file).setOnClickListener {
            startActivity(PhotoActivity.pickIntent(this).putExtra(Taking.EXTRA, taking().name))
        }
        findViewById<View>(R.id.settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        widgets = WidgetPicker(this)
        findViewById<View>(R.id.add_widget).setOnClickListener { widgets.show() }
        findViewById<View>(R.id.empty_widget).setOnClickListener { widgets.show() }
        // "Type" on the app icon (long press): typing right away, then back to this list with the entry in it.
        if (savedInstanceState == null && intent?.action == ACTION_WRITE) startActivity(EditActivity.newIntent(this))
        tones = Appearance.tones(this)
        if (tones.size > 1) mixButtons()
        Fit.alike(listOf(findViewById(R.id.photo), findViewById(R.id.write), findViewById(R.id.from_file)))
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
            select(it)
            leftAt = Long.MAX_VALUE
        }
        openEntry = entryFrom(intent)
        // The list is usually shown again right after this; at once, in case it is already on the screen.
        reload()
        showOpenEntry()
    }

    /** The entry asked for (from the notes widget, a reminder): its details, as if tapped here, in the tab it is in. */
    private fun showOpenEntry() {
        val id = openEntry ?: return
        openEntry = null
        val e = all.find { it.id == id } ?: return
        if (entries.none { it.id == id }) {
            select(tabOf(e, System.currentTimeMillis(), ZoneId.systemDefault()))
            reload()
        }
        entries.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { list.setSelection(it + list.headerViewsCount) }
        details(e)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, tab.name)
        shownEntry?.let { outState.putLong(STATE_ENTRY, it) }
    }

    // A swipe to the side over the list goes to the next tab.
    private val swipe by lazy {
        android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(from: android.view.MotionEvent?, to: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = to.rawX - (from ?: return false).rawX
                val dy = to.rawY - from.rawY
                val far = 72 * resources.displayMetrics.density
                if (kotlin.math.abs(dx) < far || kotlin.math.abs(dx) < 2 * kotlin.math.abs(dy)) return false
                val next = Tab.entries.getOrNull(tab.ordinal + if (dx < 0) 1 else -1) ?: return false
                tabs.getTabAt(next.ordinal)?.select()
                return true
            }
        })
    }
    private var swiping = false

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            val over = if (entries.isEmpty()) empty else list
            val at = android.graphics.Rect().also { over.getGlobalVisibleRect(it) }
            swiping = tabs.visibility == View.VISIBLE && over.isShown && at.contains(ev.rawX.toInt(), ev.rawY.toInt())
        }
        if (swiping && swipe.onTouchEvent(ev)) {
            // The finger went to another tab: what it started on is not tapped.
            val cancel = android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /** The three tabs: symbol, how many, name; the number beside the symbol, as a count. */
    private fun setUpTabs() {
        val selected = MaterialColors.getColor(tabs, M.attr.colorPrimary)
        val other = MaterialColors.getColor(tabs, M.attr.colorOnSurfaceVariant)
        fun states(on: Int, off: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()), intArrayOf(on, off))
        val ink = states(selected, other)
        val pill = states(selected, MaterialColors.getColor(tabs, M.attr.colorSurfaceContainerHighest))
        val pillText = states(MaterialColors.getColor(tabs, M.attr.colorOnPrimary), other)
        // The symbol and its number grow a little with large print, as far as there is room for them.
        val grow = resources.configuration.fontScale.coerceIn(1f, 1.35f) * resources.displayMetrics.density
        for (t in Tab.entries) {
            val view = layoutInflater.inflate(R.layout.tab_main, tabs, false)
            view.findViewById<View>(R.id.tab_top).updateLayoutParams { height = (24 * grow).toInt() }
            view.findViewById<ImageView>(R.id.tab_icon).apply {
                setImageResource(tabIcon(t))
                imageTintList = ink
                updateLayoutParams {
                    width = (24 * grow).toInt()
                    height = width
                }
            }
            view.findViewById<TextView>(R.id.tab_label).apply {
                setText(tabName(t))
                setTextColor(ink)
            }
            view.findViewById<TextView>(R.id.tab_count).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 12 * grow)
                minWidth = (20 * grow).toInt()
                updateLayoutParams { height = (20 * grow).toInt() }
                backgroundTintList = pill
                setTextColor(pillText)
            }
            tabs.addTab(tabs.newTab().setCustomView(view).setTag(t).setContentDescription(tabName(t)), t == tab)
        }
        Fit.alike(Tab.entries.map { tabs.getTabAt(it.ordinal)!!.customView!!.findViewById(R.id.tab_label) })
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
     * Whether [e] can be made a birthday: a single date still open, for the whole day, or a reminder
     * that names such a day ("Annes Geburtstag" at 9).
     */
    private fun canBeBirthday(e: Entry): Boolean =
        e.start != null && e.repeat == null && !e.done && e.kind != Kind.NOTE &&
            ((e.kind == Kind.APPOINTMENT && e.allDay) || de.silvertax.merks.parse.Yearly.mentionsDay(e.title))

    /** What is added from the tab shown: anything in the first, a note among the notes, a birthday among the birthdays. */
    private fun taking() = when (tab) {
        Tab.AGENDA -> Taking.ANYTHING
        Tab.NOTES -> Taking.NOTE
        Tab.BIRTHDAYS -> Taking.BIRTHDAY
    }

    /** Shows tab [t]; the list follows with the next [reload]. */
    private fun select(t: Tab) {
        tab = t
        tabs.getTabAt(t.ordinal)?.takeIf { !it.isSelected }?.select()
    }

    private fun tabIcon(t: Tab) = when (t) {
        Tab.AGENDA -> R.drawable.ic_event
        Tab.NOTES -> R.drawable.ic_note
        Tab.BIRTHDAYS -> R.drawable.ic_cake
    }

    private fun tabName(t: Tab) = when (t) {
        Tab.AGENDA -> R.string.tab_agenda
        Tab.NOTES -> R.string.tab_notes
        Tab.BIRTHDAYS -> R.string.tab_birthdays
    }

    /** How many are in each tab: beside the symbol, and read out with the name. */
    private fun showCounts(counts: Map<Tab, Int>) {
        for (t in Tab.entries) {
            val n = counts[t] ?: 0
            val item = tabs.getTabAt(t.ordinal) ?: continue
            item.customView?.findViewById<TextView>(R.id.tab_count)?.apply {
                text = java.text.NumberFormat.getIntegerInstance(Lang.locale(this@MainActivity)).format(n)
                visibility = if (n > 0) View.VISIBLE else View.GONE
            }
            item.contentDescription = if (n > 0) resources.getQuantityString(R.plurals.tab_description, n, getString(tabName(t)), n) else getString(tabName(t))
        }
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
        val inList = any && entries.isNotEmpty()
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
        showWidgetHint()
        ticker.postDelayed(tick, 60_000L)
    }

    /**
     * "Put on the home screen": only until a widget is there; then it waits in the settings, out of the way.
     * There too when the list needs the room, on a small screen or with large print; while there is nothing
     * in the list yet, it goes with the welcome then.
     */
    private fun showWidgetHint() {
        val none = !WidgetPicker.anyPlaced(this)
        val below = none && (roomy || (all.isEmpty() && !low))
        findViewById<View>(R.id.add_widget).visibility = if (below) View.VISIBLE else View.GONE
        findViewById<View>(R.id.empty_widget).visibility = if (none && !below && all.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    /**
     * The [height] there is, in dp, decides how large the header, the tabs and the buttons are: with a large
     * display size or in large print the list between them would show a single appointment otherwise. Held
     * sideways the buttons stand beside the list, with sizes of their own (see dimens.xml).
     */
    private fun fitRoom(height: Float) {
        val print = resources.configuration.fontScale.coerceIn(1f, 1.5f)
        low = height < 270 + 410 * print
        roomy = height / print >= 700
        fun View.around(top: Int, bottom: Int) = setPaddingRelative(paddingStart, px(top), paddingEnd, px(bottom))
        findViewById<View>(R.id.header).around(if (low) 6 else 16, if (low) 0 else 8)
        for (t in Tab.entries) {
            val view = tabs.getTabAt(t.ordinal)?.customView ?: continue
            view.around(if (low) 3 else 6, if (low) 5 else 8)
            view.findViewById<View>(R.id.tab_label).updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = px(if (low) 1 else 4) }
        }
        findViewById<View>(R.id.buttons).around(if (low) 4 else 8, if (low) 6 else 12)
        findViewById<MaterialButton>(R.id.speak).apply {
            minHeight = px(if (low) 62 else 76)
            minimumHeight = minHeight
            insetTop = px(if (low) 3 else 6)
            insetBottom = insetTop
        }
        findViewById<View>(R.id.tiles).updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = px(if (low) 6 else 10) }
        for (id in listOf(R.id.photo, R.id.write, R.id.from_file)) findViewById<MaterialButton>(id).apply {
            minHeight = px(if (low) 60 else 80)
            minimumHeight = minHeight
            around(if (low) 5 else 12, if (low) 5 else 12)
            iconSize = px(if (low) 24 else 28)
            iconPadding = px(if (low) 2 else 6)
        }
        showWidgetHint()
        showMascot()
    }

    override fun onPause() {
        ticker.removeCallbacks(tick)
        leftAt = System.currentTimeMillis()
        super.onPause()
    }

    /** "Heute ist Sonntag" over "13. Dezember": the day at a glance, as on a day clock. */
    private fun showToday() {
        val today = java.time.LocalDate.now()
        shownDay = today
        findViewById<TextView>(R.id.today_weekday).text = getString(R.string.today_is, Format.weekday(this, today))
        val date = findViewById<TextView>(R.id.today_date)
        date.text = Format.dayAndMonth(this, today)
        // The date before the logo, where there is not room for both: with a large display size, in large print.
        val c = resources.configuration
        val beside = 20 + 40 + 12 + 2 * 56 + 8 + (if (entries.isNotEmpty() && Prefs.mascot(this) != null) 52 else 0)
        val room = px((if (sideways) c.screenWidthDp * 2 / 5 else c.screenWidthDp) - beside)
        val size = resources.displayMetrics.let { android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 24f, it) }
        val wide = android.text.TextPaint(date.paint).apply { textSize = size }.measureText(date.text.toString())
        val logo = wide * .8f <= room
        findViewById<View>(R.id.logo).visibility = if (logo) View.VISIBLE else View.GONE
        (date.parent as View).updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = px(if (logo) 12 else 0) }
    }

    /**
     * The mascot chosen in the settings: in the header, or, when the list is empty, big in place of the
     * logo (and only there, not twice). Where there is little room, the words come first: no big picture.
     */
    private fun showMascot() {
        val m = Prefs.mascot(this)
        val big = entries.isEmpty() && (roomy || (!low && all.isNotEmpty()))
        findViewById<MascotView>(R.id.mascot).mascot = m.takeIf { !big }
        findViewById<MascotView>(R.id.empty_mascot).mascot = m.takeIf { big }
        findViewById<View>(R.id.empty_logo).visibility = if (m == null && big) View.VISIBLE else View.GONE
    }

    private fun reload() {
        val now = System.currentTimeMillis()
        // What is over leaves first; the calendar keeps the appointments.
        Store.clearPast(this, now)
        all = Db(this).all()
        val zone = ZoneId.systemDefault()
        // Added while the list was away (spoken, from a widget, a photo): shown where it went.
        all.maxByOrNull { it.created }?.takeIf { it.created > leftAt }?.let { newest ->
            val there = tabOf(newest, now, zone)
            if (there != tab && !(tab == Tab.BIRTHDAYS && Plan.isBirthday(newest))) select(there)
        }
        leftAt = Long.MAX_VALUE
        // The date that counts is the one still going on or coming next: for a series whose time today
        // is over, its next one; for a reminder put off, its new time. Ticked off: the date it had.
        starts = all.associate { it.id to (Plan.upcoming(it, now, zone)?.start ?: Plan.currentStart(it, now, zone)) }
        // What is still to come, soonest on top, so what is now or next is always at the top.
        coming = all.filter { e -> !e.done && e.start != null }.sortedWith(compareBy({ starts[it.id] }, { it.title.lowercase() }))
        // A birthday is among them only in its last week before; until then it waits in its own tab.
        upcoming = coming.filter { Plan.inAgenda(it, now, zone) }
        val notes = NotesWidget.notes(all).sortedBy { it.done }
        val birthdays = all.filter { Plan.isBirthday(it) }.sortedWith(compareBy({ starts[it.id] }, { it.title.lowercase() }))
        showCounts(mapOf(Tab.AGENDA to upcoming.size, Tab.NOTES to notes.size, Tab.BIRTHDAYS to birthdays.size))
        hero = null
        heads = emptyMap()
        when (tab) {
            Tab.AGENDA -> {
                // What comes next goes first, larger: the same as "Up next" in the widgets (something with
                // a time that is near comes before an all-day entry that has begun). Then the rest, and
                // what is ticked off but not over yet.
                hero = Plan.nextUp(upcoming, now, zone, limit = 1).firstOrNull()?.entry
                // What rang and is not ticked off yet comes right after it, before the rest of the day.
                val (over, rest) = upcoming.filter { it.id != hero?.id }.partition { Plan.isOver(it, now, zone) }
                val (rang, missed) = over.partition { it.kind == Kind.REMINDER }
                entries = listOfNotNull(hero) + rang + missed + rest + all.filter { it.done && it.start != null && Plan.inAgenda(it, now, zone) }
                // A heading where a new part of the list begins: today, tomorrow, this week, next week,
                // later, ticked off. So a date further away is seen to be further away. Only with two
                // parts or more; the card for what comes next has its own, and the one after it always gets one.
                val firstDay = java.time.temporal.WeekFields.of(Lang.locale(this)).firstDayOfWeek
                val sections = entries.map { Plan.section(it, starts[it.id], now, zone, firstDay) }
                val from = if (hero != null) 1 else 0
                val today = LocalDate.now(zone)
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
                val today = LocalDate.now(zone)
                val months = entries.map { e -> starts[e.id]?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().withDayOfMonth(1) } }
                heads = months.withIndex().filter { (i, m) -> m != null && (i == 0 || months[i - 1] != m) }
                    .associate { (i, m) -> i to Format.monthHeading(this, m!!, withYear = m.year != today.year) }
            }
        }
        showToday()
        adapter.notifyDataSetChanged()
        val shareable = if (tab == Tab.AGENDA) upcoming else entries.filter { !it.done }
        findViewById<View>(R.id.share).visibility = if (shareable.isEmpty()) View.GONE else View.VISIBLE
        showEmpty()
        showMascot()
        list.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        showReminderTrouble()
        placeNotices()
        askAboutGone()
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
        tabs.visibility = if (nothing) View.GONE else View.VISIBLE
        empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        if (entries.isNotEmpty()) return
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
        for (id in listOf(R.id.add_widget, R.id.empty_widget)) findViewById<MaterialButton>(id).apply {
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
     * An entry's details, from below: what kind it is, what and when large, its note and where it came
     * from; below them what can be done with it, a row each, and "Done" at the bottom, where the thumb is.
     */
    @android.annotation.SuppressLint("InflateParams") // a sheet of its own, with no parent to fit into
    private fun details(e: Entry) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.sheet_entry, null)
        sheet.setContentView(v)
        // All of it at once, not half: what is in it should be seen without pulling it up.
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        val start = starts[e.id]
        wholeTimes(v.findViewById(R.id.entry_when), v.findViewById(R.id.entry_reminder), v.findViewById(R.id.entry_source))
        v.findViewById<TextView>(R.id.entry_title).text = e.title
        v.findViewById<TextView>(R.id.entry_when).apply {
            text = start?.let { listOfNotNull(Format.whenText(this@MainActivity, e, it), Format.turning(this@MainActivity, e, it)).joinToString(" · ") }
            visibility = if (start == null) View.GONE else View.VISIBLE
        }
        v.findViewById<TextView>(R.id.entry_about).apply {
            val birthday = Plan.hasAge(e)
            text = listOfNotNull(if (birthday) getString(R.string.kind_birthday) else label(e), getString(R.string.is_done).takeIf { e.done }).joinToString(" · ")
            val icon = when {
                birthday -> R.drawable.ic_cake
                e.kind == Kind.APPOINTMENT -> R.drawable.ic_event
                e.kind == Kind.REMINDER -> R.drawable.ic_bell
                else -> R.drawable.ic_note
            }
            withIcon(this, icon)
        }
        // When it rings next, so nobody has to wonder; and when it cannot.
        v.findViewById<TextView>(R.id.entry_reminder).apply {
            val reminding = Prefs.reminding(this@MainActivity)
            val at = Plan.nextTrigger(e, System.currentTimeMillis(), reminding, ZoneId.systemDefault())
            val quiet = !Scheduler.canRemind(this@MainActivity)
            text = when {
                e.done || e.kind == Kind.NOTE -> null
                at != null && quiet -> getString(R.string.reminders_off)
                at != null -> getString(R.string.next_reminder, Format.dueText(this@MainActivity, e.copy(allDay = false), at, System.currentTimeMillis()))
                e.remind?.isEmpty() == true -> getString(R.string.reminds_not)
                e.kind == Kind.APPOINTMENT && e.remind == null && (if (Plan.isBirthday(e)) reminding.birthdays else reminding.usual).isEmpty() -> getString(R.string.reminds_not)
                else -> null
            }
            visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
            if (at != null && quiet) setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorError))
            withIcon(this, R.drawable.ic_bell)
        }
        // Another appointment at the same time, so a double booking is noticed.
        val overlap = if (e.done || start == null) null else
            Store.overlapWarning(this, e.copy(start = start, end = e.end?.let { it - (e.start ?: it) + start }), all)
        v.findViewById<TextView>(R.id.entry_overlap).apply {
            text = overlap
            visibility = if (overlap == null) View.GONE else View.VISIBLE
        }
        v.findViewById<TextView>(R.id.entry_note_text).apply {
            text = e.note
            visibility = if (e.note.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        // Where it came from: what was said, the words on the photo, or in a file or message; the words
        // only when they say more than the title already does.
        v.findViewById<TextView>(R.id.entry_source).apply {
            val (icon, text) = source(e)
            this.text = text
            withIcon(this, icon)
            setOnClickListener { maxLines = if (maxLines == 4) Int.MAX_VALUE else 4 }
        }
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
            val birthday = Store.makeBirthday(this, e)
            reload()
            snack(getString(R.string.made_birthday, birthday.title))
                .setAction(R.string.show_birthdays) {
                    select(Tab.BIRTHDAYS)
                    reload()
                }
                .show()
        }
        // A birthday without its year: it can be added right here, so it always says how old someone turns.
        v.findViewById<View>(R.id.born_entry).visibility =
            if (Plan.hasAge(e) && Plan.birthYear(e, ZoneId.systemDefault()) == null) View.VISIBLE else View.GONE
        action(R.id.born_entry) { askBorn(e) }
        action(R.id.share_entry) { Share.send(this, Share.line(this, e, start)) }
        action(R.id.delete_entry) { delete(e) }
        // A note on its own can join one of the coming appointments instead, a birthday too (the present).
        val attachTo = coming.filter { it.kind != Kind.NOTE && it.id != e.id }
        v.findViewById<MaterialButton>(R.id.note_entry).apply {
            if (e.kind == Kind.NOTE) {
                setText(R.string.note_attach)
                setIconResource(R.drawable.ic_event)
                visibility = if (attachTo.isEmpty()) View.GONE else View.VISIBLE
            }
        }
        action(R.id.note_entry) { if (e.kind == Kind.NOTE) attach(e, attachTo) else startActivity(RecordActivity.noteIntent(this, e.id)) }
        action(R.id.close_entry) {}
        // Single appointments and reminders can be ticked off; a series simply carries on.
        v.findViewById<MaterialButton>(R.id.done_entry).apply {
            visibility = if (e.start != null && e.repeat == null) View.VISIBLE else View.GONE
            setText(if (e.done) R.string.mark_open else R.string.action_done)
        }
        action(R.id.done_entry) { tick(e, !e.done) }
        shownEntry = e.id
        sheet.setOnDismissListener {
            shownEntry = null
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

    /** Deletes [e], with a moment to bring it back; of a series, only its next date if that is what is meant. */
    private fun delete(e: Entry) {
        fun all() {
            Store.remove(this, e)
            reload()
            snack(getString(R.string.deleted, e.title)).setAction(R.string.undo) {
                Store.bringBack(this, e)
                reload()
            }.show()
        }
        val start = starts[e.id]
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

    /** [view] with a small [icon] in front, at the size of its line and in the colour of its text. */
    private fun withIcon(view: TextView, icon: Int) {
        val symbol = androidx.core.content.ContextCompat.getDrawable(this, icon)?.mutate()?.apply {
            val size = (18 * resources.displayMetrics.density).toInt()
            setBounds(0, 0, size, size)
            setTint(view.currentTextColor)
        }
        view.setCompoundDrawablesRelative(symbol, null, null, null)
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

    /** [text] with a small [icon] in front, in the colour of [view]'s text, e.g. the series' arrows. */
    private fun withSymbol(view: TextView, icon: Int, text: String): CharSequence {
        val size = (view.textSize * 1.1f).toInt()
        val symbol = androidx.core.content.ContextCompat.getDrawable(this, icon)?.mutate() ?: return text
        symbol.setBounds(0, 0, size, size)
        symbol.setTint(view.currentTextColor)
        return android.text.SpannableStringBuilder("\u2009 ").apply {
            setSpan(android.text.style.ImageSpan(symbol, android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(text)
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

    /**
     * A card of the list; the time stands beside the title, or below it where the lines are short. There what
     * goes with it gets the whole width, below the tile.
     */
    private fun newRow(parent: ViewGroup): View = layoutInflater.inflate(R.layout.item_entry, parent, false).also { v ->
        if (wideLines) return@also
        val time = v.findViewById<View>(R.id.entry_time)
        (time.parent as ViewGroup).removeView(time)
        time.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = 0 }
        val texts = v.findViewById<ViewGroup>(R.id.texts)
        texts.addView(time, 1)
        val note = v.findViewById<View>(R.id.entry_note)
        texts.removeView(note)
        v.findViewById<ViewGroup>(R.id.card_box).addView(note)
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        // The list may ask for a place that is no longer there, right after a tab was emptied or switched.
        override fun getItemId(position: Int) = entries.getOrNull(position)?.id ?: -1L

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: newRow(parent)
            val e = entries[position]
            v.findViewById<TextView>(R.id.section).apply {
                val head = heads[position]
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, head != null)
                text = head
                visibility = if (head == null) View.GONE else View.VISIBLE
                // The very first heading sits close under the top.
                setPadding(paddingLeft, if (position == 0 && list.headerViewsCount == 0) 0 else (12 * resources.displayMetrics.density).toInt(), paddingRight, paddingBottom)
            }
            val card = v.findViewById<com.google.android.material.card.MaterialCardView>(R.id.card)
            card.setOnClickListener { details(e) }
            val start = starts[e.id]
            val isHero = e.id == hero?.id && position == 0
            // What comes next: its own heading and how long until it starts, a stronger frame, a larger title.
            v.findViewById<View>(R.id.hero_head).visibility = if (isHero) View.VISIBLE else View.GONE
            card.strokeWidth = ((if (isHero) 2 else 1) * resources.displayMetrics.density).toInt()
            card.strokeColor = MaterialColors.getColor(card, if (isHero) M.attr.colorPrimary else M.attr.colorOutlineVariant)
            if (isHero && start != null) {
                v.findViewById<TextView>(R.id.hero_countdown).apply {
                    text = Format.countdown(this@MainActivity, e, start, System.currentTimeMillis())
                    backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, M.attr.colorPrimaryContainer))
                    setTextColor(MaterialColors.getColor(this, M.attr.colorOnPrimaryContainer))
                }
            }
            v.findViewById<TextView>(R.id.title).apply {
                text = e.title
                // A note is all text: more of it is read right here. Short lines hold less, so there are more of them.
                maxLines = (if (e.start == null) 6 else 3) + (if (wideLines) 0 else 2)
                val look = android.util.TypedValue()
                theme.resolveAttribute(if (isHero) M.attr.textAppearanceTitleLarge else M.attr.textAppearanceTitleMedium, look, true)
                androidx.core.widget.TextViewCompat.setTextAppearance(this, look.resourceId)
                setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurface))
            }
            // The time large beside it; the line below only says what the tile, the time and the heading do not.
            val clock = start?.takeIf { !e.allDay && !e.done }?.let { if (wideLines) Format.startClock(this@MainActivity, it) else Format.clocks(this@MainActivity, e, it) }
            v.findViewById<TextView>(R.id.entry_time).apply {
                text = clock
                visibility = if (clock == null) View.GONE else View.VISIBLE
            }
            v.findViewById<TextView>(R.id.sub).apply {
                // A line of its own starts with a capital letter: "Ganztägig · ↻ wöchentlich", "↻ Täglich".
                fun capital(s: String) = s.replaceFirstChar { it.titlecase(Lang.locale(this@MainActivity)) }
                // Among the birthdays, which all come back every year: how long until it is there.
                val birthday = tab == Tab.BIRTHDAYS && start != null
                val line = android.text.SpannableStringBuilder(
                    capital(if (birthday) listOfNotNull(Format.countdown(this@MainActivity, e, start!!, System.currentTimeMillis()), Format.turning(this@MainActivity, e, start)).joinToString(" · ") else Format.cardLine(this@MainActivity, e, start, endShown = !wideLines)),
                )
                if (e.repeat != null && !e.done && !birthday) {
                    val repeat = Format.repeatText(this@MainActivity, e.repeat, start ?: e.start ?: 0L)
                    if (line.isNotEmpty()) line.append(" · ")
                    line.append(withSymbol(this, R.drawable.ic_repeat, if (line.isEmpty()) capital(repeat) else repeat))
                }
                text = line
                visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
            }
            // Read out as one: the date is in the tile and the time beside it, which are not read on their own.
            card.contentDescription = listOfNotNull(
                getString(R.string.next_up_label).takeIf { isHero },
                e.title,
                if (start != null) "${label(e)}, ${Format.whenText(this@MainActivity, e, start)}" else label(e),
                e.note?.takeIf { it.isNotBlank() },
            ).joinToString(", ")

            // Each kind has its own symbol and colour; done entries get a tick and step back.
            val (icon, background, foreground) = when {
                e.done -> Triple(R.drawable.ic_check, M.attr.colorSurfaceContainerHigh, M.attr.colorOnSurfaceVariant)
                e.kind == Kind.APPOINTMENT ->
                    Triple(R.drawable.ic_event, M.attr.colorPrimaryContainer, M.attr.colorOnPrimaryContainer)
                e.kind == Kind.REMINDER ->
                    Triple(R.drawable.ic_bell, M.attr.colorSecondaryContainer, M.attr.colorOnSecondaryContainer)
                else -> Triple(R.drawable.ic_note, M.attr.colorSurfaceContainerHigh, M.attr.colorOnSurfaceVariant)
            }
            val badge = v.findViewById<View>(R.id.badge)
            // A note has no symbol: in its own tab it says nothing, and its text gets the whole width.
            val isNote = e.start == null
            badge.visibility = if (isNote) View.GONE else View.VISIBLE
            v.findViewById<View>(R.id.texts).updateLayoutParams<ViewGroup.MarginLayoutParams> {
                marginStart = if (isNote) 0 else (14 * resources.displayMetrics.density).toInt()
            }
            // What has a date shows it in place of the symbol, so the day is found without reading the lines.
            val day = starts[e.id].takeIf { !e.done }
            // Mixed colours: an appointment's tile in the colour of its day, the same as in the widgets.
            val mixed = tones.takeIf { it.size > 1 && e.kind == Kind.APPOINTMENT && day != null }
                ?.let { it[Math.floorMod(Appearance.slotOfDay(day!!), it.size)] }
            val ink = mixed?.onContainer ?: MaterialColors.getColor(badge, foreground)
            badge.backgroundTintList = ColorStateList.valueOf(mixed?.container ?: MaterialColors.getColor(badge, background))
            v.findViewById<View>(R.id.badge_date).visibility = if (day != null) View.VISIBLE else View.GONE
            v.findViewById<ImageView>(R.id.badge_icon).apply {
                visibility = if (day != null) View.GONE else View.VISIBLE
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(ink)
            }
            if (day != null) {
                v.findViewById<TextView>(R.id.badge_weekday).apply {
                    text = Format.tileWeekday(this@MainActivity, day)
                    setTextColor(ink)
                }
                v.findViewById<TextView>(R.id.badge_day).apply {
                    text = Format.tileDay(day)
                    setTextColor(ink)
                }
                v.findViewById<TextView>(R.id.badge_month).apply {
                    text = Format.tileMonth(this@MainActivity, day)
                    setTextColor(ink)
                }
            }
            v.findViewById<TextView>(R.id.entry_note).apply {
                text = e.note
                visibility = if (e.note.isNullOrBlank()) View.GONE else View.VISIBLE
                // A small note symbol in front, in the colour of the text; not for a note's own text.
                val icon = if (isNote) {
                    null
                } else {
                    androidx.core.content.ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_note)?.mutate()?.apply {
                        val size = (18 * resources.displayMetrics.density).toInt()
                        setBounds(0, 0, size, size)
                        setTint(currentTextColor)
                    }
                }
                setCompoundDrawablesRelative(icon, null, null, null)
            }
            // What has no date, the notes, goes with one tap, as an appointment goes by itself once it is over.
            // So does a reminder that rang.
            v.findViewById<View>(R.id.note_done).apply {
                val plain = e.start == null && !e.done
                val rang = e.kind == Kind.REMINDER && Plan.isOver(e, System.currentTimeMillis(), ZoneId.systemDefault())
                visibility = if (plain || rang) View.VISIBLE else View.GONE
                contentDescription = getString(R.string.note_done, e.title)
                setOnClickListener { if (plain) takeOff(e) else if (rang) tickOff(e) }
            }
            card.alpha = if (e.done) 0.6f else 1f
            return v
        }
    }

    companion object {
        /** The "Type" shortcut on the app icon. */
        const val ACTION_WRITE = "de.silvertax.merks.action.WRITE"

        /** So many appointments are named in the question about what was deleted in the phone's calendar. */
        private const val GONE_SHOWN = 8

        /** The tab to show, by its name (see [Tab]). */
        const val EXTRA_TAB = "de.silvertax.merks.extra.TAB"

        /** An entry to open right away, e.g. a note tapped in the notes widget. */
        const val EXTRA_ENTRY = "de.silvertax.merks.extra.ENTRY"

        private const val STATE_TAB = "tab"
        private const val STATE_ENTRY = "entry"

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
