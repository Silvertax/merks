package de.silvertax.merks

import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import java.util.TimeZone

/**
 * A calendar of Merks's own on the phone, "Merks", for "Merks als Kalender" with "Für andere Apps
 * sichtbar": the appointments stay out of the Google account and still show in widgets, on a watch or
 * in apps like Shima, which read the phone's calendars. Other apps may only read it; what changes in
 * Merks changes there. It belongs to the "Merks" account (see [MerksAccountService]), so it goes when
 * Merks is uninstalled or the account is removed in the phone's settings.
 */
object MerksCalendar {
    const val ACCOUNT_TYPE = "de.silvertax.merks"
    private const val ACCOUNT_NAME = "Merks"
    private val account = Account(ACCOUNT_NAME, ACCOUNT_TYPE)

    /** Merks's teal, as the calendar's colour in other apps. */
    private const val COLOR = 0xFF0D7A6F.toInt()

    /** [uri] as written by the calendar's owner: the phone wants that for making a calendar. */
    fun asOwner(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, ACCOUNT_TYPE)
        .build()

    /** The calendar's id, or null when it is not there: never made, or removed with its account. */
    fun find(ctx: Context): Long? = try {
        ctx.contentResolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID),
            "${Calendars.ACCOUNT_TYPE}=? AND ${Calendars.ACCOUNT_NAME}=?", arrayOf(ACCOUNT_TYPE, ACCOUNT_NAME), null,
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
    } catch (e: Exception) {
        null
    }

    /** Makes the account and the calendar when they are missing; the calendar's id, or null when the phone refuses. */
    fun make(ctx: Context): Long? {
        find(ctx)?.let { return it }
        return try {
            val accounts = AccountManager.get(ctx)
            if (accounts.getAccountsByType(ACCOUNT_TYPE).none { it.name == ACCOUNT_NAME }) {
                accounts.addAccountExplicitly(account, null, null)
            }
            val values = ContentValues().apply {
                put(Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
                put(Calendars.ACCOUNT_TYPE, ACCOUNT_TYPE)
                put(Calendars.OWNER_ACCOUNT, ACCOUNT_NAME)
                put(Calendars.NAME, "merks")
                put(Calendars.CALENDAR_DISPLAY_NAME, "Merks")
                put(Calendars.CALENDAR_COLOR, COLOR)
                // Read only for other apps: what changes there could not come back into Merks.
                put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_READ)
                put(Calendars.VISIBLE, 1)
                put(Calendars.SYNC_EVENTS, 1)
                put(Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
            }
            ctx.contentResolver.insert(asOwner(Calendars.CONTENT_URI), values)?.lastPathSegment?.toLongOrNull()
        } catch (e: Exception) {
            null
        }
    }

    /** Removes the calendar with all that is in it, and the account. */
    fun remove(ctx: Context) {
        try {
            find(ctx)?.let { ctx.contentResolver.delete(asOwner(ContentUris.withAppendedId(Calendars.CONTENT_URI, it)), null, null) }
        } catch (e: Exception) {
            // Gone already.
        }
        try {
            AccountManager.get(ctx).removeAccountExplicitly(account)
        } catch (e: Exception) {
            // Gone already.
        }
    }

    /** Which of [ids] the phone's calendars still have, e.g. after a calendar was removed. */
    fun existing(ctx: Context, ids: Collection<Long>): Set<Long> {
        if (ids.isEmpty()) return emptySet()
        return try {
            val found = HashSet<Long>()
            ids.chunked(500).forEach { part ->
                ctx.contentResolver.query(
                    Events.CONTENT_URI, arrayOf(Events._ID),
                    "${Events._ID} IN (${part.joinToString(",")}) AND ${Events.DELETED}=0", null, null,
                )?.use { c -> while (c.moveToNext()) found += c.getLong(0) }
            }
            found
        } catch (e: Exception) {
            // Not readable: as if all were there, so nothing is lost by mistake.
            ids.toSet()
        }
    }
}
