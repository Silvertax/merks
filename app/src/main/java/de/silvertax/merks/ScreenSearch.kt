package de.silvertax.merks

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import java.security.SecureRandom

/**
 * The ways to appointments from the screen, besides sharing a screenshot:
 * - [Way.BAR]: the long press on the bar at the bottom, which starts the phone's screen search
 *   ("Circle to Search"). Which app that is, the system takes from a setting in its own resources; a
 *   module on a rooted phone sets it to Merks (see the README), and the system hands Merks a picture.
 * - [Way.ASSISTANT]: Merks as the digital assistant ([ScreenAssistant]).
 * - [Way.SHORTCUT]: the accessibility shortcut ([ScreenAccess]), in the GitHub version.
 */
object ScreenSearch {
    enum class Way { BAR, ASSISTANT, SHORTCUT }

    /** How to set up the long press on the bar, in the README. */
    const val GUIDE_URL = "https://github.com/Silvertax/merks#read-the-screen-with-a-long-press"

    /** Whether the system hands the long press on the bar to Merks. The setting is none of Android's public ones: found by its name. */
    @SuppressLint("DiscouragedApi")
    fun routedHere(ctx: Context): Boolean = try {
        val id = ctx.resources.getIdentifier("config_defaultContextualSearchPackageName", "string", "android")
        id != 0 && ctx.resources.getString(id) == ctx.packageName
    } catch (e: Exception) {
        false
    }

    /** Whether the long press is switched on in the system's settings; null when the phone does not tell. */
    fun switchedOn(ctx: Context): Boolean? = try {
        // Unset counts as on, as the system takes it.
        Settings.Secure.getInt(ctx.contentResolver, "search_all_entrypoints_enabled", 1) == 1
    } catch (e: Exception) {
        // A setting that apps may not read.
        null
    }

    /** Whether Merks can be the digital assistant here: from Android 12 on (bools.xml). */
    fun assistantAvailable(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && offers(ctx, VoiceInteractionService.SERVICE_INTERFACE)

    /** Whether Merks is the digital assistant. */
    fun isAssistant(ctx: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        runCatching { ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true }.getOrDefault(false)

    /** Where the digital assistant is chosen; an app cannot ask for it itself. */
    fun assistantSettings(): List<Intent> = listOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
    )

    /** Whether this version has the accessibility shortcut: the GitHub version, from Android 11 on (bools.xml). */
    fun shortcutAvailable(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && offers(ctx, AccessibilityService.SERVICE_INTERFACE)

    /** Whether the accessibility shortcut's service is switched on. */
    fun shortcutOn(ctx: Context): Boolean {
        val mine = ComponentName(ctx, ScreenAccess::class.java)
        val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return on.split(':').any { ComponentName.unflattenFromString(it) == mine }
    }

    /** Where the accessibility shortcut is switched on: its own page, or the list of all. */
    fun shortcutSettings(ctx: Context): List<Intent> = listOf(
        Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(ctx, ScreenAccess::class.java).flattenToString()),
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
    )

    /** The ways that are set up, in the order of the settings. */
    fun ready(ctx: Context): List<Way> = buildList {
        if (assistantAvailable(ctx) && isAssistant(ctx)) add(Way.ASSISTANT)
        if (shortcutAvailable(ctx) && shortcutOn(ctx)) add(Way.SHORTCUT)
        if (routedHere(ctx) && switchedOn(ctx) != false) add(Way.BAR)
    }

    private fun offers(ctx: Context, action: String): Boolean =
        ctx.packageManager.queryIntentServices(Intent(action).setPackage(ctx.packageName), 0).isNotEmpty()

    // The picture from the assistant or the shortcut, on its way to the photo screen in the same process:
    // too large for an intent. The key keeps a stray intent from taking another one's picture.
    private var waiting: Bitmap? = null
    private var key = 0L
    private val random = SecureRandom()

    /** Keeps [picture] for the photo screen; the key to take it with. */
    @Synchronized
    fun handOver(picture: Bitmap): Long {
        waiting = picture
        key = random.nextLong().let { if (it == 0L) 1L else it }
        return key
    }

    /** The picture kept under [key], once. */
    @Synchronized
    fun take(key: Long): Bitmap? {
        if (key == 0L || key != this.key) return null
        return waiting.also {
            waiting = null
            this.key = 0L
        }
    }
}
