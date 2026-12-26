package de.silvertax.merks

import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The version on GitHub: it looks for its updates itself. */
@RunWith(RobolectricTestRunner::class)
class GithubBuildTest {
    @Test fun updateCheckInTheGithubBuild() {
        assertFalse(BuildConfig.STORE)
        assertTrue(Updater.available)
        assertNotNull(settings().findViewById<View>(R.id.settings_root).findViewWithTag<View>(SettingsActivity.Page.UPDATES))
        assertTrue(settings(SettingsActivity.Page.UPDATES).findViewById<View>(R.id.check_updates).isShown)
    }

    /** The accessibility shortcut that reads the screen: it may take a picture, and gets nothing else. */
    @Test fun theShortcutTakesOnlyThePicture() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val service = app.packageManager.queryIntentServices(
            android.content.Intent(android.accessibilityservice.AccessibilityService.SERVICE_INTERFACE).setPackage(app.packageName),
            android.content.pm.PackageManager.GET_META_DATA,
        ).single().serviceInfo
        assertEquals(ScreenAccess::class.java.name, service.name)
        assertEquals(android.Manifest.permission.BIND_ACCESSIBILITY_SERVICE, service.permission)
        val xml = app.resources.getXml(service.metaData.getInt("android.accessibilityservice"))
        val attrs = mutableMapOf<String, String>()
        while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "accessibility-service") {
                for (i in 0 until xml.attributeCount) attrs[xml.getAttributeName(i)] = xml.getAttributeValue(i)
            }
        }
        assertEquals("true", attrs["canTakeScreenshot"])
        assertEquals("false", attrs["canRetrieveWindowContent"])
        assertFalse("accessibilityEventTypes" in attrs)
        assertTrue(ScreenSearch.shortcutAvailable(app))
    }
}
