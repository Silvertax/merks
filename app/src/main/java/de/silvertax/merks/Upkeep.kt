package de.silvertax.merks

import android.content.Context

/**
 * What has to be right whenever Merks runs, looked after in the background each time its process starts:
 * reminders missed while the phone was off or Merks was stopped are made up for, every alarm is set
 * (Android forgets them all when an app is stopped, as the battery savers of some phones do, and none
 * comes along to a new phone), and changes made in the phone's calendar are taken over.
 */
object Upkeep {
    /** Told on the main thread when entries changed meanwhile, so an open list shows them. */
    @Volatile
    var onChange: (() -> Unit)? = null

    /** Off in tests, which look themselves: nothing changes behind their back. */
    @Volatile
    internal var byItself = true

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        Thread({ run(app) }, "upkeep").start()
    }

    internal fun run(ctx: Context) {
        // Each on its own: trouble with one must not keep the others from being done.
        val late = step { Scheduler.catchUp(ctx) > 0 }
        step { Scheduler.rescheduleAll(ctx); false }
        val changed = step { CalendarSync.run(ctx) }
        step { CalendarWatch.start(ctx); false }
        if (late || changed) changed()
    }

    /** Looks for changes in the phone's calendar only, e.g. each time the list is opened. */
    fun lookAtCalendar(ctx: Context) {
        if (!byItself) return
        val app = ctx.applicationContext
        Thread({ if (step { CalendarSync.run(app) }) changed() }, "calendar").start()
    }

    private fun step(work: () -> Boolean): Boolean = try {
        work()
    } catch (e: Exception) {
        false
    }

    private fun changed() {
        android.os.Handler(android.os.Looper.getMainLooper()).post { onChange?.invoke() }
    }
}
