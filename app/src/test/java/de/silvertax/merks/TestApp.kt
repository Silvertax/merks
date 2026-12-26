package de.silvertax.merks

import org.robolectric.shadows.ShadowAlarmManager

/** The app in tests: opening it must not ask GitHub for updates. Tests that want an answer give their own. */
class TestApp : MerksApp() {
    override fun onCreate() {
        Updater.offline = true
        Upkeep.byItself = false
        // As on a phone: Merks may ring to the minute.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        forgetLists()
        super.onCreate()
    }

    /**
     * RecyclerView keeps every list that is on a screen, and screens of tests are never closed: with the months in
     * them, all screens of all tests would stay in the memory.
     */
    private fun forgetLists() {
        val lists = Class.forName("androidx.recyclerview.widget.GapWorker").getDeclaredField("sGapWorker").apply { isAccessible = true }
        (lists.get(null) as ThreadLocal<*>).remove()
    }

    /** Nothing in the background while a test looks at the same things; those about it call Upkeep.run. */
    override fun lookAfter() = Unit
}
