package de.silvertax.merks

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings

/**
 * The long press on the bar at the bottom, which starts the phone's screen search ("Circle to
 * Search"). Which app that is, the system takes from a setting in its own resources. A module on a
 * rooted phone sets it to Merks (see the README); Merks then gets a picture of the screen and reads it.
 */
object ScreenSearch {
    /** How to set it up, in the README. */
    const val GUIDE_URL = "https://github.com/Silvertax/merks#read-the-screen-with-a-long-press"

    /** Whether the system hands the long press to Merks. The setting is none of Android's public ones: found by its name. */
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
}
