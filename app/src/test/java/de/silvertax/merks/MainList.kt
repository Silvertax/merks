package de.silvertax.merks

import android.view.View
import android.widget.ListView
import android.widget.TextView

/** Where the entries are in the list on the main screen: below the notices, and above the way to the widgets. */
private fun ListView.places() = headerViewsCount until adapter.count - footerViewsCount

/** The rows of the list on the main screen, one for each entry in it. */
internal fun MainActivity.entryRows(): List<View> = findViewById<ListView>(R.id.list).run { places().map { adapter.getView(it, null, this) } }

/** The titles in it, from the top. */
internal fun MainActivity.entryTitles(): List<String> = entryRows().map { it.findViewById<TextView>(R.id.title).text.toString() }

/** The row of the entry [title]. */
internal fun MainActivity.entryRow(title: String): View = entryRows().first { it.findViewById<TextView>(R.id.title).text.toString() == title }

/** What the speaking and the photo screen show as blocks: the title and the time of each. */
internal fun android.app.Activity.foundBlocks(): List<Pair<String, String?>> =
    findViewById<BlockList>(R.id.found).items.map { it.block.title.toString() to it.block.time }

/** The way to the widgets on the main screen: with the welcome, or at the end of the list; null where it is not. */
internal fun MainActivity.wayToTheWidgets(): View? =
    findViewById<View>(R.id.empty_widget).takeIf { it.visibility == View.VISIBLE && findViewById<View>(R.id.empty).visibility == View.VISIBLE }
        ?: widgetHint.findViewById<View>(R.id.add_widget).takeIf { findViewById<ListView>(R.id.list).run { visibility == View.VISIBLE && footerViewsCount == 1 } }
