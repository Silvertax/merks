package de.silvertax.merks

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Parcel
import android.util.SizeF
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Every widget in every size it can have on a home screen, with every display size and size of print the
 * phone offers: nothing is cut off, the time is always there, and "All in one" has its two lanes with all
 * buttons as soon as it is two rows high. The sizes are those of a Pixel 7 Pro ([PixelHome]), and Android's
 * own view for widgets picks the layout as on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "de-rDE-w411dp-h891dp-xhdpi", shadows = [PixelHome.RealHost::class])
class WidgetSizeTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()

    private fun save(title: String, days: Long, hour: Int?, kind: Kind = Kind.APPOINTMENT): Entry {
        val day = LocalDate.now().plusDays(days)
        return Store.save(app, Parsed(kind, title, hour?.let { day.atTime(it, 0) } ?: day.atStartOfDay(), null, hour == null), "x")
    }

    private fun long() {
        val first = save("Termin bei Frau Ali Babaiyan in der Praxis am Markt", 1, 10)
        Store.addNote(app, first, "Versichertenkarte und die Überweisung mitnehmen")
        save("Mülltonne rausstellen und das Altpapier dazu", 2, 7, Kind.REMINDER)
        save("Geburtstag von Oma mit Kaffee und Kuchen", 5, null)
    }

    private fun short() {
        save("Zahnarzt", 1, 10)
        save("Tabletten nehmen", 1, 18, Kind.REMINDER)
        save("Friseur", 4, 14)
    }

    private fun shown(v: View): Boolean = v.visibility == View.VISIBLE && ((v.parent as? View)?.let { shown(it) } ?: true)

    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    /** What may be cut short at its end: what someone wrote. */
    private val written = setOf(
        R.id.next_title, R.id.next_note, R.id.next_line2, R.id.next_line3, R.id.next_line4, R.id.next_line5, R.id.next_line6,
        R.id.next_stack2_title, R.id.next_stack3_title, R.id.next_stack4_title, R.id.next_stack5_title, R.id.next_stack6_title,
    )

    /** Every text and picture of [root] is whole: inside the widget, all of its lines, and to its last letter. */
    private fun assertWhole(what: String, root: ViewGroup) {
        val d = root.resources.displayMetrics.density
        for (v in views(root)) {
            if (v === root || !shown(v) || v is ViewGroup && v.id == View.NO_ID) continue
            val name = if (v.id == View.NO_ID) v.javaClass.simpleName else root.resources.getResourceEntryName(v.id)
            val at = Rect(0, 0, v.width, v.height).also { root.offsetDescendantRectToMyCoords(v, it) }
            assertTrue("$what: $name at $at of ${root.width}x${root.height}", at.top >= 0 && at.left >= 0 && at.bottom <= root.height && at.right <= root.width)
            if (v is TextView) {
                val text = v.layout ?: throw AssertionError("$what: $name not laid out")
                assertTrue("$what: $name, ${v.text}: ${text.height} px high in ${v.height}", text.height + v.totalPaddingTop + v.totalPaddingBottom <= v.height + 1)
                val cut = text.getEllipsisCount(text.lineCount - 1)
                if (v.id !in written) assertEquals("$what: $name, ${v.text}, cut short", 0, cut)
                else assertTrue("$what: $name, ${v.text}: only ${v.text.length - cut} letters", cut == 0 || v.text.length - cut >= 4)
            }
        }
        // Nothing covers the buttons, and they are large enough to hit.
        for (id in listOf(R.id.all_speak, R.id.all_photo, R.id.all_file)) {
            val button = root.findViewById<View>(id)?.takeIf { shown(it) } ?: continue
            assertTrue("$what: button ${button.width / d}x${button.height / d} dp", button.width / d >= 36f && button.height / d >= 45f)
        }
    }

    private fun assertSaysWhen(what: String, root: View) {
        val title = root.findViewById<TextView>(R.id.next_title)?.takeIf { shown(it) } ?: return
        val at = listOf(root.findViewById<TextView>(R.id.next_when), title).filter { shown(it) }.joinToString(" ") { it.text }
        assertTrue("$what: $at", "10:00" in at)
    }

    private class Drawn(val name: String, val draw: (UpNextViews.Moment, Float, Float) -> android.widget.RemoteViews, val steps: List<SizeF>)

    private val drawn = listOf(
        Drawn("All in one", { m, w, h -> AllInOneWidget.views(m, w, h) }, AllInOneWidget.STEPS),
        Drawn("Up next", { m, w, h -> NextWidget.views(m, w, h) }, NextWidget.STEPS),
    )

    /** Every size on every home screen, with the size told by the home screen ([told]) or not. */
    private fun everywhere(told: Boolean, look: (what: String, widget: Drawn, size: SizeF, rows: Int, home: PixelHome, host: AppWidgetHostView) -> Unit) {
        val next = Glance.nextUp(app)
        for (dpi in PixelHome.DISPLAYS) for (print in PixelHome.PRINTS) for (columns in listOf(4, 5, 3, 2)) {
            val home = PixelHome(dpi, columns)
            val c = home.context(app, print)
            val m = UpNextViews.Moment(c, next, now)
            for (widget in drawn) {
                val steps = if (told) null else WidgetRoom.views(emptyList(), widget.steps) { w, h -> widget.draw(m, w, h) }
                for (nx in 1..columns) for (ny in 1..minOf(3, home.rows)) {
                    val size = home.dp(nx, ny)
                    // Smaller than this no home screen makes them, see minResizeWidth in their descriptions.
                    if (size.width < 109f) continue
                    val host = AppWidgetHostView(c)
                    host.updateAppWidget(steps ?: WidgetRoom.views(listOf(size), emptyList()) { w, h -> widget.draw(m, w, h) })
                    PixelHome.show(host, home.pixels(nx, ny))
                    look("${widget.name} ${nx}x$ny of $columns columns, $size dp, $dpi dpi, print $print", widget, size, ny, home, host)
                }
            }
        }
    }

    @Test fun nothingIsCutOff() {
        long()
        everywhere(told = true) { what, _, _, _, _, host -> assertWhole(what, host); assertSaysWhen(what, host) }
    }

    @Test fun nothingIsCutOffWithShortTitles() {
        short()
        everywhere(told = true) { what, _, _, _, _, host ->
            assertWhole(what, host)
            assertSaysWhen(what, host)
            // A single word is there to its last letter wherever anything is.
            host.findViewById<TextView>(R.id.next_title)?.takeIf { shown(it) }?.let { assertEquals("$what: ${it.text}", 0, it.layout.getEllipsisCount(0)) }
        }
    }

    /** Some home screens do not tell a widget its size, and none does while it is being resized: the layouts in between fit as well. */
    @Test fun nothingIsCutOffInBetween() {
        long()
        everywhere(told = false) { what, _, _, _, _, host -> assertWhole(what, host); assertSaysWhen(what, host) }
    }

    /**
     * Two rows high, "All in one" has its two lanes, with all three buttons where they fit side by side: with the
     * largest display size and in large print it stayed in the look of a single row.
     */
    @Test fun twoRowsAreTwoLanes() {
        short()
        for (told in listOf(true, false)) everywhere(told) { what, widget, size, rows, home, host ->
            if (widget.name != "All in one") return@everywhere
            val lanes = host.findViewById<View>(R.id.all_buttons)
            if (rows >= 2) {
                assertTrue("$what: one lane", lanes != null && shown(lanes))
                assertTrue("$what: nothing above the buttons", shown(host.findViewById(R.id.next_title)))
                // Without the size told, the layout for a little less may be the one that fits.
                if (size.width !in 156f..160f) assertEquals("$what: all buttons", size.width > 160f, shown(host.findViewById(R.id.all_file)))
            } else if (home.columns >= 4) {
                assertTrue("$what: two lanes in a single row", lanes == null)
            }
        }
    }

    /** Made taller and lower again by hand it follows at once, without Merks having to draw it anew. */
    @Test fun theLanesFollowWhileResizing() {
        short()
        val home = PixelHome(720, 4)
        val c = home.context(app, 1.3f)
        val m = UpNextViews.Moment(c, Glance.nextUp(app), now)
        val host = AppWidgetHostView(c)
        // Drawn for a single row, as it was when it was put there.
        host.updateAppWidget(WidgetRoom.views(listOf(home.dp(4, 1)), AllInOneWidget.STEPS) { w, h -> AllInOneWidget.views(m, w, h) })
        for ((rows, lanes) in listOf(1 to false, 2 to true, 3 to true, 2 to true, 1 to false, 2 to true)) {
            PixelHome.show(host, home.pixels(4, rows))
            assertEquals("$rows rows", lanes, host.findViewById<View>(R.id.all_buttons) != null)
            assertEquals("$rows rows", lanes, host.findViewById<View>(R.id.all_file)?.let { shown(it) } ?: false)
            assertWhole("$rows rows", host)
        }
    }

    /** The print made larger in the phone's settings: until the widget is drawn anew it stays as it was, and whole. */
    @Test fun staysWholeWhenThePrintIsChanged() {
        long()
        val home = PixelHome(666, 4)
        val next = Glance.nextUp(app)
        val m = UpNextViews.Moment(home.context(app, 1f), next, now)
        for (widget in drawn) for (rows in 1..3) {
            val host = AppWidgetHostView(home.context(app, 2f))
            host.updateAppWidget(WidgetRoom.views(listOf(home.dp(4, rows)), widget.steps) { w, h -> widget.draw(m, w, h) })
            PixelHome.show(host, home.pixels(4, rows))
            for (v in views(host)) {
                // The word on the long button and the date tile keep their size too.
                if (v is TextView && shown(v)) assertTrue("${widget.name}, $rows rows: ${v.text} ${v.textSize}", v.textSize / v.resources.displayMetrics.density <= 23f)
            }
            assertWhole("${widget.name}, $rows rows, print changed", host)
        }
    }

    /** A birthday says how old someone turns where there is room for it, and is whole in every size. */
    @Test fun aBirthdayFits() {
        val day = LocalDate.now().plusDays(1)
        Store.saveBirthdays(app, "Oma Hildegard ${Format.dayAndMonth(app, day)} ${day.year - 80}")
        var said = 0
        var all = 0
        everywhere(told = true) { what, _, _, _, _, host ->
            assertWhole(what, host)
            val texts = views(host).filter { shown(it) }.filterIsInstance<TextView>().joinToString(" ") { it.text }
            // Two small cells hold the buttons alone.
            if (host.findViewById<View>(R.id.next_title)?.let { shown(it) } != true) return@everywhere
            assertTrue("$what: $texts", "Morgen" in texts)
            all++
            if ("80" in texts) said++
        }
        assertTrue("$said of $all", said > all * .6f)
    }

    /** Android takes at most 16 layouts, and picks the smallest where none fits. */
    @Test fun theStepsAreFewEnough() {
        for (widget in drawn) assertTrue("${widget.name}: ${widget.steps.size}", widget.steps.size <= WidgetRoom.MOST)
        for (steps in drawn.map { it.steps } + listOf(NotesWidget.STEPS, ButtonWidget.STEPS)) {
            assertTrue("${steps.size}", steps.size <= WidgetRoom.MOST)
            assertEquals(steps.first(), steps.minByOrNull { it.width * it.height })
        }
    }

    /** A tall widget lists as many of the coming entries as fit, and all of its layouts together are little enough to be sent. */
    @Test fun aFullWeekFits() {
        for (i in 0L..7L) save(listOf("Zahnarzt", "Mülltonne rausstellen", "Tabletten", "Chor im Gemeindehaus")[(i % 4).toInt()], 1 + i / 2, 10 + (i % 2).toInt() * 6, if (i % 3 == 1L) Kind.REMINDER else Kind.APPOINTMENT)
        val rows = listOf(R.id.next_line2, R.id.next_line3, R.id.next_line4, R.id.next_line5, R.id.next_line6)
        val seen = HashMap<String, Int>()
        everywhere(told = true) { what, widget, size, _, home, host ->
            assertWhole(what, host)
            if (home.columns == 4 && size.width > 300f) {
                val n = rows.count { id -> host.findViewById<View>(id)?.let { shown(it) } == true }
                seen.merge(widget.name, n) { a, b -> maxOf(a, b) }
            }
        }
        assertEquals(mapOf("All in one" to 5, "Up next" to 5), seen)
        val m = UpNextViews.Moment(PixelHome(720, 4).context(app, 1.3f), Glance.nextUp(app), now)
        for (widget in drawn) {
            val parcel = Parcel.obtain()
            WidgetRoom.views(listOf(PixelHome(720, 4).dp(4, 3), SizeF(845f, 302f)), widget.steps) { w, h -> widget.draw(m, w, h) }.writeToParcel(parcel, 0)
            assertTrue("${widget.name}: ${parcel.dataSize()} bytes", parcel.dataSize() < 400_000)
            parcel.recycle()
        }
    }

    /** With nothing planned it says so, whole as well. */
    @Test fun nothingPlannedFits() {
        for (dpi in listOf(560, 720)) for (print in listOf(1f, 1.3f, 2f)) for (widget in drawn) for (nx in 2..4) for (ny in 1..3) {
            val home = PixelHome(dpi, 4)
            val c = home.context(app, print)
            val m = UpNextViews.Moment(c, emptyList(), now)
            val host = AppWidgetHostView(c)
            host.updateAppWidget(WidgetRoom.views(listOf(home.dp(nx, ny)), widget.steps) { w, h -> widget.draw(m, w, h) })
            PixelHome.show(host, home.pixels(nx, ny))
            assertWhole("${widget.name} ${nx}x$ny, nothing planned, $dpi dpi, print $print", host)
        }
    }

    /** The notes widget: its heading whole, its button large enough, and at least one note to read. */
    @Test fun theNotesFit() {
        for (n in listOf("Milch und Brot kaufen", "Geschenkidee: Fotobuch vom Urlaub", "Glühbirne")) Store.save(app, Parsed(Kind.NOTE, n, null, null, false), "x")
        val notes = NotesWidget.notes(Db(app).all())
        for (dpi in PixelHome.DISPLAYS) for (print in PixelHome.PRINTS) for (columns in listOf(4, 5)) {
            val home = PixelHome(dpi, columns)
            val c = home.context(app, print)
            for (nx in 2..columns) for (ny in 1..3) {
                val size = home.dp(nx, ny)
                if (size.width < 109f || size.height < 79f) continue
                val v = AppWidgetHostView(c)
                v.updateAppWidget(NotesWidget.views(c, 7, notes, size.width, size.height))
                PixelHome.show(v, home.pixels(nx, ny))
                val what = "Notes ${nx}x$ny of $columns columns, $size dp, $dpi dpi, print $print"
                val d = c.resources.displayMetrics.density
                val title = v.findViewById<TextView>(R.id.notes_title)
                // Two cells of five are too small for more than the button and the first letters, in a single row or in the largest print.
                val tiny = size.width < 150f && (size.height < 110f || size.width < 120f && print >= 1.8f)
                // A single low row in large print is left to the notes, without the heading.
                val headed = title.visibility == View.VISIBLE
                assertTrue("$what: no heading", headed || ny == 1 && print >= 1.3f)
                if (!tiny && headed) assertEquals("$what: ${title.text}", 0, title.layout.getEllipsisCount(0))
                val button = v.findViewById<View>(R.id.notes_speak)
                assertTrue("$what: button", button.width / d >= 43f && button.height / d >= 43f)
                val list = v.findViewById<View>(R.id.notes_list)
                if (!tiny) assertTrue("$what: ${list.width / d}x${list.height / d} dp for the notes", list.height / d >= 26f && list.width / d >= 68f)
            }
        }
    }

    /**
     * The notes are sent along with the widget. Fetched by the home screen, as before, they and the number in the
     * heading came at different times from Android 16 on.
     */
    @Test fun theNotesComeWithTheWidget() {
        fun save(n: String) = Store.save(app, Parsed(Kind.NOTE, n, null, null, false), "x")
        val home = PixelHome(560, 4)
        val c = home.context(app, 1f)
        val host = AppWidgetHostView(c)
        fun shows(): Pair<String, List<String>> {
            val notes = NotesWidget.notes(Db(app).all())
            host.updateAppWidget(WidgetRoom.views(listOf(home.dp(4, 2)), NotesWidget.STEPS) { w, h -> NotesWidget.views(c, 7, notes, w, h) })
            PixelHome.show(host, home.pixels(4, 2))
            val list = host.findViewById<ListView>(R.id.notes_list)
            val rows = (0 until (list.adapter?.count ?: 0)).map { list.adapter.getView(it, null, list).findViewById<TextView>(R.id.note_text).text.toString() }
            return host.findViewById<TextView>(R.id.notes_title).text.toString() to rows
        }
        assertEquals("Notizen" to emptyList<String>(), shows())
        assertTrue(shown(host.findViewById(R.id.notes_empty)))
        val milk = save("Milch kaufen")
        assertEquals("Notizen · 1" to listOf("Milch kaufen"), shows())
        assertFalse(shown(host.findViewById(R.id.notes_empty)))
        save("Glühbirne")
        assertEquals("Notizen · 2" to listOf("Glühbirne", "Milch kaufen"), shows())
        Store.remove(app, milk)
        assertEquals("Notizen · 1" to listOf("Glühbirne"), shows())
    }

    /** Even with a great many long notes it is not too much for Android to pass on. */
    @Test fun manyLongNotesAreNotTooMuch() {
        val notes = (1L..200L).map { Entry(id = it, kind = Kind.NOTE, title = "Rezept in der Apotheke abholen und fragen. ".repeat(20), start = null, end = null, allDay = false, raw = "x", created = it, calendarEventId = null) }
        val told = listOf(PixelHome(560, 4).dp(4, 3), SizeF(845f, 302f))
        val parcel = Parcel.obtain()
        WidgetRoom.views(told, NotesWidget.STEPS) { w, h -> NotesWidget.views(app, 7, notes, w, h) }.writeToParcel(parcel, 0)
        val size = parcel.dataSize()
        parcel.recycle()
        // A megabyte for everything that is on its way to the home screen, half of it for this kind.
        assertTrue("$size bytes", size < 400_000)
    }

    /** The word below or beside the button is never cut short, and the button keeps a size worth tapping. */
    @Test fun buttonsFitEveryStep() {
        for (fs in PixelHome.PRINTS) {
            val c: Context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { fontScale = fs })
            buttonsFit(c, fs, ButtonWidget.STEPS)
        }
    }

    /** The same in every size they have on a home screen, up to the largest display size and print. */
    @Test fun buttonsFitEveryHomeScreen() {
        for (dpi in PixelHome.DISPLAYS) for (fs in PixelHome.PRINTS) for (columns in listOf(4, 5, 3, 2)) {
            val home = PixelHome(dpi, columns)
            buttonsFit(home.context(app, fs), fs, (1..columns).flatMap { x -> (1..minOf(3, home.rows)).map { y -> home.dp(x, y) } })
        }
    }

    private fun buttonsFit(c: Context, fs: Float, sizes: List<SizeF>) {
        val d = c.resources.displayMetrics.density
        for (size in sizes) for (widget in listOf(SpeakWidget(), PhotoWidget(), FileWidget())) {
            val (w, h) = size.width to size.height
            val shape = ButtonWidget.shapeFor(w, h)
            val v = widget.views(c, shape).apply(c, null)
            v.measure(MeasureSpec.makeMeasureSpec((w * d).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((h * d).toInt(), MeasureSpec.EXACTLY))
            v.layout(0, 0, (w * d).toInt(), (h * d).toInt())
            val what = "${widget.javaClass.simpleName} $shape ${w}x$h dp in print $fs"
            val button = v.findViewById<ImageView>(R.id.widget_icon)
            assertTrue("$what: button ${button.width / d} dp", minOf(button.width, button.height) / d >= 24f)
            // The circle behind the picture stays round.
            assertTrue("$what: button ${button.width}x${button.height} px", kotlin.math.abs(button.width - button.height) <= 1)
            val label = v.findViewById<TextView>(R.id.widget_label) ?: continue
            val room = label.width - label.totalPaddingLeft - label.totalPaddingRight
            assertTrue("$what: word cut short", label.paint.measureText(label.text.toString()) <= room + 1)
            assertEquals("$what: word cut short", 0, label.layout.getEllipsisCount(0))
            assertTrue("$what: word cut off below", label.bottom <= v.height - v.paddingBottom)
        }
    }
}
