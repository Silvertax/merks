package de.silvertax.merks

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Merks as the phone's digital assistant (Settings → Apps → Default apps): holding the power button,
 * swiping up from a bottom corner or holding Home then reads the screen. Android hands the assistant a
 * picture of the screen, unless "Use screenshot" is off in the assistant's settings or the app on the
 * screen does not allow it. Merks neither listens nor answers as the assistant.
 *
 * From Android 12 on (see bools.xml): before, choosing an assistant also made its speech recognition
 * the phone's, and Merks has none to offer. When targeting Android 17, the screenshot must be asked
 * for in res/xml/screen_assistant.xml (usesAssistScreenshots, usesAssistData).
 */
class ScreenAssistant : VoiceInteractionService()

class ScreenAssistantSessions : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = ScreenAssistantSession(this)
}

/** One press: waits for the picture of the screen and hands it to the photo screen. It shows nothing of its own. */
class ScreenAssistantSession(ctx: Context) : VoiceInteractionSession(ctx) {
    private val handler = Handler(Looper.getMainLooper())
    private val giveUp = Runnable { hand(null) }
    private var handed = false

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        handed = false
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // The picture comes right after; without one (nothing on the screen to ask), not at all.
        if (!handed) handler.postDelayed(giveUp, WAIT_MS)
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) = hand(screenshot)

    override fun onHide() {
        handler.removeCallbacks(giveUp)
        super.onHide()
    }

    private fun hand(picture: Bitmap?) {
        if (handed) return
        handed = true
        handler.removeCallbacks(giveUp)
        val intent = PhotoActivity.readScreenIntent(context, picture, ScreenSearch.Way.ASSISTANT)
        try {
            startAssistantActivity(intent)
        } catch (e: RuntimeException) {
            // The session was closed meanwhile: started as any activity of an app the system has bound.
            runCatching { context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        // Closed by the system already, or never opened.
        runCatching { finish() }
    }

    private companion object {
        const val WAIT_MS = 4000L
    }
}

/**
 * An assistant must name a speech recognition of its own. Merks has none: this one answers every
 * request with an error. Without an intent filter, no app finds it, and the phone never takes it for
 * its speech recognition.
 */
class ScreenAssistantRecognizer : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onCancel(listener: Callback?) {}

    override fun onStopListening(listener: Callback?) {}
}
