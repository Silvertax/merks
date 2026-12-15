package de.silvertax.merks

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi

/**
 * The accessibility shortcut that reads the screen: holding both volume keys, the accessibility
 * button, or whichever shortcut the phone offers for it. Only when it is used does Merks take a
 * picture of the screen, and reads it as on a long press on the bar; it gets no events and reads
 * nothing of the screen otherwise. From Android 11 on, which lets it take the picture (bools.xml).
 * Not in the Google Play version, whose rules keep such services for aids (src/play).
 */
class ScreenAccess : AccessibilityService() {
    private val button = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) = read()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        accessibilityButtonController.registerAccessibilityButtonCallback(button)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        accessibilityButtonController.unregisterAccessibilityButtonCallback(button)
        return super.onUnbind(intent)
    }

    private fun read() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        takePicture()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun takePicture() {
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    // The picture lies in graphics memory: copied out, so that it can be read pixel by pixel.
                    val picture = try {
                        Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    } catch (e: RuntimeException) {
                        null
                    } finally {
                        result.hardwareBuffer.close()
                    }
                    open(this@ScreenAccess, picture)
                }

                // A screen that keeps itself out of pictures, or pressed again too quickly.
                override fun onFailure(errorCode: Int) = open(this@ScreenAccess, null)
            },
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        /** The photo screen, to read [picture] or to say that there is none. */
        fun open(ctx: Context, picture: Bitmap?) {
            ctx.startActivity(PhotoActivity.readScreenIntent(ctx, picture, ScreenSearch.Way.SHORTCUT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
