package de.silvertax.merks

import android.content.pm.PackageManager
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The version for Google Play: Play brings the updates, the app neither looks for nor installs any. */
@RunWith(RobolectricTestRunner::class)
class PlayBuildTest {
    @Test fun noUpdatesOfItsOwn() {
        assertTrue(BuildConfig.STORE)
        assertFalse(Updater.available)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val names = settings().findViewById<View>(R.id.settings_root)
        assertNull(names.findViewWithTag<View>(SettingsActivity.Page.UPDATES))
        assertNotNull(names.findViewWithTag<View>(SettingsActivity.Page.BACKUP))
        // Opening the app asks nobody anything.
        Prefs.setAskedPermissions(app)
        var asked = 0
        Updater.source = { asked++; null }
        try {
            val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(0, asked)
            assertEquals(View.GONE, main.findViewById<View>(R.id.update_banner).visibility)
        } finally {
            Updater.source = null
        }
        val asks = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse("android.permission.REQUEST_INSTALL_PACKAGES" in asks)
    }

    /** Play's rules keep accessibility services for aids: no shortcut that reads the screen, the assistant stays. */
    @Test fun noAccessibilityShortcut() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        assertFalse(ScreenSearch.shortcutAvailable(app))
        assertTrue(ScreenSearch.assistantAvailable(app))
        val settings = settings(SettingsActivity.Page.WIDGETS)
        settings.findViewById<View>(R.id.row_screen).performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertEquals(3, dialog.findViewById<android.view.ViewGroup>(R.id.screen_ways)!!.childCount)
    }
}
